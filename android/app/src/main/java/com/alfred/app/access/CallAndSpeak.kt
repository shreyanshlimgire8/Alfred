package com.alfred.app.access

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.accessibility.AccessibilityNodeInfo
import com.alfred.app.ClientHints
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Speaking a message for the owner: into a phone call on speaker, or as a WhatsApp audio file. */
object CallAndSpeak {
    private val TIMER = Regex("^(\\d{1,2}:)?\\d{1,2}:\\d{2}$")

    private val NAME = Regex("\\bname is ([\\p{L}]+)", RegexOption.IGNORE_CASE)

    /** The owner's name from what they asked Alfred to remember, such as "my name is Shreyansh". */
    private fun ownerName(): String? =
        ClientHints.memories().firstNotNullOfOrNull { NAME.find(it)?.groupValues?.get(1) }

    private fun words(message: String): String {
        val whose = ownerName()?.let { "$it's A I assistant" } ?: "an A I assistant"
        return "Hello, this is Alfred, $whose, with a message. $message"
    }

    /** A number for [who], or null and the reason. */
    private fun number(context: Context, who: String): Pair<String?, String> {
        if (who.count { it.isDigit() } >= 5 && who.none { it.isLetter() }) {
            return who.filter { it.isDigit() || it == '+' } to ""
        }
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null to "I need contacts permission to find $who."
        }
        val found = LinkedHashMap<String, String>()
        context.contentResolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
            "${Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$who%"),
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                found.getOrPut(name) { c.getString(1).orEmpty() }
            }
        }
        val name = found.keys.firstOrNull { it.equals(who, ignoreCase = true) } ?: found.keys.singleOrNull()
        if (name == null) {
            return null to if (found.isEmpty()) {
                "No contact matches $who."
            } else {
                "Several contacts match $who: ${found.keys.take(4).joinToString(", ")}."
            }
        }
        return found[name] to ""
    }

    suspend fun call(context: Context, who: String, message: String): AgentResult {
        val result = placeCall(context, who, message)
        TaskLog.add(context, "Call $who and say: $message", result.success, result.message, emptyList())
        return result
    }

    private suspend fun placeCall(context: Context, who: String, message: String): AgentResult {
        val service = AlfredAccessibilityService.instance
            ?: return AgentResult(false, "Phone control is off. Switch it on in Settings.", 0)
        if (context.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            return AgentResult(false, "I need permission to make calls.", 0)
        }
        val (number, problem) = number(context, who)
        if (number.isNullOrEmpty()) return AgentResult(false, problem, 0)
        if (!PhoneControl.confirm(context, "Call $who and say: \"$message\"?")) {
            return AgentResult(false, "Cancelled.", 0)
        }
        val started = runCatching {
            service.startActivity(
                Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        if (started.isFailure) return AgentResult(false, "Android would not start the call.", 0)

        val audio = context.getSystemService(AudioManager::class.java)
        var speaker = false
        var inCall = false
        repeat(60) {
            delay(1000)
            if (audio.mode == AudioManager.MODE_IN_CALL) {
                inCall = true
            } else if (inCall && audio.mode == AudioManager.MODE_NORMAL) {
                return AgentResult(false, "The call ended before I could speak.", 0)
            }
            val root = service.rootInActiveWindow ?: return@repeat
            // Only the call screen counts: Alfred's own chat also shows times.
            if (!inCall || root.packageName?.toString() == context.packageName) return@repeat
            if (!speaker) speaker = press(root, "speaker")
            // The dialler shows a running timer only once the other person has answered.
            if (find(root) { TIMER.matches(it) } != null) {
                if (!speaker) speaker = press(root, "speaker")
                delay(800)
                val spoken = say(context, words(message) + " I will repeat that. $message Goodbye.")
                service.rootInActiveWindow?.let { press(it, "end call") }
                return when {
                    !spoken -> AgentResult(false, "The call connected but I could not speak.", 0)
                    !speaker -> AgentResult(true, "Spoke, but could not switch the speaker on, so they may not have heard.", 0)
                    else -> AgentResult(true, "Spoke the message on speaker.", 0)
                }
            }
        }
        service.rootInActiveWindow?.let { press(it, "end call") }
        return AgentResult(false, "I could not tell that they answered, so I did not speak.", 0)
    }

    private fun find(node: AccessibilityNodeInfo, depth: Int = 0, match: (String) -> Boolean): AccessibilityNodeInfo? {
        val label = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
        if (node.isVisibleToUser && label.isNotEmpty() && match(label)) return node
        if (depth > 30) return null
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            find(child, depth + 1, match)?.let { return it }
        }
        return null
    }

    private fun press(root: AccessibilityNodeInfo, label: String): Boolean {
        var node = find(root) { it.equals(label, ignoreCase = true) }
        var hops = 0
        while (node != null && hops < 4) {
            if (node.isClickable) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            node = node.parent
            hops++
        }
        return false
    }

    private suspend fun engine(context: Context): TextToSpeech? {
        val ready = CompletableDeferred<Int>()
        val tts = TextToSpeech(context.applicationContext) { ready.complete(it) }
        val status = withTimeoutOrNull(8_000) { ready.await() }
        if (status == TextToSpeech.SUCCESS) return tts
        tts.shutdown()
        return null
    }

    private fun whenDone(tts: TextToSpeech): CompletableDeferred<Boolean> {
        val done = CompletableDeferred<Boolean>()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                done.complete(true)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                done.complete(false)
            }
        })
        return done
    }

    /** Plays [text] loudly through the speaker so the call's microphone picks it up. */
    private suspend fun say(context: Context, text: String): Boolean {
        val tts = engine(context) ?: return false
        val audio = context.getSystemService(AudioManager::class.java)
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        return try {
            runCatching {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
            }
            tts.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            tts.setSpeechRate(0.9f)
            val done = whenDone(tts)
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "call")
            withTimeoutOrNull(120_000) { done.await() } == true
        } finally {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0) }
            tts.shutdown()
        }
    }

    /** Makes an audio file of [message] and sends it to [who] through WhatsApp's share screen. */
    suspend fun sendAudio(context: Context, who: String, message: String): AgentResult {
        if (Build.VERSION.SDK_INT < 29) return AgentResult(false, "Audio messages need Android 10 or newer.", 0)
        val service = AlfredAccessibilityService.instance
            ?: return AgentResult(false, "Phone control is off. Switch it on in Settings.", 0)
        val tts = engine(context) ?: return AgentResult(false, "The phone's voice is not available.", 0)
        val file = File(context.cacheDir, "alfred_message.wav")
        file.delete()
        val made = try {
            val done = whenDone(tts)
            tts.synthesizeToFile(words(message), null, file, "file")
            withTimeoutOrNull(60_000) { done.await() } == true
        } finally {
            tts.shutdown()
        }
        if (!made || !file.exists()) return AgentResult(false, "I could not make the audio.", 0)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "alfred_message_${System.currentTimeMillis()}.wav")
            put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
        }
        val uri = runCatching {
            context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)?.also { target ->
                context.contentResolver.openOutputStream(target)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            }
        }.getOrNull() ?: return AgentResult(false, "I could not save the audio file.", 0)
        val share = Intent(Intent.ACTION_SEND)
            .setType("audio/wav")
            .setPackage("com.whatsapp")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (runCatching { service.startActivity(share) }.isFailure) {
            return AgentResult(false, "WhatsApp is not installed.", 0)
        }
        delay(1500)
        return PhoneControl.runTask(
            context,
            "WhatsApp's share screen is open with an audio file. Choose the chat \"${who.take(60)}\" and press send.",
        )
    }
}

package com.alfred.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.alfred.app.ActionExecutor
import com.alfred.app.AuthRepository
import com.alfred.app.Http
import com.alfred.app.SessionStore
import com.alfred.app.access.AssistApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A real-time spoken conversation with Gemini 4 Live: the microphone streams up while the answer streams
 * back, so you can interrupt at any moment. Anything to be done on the phone comes back as a tool call, which
 * the Alfred server checks before the phone acts.
 */
class LiveSession(
    private val context: Context,
    private val island: AlfredIsland,
    private val stillWanted: () -> Boolean,
) {
    companion object {
        private const val TAG = "LiveSession"
        private const val MAX_MILLIS = 10 * 60_000L
        private const val URL = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContentConstrained?access_token="
        private val GOODBYE = Regex(
            "(stop|stop listening|goodbye|bye|that'?s all)( alfred)?[.!]?", RegexOption.IGNORE_CASE,
        )

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences("alfred_live", Context.MODE_PRIVATE).getBoolean("on", false)

        fun setEnabled(context: Context, on: Boolean) {
            context.getSharedPreferences("alfred_live", Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        }
    }

    private val heard = StringBuilder()
    private val said = StringBuilder()
    private var answering = false

    @Volatile private var recording = true
    @Volatile private var ended = false
    @Volatile private var ready = false
    @Volatile private var leaving = false

    /** A phone call needs the microphone and speaker, so it is placed once the conversation has closed. */
    @Volatile private var afterwards: Pair<String, JsonObject>? = null
    @Volatile private var leaveBy = 0L
    /** After a chat has been read aloud to the model, nothing is done on its say-so. */
    @Volatile private var readChat = false
    @Volatile private var held = ""
    @Volatile private var spokeSinceHeld = false

    /**
     * Runs the conversation; blocks until it is over. Returns false if live voice could not start, so that the
     * ordinary way of listening can take over. [preroll] is the audio heard around the wake word.
     */
    fun run(preroll: List<FloatArray>): Boolean {
        val microphone = LinkedBlockingQueue<ByteArray>()
        val recorder = Thread({ record(microphone) }, "alfred-live-mic")
        val tools = Executors.newSingleThreadExecutor()
        val audio = context.getSystemService(AudioManager::class.java)
        val oldMode = audio.mode
        var player: Player? = null
        var socket: WebSocket? = null
        try {
            routeToSpeaker(audio)
            recorder.start() // starts now, so nothing said while connecting is lost
            val store = SessionStore(context)
            val api = AssistApi(store, AuthRepository(store))
            val zone = ZoneId.systemDefault()
            val now = ZonedDateTime.now(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            val session = runBlocking { api.liveSession(now, zone.id) }
            val token = session["token"]?.jsonPrimitive?.contentOrNull ?: return false
            val setup = session["setup"]?.jsonObject ?: return false
            val speaker = Player()
            player = speaker
            val connected = CountDownLatch(1)

            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(buildJsonObject { put("setup", setup) }.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handle(text, webSocket, speaker, connected, tools, api)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handle(bytes.utf8(), webSocket, speaker, connected, tools, api)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    Log.w(TAG, "Closed: $code $reason")
                    ended = true
                    connected.countDown()
                    webSocket.close(1000, null)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w(TAG, "Live connection failed", t)
                    ended = true
                    connected.countDown()
                }
            }
            val ws = Http.streamClient.newWebSocket(Request.Builder().url(URL + token).build(), listener)
            socket = ws
            if (!connected.await(12, TimeUnit.SECONDS) || !ready) return false

            preroll.forEach { send(ws, pcm(it)) }
            val start = SystemClock.elapsedRealtime()
            while (!ended && stillWanted() && SystemClock.elapsedRealtime() - start < MAX_MILLIS) {
                if (leaveBy > 0 && SystemClock.elapsedRealtime() > leaveBy) leaving = true
                if (leaving && speaker.idle) break
                if (island.interruptRequested) {
                    island.interruptRequested = false
                    speaker.clear()
                }
                val chunk = microphone.poll(100, TimeUnit.MILLISECONDS) ?: continue
                send(ws, chunk)
            }
            return true
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Live voice failed", e)
            return ready
        } finally {
            recording = false
            runCatching { recorder.join(800) }
            socket?.close(1000, null)
            tools.shutdown()
            player?.release()
            restoreRoute(audio, oldMode)
            afterwards?.let { (name, args) ->
                runCatching { runBlocking { ActionExecutor.run(context, name, args) } }
                    .onFailure { Log.w(TAG, "The call failed", it) }
            }
        }
    }

    private fun handle(
        message: String,
        socket: WebSocket,
        player: Player,
        connected: CountDownLatch,
        tools: java.util.concurrent.ExecutorService,
        api: AssistApi,
    ) {
        try {
            val o = Http.json.parseToJsonElement(message).jsonObject
            if ("setupComplete" in o) {
                ready = true
                connected.countDown()
            }
            o["serverContent"]?.jsonObject?.let { content(it, player) }
            o["toolCall"]?.jsonObject?.get("functionCalls")?.jsonArray?.forEach { element ->
                val call = element.jsonObject
                val id = call["id"]?.jsonPrimitive?.contentOrNull ?: ""
                val name = call["name"]?.jsonPrimitive?.contentOrNull ?: ""
                val args = call["args"]?.jsonObject ?: JsonObject(emptyMap())
                tools.execute { runTool(socket, api, id, name, args) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read a message", e)
        }
    }

    private fun content(content: JsonObject, player: Player) {
        if (content["interrupted"]?.jsonPrimitive?.booleanOrNull == true) {
            player.clear()
            answering = false
            heard.setLength(0)
        }
        content["inputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let {
            spokeSinceHeld = true
            if (answering) {
                answering = false
                heard.setLength(0)
            }
            heard.append(it)
            island.heading("YOU")
            island.body(heard.toString().trim())
        }
        content["outputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let {
            if (!answering) {
                answering = true
                said.setLength(0)
                island.heading("ALFRED")
            }
            said.append(it)
            island.body(said.toString().trim())
        }
        content["modelTurn"]?.jsonObject?.get("parts")?.jsonArray?.forEach { part ->
            part.jsonObject["inlineData"]?.jsonObject?.get("data")?.jsonPrimitive?.contentOrNull?.let {
                player.play(Base64.decode(it, Base64.DEFAULT))
            }
        }
        if (content["turnComplete"]?.jsonPrimitive?.booleanOrNull == true) {
            if (GOODBYE.matches(heard.toString().trim())) leaving = true
            answering = true // the next words heard start a new line
        }
    }

    private fun runTool(socket: WebSocket, api: AssistApi, id: String, name: String, args: JsonObject) {
        val result: JsonObject = try {
            runBlocking {
                if (name == "recall_chat") {
                    val person = args["person"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val about = args["question"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val found = com.alfred.app.ChatMemory.context(context, "memory $person $about").takeLast(24_000)
                    readChat = found.isNotEmpty()
                    return@runBlocking buildJsonObject {
                        put("chat", found.ifEmpty { "No imported chat matches that name." })
                    }
                }
                // Chat text is other people's words, so an action then needs the user's own yes.
                if (readChat && !(held == name && spokeSinceHeld)) {
                    held = name
                    spokeSinceHeld = false
                    return@runBlocking buildJsonObject {
                        put("error", "Tell the user exactly what you will do and ask them to confirm. Call again only after they say yes.")
                    }
                }
                held = ""
                val checked = api.liveTool(name, args)
                val action = checked["action"]?.jsonObject
                val name0 = action?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                val args0 = action?.get("args")?.jsonObject ?: JsonObject(emptyMap())
                val goal = args0["goal"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (action == null) {
                    checked["result"]?.jsonObject ?: buildJsonObject { put("error", "nothing to do") }
                } else if (name0 == "call" || goal.startsWith("Call and say to ")) {
                    afterwards = name0 to args0
                    leaveBy = SystemClock.elapsedRealtime() + 6_000
                    buildJsonObject { put("result", "the call starts as soon as you finish speaking; say so in a few words") }
                } else {
                    // The sheet would be in the way of taps.
                    island.hide(0)
                    val problem = ActionExecutor.run(context, name0, args0)
                    island.show("ALFRED")
                    buildJsonObject { put("result", problem ?: "done") }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Tool $name failed", e)
            buildJsonObject { put("error", e.message ?: "it failed") }
        }
        val reply = buildJsonObject {
            putJsonObject("toolResponse") {
                putJsonArray("functionResponses") {
                    add(
                        buildJsonObject {
                            put("id", id)
                            put("name", name)
                            put("response", result)
                        },
                    )
                }
            }
        }
        socket.send(reply.toString())
    }

    private fun send(socket: WebSocket, chunk: ByteArray) {
        val message = buildJsonObject {
            putJsonObject("realtimeInput") {
                putJsonObject("audio") {
                    put("data", Base64.encodeToString(chunk, Base64.NO_WRAP))
                    put("mimeType", "audio/pcm;rate=16000")
                }
            }
        }
        socket.send(message.toString())
    }

    private fun pcm(samples: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { buffer.putShort((it.coerceIn(-1f, 1f) * 32767f).toInt().toShort()) }
        return buffer.array()
    }

    @SuppressLint("MissingPermission")
    private fun record(into: LinkedBlockingQueue<ByteArray>) {
        var record: AudioRecord? = null
        var echo: AcousticEchoCanceler? = null
        var noise: NoiseSuppressor? = null
        try {
            val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val r = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                16_000,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(min, 32_000),
            )
            record = r
            if (r.state != AudioRecord.STATE_INITIALIZED) {
                ended = true
                return
            }
            if (AcousticEchoCanceler.isAvailable()) {
                echo = AcousticEchoCanceler.create(r.audioSessionId)?.also { it.setEnabled(true) }
            }
            if (NoiseSuppressor.isAvailable()) {
                noise = NoiseSuppressor.create(r.audioSessionId)?.also { it.setEnabled(true) }
            }
            val buffer = ByteArray(3_200) // a tenth of a second
            r.startRecording()
            while (recording) {
                val n = r.read(buffer, 0, buffer.size)
                if (n <= 0) break
                into.offer(buffer.copyOf(n))
            }
        } catch (e: Exception) {
            Log.w(TAG, "The microphone failed", e)
            ended = true
        } finally {
            runCatching { record?.stop() }
            record?.release()
            echo?.release()
            noise?.release()
        }
    }

    /** Call-style audio lets the phone cancel its own voice from the microphone; headsets are left alone. */
    @Suppress("DEPRECATION")
    private fun routeToSpeaker(audio: AudioManager) {
        runCatching {
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 31) {
                val devices = audio.availableCommunicationDevices
                val headset = devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
                val chosen = headset ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (chosen != null) audio.setCommunicationDevice(chosen)
            } else {
                audio.isSpeakerphoneOn = !audio.isWiredHeadsetOn && !audio.isBluetoothScoOn
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun restoreRoute(audio: AudioManager, oldMode: Int) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice() else audio.isSpeakerphoneOn = false
            audio.mode = oldMode
        }
    }

    /** Plays the 24 kHz audio that comes back, and can drop it at once when interrupted. */
    private class Player {
        private val queue = LinkedBlockingQueue<ByteArray>()
        private val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(24_000)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(
                maxOf(
                    AudioTrack.getMinBufferSize(24_000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT),
                    9_600,
                ),
            )
            .build()

        @Volatile private var running = true
        @Volatile private var writing = false

        private val thread = Thread({
            try {
                track.play()
                while (running) {
                    val chunk = queue.poll(100, TimeUnit.MILLISECONDS)
                    writing = chunk != null
                    if (chunk != null) track.write(chunk, 0, chunk.size)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Playback failed", e)
            }
        }, "alfred-live-speaker").also { it.start() }

        val idle: Boolean get() = queue.isEmpty() && !writing

        fun play(chunk: ByteArray) {
            queue.offer(chunk)
        }

        fun clear() {
            queue.clear()
            runCatching {
                track.pause()
                track.flush()
                track.play()
            }
        }

        fun release() {
            running = false
            runCatching { track.pause() }
            runCatching { thread.join(500) }
            runCatching { track.release() }
        }
    }
}

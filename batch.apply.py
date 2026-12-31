A = 'android/app/src/main/java/com/alfred/app/'


def sub(p, old, new):
    s = open(p, encoding='utf-8').read()
    assert s.count(old) == 1, (p, old, s.count(old))
    open(p, 'w', encoding='utf-8').write(s.replace(old, new))


def between(p, start, end, new):
    s = open(p, encoding='utf-8').read()
    i = s.index(start)
    j = s.index(end, i)
    open(p, 'w', encoding='utf-8').write(s[:i] + new + s[j:])


# ---- microphone: on until tapped again, pauses are fine
between(A + 'Voice.kt', '    private var heard = ""', '    // ---- speaking', r'''    private var heard = ""
    private val said = StringBuilder()
    private var wantMore = false
    private var live = false
    private var request: Intent? = null

    private fun deliver() {
        mainHandler.removeCallbacks(giveUp)
        live = false
        wantMore = false
        val text = listOf(said.toString(), heard).filter { it.isNotBlank() }.joinToString(" ").trim()
        said.setLength(0)
        heard = ""
        onListeningChanged(false)
        if (text.isNotEmpty()) onText(text)
    }

    private val giveUp: Runnable = Runnable {
        recognizer?.cancel()
        deliver()
    }

    private fun keep(text: String) {
        if (text.isNotBlank()) {
            if (said.isNotEmpty()) said.append(' ')
            said.append(text)
        }
        heard = ""
    }

    /** The phone's recogniser stops at every pause, so it is started again until the mic is tapped off. */
    private fun again() {
        val next = request ?: return
        mainHandler.postDelayed({ if (wantMore) recognizer?.startListening(next) }, 120)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onError(error: Int) {
            if (!live) return
            keep(heard)
            val pause = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
            if (wantMore && pause) {
                again()
                return
            }
            if (said.isEmpty() && wantMore) {
                onProblem(
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        "Alfred needs microphone permission to hear you."
                    } else {
                        "Voice recognition failed (code $error). Try again."
                    },
                )
            }
            deliver()
        }

        override fun onResults(results: Bundle?) {
            if (!live) return
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            keep(text ?: heard)
            if (wantMore) again() else deliver()
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!live) return
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!text.isNullOrBlank()) {
                heard = text
                onPartialText(listOf(said.toString(), text).filter { it.isNotEmpty() }.joinToString(" "))
            }
        }
    }

    fun startListening() {
        stopSpeaking()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            if (AccurateListener.available(context)) {
                val listener = accurate ?: AccurateListener(context, onText, onListeningChanged, onProblem, onPartialText)
                    .also { accurate = it }
                listener.start()
            } else {
                onProblem("Speech recognition isn't available on this device.")
            }
            return
        }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        val next = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
        }
        request = next
        said.setLength(0)
        heard = ""
        wantMore = true
        live = true
        onListeningChanged(true)
        r.startListening(next)
    }

    fun stopListening() {
        accurate?.stop()
        if (!live) return
        wantMore = false
        recognizer?.stopListening()
        mainHandler.postDelayed(giveUp, 1500)
    }

''')

# ---- say nothing unless spoken replies are switched on
sub(A + 'AlfredViewModel.kt', 'val speakIt = viaVoice || state.speakReplies', 'val speakIt = state.speakReplies && !MediaMemory.isAsk(msg)')

# ---- photo requests, "another one", and opening inside Alfred
p = A + 'MediaMemory.kt'
between(p, '    private val ASK = Regex(', '    private val MONTHS', r'''    private val ASK = Regex(
        "(?i)\\b(show|send|give|find|get|open|see|want|need|another|more|any)\\b.*\\b(photos?|pics?|pictures?|images?|videos?|documents?|docs?|pdfs?|files?|voice notes?)\\b",
    )
    private val MORE = Regex(
        "(?i)^\\s*(?:(?:show|send|give)(?: me)? )?(?:another|more|next)(?: (?:one|photo|pic|picture|image|video)s?)?\\W*$",
    )
    @Volatile private var lastAsk = ""
    private val already = HashSet<String>()

    fun isAsk(message: String) = ASK.containsMatchIn(message) || (lastAsk.isNotEmpty() && MORE.containsMatchIn(message))

    /** Answers from the phone alone, or null when media is not what was asked for. */
    fun reply(context: Context, message: String): String? {
        val more = lastAsk.isNotEmpty() && MORE.containsMatchIn(message)
        if (!more) already.clear()
        val answer = search(context, if (more) lastAsk else message, already) ?: return null
        if (!more) lastAsk = message
        Regex("\\[\\[media:([^|\\]]+)").findAll(answer).forEach { already.add(it.groupValues[1]) }
        return answer
    }

''')
sub(p, 'fun reply(context: Context, message: String): String? = runCatching {', 'private fun search(context: Context, message: String, skip: Set<String>): String? = runCatching {\n        if (Regex("(?i)\\\\b(take|click|capture)\\\\b").containsMatchIn(message)) return null')
sub(p, 'files[name] ?: return@forEachIndexed', 'files[name]?.takeIf { it.path !in skip } ?: return@forEachIndexed')
sub(p, '    val file = remember(path) { File(path) }\n', '    val file = remember(path) { File(path) }\n    var viewing by remember(path) { mutableStateOf(false) }\n    if (viewing) MediaViewer(file) { viewing = false }\n')
sub(p, '.clickable { MediaMemory.open(context, file) },', '.clickable { viewing = true },')

# ---- new WhatsApp messages and the morning watch
sub(A + 'PhoneContext.kt', '        val n = sbn ?: return\n', '        val n = sbn ?: return\n        ChatCapture.take(this, n)\n')
sub(A + 'ClientHints.kt', 'ChatMemory.app = context.applicationContext\n', 'ChatMemory.app = context.applicationContext\n        EventWatch.schedule(context.applicationContext)\n')
sub('android/app/src/main/AndroidManifest.xml', '    </application>', '        <receiver\n            android:name=".EventReceiver"\n            android:exported="false" />\n    </application>')

package com.alfred.app.voice

import android.content.Context

/**
 * Listens with the phone's speech service while Alfred is talking, so you can cut in by just speaking. His own
 * voice is told apart from yours by the words ([EchoFilter]).
 */
class BargeIn(context: Context) {
    private val ears = FastListener(context)

    @Volatile var interrupted = false
        private set

    @Volatile private var running = false
    @Volatile private var said: String? = null
    private var thread: Thread? = null

    /** [spoken] is what Alfred has said so far; [onCut] is called the moment you start to interrupt. */
    fun start(spoken: () -> String, onCut: () -> Unit) {
        stop()
        running = true
        interrupted = false
        said = null
        fun cutIfUser(text: String) {
            if (running && !interrupted && EchoFilter.isUser(text, spoken())) {
                interrupted = true
                onCut()
            }
        }
        thread = Thread({
            var failures = 0
            try {
                while (running && failures < 3) {
                    val result = ears.listen(20_000, { running }, {}, { cutIfUser(it) })
                    if (result is FastListener.Result.Unavailable) {
                        failures++
                        Thread.sleep(300)
                    } else if (result is FastListener.Result.Heard) {
                        cutIfUser(result.text)
                        if (interrupted) {
                            said = EchoFilter.withoutEcho(result.text, spoken())
                            break
                        }
                    } else if (interrupted) {
                        break
                    }
                }
            } catch (e: InterruptedException) {
                // stopping
            }
        }, "alfred-barge").also { it.start() }
    }

    /** After an interruption: waits until you finish and returns what you said. */
    fun await(): String? {
        runCatching { thread?.join(20_000) }
        val text = said
        stop()
        return text
    }

    fun stop() {
        running = false
        runCatching { thread?.join(1_000) }
        thread = null
    }
}

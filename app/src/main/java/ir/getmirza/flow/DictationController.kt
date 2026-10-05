package ir.getmirza.flow

/**
 * Hold-to-talk state machine, independent of Android UI.
 *
 * idle → connecting → recording → finishing → cleaning → idle
 * Any failure → error (shown) → idle on the next press.
 */
sealed interface DictationState {
    data object Idle : DictationState
    data object Connecting : DictationState
    data class Recording(val live: String) : DictationState
    data class Finishing(val live: String) : DictationState
    data object Cleaning : DictationState
    data class Failed(val message: String) : DictationState
}

/** Side effects the controller needs; the IME supplies Android implementations. */
interface DictationPorts {
    fun openSession(listener: RealtimeListener): RealtimeSession
    fun startMic(onFrame: (ByteArray, Int) -> Unit): Boolean
    fun stopMic()
    /** Runs off the main thread; calls back with the cleaned text or an error. */
    fun cleanup(raw: String, taskUid: String?, done: (Result<String>) -> Unit)
    fun commit(text: String)
    /** Marshal to the UI thread. */
    fun post(block: () -> Unit)
}

class DictationController(
    private val ports: DictationPorts,
    private val cleanupEnabled: () -> Boolean,
    private val onState: (DictationState) -> Unit,
) {
    var state: DictationState = DictationState.Idle
        private set

    private val transcript = TranscriptAccumulator()
    private var session: RealtimeSession? = null
    private var releasedWhileConnecting = false

    private fun set(next: DictationState) {
        state = next
        onState(next)
    }

    fun press() {
        if (state !is DictationState.Idle && state !is DictationState.Failed) return
        transcript.reset()
        releasedWhileConnecting = false
        set(DictationState.Connecting)
        session = ports.openSession(object : RealtimeListener {
            override fun onOpen() {
                ports.post { handleOpen() }
            }

            override fun onMessage(message: ServerMessage) {
                ports.post { handleMessage(message) }
            }

            override fun onFailure(error: Throwable) {
                ports.post { fail(errorText(error)) }
            }
        })
    }

    fun release() {
        when (state) {
            DictationState.Connecting -> releasedWhileConnecting = true
            is DictationState.Recording -> finish()
            else -> Unit
        }
    }

    /** Abort without inserting anything (e.g. keyboard hidden). */
    fun cancel() {
        ports.stopMic()
        session?.cancel()
        session = null
        if (state !is DictationState.Idle) set(DictationState.Idle)
    }

    private fun handleOpen() {
        if (state != DictationState.Connecting) return
        val s = session ?: return
        if (!ports.startMic { buf, len -> s.sendAudio(buf, len) }) {
            fail("میکروفون در دسترس نیست")
            return
        }
        set(DictationState.Recording(""))
        if (releasedWhileConnecting) finish()
    }

    private fun finish() {
        ports.stopMic()
        set(DictationState.Finishing(transcript.liveText))
        session?.end()
    }

    private fun handleMessage(message: ServerMessage) {
        when (message) {
            is ServerMessage.Partial, is ServerMessage.Final -> {
                transcript.apply(message)
                when (val s = state) {
                    is DictationState.Recording -> set(s.copy(live = transcript.liveText))
                    is DictationState.Finishing -> set(s.copy(live = transcript.liveText))
                    else -> Unit
                }
            }
            is ServerMessage.Finished -> onFinished(message.taskUid)
            is ServerMessage.Error -> fail(message.detail)
            ServerMessage.Unknown -> Unit
        }
    }

    private fun onFinished(taskUid: String?) {
        session = null
        if (state !is DictationState.Finishing && state !is DictationState.Recording) return
        ports.stopMic()
        val raw = transcript.finalText.trim()
        if (raw.isEmpty()) {
            fail("صدایی شنیده نشد")
            return
        }
        if (!cleanupEnabled()) {
            ports.commit(raw)
            set(DictationState.Idle)
            return
        }
        set(DictationState.Cleaning)
        ports.cleanup(raw, taskUid) { result ->
            ports.post {
                if (state != DictationState.Cleaning) return@post
                result.fold(
                    onSuccess = {
                        ports.commit(it)
                        set(DictationState.Idle)
                    },
                    onFailure = {
                        // Never lose what the user said: fall back to raw text.
                        ports.commit(raw)
                        fail("پاک‌نویس انجام نشد؛ متن خام درج شد (${errorText(it)})")
                    },
                )
            }
        }
    }

    private fun fail(message: String) {
        if (state is DictationState.Failed) return
        ports.stopMic()
        session?.cancel()
        session = null
        set(DictationState.Failed(message))
    }

    private fun errorText(error: Throwable): String = when {
        error is ApiException && error.code == 401 -> "دوباره وارد حساب میرزا شوید"
        error is ApiException -> error.message ?: "خطای سرور"
        else -> "اتصال برقرار نشد"
    }
}

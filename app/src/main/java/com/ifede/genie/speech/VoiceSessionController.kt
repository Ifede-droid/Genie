package com.ifede.genie.speech

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.ifede.genie.ai.ConversationTurn
import com.ifede.genie.ai.GeminiReasoningProvider
import com.ifede.genie.ai.ProviderException
import com.ifede.genie.ai.ScreenPrivacyException
import com.ifede.genie.ai.InvalidApiKeyException
import com.ifede.genie.ai.RateLimitException
import com.ifede.genie.ai.ReasoningProvider
import com.ifede.genie.ai.ReasoningReply
import com.ifede.genie.ai.ReasoningRequest
import com.ifede.genie.ai.RequestCancellation
import com.ifede.genie.core.ScreenSnapshot
import com.ifede.genie.core.ActionResult
import com.ifede.genie.core.ActionResultCode
import com.ifede.genie.security.ApiKeyStore
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeoutException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.sqrt

class VoiceSessionController(
    context: Context,
    private val listener: Listener,
    private val provider: ReasoningProvider = GeminiReasoningProvider()
) {
    interface Listener {
        fun onState(state: String)
        fun onReply(reply: ReasoningReply, snapshot: ScreenSnapshot): ActionResult?
        fun awaitActionResult(timeoutMs: Long): ActionResult? = null
        fun onError(message: String)
    }

    private data class Session(
        val id: String,
        val apiKey: String,
        val cancellation: RequestCancellation = RequestCancellation(),
        val active: AtomicBoolean = AtomicBoolean(true),
        val history: MutableList<ConversationTurn> = mutableListOf(),
        @Volatile var speaking: Boolean = false,
        @Volatile var thinking: Boolean = false,
        @Volatile var lastSpeechAt: Long = System.currentTimeMillis(),
        @Volatile var recorder: AudioRecord? = null,
        @Volatile var consecutiveFailures: Int = 0,
        @Volatile var speechWatchdog: Runnable? = null
    )

    private val appContext = context.applicationContext
    private val keyStore = ApiKeyStore(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private val ttsReady = AtomicBoolean(false)
    private val ttsFailed = AtomicBoolean(false)
    private val tts: TextToSpeech
    @Volatile private var currentSession: Session? = null

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts.language = java.util.Locale.getDefault()
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        val session = currentSession
                        if (session != null && utteranceId == session.id && session.active.get()) {
                            session.speechWatchdog?.let(mainHandler::removeCallbacks)
                            session.speechWatchdog = null
                            session.speaking = false
                            notifyState(session, "Listening")
                        } else if (session == null && utteranceId == ERROR_UTTERANCE) {
                            notifyState(null, "Idle")
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        val session = currentSession
                        if (session != null && utteranceId == session.id) {
                            session.speechWatchdog?.let(mainHandler::removeCallbacks)
                            session.speechWatchdog = null
                            session.speaking = false
                            stopSession(session, "Speech output failed. Genie session stopped.")
                        }
                    }
                    override fun onError(utteranceId: String?, errorCode: Int) {
                        onError(utteranceId)
                    }
                })
                ttsReady.set(true)
            } else {
                ttsFailed.set(true)
            }
        }
    }

    @Synchronized
    fun toggle() {
        val existing = currentSession
        if (existing?.active?.get() == true) {
            stopSession(existing, null)
        } else {
            startSession()
        }
    }

    @Synchronized
    fun stop() {
        currentSession?.let { stopSession(it, null) }
    }

    fun isActive(): Boolean = currentSession?.active?.get() == true

    /** Speaks the real result after a user approves a pending action in the overlay. */
    fun handleApprovedAction(initialResult: ActionResult) {
        val session = currentSession ?: return
        executor.execute {
            var result = initialResult
            if (result.code == ActionResultCode.EXECUTED_PENDING_VERIFICATION) {
                result = listener.awaitActionResult(VERIFICATION_WAIT_MS) ?: ActionResult(
                    ActionResultCode.VERIFICATION_UNCERTAIN,
                    "The action was started, but Genie could not confirm the result."
                )
            }
            val message = when (result.code) {
                ActionResultCode.VERIFIED -> "Approved action completed. ${result.message}"
                ActionResultCode.VERIFICATION_UNCERTAIN -> "The approved action was attempted, but I could not verify the result. No retry was made."
                else -> "The approved action was not completed. ${result.message}"
            }
            if (isCurrent(session)) {
                session.history += ConversationTurn("User approved the pending action", message)
                while (session.history.size > MAX_HISTORY_TURNS) session.history.removeAt(0)
                speakForSession(session, message)
            }
        }
    }

    fun announceStatus(message: String) {
        val session = currentSession ?: return
        executor.execute {
            if (isCurrent(session)) {
                session.history += ConversationTurn("Approval status", message)
                while (session.history.size > MAX_HISTORY_TURNS) session.history.removeAt(0)
                speakForSession(session, message)
            }
        }
    }

    private fun startSession() {
        mainHandler.post { tts.stop() }
        val apiKey = keyStore.read()
        if (apiKey.isNullOrBlank()) {
            announceError("No Gemini API key saved. Open Genie and save your Google AI Studio key.")
            return
        }
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            announceError("Microphone permission is missing. Open Genie and grant microphone access.")
            return
        }
        if (ttsFailed.get()) {
            announceError("Text-to-speech is unavailable on this device.")
            return
        }
        val session = Session(UUID.randomUUID().toString(), apiKey)
        currentSession = session
        notifyState(session, "Listening")
        executor.execute { captureLoop(session) }
    }

    private fun captureLoop(session: Session) {
        var recorder: AudioRecord? = null
        try {
            val activeRecorder = createRecorder()
            recorder = activeRecorder
            session.recorder = activeRecorder
            activeRecorder.startRecording()
            val sampleRate = activeRecorder.sampleRate
            val readBuffer = ShortArray(max(1024, sampleRate / 10))
            var clip = ByteArrayOutputStream()
            var preRoll = ByteArrayOutputStream()
            var clipStartedAt = 0L
            var silenceSamples = 0L
            var clipSamples = 0L
            var speechSamples = 0L
            var speechStarted = false
            val silenceLimit = sampleRate.toLong()
            val clipLimit = sampleRate.toLong() * MAX_CLIP_SECONDS
            val minimumSpeechSamples = sampleRate.toLong() * MIN_SPEECH_MS / 1000L
            val preRollBytes = (sampleRate.toLong() * PRE_ROLL_MS / 1000L * 2L).toInt()

            while (session.active.get() && currentSession?.id == session.id) {
                if (session.speaking || session.thinking) {
                    if (activeRecorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeRecorder.stop()
                    Thread.sleep(70L)
                    continue
                }
                if (activeRecorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) activeRecorder.startRecording()
                if (System.currentTimeMillis() - session.lastSpeechAt >= SESSION_IDLE_MS && !speechStarted) {
                    finishForIdle(session)
                    break
                }

                val count = activeRecorder.read(readBuffer, 0, readBuffer.size, AudioRecord.READ_BLOCKING)
                if (count <= 0) {
                    if (count == AudioRecord.ERROR_DEAD_OBJECT) throw IOException("Microphone became unavailable.")
                    continue
                }
                val rms = calculateRms(readBuffer, count)
                val now = System.currentTimeMillis()
                val isSpeech = rms >= SPEECH_RMS_THRESHOLD
                if (isSpeech) session.lastSpeechAt = now

                if (!speechStarted) {
                    writePcm(preRoll, readBuffer, count)
                    if (preRoll.size() > preRollBytes) {
                        val bytes = preRoll.toByteArray()
                        preRoll = ByteArrayOutputStream().apply {
                            write(bytes, bytes.size - preRollBytes, preRollBytes)
                        }
                    }
                    if (isSpeech) {
                        speechStarted = true
                        clipStartedAt = now
                        clip = ByteArrayOutputStream().apply { write(preRoll.toByteArray()) }
                        clipSamples = clip.size() / 2L
                        speechSamples = count.toLong()
                        silenceSamples = 0L
                        preRoll = ByteArrayOutputStream()
                    }
                } else {
                    writePcm(clip, readBuffer, count)
                    clipSamples += count
                    if (isSpeech) {
                        speechSamples += count
                        silenceSamples = 0L
                    } else {
                        silenceSamples += count
                    }
                }

                if (speechStarted) {
                    val silenceEnded = silenceSamples >= silenceLimit
                    val durationEnded = clipSamples >= clipLimit || now - clipStartedAt >= MAX_CLIP_SECONDS * 1000L
                    if (silenceEnded || durationEnded) {
                        val pcm = clip.toByteArray()
                        if (speechSamples >= minimumSpeechSamples && pcm.isNotEmpty()) {
                            session.thinking = true
                            if (activeRecorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeRecorder.stop()
                            notifyState(session, "Thinking")
                            processClip(session, pcm, sampleRate)
                        }
                        clip = ByteArrayOutputStream()
                        preRoll = ByteArrayOutputStream()
                        clipStartedAt = 0L
                        silenceSamples = 0L
                        clipSamples = 0L
                        speechSamples = 0L
                        speechStarted = false
                    }
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: SecurityException) {
            failSession(session, "Microphone access was blocked. Genie session stopped.")
        } catch (error: Exception) {
            if (session.active.get() && currentSession?.id == session.id) {
                failSession(session, error.message?.takeIf { it.isNotBlank() }
                    ?: "Microphone could not start. Genie session stopped.")
            }
        } finally {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            session.recorder = null
        }
    }

    private fun processClip(session: Session, pcm: ByteArray, sourceRate: Int) {
        try {
            val wav = pcmToWav(resampleTo16k(pcm, sourceRate), TARGET_SAMPLE_RATE)
            session.cancellation.throwIfCancelled()
            val snapshot = ScreenSnapshotProvider.current()
                ?: throw ProviderException("Genie could not read the focused app.")
            // Run the provider call separately so a blocked HTTP/provider operation cannot
            // hold the microphone capture loop in Thinking forever.
            val request = FutureTask {
                provider.reason(
                    session.apiKey,
                    ReasoningRequest(wav, snapshot, session.history.toList()),
                    session.cancellation
                )
            }
            executor.execute(request)
            val reply = try {
                request.get(GEMINI_OPERATION_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (timeout: TimeoutException) {
                session.cancellation.abortCurrentRequest()
                request.cancel(true)
                throw IOException("Gemini did not respond within the time limit. Genie is still listening; try again.")
            } catch (wrapped: ExecutionException) {
                throw (wrapped.cause ?: wrapped)
            }
            if (!isCurrent(session)) return
            session.consecutiveFailures = 0
            if (reply.heard.isBlank()) {
                session.thinking = false
                notifyState(session, "Listening")
                return
            }

            val callbackLatch = CountDownLatch(1)
            var actionResult: ActionResult? = null
            mainHandler.post {
                try {
                    if (isCurrent(session)) actionResult = listener.onReply(reply, snapshot)
                } finally {
                    callbackLatch.countDown()
                }
            }
            if (!callbackLatch.await(CALLBACK_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                throw IOException("Genie could not finish the local action check.")
            }
            if (!isCurrent(session)) return

            var spokenOutcome = reply.say
            if (reply.action != null) {
                var result = actionResult ?: ActionResult(
                    ActionResultCode.EXECUTION_FAILED, "Genie did not receive an action result."
                )
                if (result.code == ActionResultCode.EXECUTED_PENDING_VERIFICATION) {
                    result = listener.awaitActionResult(VERIFICATION_WAIT_MS) ?: ActionResult(
                        ActionResultCode.VERIFICATION_UNCERTAIN,
                        "The action was started, but Genie could not confirm the result. No retry was made."
                    )
                }
                spokenOutcome = when (result.code) {
                    ActionResultCode.CONFIRMATION_REQUIRED ->
                        "Please review the action in the Genie panel and approve or cancel it."
                    ActionResultCode.VERIFIED -> "Done. ${result.message}"
                    ActionResultCode.VERIFICATION_UNCERTAIN ->
                        "I attempted the action, but I could not verify the result. No retry was made."
                    else -> "I couldn't complete that action. ${result.message}"
                }
            }
            session.history += ConversationTurn(reply.heard, spokenOutcome)
            while (session.history.size > MAX_HISTORY_TURNS) session.history.removeAt(0)
            speakForSession(session, spokenOutcome)
        } catch (_: InterruptedException) {
            // A tap cancels the session; stale results are intentionally discarded.
        } catch (_: RateLimitException) {
            failSession(session, "Gemini rate limit reached. Try again later.")
        } catch (_: InvalidApiKeyException) {
            failSession(session, "Gemini rejected the API key. Check the saved key.")
        } catch (error: ScreenPrivacyException) {
            if (isCurrent(session)) speakForSession(session, error.message ?: "This screen is private. Genie did not send it.")
        } catch (error: ProviderException) {
            recoverableFailure(session, error.message ?: "Gemini could not process that request.")
        } catch (error: IOException) {
            recoverableFailure(session, "Network or response error. Genie is still listening; try again.")
        } catch (error: Exception) {
            recoverableFailure(session, "Genie could not process that request. It is still listening.")
        }
    }

    private fun speakForSession(session: Session, message: String) {
        session.speaking = true
        session.thinking = false
        notifyState(session, "Speaking")
        mainHandler.post {
            if (!isCurrent(session)) return@post
            if (!ttsReady.get()) {
                session.speaking = false
                failSession(session, "Text-to-speech is not ready. Genie session stopped.")
                return@post
            }
            session.speechWatchdog?.let(mainHandler::removeCallbacks)
            val watchdog = Runnable {
                if (isCurrent(session) && session.speaking) {
                    session.speaking = false
                    session.speechWatchdog = null
                    tts.stop()
                    notifyState(session, "Listening")
                }
            }
            session.speechWatchdog = watchdog
            mainHandler.postDelayed(watchdog, SPEECH_WATCHDOG_MS)
            val result = tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, session.id)
            if (result == TextToSpeech.ERROR) {
                mainHandler.removeCallbacks(watchdog)
                session.speechWatchdog = null
                session.speaking = false
                failSession(session, "Speech output failed. Genie session stopped.")
            }
        }
    }

    private fun recoverableFailure(session: Session, message: String) {
        if (!isCurrent(session)) return
        session.consecutiveFailures += 1
        if (session.consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
            failSession(session, "Genie stopped after three consecutive request failures. Check your connection and try again.")
        } else {
            speakForSession(session, message)
        }
    }

    private fun announceError(message: String) {
        mainHandler.post {
            listener.onState("Error")
            listener.onError(message)
            if (ttsReady.get()) {
                tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, ERROR_UTTERANCE)
            } else {
                listener.onState("Idle")
            }
        }
    }

    private fun failSession(session: Session, message: String) {
        if (!isCurrent(session)) return
        session.active.set(false)
        session.cancellation.cancel()
        runCatching { session.recorder?.stop() }
        mainHandler.post {
            if (currentSession?.id == session.id) {
                currentSession = null
                listener.onState("Error")
                listener.onError(message)
                if (ttsReady.get()) tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, ERROR_UTTERANCE)
                else listener.onState("Idle")
            }
        }
    }

    @Synchronized
    private fun stopSession(session: Session, message: String?) {
        if (!session.active.getAndSet(false)) return
        session.cancellation.cancel()
        session.speechWatchdog?.let(mainHandler::removeCallbacks)
        session.speechWatchdog = null
        runCatching { session.recorder?.stop() }
        if (Looper.myLooper() == Looper.getMainLooper()) tts.stop()
        else mainHandler.post { tts.stop() }
        mainHandler.post {
            if (currentSession?.id == session.id) {
                currentSession = null
                listener.onState("Idle")
                if (message != null) listener.onError(message)
            }
        }
    }

    private fun finishForIdle(session: Session) {
        if (!isCurrent(session)) return
        stopSession(session, "Voice session ended after 60 seconds without speech.")
    }

    private fun notifyState(session: Session?, state: String) {
        mainHandler.post {
            if (session == null || currentSession?.id == session.id) listener.onState(state)
        }
    }

    private fun isCurrent(session: Session): Boolean =
        session.active.get() && currentSession?.id == session.id && !session.cancellation.isCancelled()

    private fun createRecorder(): AudioRecord {
        fun build(rate: Int): AudioRecord {
            val minimum = AudioRecord.getMinBufferSize(
                rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minimum <= 0) throw IOException("Microphone configuration is unsupported.")
            val recorder = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(max(minimum * 2, rate / 2))
                .build()
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                throw IOException("Microphone configuration is unsupported.")
            }
            return recorder
        }
        return runCatching { build(TARGET_SAMPLE_RATE) }.getOrElse { build(FALLBACK_SAMPLE_RATE) }
    }

    private fun calculateRms(samples: ShortArray, count: Int): Double {
        var sum = 0.0
        for (index in 0 until count) {
            val value = samples[index].toDouble()
            sum += value * value
        }
        return sqrt(sum / count.coerceAtLeast(1))
    }

    private fun writePcm(output: ByteArrayOutputStream, samples: ShortArray, count: Int) {
        for (index in 0 until count) {
            val value = samples[index].toInt()
            output.write(value and 0xff)
            output.write((value shr 8) and 0xff)
        }
    }

    private fun resampleTo16k(pcm: ByteArray, sourceRate: Int): ByteArray {
        if (sourceRate == TARGET_SAMPLE_RATE) return pcm
        val inputCount = pcm.size / 2
        if (inputCount == 0) return ByteArray(0)
        val input = ShortArray(inputCount) { index ->
            val low = pcm[index * 2].toInt() and 0xff
            val high = pcm[index * 2 + 1].toInt()
            (high shl 8 or low).toShort()
        }
        val outputCount = (inputCount.toLong() * TARGET_SAMPLE_RATE / sourceRate).toInt()
        val output = ByteArray(outputCount * 2)
        for (index in 0 until outputCount) {
            val sourcePosition = index.toDouble() * sourceRate / TARGET_SAMPLE_RATE
            val left = sourcePosition.toInt().coerceIn(0, input.lastIndex)
            val right = (left + 1).coerceAtMost(input.lastIndex)
            val fraction = sourcePosition - left
            val value = (input[left] * (1.0 - fraction) + input[right] * fraction).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            output[index * 2] = (value and 0xff).toByte()
            output[index * 2 + 1] = ((value shr 8) and 0xff).toByte()
        }
        return output
    }

    private fun pcmToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val output = ByteArrayOutputStream(44 + pcm.size)
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        output.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeInt(output, 36 + pcm.size)
        output.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        writeInt(output, 16)
        writeShort(output, 1)
        writeShort(output, channels)
        writeInt(output, sampleRate)
        writeInt(output, byteRate)
        writeShort(output, channels * bitsPerSample / 8)
        writeShort(output, bitsPerSample)
        output.write("data".toByteArray(Charsets.US_ASCII))
        writeInt(output, pcm.size)
        output.write(pcm)
        return output.toByteArray()
    }

    private fun writeInt(output: ByteArrayOutputStream, value: Int) {
        output.write(value and 0xff)
        output.write((value shr 8) and 0xff)
        output.write((value shr 16) and 0xff)
        output.write((value shr 24) and 0xff)
    }

    private fun writeShort(output: ByteArrayOutputStream, value: Int) {
        output.write(value and 0xff)
        output.write((value shr 8) and 0xff)
    }

    fun shutdown() {
        stop()
        tts.shutdown()
        executor.shutdownNow()
    }

    companion object {
        private const val TARGET_SAMPLE_RATE = 16_000
        private const val FALLBACK_SAMPLE_RATE = 44_100
        private const val MAX_CLIP_SECONDS = 15
        private const val SESSION_IDLE_MS = 60_000L
        private const val SPEECH_RMS_THRESHOLD = 520.0
        private const val MAX_HISTORY_TURNS = 3
        private const val MIN_SPEECH_MS = 300L
        private const val PRE_ROLL_MS = 300L
        private const val MAX_CONSECUTIVE_FAILURES = 3
        private const val CALLBACK_TIMEOUT_MS = 5_000L
        private const val GEMINI_OPERATION_TIMEOUT_MS = 30_000L
        private const val VERIFICATION_WAIT_MS = 2_500L
        private const val SPEECH_WATCHDOG_MS = 12_000L
        private const val ERROR_UTTERANCE = "genie-error"
    }
}

/** Supplied by OverlayService immediately before each request, never by global window enumeration. */
object ScreenSnapshotProvider {
    @Volatile var current: (() -> ScreenSnapshot?) = { null }
}

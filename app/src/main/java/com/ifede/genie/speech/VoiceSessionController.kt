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
import com.ifede.genie.ai.GeminiRequestCooldown
import com.ifede.genie.ai.ProviderException
import com.ifede.genie.ai.RateLimitException
import com.ifede.genie.ai.ReasoningProvider
import com.ifede.genie.ai.ReasoningReply
import com.ifede.genie.ai.ReasoningRequest
import com.ifede.genie.ai.RequestCancellation
import com.ifede.genie.core.ScreenSnapshot
import com.ifede.genie.security.ApiKeyStore
import com.ifede.genie.accessibility.GenieAccessibilityService
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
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
        fun onReply(reply: ReasoningReply, snapshot: ScreenSnapshot): String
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
        @Volatile var recorder: AudioRecord? = null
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
                            session.speaking = false
                            notifyState(session, if (session.thinking) "Thinking" else "Listening")
                        } else if (session == null && utteranceId == ERROR_UTTERANCE) {
                            notifyState(null, "Idle")
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        val session = currentSession
                        if (session != null && utteranceId == session.id) {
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

    fun speakTaskStatus(message: String) {
        val session = currentSession ?: return
        if (!session.active.get() || message.isBlank()) return
        speakForSession(session, message.take(240))
    }

    /**
     * Continues an active task using fresh screen context without fabricating silent audio.
     * Recording pauses while Gemini evaluates the next task segment.
     */
    fun continueTask(
        goal: String,
        taskContext: String,
        snapshot: ScreenSnapshot,
        onResult: (ReasoningReply, ScreenSnapshot) -> String?,
        onFailure: (String) -> Unit
    ): Boolean {
        val session = currentSession ?: return false
        if (!session.active.get() || session.cancellation.isCancelled()) return false
        session.thinking = true
        session.lastSpeechAt = System.currentTimeMillis()
        notifyState(session, "Thinking")
        executor.execute {
            try {
                session.cancellation.throwIfCancelled()
                val context = "GOAL: " + goal.take(500) + "\nPROGRESS: " + taskContext.take(3_000) +
                    "\nChoose the next safe commands from the CURRENT GSDL. Do not repeat completed actions."
                val screenJpeg = GenieAccessibilityService.current()?.captureFreshScreenJpeg()
                val reasoningSnapshot = snapshot.copy(visualFrameAvailable = screenJpeg != null)
                val reply = provider.reason(
                    session.apiKey,
                    ReasoningRequest(null, reasoningSnapshot, session.history.toList(), context, screenJpeg),
                    session.cancellation
                )
                session.cancellation.throwIfCancelled()
                mainHandler.post {
                    if (!isCurrent(session)) return@post
                    session.thinking = false
                    session.history += ConversationTurn("Task continuation: " + context.take(500), reply.say)
                    while (session.history.size > MAX_HISTORY_TURNS) session.history.removeAt(0)
                    val spokenUpdate = onResult(reply, reasoningSnapshot)
                    if (!spokenUpdate.isNullOrBlank()) speakForSession(session, spokenUpdate)
                    else notifyState(session, "Listening")
                }
            } catch (_: InterruptedException) {
                // Session cancellation intentionally discards stale continuation results.
            } catch (error: Exception) {
                mainHandler.post {
                    if (!isCurrent(session)) return@post
                    session.thinking = false
                    onFailure(error.message?.takeIf { it.isNotBlank() } ?: "Gemini could not continue the task.")
                    notifyState(session, "Listening")
                }
            }
        }
        return true
    }

    private fun startSession() {
        mainHandler.post { tts.stop() }
        val apiKey = keyStore.read()
        val cooldownRemaining = GeminiRequestCooldown.remainingMs()
        if (cooldownRemaining > 0L) {
            val seconds = (cooldownRemaining + 999L) / 1_000L
            announceError(
                "Gemini requests are temporarily paused after Google's HTTP 429 response. " +
                    "Try again in " + seconds + " seconds. This pause does not guarantee a daily or project quota has reset."
            )
            return
        }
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
        if (!ttsReady.get()) {
            announceError("Speech output is still initializing. Wait a moment, then start Genie again.")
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
            var clipStartedAt = 0L
            var silenceSamples = 0L
            var clipSamples = 0L
            var speechSamples = 0L
            var speechStarted = false
            var noiseFloor = INITIAL_NOISE_FLOOR
            val preRoll = mutableListOf<ShortArray>()
            val silenceLimit = sampleRate.toLong() * SILENCE_END_MS / 1_000L
            val minimumSpeechSamples = sampleRate.toLong() * MIN_SPEECH_MS / 1_000L
            val clipLimit = sampleRate.toLong() * MAX_CLIP_SECONDS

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
                if (count == AudioRecord.ERROR_DEAD_OBJECT) {
                    throw IOException("Microphone became unavailable.")
                }
                if (count == AudioRecord.ERROR_INVALID_OPERATION || count == AudioRecord.ERROR_BAD_VALUE) {
                    throw IOException("Microphone returned an invalid audio read result.")
                }
                if (count <= 0) {
                    Thread.sleep(10L)
                    continue
                }
                val rms = calculateRms(readBuffer, count)
                val now = System.currentTimeMillis()
                // Adaptive voice activity detection: learn the local noise floor while
                // idle instead of requiring every microphone to exceed one fixed level.
                val speechThreshold = max(MIN_SPEECH_RMS, noiseFloor * NOISE_MULTIPLIER)
                val isSpeech = rms >= speechThreshold
                if (isSpeech) {
                    session.lastSpeechAt = now
                    if (!speechStarted) {
                        speechStarted = true
                        clipStartedAt = now
                        silenceSamples = 0L
                        preRoll.forEach { previous ->
                            writePcm(clip, previous, previous.size)
                            clipSamples += previous.size
                        }
                        preRoll.clear()
                    }
                } else if (!speechStarted) {
                    noiseFloor = (noiseFloor * NOISE_FLOOR_SMOOTHING + rms * (1.0 - NOISE_FLOOR_SMOOTHING))
                        .coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
                    preRoll += readBuffer.copyOf(count)
                    while (preRoll.size > PRE_ROLL_CHUNKS) preRoll.removeAt(0)
                }

                if (speechStarted) {
                    writePcm(clip, readBuffer, count)
                    clipSamples += count
                    if (isSpeech) {
                        speechSamples += count
                        silenceSamples = 0L
                    } else {
                        silenceSamples += count
                    }
                    val silenceEnded = silenceSamples >= silenceLimit
                    val durationEnded = clipSamples >= clipLimit || now - clipStartedAt >= MAX_CLIP_SECONDS * 1000L
                    if (silenceEnded || durationEnded) {
                        if (speechSamples >= minimumSpeechSamples) {
                            val pcm = clip.toByteArray()
                            if (pcm.isNotEmpty()) {
                                session.thinking = true
                                if (activeRecorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeRecorder.stop()
                                notifyState(session, "Thinking")
                                processClip(session, pcm, sampleRate)
                            }
                        }
                        clip = ByteArrayOutputStream()
                        clipStartedAt = 0L
                        silenceSamples = 0L
                        clipSamples = 0L
                        speechSamples = 0L
                        speechStarted = false
                        preRoll.clear()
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
            notifyState(session, "Preparing audio")
            val wav = pcmToWav(resampleTo16k(pcm, sourceRate), TARGET_SAMPLE_RATE)
            session.cancellation.throwIfCancelled()
            notifyState(session, "Reading screen")
            val snapshot = ScreenSnapshotProvider.current()
                ?: throw ProviderException("Genie could not read the focused app. Session stopped.")
            session.cancellation.throwIfCancelled()
            notifyState(session, "Connecting to Gemini")
            val screenJpeg = GenieAccessibilityService.current()?.captureFreshScreenJpeg()
            val reasoningSnapshot = snapshot.copy(visualFrameAvailable = screenJpeg != null)
            val reply = provider.reason(
                session.apiKey,
                ReasoningRequest(wav, reasoningSnapshot, session.history.toList(), screenJpeg = screenJpeg),
                session.cancellation
            )
            session.cancellation.throwIfCancelled()
            notifyState(session, "Validating reply")
            if (!isCurrent(session)) return
            mainHandler.post {
                if (!isCurrent(session)) return@post
                try {
                    // The overlay validates/executes or rejects the proposal first. Speak only
                    // the resulting truthful status, never Gemini's unverified claim.
                    val spokenText = listener.onReply(reply, reasoningSnapshot).ifBlank { reply.say }
                    session.history += ConversationTurn(reply.heard, spokenText)
                    while (session.history.size > MAX_HISTORY_TURNS) session.history.removeAt(0)
                    speakForSession(session, spokenText)
                } catch (_: Exception) {
                    failSession(session, "Genie could not validate the proposed action. No action was confirmed.")
                }
            }
        } catch (_: InterruptedException) {
            // A tap cancels the session; stale results are intentionally discarded.
        } catch (error: RateLimitException) {
            val remaining = GeminiRequestCooldown.remainingMs()
            val seconds = (remaining + 999L) / 1_000L
            val cooldownMessage = if (error.retryAfterMs == null) {
                "Genie paused further Gemini requests for " + seconds +
                    " seconds to prevent repeated calls. This is only a local anti-repeat pause; a daily or project quota may remain blocked."
            } else {
                "Genie will respect Google's retry delay. Further requests are paused for about " +
                    seconds + " seconds."
            }
            recoverSession(session, error.message + "\n\n" + cooldownMessage)
        } catch (error: ProviderException) {
            val message = error.message ?: "Gemini request failed."
            if (message.contains("HTTP 401") || message.contains("HTTP 403") ||
                message.contains("authentication", ignoreCase = true) ||
                message.contains("permission", ignoreCase = true)) {
                failSession(session, message + " Session stopped.")
            } else {
                recoverSession(session, message + " You can try again when ready.")
            }
        } catch (error: IOException) {
            recoverSession(session, "Internet unavailable or the Gemini request failed. Genie is still listening; try again when the connection is ready.")
        } catch (error: Exception) {
            failSession(session, "Genie could not complete the request. Session stopped.")
        }
    }

    private fun recoverSession(session: Session, message: String) {
        if (!isCurrent(session)) return
        session.thinking = false
        session.lastSpeechAt = System.currentTimeMillis()
        mainHandler.post {
            if (!isCurrent(session)) return@post
            listener.onError(message)
            speakForSession(session, message.take(500))
        }
    }

    private fun speakForSession(session: Session, spokenText: String) {
        session.speaking = true
        session.thinking = false
        notifyState(session, "Speaking")
        mainHandler.post {
            if (!isCurrent(session)) return@post
            if (!ttsReady.get()) {
                session.speaking = false
                failSession(session, "Text-to-speech is not ready. Session stopped.")
                return@post
            }
            val result = tts.speak(spokenText, TextToSpeech.QUEUE_FLUSH, null, session.id)
            if (result == TextToSpeech.ERROR) {
                session.speaking = false
                failSession(session, "Speech output failed. Session stopped.")
            }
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
        private const val INITIAL_NOISE_FLOOR = 150.0
        private const val MIN_NOISE_FLOOR = 60.0
        private const val MAX_NOISE_FLOOR = 2_000.0
        private const val MIN_SPEECH_RMS = 240.0
        private const val NOISE_MULTIPLIER = 1.85
        private const val NOISE_FLOOR_SMOOTHING = 0.94
        private const val PRE_ROLL_CHUNKS = 5
        private const val SILENCE_END_MS = 700L
        private const val MIN_SPEECH_MS = 300L
        private const val MAX_HISTORY_TURNS = 3
        private const val ERROR_UTTERANCE = "genie-error"
    }
}

/** Supplied by OverlayService immediately before each request, never by global window enumeration. */
object ScreenSnapshotProvider {
    @Volatile var current: (() -> ScreenSnapshot?) = { null }
}

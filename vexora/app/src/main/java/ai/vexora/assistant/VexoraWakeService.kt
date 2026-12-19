package ai.vexora.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.text.Normalizer
import java.util.Locale
import kotlin.math.sqrt
import kotlin.concurrent.thread

/**
 * Always-on user-started local Turkish speech session.
 * Speech is transcribed on-device with Sherpa-ONNX; audio is not sent to a speech cloud.
 * After the user starts the foreground microphone session, commands work without repeating the VEXORA wake word until stopped.
 */
class VexoraWakeService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var waitingForResponse = false
    @Volatile private var armed = false
    @Volatile private var activeRecorder: AudioRecord? = null
    private var worker: Thread? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var automaticGainControl: AutomaticGainControl? = null
    private var noiseSuppressor: NoiseSuppressor? = null

    private val resumeTimeout = Runnable { resumeAfterResponse() }

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PAUSE -> pauseForResponse()
                ACTION_RESUME -> resumeAfterResponse()
                ACTION_STOP -> stopSession()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("VEXORA aktif")
                .setContentText("Türkçe ses tanıma cihazında çalışıyor. Komutlarını VEXORA demeden söyleyebilirsin. Durdurmak için VEXORA dur de.")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("VEXORA aktif")
                .setContentText("Türkçe ses tanıma cihazında çalışıyor.")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build()
        }
        startForeground(NOTIFICATION_ID, notification)
        // Keep the CPU awake while the user-started microphone session is active,
        // including when the screen turns off. The lock is released on stop/destroy.
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        cpuWakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "VEXORA:VoiceSession"
        ).apply { setReferenceCounted(false); acquire() }
        val filter = IntentFilter().apply {
            addAction(ACTION_PAUSE)
            addAction(ACTION_RESUME)
            addAction(ACTION_STOP)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(sessionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(sessionReceiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSession(); return START_NOT_STICKY }
            ACTION_PAUSE -> { pauseForResponse(); return START_STICKY }
            ACTION_RESUME -> { resumeAfterResponse(); return START_STICKY }
        }
        if (!running) {
            running = true
            waitingForResponse = false
            armed = true
            worker = thread(start = true, name = "VEXORA-Turkish-ASR") { runRecognitionLoop() }
        }
        return START_STICKY
    }

    private fun runRecognitionLoop() {
        var recognizer: OnlineRecognizer? = null
        var stream: OnlineStream? = null
        var recorder: AudioRecord? = null
        try {
            // Do not load the speaker-embedding model in the live microphone loop.
            // It added startup/CPU cost and false mismatches blocked normal commands.
            // Sensitive financial actions are verified by Android device credentials
            // in MainActivity, not by voice similarity.
            val modelDir = "turkish-asr"
            val config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = "$modelDir/encoder.int8.onnx",
                        decoder = "$modelDir/decoder.int8.onnx",
                        joiner = "$modelDir/joiner.int8.onnx"
                    ),
                    tokens = "$modelDir/tokens.txt",
                    numThreads = 2,
                    debug = false,
                    provider = "cpu",
                    modelType = "zipformer2"
                ),
                endpointConfig = EndpointConfig(
                    rule1 = EndpointRule(false, 2.4f, 0.0f),
                    rule2 = EndpointRule(true, 0.85f, 0.0f),
                    rule3 = EndpointRule(false, 0.0f, 18.0f)
                ),
                enableEndpoint = true,
                decodingMethod = "greedy_search"
            )
            recognizer = OnlineRecognizer(assetManager = assets, config = config)
            stream = recognizer.createStream()
            val bufferSamples = SAMPLE_RATE / 10
            val pcm = ShortArray(bufferSamples)
            val minBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBytes <= 0) error("Mikrofon bu ses biçimini desteklemiyor.")
            var adaptiveMicGain = 1.0f

            while (running) {
                if (recorder == null) {
                    val created = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        maxOf(minBytes * 2, bufferSamples * 4)
                    )
                    if (created.state != AudioRecord.STATE_INITIALIZED) {
                        created.release()
                        error("Mikrofon başlatılamadı.")
                    }
                    created.startRecording()
                    // Prefer platform echo cancellation, noise suppression and
                    // automatic gain control when the handset provides them. AGC
                    // helps ordinary speaking volume without requiring the user to shout.
                    echoCanceler = if (AcousticEchoCanceler.isAvailable()) {
                        runCatching { AcousticEchoCanceler.create(created.audioSessionId)?.apply { enabled = true } }.getOrNull()
                    } else null
                    automaticGainControl = if (AutomaticGainControl.isAvailable()) {
                        runCatching { AutomaticGainControl.create(created.audioSessionId)?.apply { enabled = true } }.getOrNull()
                    } else null
                    noiseSuppressor = if (NoiseSuppressor.isAvailable()) {
                        runCatching { NoiseSuppressor.create(created.audioSessionId)?.apply { enabled = true } }.getOrNull()
                    } else null
                    sendListeningStatus()
                    recorder = created
                    activeRecorder = created
                }

                val count = recorder.read(pcm, 0, pcm.size)
                if (!running) continue
                if (count < 0) {
                    error("Mikrofon ses verisi okuyamadı (AudioRecord: $count). Mikrofon iznini ve başka uygulamaların mikrofon kullanımını kontrol et.")
                }
                if (count == 0) continue
                val rawSamples = FloatArray(count) { pcm[it] / 32768.0f }
                // Gentle software AGC fallback for devices that do not expose
                // Android's AutomaticGainControl effect. Ignore near-silence so
                // room noise is not amplified into speech.
                var energy = 0.0
                for (sample in rawSamples) energy += sample.toDouble() * sample.toDouble()
                val rms = sqrt(energy / count).toFloat()
                val targetGain = if (rms >= 0.0015f) {
                    (0.065f / rms).coerceIn(1.0f, 4.0f)
                } else 1.0f
                val gainRate = if (targetGain > adaptiveMicGain) 0.22f else 0.07f
                adaptiveMicGain += (targetGain - adaptiveMicGain) * gainRate
                val samples = FloatArray(count) { (rawSamples[it] * adaptiveMicGain).coerceIn(-1.0f, 1.0f) }
                val currentStream = stream ?: continue
                val currentRecognizer = recognizer ?: continue
                currentStream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
                while (currentRecognizer.isReady(currentStream)) {
                    currentRecognizer.decode(currentStream)
                }

                if (currentRecognizer.isEndpoint(currentStream)) {
                    val recognized = currentRecognizer.getResult(currentStream).text.trim()
                    currentRecognizer.reset(currentStream)
                    if (recognized.isNotBlank()) {
                        handleRecognizedSpeech(recognized, false)
                    }
                }
            }
        } catch (_: SecurityException) {
            sendError("Mikrofon izni yok. VEXORA için mikrofon iznini aç.")
            stopSession()
        } catch (e: Exception) {
            if (running) {
                sendError("Çevrimdışı ses modeli başlatılamadı: ${e.message ?: "bilinmeyen hata"}")
                stopSession()
            }
        } finally {
            if (recorder != null) {
                runCatching { recorder.stop() }
                recorder.release()
            }
            runCatching { echoCanceler?.release() }
            runCatching { automaticGainControl?.release() }
            runCatching { noiseSuppressor?.release() }
            echoCanceler = null
            automaticGainControl = null
            noiseSuppressor = null
            activeRecorder = null
            runCatching { stream?.release() }
            runCatching { recognizer?.release() }
        }
    }

    private fun handleRecognizedSpeech(words: String, ownerVerified: Boolean) {
        if (!running) return
        // Emergency stop words are always accepted, including while TTS is speaking.
        if (VexoraCommandRules.isStopCommand(words) || isStopPhrase(words)) {
            sendCommand("VEXORA dur", false)
            stopSession()
            return
        }
        // While TTS is speaking, ignore ordinary recognition unless the user says
        // the wake phrase. Stop words above remain an immediate interrupt.
        if (waitingForResponse) {
            if (!containsWakePhrase(words)) return
            waitingForResponse = false
            handler.removeCallbacks(resumeTimeout)
            sendBroadcast(Intent(ACTION_BARGE_IN).setPackage(packageName))
            val interruptedCommand = removeWakePhrase(words)
            if (interruptedCommand.isBlank()) {
                sendBroadcast(Intent(ACTION_READY).setPackage(packageName))
                return
            }
            waitingForResponse = true
            sendCommand(interruptedCommand, ownerVerified)
            handler.postDelayed(resumeTimeout, RESPONSE_TIMEOUT_MS)
            return
        }
        if (isStopPhrase(words)) {
            sendCommand("VEXORA dur", false)
            stopSession()
            return
        }
        if (!armed) {
            if (!containsWakePhrase(words)) return
            armed = true
            val command = removeWakePhrase(words)
            waitingForResponse = true
            if (command.isBlank()) {
                sendBroadcast(Intent(ACTION_READY).setPackage(packageName))
            } else {
                sendCommand(command, ownerVerified)
            }
            handler.removeCallbacks(resumeTimeout)
            handler.postDelayed(resumeTimeout, RESPONSE_TIMEOUT_MS)
            return
        }
        waitingForResponse = true
        sendCommand(words, ownerVerified)
        handler.removeCallbacks(resumeTimeout)
        handler.postDelayed(resumeTimeout, RESPONSE_TIMEOUT_MS)
    }

    private fun sendCommand(words: String, ownerVerified: Boolean) {
        sendBroadcast(
            Intent(ACTION_COMMAND)
                .setPackage(packageName)
                .putExtra(EXTRA_TEXT, words)
                .putExtra(EXTRA_OWNER_VERIFIED, ownerVerified)
        )
    }

    private fun sendListeningStatus() {
        sendBroadcast(
            Intent(ACTION_LISTENING)
                .setPackage(packageName)
        )
    }

    private fun sendError(message: String) {
        sendBroadcast(
            Intent(ACTION_ERROR)
                .setPackage(packageName)
                .putExtra(EXTRA_TEXT, message)
        )
    }

    private fun pauseForResponse() {
        if (!running) return
        waitingForResponse = true
        handler.removeCallbacks(resumeTimeout)
        handler.postDelayed(resumeTimeout, RESPONSE_TIMEOUT_MS)
    }

    private fun resumeAfterResponse() {
        if (!running) return
        handler.removeCallbacks(resumeTimeout)
        waitingForResponse = false
    }

    private fun containsWakePhrase(value: String): Boolean {
        val normalized = normalize(value)
        return Regex("\\b(vexora|veksora)\\b").containsMatchIn(normalized)
    }

    private fun removeWakePhrase(value: String): String {
        return value.replaceFirst(
            Regex("(?i)^\\s*(hey\\s+)?(vexora|veksora)\\b\\s*[,;:]?\\s*"),
            ""
        ).trim()
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(Locale("tr", "TR")), Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "")
            .replace("ı", "i")
            .trim()

    private fun isStopPhrase(value: String): Boolean =
        VexoraCommandRules.isStopCommand(value)

    private fun stopSession() {
        running = false
        waitingForResponse = false
        handler.removeCallbacks(resumeTimeout)
        activeRecorder?.let { runCatching { it.stop() } }
        stopForeground(STOP_FOREGROUND_REMOVE)
        releaseCpuWakeLock()
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "VEXORA çevrimdışı sesli asistan",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun releaseCpuWakeLock() {
        cpuWakeLock?.let { lock -> if (lock.isHeld) lock.release() }
        cpuWakeLock = null
    }

    override fun onDestroy() {
        releaseCpuWakeLock()
        running = false
        waitingForResponse = false
        handler.removeCallbacksAndMessages(null)
        activeRecorder?.let { runCatching { it.stop() } }
        try { unregisterReceiver(sessionReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_COMMAND = "ai.vexora.assistant.VOICE_COMMAND"
        const val ACTION_READY = "ai.vexora.assistant.VOICE_READY"
        const val ACTION_ERROR = "ai.vexora.assistant.VOICE_ERROR"
        const val ACTION_LISTENING = "ai.vexora.assistant.VOICE_LISTENING"
        const val ACTION_BARGE_IN = "ai.vexora.assistant.VOICE_BARGE_IN"
        const val EXTRA_TEXT = "recognized_text"
        const val EXTRA_OWNER_VERIFIED = "owner_voice_verified"
        const val ACTION_STOP = "ai.vexora.assistant.STOP_VOICE"
        const val ACTION_PAUSE = "ai.vexora.assistant.PAUSE_VOICE"
        const val ACTION_RESUME = "ai.vexora.assistant.RESUME_VOICE"
        private const val SAMPLE_RATE = 16000
        private const val CHANNEL_ID = "vexora_voice"
        private const val NOTIFICATION_ID = 4102
        private const val RESPONSE_TIMEOUT_MS = 45000L
    }
}

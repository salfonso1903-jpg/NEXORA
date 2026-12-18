package ai.vexora.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.text.Normalizer
import java.util.Locale

/**
 * Foreground voice-command session.
 * Recognition pauses while VEXORA speaks to avoid transcribing its own TTS reply.
 * The platform recognizer is not an offline hardware wake-word detector.
 */
class VexoraWakeService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private var armed = false
    private var waitingForResponse = false
    private var restartPending = false
    private var retryDelayMs = 700L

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
                .setContentText("Sesli komut oturumu açık. Durdurmak için “VEXORA dur” de.")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("VEXORA aktif")
                .setContentText("Sesli komut oturumu açık.")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build()
        }
        startForeground(NOTIFICATION_ID, notification)
        val filter = IntentFilter().apply {
            addAction(ACTION_PAUSE)
            addAction(ACTION_RESUME)
            addAction(ACTION_STOP)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(sessionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(sessionReceiver, filter)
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
            retryDelayMs = 700L
            startRecognition()
        }
        return START_STICKY
    }

    private fun startRecognition() {
        if (!running || waitingForResponse || restartPending) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            sendError("Bu telefonda kullanılabilir konuşma tanıma hizmeti bulunamadı. Google konuşma hizmetini etkinleştir.")
            scheduleRestart(5000L)
            return
        }
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this)
                recognizer?.setRecognitionListener(listener)
            }
            val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "tr-TR")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            recognizer?.startListening(request)
        } catch (_: SecurityException) {
            stopSession()
        } catch (_: Exception) {
            scheduleRestart(retryDelayMs)
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { retryDelayMs = 700L }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onError(error: Int) {
            if (!running || waitingForResponse) return
            val delay = when (error) {
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1800L
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    stopSession()
                    return
                }
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                SpeechRecognizer.ERROR_SERVER -> 2500L
                else -> retryDelayMs
            }
            scheduleRestart(delay)
            retryDelayMs = (retryDelayMs * 2).coerceAtMost(8000L)
        }

        override fun onResults(results: Bundle?) {
            if (!running || waitingForResponse) return
            val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty().trim()
            if (isStopPhrase(words)) {
                sendCommand("VEXORA dur")
                stopSession()
                return
            }
            if (!armed) {
                if (containsWakePhrase(words)) {
                    armed = true
                    val command = removeWakePhrase(words)
                    if (command.isBlank()) {
                        sendBroadcast(Intent(ACTION_READY).setPackage(packageName))
                        scheduleRestart(450L)
                    } else {
                        waitingForResponse = true
                        sendCommand(command)
                        handler.postDelayed({ resumeAfterResponse() }, RESPONSE_TIMEOUT_MS)
                    }
                } else {
                    scheduleRestart(350L)
                }
                return
            }
            if (words.isNotBlank()) {
                waitingForResponse = true
                sendCommand(words)
                // If the UI was closed or destroyed, don't leave recognition paused forever.
                handler.postDelayed({ resumeAfterResponse() }, RESPONSE_TIMEOUT_MS)
            } else {
                scheduleRestart(350L)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun sendError(message: String) {
        sendBroadcast(Intent(ACTION_ERROR).setPackage(packageName).putExtra(EXTRA_TEXT, message))
    }

    private fun sendCommand(words: String) {
        sendBroadcast(
            Intent(ACTION_COMMAND)
                .setPackage(packageName)
                .putExtra(EXTRA_TEXT, words)
        )
    }

    private fun pauseForResponse() {
        if (!running) return
        waitingForResponse = true
        restartPending = false
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel() } catch (_: Exception) {}
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        handler.postDelayed({ resumeAfterResponse() }, RESPONSE_TIMEOUT_MS)
    }

    private fun resumeAfterResponse() {
        if (!running) return
        handler.removeCallbacksAndMessages(null)
        waitingForResponse = false
        restartPending = false
        startRecognition()
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!running || waitingForResponse || restartPending) return
        restartPending = true
        handler.postDelayed({
            restartPending = false
            if (running && !waitingForResponse) {
                try { recognizer?.destroy() } catch (_: Exception) {}
                recognizer = null
                startRecognition()
            }
        }, delayMs)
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

    private fun isStopPhrase(value: String): Boolean {
        val normalized = Normalizer.normalize(value.lowercase(Locale("tr", "TR")), Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "")
            .replace("ı", "i")
            .trim()
        return normalized == "dur" || normalized == "vexora dur" ||
            normalized == "hey vexora dur" || normalized.endsWith(" vexora dur")
    }

    private fun stopSession() {
        running = false
        waitingForResponse = false
        restartPending = false
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel() } catch (_: Exception) {}
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "VEXORA sesli asistan", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(sessionReceiver) } catch (_: Exception) {}
        try { recognizer?.cancel() } catch (_: Exception) {}
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_COMMAND = "ai.vexora.assistant.VOICE_COMMAND"\n        const val ACTION_READY = "ai.vexora.assistant.VOICE_READY"
        const val ACTION_ERROR = "ai.vexora.assistant.VOICE_ERROR"
        const val EXTRA_TEXT = "recognized_text"
        const val ACTION_STOP = "ai.vexora.assistant.STOP_VOICE"
        const val ACTION_PAUSE = "ai.vexora.assistant.PAUSE_VOICE"
        const val ACTION_RESUME = "ai.vexora.assistant.RESUME_VOICE"
        private const val CHANNEL_ID = "vexora_voice"
        private const val NOTIFICATION_ID = 4102
        private const val RESPONSE_TIMEOUT_MS = 45000L
    }
}

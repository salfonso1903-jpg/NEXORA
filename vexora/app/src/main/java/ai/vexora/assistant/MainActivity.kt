package ai.vexora.assistant

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.app.Activity
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import androidx.core.content.ContextCompat
import android.media.AudioManager
import android.view.KeyEvent
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Environment
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.graphics.drawable.GradientDrawable
import android.widget.ScrollView
import android.widget.Button
import android.widget.EditText
import android.text.InputType
import android.widget.LinearLayout
import android.widget.TextView
import java.text.Normalizer
import java.util.Locale
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : FragmentActivity(), TextToSpeech.OnInitListener {
    private var recognizer: SpeechRecognizer? = null
    private lateinit var tts: TextToSpeech
    private lateinit var status: TextView
    private lateinit var heard: TextView
    private lateinit var mic: Button
    companion object {
        @Volatile var isActivityVisible: Boolean = false
        private const val REQUEST_CAPTURE_PHOTO = 51
        private const val REQUEST_CAPTURE_VIDEO = 52
        private const val REQUEST_PICK_SHARE_MEDIA = 53
    }
    private val tr = Locale("tr", "TR")
    private var paused = false
    private var continuousMode = false
    private var awaitingYouTubeChoice = false
    private var awaitingGoogleSearchChoice = false
    private var pendingWhatsAppRecipient: String? = null
    private var awaitingWhatsAppContact = false
    private var pendingWhatsAppChatContact: String? = null
    private var awaitingVideoDuration = false
    private var pendingVideoDurationShareTarget: String? = null
    private var captureOutputUri: Uri? = null
    private var captureIsVideo = false
    private var shareAfterCapture = false
    private var pendingMediaShareTarget: String? = null
    private val listenHandler = Handler(Looper.getMainLooper())
    private val voiceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == VexoraWakeService.ACTION_BARGE_IN && ::tts.isInitialized) {
                tts.stop()
                status.text = "Sözünü kestin. Yeni komutunu dinliyorum."
            }
            if (intent?.action == VexoraWakeService.ACTION_LISTENING) {
                status.text = "Mikrofon açık. Ekran kapalıyken de, VEXORA demeden komutlarını dinliyorum."
                return
            }
            if (intent?.action == VexoraWakeService.ACTION_READY) {
                status.text = "Seni dinliyorum. Komutunu söyle."
                if (::tts.isInitialized) tts.stop()
                return
            }
            if (intent?.action == VexoraWakeService.ACTION_ERROR) {
                val error = intent.getStringExtra(VexoraWakeService.EXTRA_TEXT).orEmpty()
                status.text = error
                if (::tts.isInitialized) tts.stop()
                return
            }
            val spoken = intent?.getStringExtra(VexoraWakeService.EXTRA_TEXT).orEmpty()
            if (spoken.isNotBlank()) {
                heard.text = spoken
                // Voice similarity is only a convenience signal, not secure authentication.
                // While a recognized banking/payment app is foreground, always require
                // Android device-owner verification regardless of the voice-match result.
                // No foreground-app inspection is available without Accessibility.
                // Sensitive financial operations are therefore never automated.
                execute(spoken)
            }
        }
    }
    private val prefs by lazy { getSharedPreferences("vexora_private", MODE_PRIVATE) }
    private val aiClient by lazy { VexoraAiClient(this) }

    override fun onResume() { super.onResume(); isActivityVisible = true }

    override fun onPause() { isActivityVisible = false; super.onPause() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        tts.setSpeechRate(prefs.getFloat("speech_rate", 1.0f))
        tts.setPitch(prefs.getFloat("speech_pitch", 0.9f))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            setBackgroundColor(0xFF071426.toInt())
        }
        root.addView(TextView(this).apply {
            text = "VEXORA"; textSize = 36f; gravity = Gravity.CENTER
            setTextColor(0xFF58D7FF.toInt())
        })
        root.addView(TextView(this).apply {
            text = "Türkçe sesli telefon asistanı • yerel mod ücretsiz"; textSize = 16f; gravity = Gravity.CENTER
            setTextColor(0xFFCAD8E8.toInt()); setPadding(0, 6, 0, 22)
        })
        status = TextView(this).apply {
            text = "Hazır. Komut vermek için mikrofona dokun."; textSize = 18f
            gravity = Gravity.CENTER; setTextColor(-1); setPadding(0, 12, 0, 16)
        }
        root.addView(status)
        heard = TextView(this).apply {
            text = "Son komut burada görünecek."; textSize = 15f
            gravity = Gravity.CENTER; setTextColor(0xFFB8C9DC.toInt()); setPadding(0, 8, 0, 24)
        }
        root.addView(heard)
        mic = Button(this).apply {
            text = "VEXORA ETKİNLEŞTİR"; textSize = 16f
            setOnClickListener {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10)
                } else {
                    paused = false
                    val si = Intent(this@MainActivity, VexoraWakeService::class.java)
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(si) else startService(si)
                    status.text = "VEXORA etkin. Komutlarını VEXORA demeden söyleyebilirsin. Durdurmak için VEXORA dur de."
                }
            }
        }
        root.addView(mic, LinearLayout.LayoutParams(-1, 58))
        root.addView(Button(this).apply {
            text = if (VoiceIdentityStore.isEnrolled(this@MainActivity)) "Ses profilimi yenile" else "Sesimi kaydet ve güvenliği kur"
            setOnClickListener { enrollOwnerVoice() }
        }, LinearLayout.LayoutParams(-1, 54))
        root.addView(Button(this).apply {
            text = "Banka hesabı analizi • güvenli manuel yöntem"
            setOnClickListener {
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle("Banka hesaplarını karşılaştır")
                    .setMessage("Önce banka uygulamasını aç. VEXORA sesli dinleme açıkken bankanın hesap/bakiye ekranında şu komutu söyle: ‘VEXORA, 1.250 TL için uygun hesabı bul.’ VEXORA yalnızca ekranda açıkça yazan kullanılabilir TL bakiyelerini karşılaştırır; ekran metni cihazdan çıkmaz. Hesabı bankada sen seçersin.")
                    .setPositiveButton("Tamam", null)
                    .show()
            }
        }, LinearLayout.LayoutParams(-1, 54))
        root.addView(Button(this).apply {
            text = "VEXORA ayarları"
            setOnClickListener { showVexoraSettings() }
        }, LinearLayout.LayoutParams(-1, 50))
        root.addView(Button(this).apply {
            text = "Çevrim içi yapay zekâ (isteğe bağlı)"
            setOnClickListener { showAiSettings() }
        }, LinearLayout.LayoutParams(-1, 50))
        root.addView(Button(this).apply {
            text = "Yapay zekâ sohbeti"
            setOnClickListener { openAiChat() }
        }, LinearLayout.LayoutParams(-1, 50))
        root.addView(Button(this).apply {
            text = if (prefs.getBoolean("share_screen_context", false))
                "Ekran metni paylaşımı: AÇIK"
            else "Ekran metni paylaşımı: KAPALI"
            setOnClickListener {
                if (prefs.getBoolean("share_screen_context", false)) {
                    prefs.edit().putBoolean("share_screen_context", false).apply()
                    text = "Ekran metni paylaşımı: KAPALI"
                    respond("Ekran metni yapay zekâ servisine gönderilmeyecek.")
                } else {
                    android.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle("Ekran metni paylaşım izni")
                        .setMessage("Açarsan, açık uygulamanın erişilebilir metinleri komutlarını anlaması için ayarladığın yapay zekâ servisine gönderilebilir. Özel sohbetler ve kişisel bilgiler içerebilir. Tanınan bankacılık/ödeme uygulamalarında ekran metni paylaşımı otomatik olarak engellenir; yine de tanınmayan finans uygulamalarında bu koruma garanti değildir. İstemiyorsan kapalı bırak.")
                        .setPositiveButton("İzin ver") { _, _ ->
                            prefs.edit().putBoolean("share_screen_context", true).apply()
                            text = "Ekran metni paylaşımı: AÇIK"
                            respond("Ekran metni paylaşımı açıldı. İstediğin zaman bu düğmeden kapatabilirsin.")
                        }
                        .setNegativeButton("Vazgeç", null)
                        .show()
                }
            }
        }, LinearLayout.LayoutParams(-1, 50))
        root.addView(Button(this).apply {
            text = if (prefs.getBoolean("shadow_mode", false)) "Gölge Modu: AÇIK" else "Gölge Modu: KAPALI"
            setOnClickListener {
                val enabled = !prefs.getBoolean("shadow_mode", false)
                prefs.edit().putBoolean("shadow_mode", enabled).apply()
                text = if (enabled) "Gölge Modu: AÇIK" else "Gölge Modu: KAPALI"
                respond(if (enabled) "Gölge Modu açıldı. Yapay zekâ işlemleri onayına sunulacak." else "Gölge Modu kapatıldı.")
            }
        }, LinearLayout.LayoutParams(-1, 50))
        root.addView(Button(this).apply {
            text = "Gerçek Önsezi: analiz et"
            setOnClickListener { runForesight() }
        }, LinearLayout.LayoutParams(-1, 50))
        root.addView(Button(this).apply {
            text = "Telefon kontrolü kurulumunu denetle"
            setOnClickListener { showPhoneControlSetup() }
        }, LinearLayout.LayoutParams(-1, 54))
        root.addView(Button(this).apply {
            text = "VEXORA için izinleri ayarla"
            textSize = 16f
            setOnClickListener { requestVexoraPermissions() }
        }, LinearLayout.LayoutParams(-1, 56))
        root.addView(Button(this).apply {
            text = "Android entegrasyonları"
            setOnClickListener { showNativeIntegrations() }
        }, LinearLayout.LayoutParams(-1, 52))
        root.addView(TextView(this).apply {
            text = "Etkinleştirdikten sonra komutlarını VEXORA demeden söyleyebilirsin. Durdurmak için VEXORA dur de."
            textSize = 13f; gravity = Gravity.CENTER; setTextColor(0xFF8196AE.toInt())
            setPadding(0, 22, 0, 0)
        })
        // Give the entire menu room to scroll on short phones and apply a
        // consistent high-contrast style instead of the device's clipped
        // default platform button appearance.
        for (index in 0 until root.childCount) {
            val child = root.getChildAt(index)
            if (child is Button) {
                val primary = child === mic
                child.isAllCaps = false
                child.textSize = 15f
                child.minHeight = dp(if (primary) 58 else 54)
                child.setPadding(dp(16), dp(10), dp(16), dp(10))
                child.setTextColor(if (primary) 0xFF061525.toInt() else 0xFFEAF7FF.toInt())
                child.background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (primary) 0xFF58D7FF.toInt() else 0xFF17314D.toInt())
                    if (!primary) setStroke(dp(1), 0xFF315675.toInt())
                }
                val params = LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(if (primary) 58 else 54)
                )
                params.bottomMargin = dp(10)
                child.layoutParams = params
            }
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(0xFF071426.toInt())
            addView(root, android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        setContentView(scroll)
        val vf = IntentFilter().apply {
            addAction(VexoraWakeService.ACTION_COMMAND)
            addAction(VexoraWakeService.ACTION_READY)
            addAction(VexoraWakeService.ACTION_ERROR)
            addAction(VexoraWakeService.ACTION_LISTENING)
            addAction(VexoraWakeService.ACTION_BARGE_IN)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(voiceReceiver, vf, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(voiceReceiver, vf)

        if (!prefs.getBoolean("accessibility_disclosure_ack", false)) {
            listenHandler.post { showAccessibilityDisclosure(openSettingsAfterConsent = false) }
        }
    }

    private fun tryHandleBankAccountRequest(raw: String): Boolean {
        val command = norm(raw)
        val phrases = listOf("banka hesaplarini karsilastir", "banka hesabi bul",
            "uygun hesabi bul", "hangi hesabimdan gondereyim", "en uygun banka hesabini bul")
        if (phrases.none { command.contains(it) }) return false
        respond("Erişilebilirlik olmadan banka uygulamasının iç ekranını okuyamam. Banka uygulamasından hesap/bakiye bilgisini kendin kopyalayıp VEXORA sohbetine paylaşabilirsin. PIN, parola, tek kullanımlık kod veya kart güvenlik kodu paylaşma. Para transferini bankanın içinde kendin kontrol edip onayla.")
        return true
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private var pendingOwnerCommand: String? = null
    private var pendingWhatsAppDraft: Triple<String, String, Boolean>? = null
    private var pendingContactCall: String? = null

    private fun authenticateOwnerForCommand(command: String) {
        pendingOwnerCommand = command
        status.text = "Sesini doğrulayamadım. Telefon sahibi olduğunu doğrula."
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val queued = pendingOwnerCommand
                pendingOwnerCommand = null
                if (!queued.isNullOrBlank()) {
                    status.text = "Telefon sahibi doğrulandı."
                    execute(queued)
                }
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                pendingOwnerCommand = null
                status.text = "Kimlik doğrulanamadı. Komut uygulanmadı."
                sendBroadcast(Intent(VexoraWakeService.ACTION_RESUME).setPackage(packageName))
            }
            override fun onAuthenticationFailed() {
                status.text = "Doğrulama başarısız. Tekrar dene."
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("VEXORA telefon sahibi doğrulaması")
            .setSubtitle("Sesin eşleşmedi. Parmak izi, yüz veya telefon kilidiyle doğrula.")
            .setDeviceCredentialAllowed(true)
            .build()
        try {
            prompt.authenticate(info)
        } catch (_: Exception) {
            pendingOwnerCommand = null
            status.text = "Bu telefonda biyometrik veya ekran kilidi doğrulaması kullanılamıyor. Komut uygulanmadı."
            sendBroadcast(Intent(VexoraWakeService.ACTION_RESUME).setPackage(packageName))
        }
    }

    private fun enrollOwnerVoice() {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    startOwnerVoiceEnrollment()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    status.text = "Sahip doğrulanamadı; ses profili değiştirilmedi."
                }
            })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Ses profilini güvenli şekilde kaydet")
            .setSubtitle("Ses profili yalnızca telefon sahibi doğrulandıktan sonra değiştirilebilir.")
            .setDeviceCredentialAllowed(true)
            .build()
        try { prompt.authenticate(info) }
        catch (_: Exception) { status.text = "Telefon kilidi veya biyometrik doğrulama ayarlı değil. Önce telefon kilidini kur." }
    }

    private fun startOwnerVoiceEnrollment() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10)
            respond("Önce mikrofon iznini vermelisin.")
            return
        }
        stopService(Intent(this, VexoraWakeService::class.java))
        status.text = "Ses profilin hazırlanıyor. Sessiz bir ortamda üç kısa kayıt yapacağız."
        thread(start = true, name = "VEXORA-Voice-Enrollment") {
            try {
                val extractor = VoiceIdentityStore.createExtractor(assets)
                val embeddings = mutableListOf<FloatArray>()
                repeat(3) { index ->
                    runOnUiThread { status.text = "Ses kaydı ${index + 1}/3. Normal sesinle konuş." }
                    val samples = recordVoiceSample(4)
                    val embedding = VoiceIdentityStore.computeEmbedding(extractor, listOf(samples))
                        ?: throw IllegalStateException("Ses kaydı yeterince net değildi. Tekrar dene.")
                    embeddings.add(embedding)
                }
                extractor.release()
                val averaged = FloatArray(embeddings.first().size) { i ->
                    embeddings.map { it[i] }.average().toFloat()
                }
                if (!VoiceIdentityStore.save(this, averaged)) {
                    throw IllegalStateException("Ses profili güvenli şekilde kaydedilemedi.")
                }
                runOnUiThread {
                    respond("Ses profilini bu telefona şifreli olarak kaydettim. Sesin değişirse biyometrik doğrulama isteyeceğim.")
                }
            } catch (e: Exception) {
                runOnUiThread { respond("Ses kaydı tamamlanamadı: ${e.message ?: "tekrar dene"}") }
            }
        }
    }

    private fun recordVoiceSample(seconds: Int): FloatArray {
        val sampleRate = 16000
        val minBytes = android.media.AudioRecord.getMinBufferSize(
            sampleRate, android.media.AudioFormat.CHANNEL_IN_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBytes <= 0) throw IllegalStateException("Mikrofon biçimi desteklenmiyor.")
        val recorder = android.media.AudioRecord(
            android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate, android.media.AudioFormat.CHANNEL_IN_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(minBytes * 2, sampleRate * 2)
        )
        if (recorder.state != android.media.AudioRecord.STATE_INITIALIZED)
            throw IllegalStateException("Mikrofon başlatılamadı.")
        val all = ArrayList<Float>(sampleRate * seconds)
        val buffer = ShortArray(sampleRate / 10)
        try {
            recorder.startRecording()
            val until = android.os.SystemClock.elapsedRealtime() + seconds * 1000L
            while (android.os.SystemClock.elapsedRealtime() < until) {
                val count = recorder.read(buffer, 0, buffer.size)
                if (count > 0) for (i in 0 until count) all.add(buffer[i] / 32768.0f)
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
        if (all.size < sampleRate * 2) throw IllegalStateException("Kayıt çok kısa veya sessiz.")
        return all.toFloatArray()
    }

    private fun showPhoneControlSetup() {
        val audioReady = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val contactsReady = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val accessibilityReady = VexoraAccessibilityService.isActive()
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val notificationsReady = enabledListeners.contains(packageName)
        val cloudReady = prefs.getBoolean("cloud_ai_enabled", false)
        val screenShareReady = prefs.getBoolean("share_screen_context", false)

        val summary = buildString {
            append("Mikrofon: " + if (audioReady) "Açık" else "Kapalı")
            append("\nRehber: " + if (contactsReady) "İzin verildi" else "İzin verilmedi (mesaj kişisi bulmak için)")
            append("\nTelefon kontrolü: " + if (accessibilityReady) "Etkin" else "Etkin değil")
            append("\nBildirim okuma: " + if (notificationsReady) "Etkin" else "Etkin değil")
            append("\nÇevrim içi AI: " + if (cloudReady) "Açık (API ücreti doğabilir)" else "Kapalı (ücretsiz yerel mod)")
            append("\nEkran metni paylaşımı: " + if (screenShareReady) "Açık" else "Kapalı")
            append("\n\nUygulama içindeki düğmelere basmak, menüler arasında geçmek ve yazı alanlarını kullanmak için Android > Erişilebilirlik > İndirilen uygulamalar > VEXORA telefon kontrolü hizmetini aç. Bildirim okuma ayrı izindir. Çevrim içi AI ve ekran metnini paylaşma ayrı, isteğe bağlı ayarlardır.")
        }

        android.app.AlertDialog.Builder(this)
            .setTitle("VEXORA kurulum durumu")
            .setMessage(summary)
            .setPositiveButton("Telefon kontrolünü aç") { _, _ ->
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    .onFailure { respond("Erişilebilirlik ayarları açılamadı.") }
            }
            .setNeutralButton("Bildirim erişimini aç") { _, _ ->
                runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    .onFailure { respond("Bildirim ayarları açılamadı.") }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun requestVexoraPermissions() {
        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            missing.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 21)
            return
        }
        respond("Mikrofon ve bildirim izinleri hazır. Ekranda gezinme, dokunma, kaydırma ve yazı yazma gibi gelişmiş işlemler için Android Ayarlar > Erişilebilirlik bölümünden VEXORA telefon kontrolünü ayrıca sen etkinleştirebilirsin.")
    }

    /**
     * Separate, first-run disclosure for AccessibilityService data access.
     * The user must affirmatively accept before Android's Accessibility settings open.
     */
    private fun showAccessibilityDisclosure(openSettingsAfterConsent: Boolean) {
        if (prefs.getBoolean("accessibility_disclosure_ack", false)) {
            if (openSettingsAfterConsent) {
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    .onFailure { respond("Erişilebilirlik ayarları açılamadı.") }
            }
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("VEXORA telefon kontrolü: erişim ve veri kullanımı")
            .setMessage(
                "VEXORA telefon kontrolü, verdiğin komutları yerine getirmek için açık olan uygulamanın erişilebilir arayüzündeki görünür metinleri ve düğmeleri cihaz üzerinde okuyabilir; görünür öğelere dokunabilir, sayfayı kaydırabilir ve odaktaki normal metin alanına yazabilir. Bu hizmet yalnızca Android ayarlarında ayrıca sen etkinleştirirsen çalışır.\\n\\n" +
                    "Ekran metni varsayılan olarak cihazda işlenir ve bu Accessibility hizmeti tarafından buluta gönderilmez. Yalnızca VEXORA ayarlarından ayrıca 'Ekran metni paylaşımı' seçeneğini açarsan, desteklenen finans dışı uygulamaların erişilebilir ekran metni çevrim içi yapay zekâ isteğine eklenebilir. Bu paylaşımı istediğin zaman kapatabilirsin.\\n\\n" +
                    "Banka/ödeme ekranlarında VEXORA ekran okumayı ve otomatik dokunma/yazmayı engeller; parola, PIN, OTP ve CVV alanlarına yazmaz. Bazı uygulamalar erişilebilir içerik sağlamaz veya otomasyonu engeller; bu nedenle her uygulama ve her işlem desteklenmeyebilir.\\n\\n" +
                    "Bu açıklama yalnızca Android AccessibilityService erişimini kapsar. Kabul edersen bu erişimi kullanmak istediğini onaylamış olursun. Bu onay Android izninin kendisi değildir; hizmeti Android ayarlarında ayrıca sen açarsın."
            )
            .setPositiveButton("Okudum ve kabul ediyorum") { _, _ ->
                prefs.edit()
                    .putBoolean("accessibility_disclosure_ack", true)
                    .putLong("accessibility_disclosure_ack_at", System.currentTimeMillis())
                    .apply()
                if (openSettingsAfterConsent) {
                    runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        .onFailure { respond("Erişilebilirlik ayarları açılamadı.") }
                }
            }
            .setNegativeButton("Kabul etmiyorum", null)
            .setCancelable(false)
            .show()
    }

    /**
     * Separate just-in-time disclosure for installed-app inventory lookup.
     * No app inventory scan is performed until the user accepts this prompt.
     */
    private fun showInstalledAppSearchDisclosure(onAccepted: () -> Unit) {
        if (prefs.getBoolean("installed_app_search_ack", false)) {
            onAccepted()
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Telefondaki uygulamaları bulma")
            .setMessage(
                "Bir uygulamanın adını söyleyerek açabilmen için VEXORA, yüklü uygulamaların adlarını cihaz üzerinde arayabilir. Bu arama, uygulamayı bulup açmak için kullanılır; uygulama listesi VEXORA sunucusuna gönderilmez ve reklam/analiz amacıyla kullanılmaz.\\n\\n" +
                    "Bu özellik tüm yüklü uygulamaları bulabilmek için geniş uygulama görünürlüğü ister. Kabul etmezsen VEXORA yalnızca adı önceden desteklenen uygulamaları doğrudan açabilir; diğer uygulamaları ada göre bulamaz."
            )
            .setPositiveButton("Cihazda aramaya izin ver") { _, _ ->
                prefs.edit()
                    .putBoolean("installed_app_search_ack", true)
                    .putLong("installed_app_search_ack_at", System.currentTimeMillis())
                    .apply()
                onAccepted()
            }
            .setNegativeButton("Şimdi değil") { _, _ ->
                respond("Diğer uygulamaları ada göre arama izni vermedin. Desteklenen uygulamaları doğrudan açabilirim.")
            }
            .show()
    }

    private fun showNativeIntegrations() {
        val options = arrayOf("Uygulama izinleri", "Bildirim erişimi ayarları", "Varsayılan asistan ayarları", "Ekranda dokunma/kaydırma/yazma izni")
        android.app.AlertDialog.Builder(this).setTitle("Android entegrasyonları")
            .setItems(options) { _, which ->
                val action = when (which) {
                    0 -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                    1 -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                    2 -> if (Build.VERSION.SDK_INT >= 29) Settings.ACTION_VOICE_INPUT_SETTINGS else Settings.ACTION_SETTINGS
                    else -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                }
                val intent = if (which == 0) Intent(action, Uri.parse("package:$packageName")) else Intent(action)
                if (which == 3) {
                    if (prefs.getBoolean("accessibility_disclosure_ack", false)) {
                        runCatching { startActivity(intent) }
                            .onFailure { respond("Erişilebilirlik ayarları açılamadı.") }
                    } else {
                        showAccessibilityDisclosure(openSettingsAfterConsent = true)
                    }
                } else {
                    runCatching { startActivity(intent) }.onFailure { respond("Bu ayar sayfası cihazında açılamadı.") }
                }
            }.setNegativeButton("Kapat", null).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                paused = false
                val serviceIntent = Intent(this, VexoraWakeService::class.java)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent) else startService(serviceIntent)
                status.text = "VEXORA etkin. Başlamak için VEXORA diye seslen."
            } else {
                respond("VEXORA'yı kullanmak için mikrofon izni vermelisin.")
            }
        }
        if (requestCode == 22) {
            val pending = pendingWhatsAppDraft
            pendingWhatsAppDraft = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED && pending != null) {
                openWhatsAppContactDraft(pending.first, pending.second, pending.third) { respond(it) }
            } else {
                respond("Rehber izni verilmedi. WhatsApp paylaşım ekranında kişiyi kendin seçebilirsin.")
            }
        }
        if (requestCode == 23) {
            val pending = pendingContactCall
            pendingContactCall = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED && !pending.isNullOrBlank()) {
                openContactCallScreen(pending) { respond(it) }
            } else {
                respond("Rehber izni verilmedi. Aramak için kişinin telefon numarasını söyleyebilirsin.")
            }
        }
        if (requestCode == 24) {
            val contact = pendingWhatsAppChatContact
            pendingWhatsAppChatContact = null
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED &&
                !contact.isNullOrBlank()) {
                openWhatsAppChatForContact(contact) { result ->
                    pendingWhatsAppRecipient = contact.takeIf { norm(result).contains("sohbetini actim") }
                    respond(result)
                }
            } else {
                awaitingWhatsAppContact = false
                pendingWhatsAppRecipient = null
                respond("Rehber izni verilmedi. WhatsApp'ta kişiyi kendin seçebilirsin.")
            }
        }
        if (requestCode == 21) {
            val audioGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (audioGranted) respond("Mikrofon izni hazır. Ekran kontrolü isteğe bağlıdır; Android Erişilebilirlik ayarlarından ayrıca etkinleştirilir.")
            else respond("Sesli komutlar için mikrofon izni gerekli.")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_CAPTURE_PHOTO, REQUEST_CAPTURE_VIDEO -> finishCameraCapture(resultCode)
            REQUEST_PICK_SHARE_MEDIA -> {
                val uri = if (resultCode == Activity.RESULT_OK) data?.data else null
                val target = pendingMediaShareTarget
                pendingMediaShareTarget = null
                if (uri == null) {
                    respond("Medya seçimi iptal edildi; hiçbir şey paylaşılmadı.")
                } else {
                    val mime = contentResolver.getType(uri)
                        ?: if (data?.type?.startsWith("video/") == true) "video/*" else "image/*"
                    shareSelectedMedia(uri, mime, target)
                }
            }
        }
    }

    private fun createCaptureOutput(isVideo: Boolean): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,
                "VEXORA_${System.currentTimeMillis()}.${if (isVideo) "mp4" else "jpg"}")
            put(MediaStore.MediaColumns.MIME_TYPE, if (isVideo) "video/mp4" else "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    if (isVideo) Environment.DIRECTORY_MOVIES + "/VEXORA"
                    else Environment.DIRECTORY_PICTURES + "/VEXORA"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return runCatching { contentResolver.insert(collection, values) }.getOrNull()
    }

    private fun openCameraCapture(
        isVideo: Boolean,
        shareTarget: String? = null,
        durationLimitSeconds: Int? = null
    ) {
        val output = createCaptureOutput(isVideo)
        if (output == null) {
            respond("Kamera için Galeri alanında kayıt yeri oluşturamadım.")
            return
        }
        val intent = Intent(
            if (isVideo) MediaStore.ACTION_VIDEO_CAPTURE else MediaStore.ACTION_IMAGE_CAPTURE
        ).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, output)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            if (isVideo) {
                putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 1)
                durationLimitSeconds?.let { putExtra(MediaStore.EXTRA_DURATION_LIMIT, it) }
            }
        }
        val handler = intent.resolveActivity(packageManager)
        if (handler == null) {
            runCatching { contentResolver.delete(output, null, null) }
            respond("Bu telefonda uyumlu kamera uygulaması bulamadım.")
            return
        }

        captureOutputUri = output
        captureIsVideo = isVideo
        shareAfterCapture = !shareTarget.isNullOrBlank()
        pendingMediaShareTarget = shareTarget
        runCatching {
            grantUriPermission(
                handler.packageName,
                output,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            startActivityForResult(
                intent,
                if (isVideo) REQUEST_CAPTURE_VIDEO else REQUEST_CAPTURE_PHOTO
            )
            respond(
                if (isVideo) "Video kamerasını açtım. Kayıt düğmesine bas; belirttiğin süre dolunca kamera kaydı bitirebilir."
                else "Fotoğraf kamerasını açtım. Deklanşöre bastığında fotoğraf VEXORA albümüne kaydedilecek."
            )
            if (!isVideo && VexoraAccessibilityService.isActive()) {
                listenHandler.postDelayed({
                    if (VexoraAccessibilityService.isForegroundPackage(handler.packageName)) {
                        listOf("Shutter", "Take photo", "Deklanşör", "Fotoğraf çek", "Capture")
                            .firstNotNullOfOrNull { label ->
                                VexoraAccessibilityService.perform("tap_text", label)
                                    .takeIf { norm(it).contains("dokundum") }
                            }?.let { status.text = "Fotoğraf çekme komutunu kameraya ilettim." }
                    }
                }, 1600L)
            }
        }.onFailure {
            captureOutputUri = null
            shareAfterCapture = false
            pendingMediaShareTarget = null
            runCatching { contentResolver.delete(output, null, null) }
            respond("Kamera açılamadı: ${it.message ?: "bilinmeyen hata"}")
        }
    }

    private fun finishCameraCapture(resultCode: Int) {
        val uri = captureOutputUri
        val wasVideo = captureIsVideo
        val share = shareAfterCapture
        val target = pendingMediaShareTarget
        captureOutputUri = null
        captureIsVideo = false
        shareAfterCapture = false
        pendingMediaShareTarget = null

        if (uri == null || resultCode != Activity.RESULT_OK) {
            if (uri != null) runCatching { contentResolver.delete(uri, null, null) }
            respond("Kamera işlemi tamamlanmadı veya iptal edildi. Medya paylaşılmadı.")
            return
        }

        if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(uri, values, null, null)
            }
        }
        val fileSize = runCatching {
            contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
        }.getOrDefault(-1L)
        if (fileSize <= 0L) {
            respond("Kamera sonucu döndü ancak dosyanın kaydedildiğini doğrulayamadım. Galeri uygulamasından kontrol et.")
            return
        }

        if (share) {
            shareSelectedMedia(uri, if (wasVideo) "video/mp4" else "image/jpeg", target)
        } else {
            respond(if (wasVideo) "Videoyu VEXORA albümüne kaydettim."
                else "Fotoğrafı VEXORA albümüne kaydettim.")
        }
    }

    private fun openMediaPickerForShare(mimeType: String, target: String? = null) {
        pendingMediaShareTarget = target
        val picker = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = mimeType
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivityForResult(
                Intent.createChooser(picker, if (mimeType.startsWith("video/")) "Paylaşılacak videoyu seç" else "Paylaşılacak fotoğrafı seç"),
                REQUEST_PICK_SHARE_MEDIA
            )
        } catch (_: Exception) {
            pendingMediaShareTarget = null
            respond("Fotoğraf/video seçicisi açılamadı.")
        }
    }

    private fun shareSelectedMedia(uri: Uri, mimeType: String, requestedTarget: String?) {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(contentResolver, "VEXORA medya", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val packages = mapOf(
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "instagram" to listOf("com.instagram.android"),
            "telegram" to listOf("org.telegram.messenger"),
            "facebook" to listOf("com.facebook.katana"),
            "messenger" to listOf("com.facebook.orca"),
            "tiktok" to listOf("com.zhiliaoapp.musically"),
            "gmail" to listOf("com.google.android.gm")
        )
        val targetPackage = packages[requestedTarget?.let { norm(it) }]?.firstOrNull { pkg ->
            runCatching {
                val targeted = Intent(share).setPackage(pkg)
                targeted.resolveActivity(packageManager) != null
            }.getOrDefault(false)
        }
        try {
            if (targetPackage != null) {
                startActivity(Intent(share).setPackage(targetPackage))
                respond("${requestedTarget} açıldı. Gönderiyi, hikâyeyi veya durumu seçip son Paylaş/Gönder onayını sen ver.")
            } else {
                startActivity(Intent.createChooser(share, "Fotoğraf/video paylaş"))
                respond("Paylaşım menüsünü açtım. Uygulamayı ve alıcıyı seç; son Gönder/Paylaş onayı sende.")
            }
        } catch (_: Exception) {
            respond("Paylaşım ekranı açılamadı. Galeriden medyayı seçip uygulamanın Paylaş menüsünü kullanabilirsin.")
        }
    }

    private fun openGalleryPicker(video: Boolean) {
        val picker = Intent(Intent.ACTION_PICK).apply {
            type = if (video) "video/*" else "image/*"
        }
        runCatching { startActivity(picker) }
            .onFailure { respond("Galeri açılamadı. Fotoğraflar uygulamasının yüklü olduğundan emin ol.") }
    }

    private fun googleSearch(query: String, sayLabel: String = "Google") {
        if (query.isBlank()) {
            awaitingGoogleSearchChoice = true
            respond("Ne aramamı istersin?")
            return
        }
        val uri = Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            respond("${sayLabel} aramasını açtım: $query. Sonuçlardan uygun bağlantıyı seçebilirsin.")
        }.onFailure { respond("Arama ekranı açılamadı.") }
    }

    private fun searchInsideInstalledApp(
        appName: String,
        query: String,
        autoOpenFirstResult: Boolean = false
    ) {
        if (query.isBlank()) {
            respond("$appName içinde ne arayayım?")
            return
        }
        if (!VexoraAccessibilityService.isActive()) {
            if (launchApp(appName, announce = false)) {
                respond("$appName uygulamasını açtım. Uygulama içi arama için Android Erişilebilirlik ayarlarından VEXORA telefon kontrolünü etkinleştir.")
            } else respond("$appName uygulamasını bulamadım.")
            return
        }
        val packageId = appPackageFor(appName)
        val alreadyOpen = packageId != null && VexoraAccessibilityService.isForegroundPackage(packageId)
        if (!alreadyOpen && !launchApp(appName, announce = false)) {
            respond("$appName uygulamasını bulamadım.")
            return
        }
        listenHandler.postDelayed({
            val focused = VexoraAccessibilityService.perform("focus_search_field", "")
            if (!norm(focused).contains("odakland") && !norm(focused).contains("zaten hazir")) {
                val openedSearch = listOf("Ara", "Search", "Keşfet", "Explore", "Bul")
                    .firstNotNullOfOrNull { label ->
                        VexoraAccessibilityService.perform("tap_text", label)
                            .takeIf { norm(it).contains("dokundum") }
                    }
                if (openedSearch == null) {
                    respond("$appName içinde arama alanını bulamadım. Ekrandaki arama simgesini açıp tekrar söyle.")
                    return@postDelayed
                }
            }
            listenHandler.postDelayed({
                var focus = VexoraAccessibilityService.perform("focus_search_field", "")
                if (!norm(focus).contains("odakland") && !norm(focus).contains("zaten hazir")) {
                    val clickedField = listOf("Ara", "Search", "Arama", "Search here")
                        .firstNotNullOfOrNull { label ->
                            VexoraAccessibilityService.perform("tap_text", label)
                                .takeIf { norm(it).contains("dokundum") }
                        }
                    if (clickedField != null) {
                        focus = VexoraAccessibilityService.perform("focus_search_field", "")
                    }
                }
                if (!norm(focus).contains("odakland") && !norm(focus).contains("hazir")) {
                    respond("$appName arama kutusunu etkinleştiremedim: $focus")
                    return@postDelayed
                }
                val typed = VexoraAccessibilityService.perform("type_text", query)
                if (norm(typed).contains("metni yaz")) {
                    val submitted = VexoraAccessibilityService.perform("submit_search", "")
                    listenHandler.postDelayed({
                        if (autoOpenFirstResult) {
                            val opened = VexoraAccessibilityService.perform("tap_first_result", query)
                            respond(if (norm(opened).contains("ilk arama sonucunu actim") ||
                                norm(opened).contains("ilk arama sonucuna dokunma hareketini"))
                                "$appName içinde '$query' aramasının ilk sonucunu açtım. $opened"
                            else "$appName içinde '$query' aramasını yaptım ancak ilk sonucu açamadım: $opened")
                        } else {
                            val screen = VexoraAccessibilityService.perform("read_screen", "")
                            respond("$appName içinde '$query' aramasını yaptım. ${submitted}. ${screen.take(350)}")
                        }
                    }, if (autoOpenFirstResult) 1900L else 1100L)
                } else {
                    respond("$appName arama alanına yazamadım: $typed")
                }
            }, 500L)
        }, if (alreadyOpen) 150L else 1200L)
    }

    private fun appPackageFor(appName: String): String? = when (norm(appName)) {
        "whatsapp" -> "com.whatsapp"
        "instagram" -> "com.instagram.android"
        "youtube" -> "com.google.android.youtube"
        "youtube music", "youtube muzik" -> "com.google.android.apps.youtube.music"
        "spotify" -> "com.spotify.music"
        "deezer" -> "deezer.android.app"
        "tiktok" -> "com.zhiliaoapp.musically"
        "telegram" -> "org.telegram.messenger"
        "facebook" -> "com.facebook.katana"
        "messenger" -> "com.facebook.orca"
        "chrome", "google chrome" -> "com.android.chrome"
        else -> null
    }

    private fun showAiSettings() {
        val enabled = prefs.getBoolean("cloud_ai_enabled", false)
        android.app.AlertDialog.Builder(this)
            .setTitle("VEXORA ücretsiz/yerel çalışma")
            .setMessage("Türkçe ses tanıma ve telefon komutları cihazda çalışır; bunlar için OpenAI API kredisi gerekmez. Genel sohbeti buluttaki modele göndermek API kredisi tüketebilir ve ChatGPT aboneliğine dahil değildir. Güvenli olması için çevrim içi bağlantı varsayılan olarak kapalıdır. Şu an: " + if (enabled) "AÇIK" else "KAPALI")
            .setPositiveButton(if (enabled) "Ücretli bulut bağlantısını kapat" else "Bulut bağlantısını aç (ücret doğabilir)") { _, _ ->
                val next = !prefs.getBoolean("cloud_ai_enabled", false)
                prefs.edit().putBoolean("cloud_ai_enabled", next).apply()
                respond(if (next) "Çevrim içi yapay zekâyı açtım. API kullanım ücreti çıkabilir." else "Çevrim içi yapay zekâyı kapattım. VEXORA yerel komutlarla ücretsiz çalışacak.")
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun openAiChat() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 12, 24, 8)
        }
        val transcript = TextView(this).apply {
            text = "VEXORA sohbeti\n" + prefs.getString("ai_history", "[]").orEmpty()
            textSize = 14f
            setTextColor(0xFF102030.toInt())
            setPadding(0, 8, 0, 12)
        }
        val input = EditText(this).apply {
            hint = "VEXORA'ya bir şey sor..."
            minLines = 2
            maxLines = 4
        }
        val send = Button(this).apply { text = "Gönder" }
        layout.addView(transcript)
        layout.addView(input)
        layout.addView(send)
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("VEXORA yapay zekâ sohbeti")
            .setView(layout)
            .setNegativeButton("Kapat", null)
            .create()
        send.setOnClickListener {
            val question = input.text.toString().trim()
            if (question.isBlank()) return@setOnClickListener
            if (!prefs.getBoolean("cloud_ai_enabled", false)) {
                input.setText("")
                transcript.text = transcript.text.toString() + "\n\nSen: " + question
                val handled = runOfflineAssistant(question)
                transcript.text = transcript.text.toString() + if (handled)
                    "\nVEXORA: Komutu cihazda, ücretli API kullanmadan işledim."
                else "\nVEXORA: Bu ifade yerel komut motorunda yok. Ücretli API'ye göndermedim; telefon işlemleri için net bir komut söyle."
                return@setOnClickListener
            }
            input.setText("")
            send.isEnabled = false
            transcript.text = transcript.text.toString() + "\n\nSen: " + question + "\nVEXORA: Yanıt hazırlanıyor..."
            val history = runCatching { JSONArray(prefs.getString("ai_history", "[]")) }.getOrElse { JSONArray() }
            aiClient.complete(question, history, emptyList()) { raw ->
                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                val answer = parsed?.optString("say")?.takeIf { it.isNotBlank() } ?: raw
                val updated = JSONArray(history.toString())
                updated.put(JSONObject().put("role", "user").put("content", question))
                updated.put(JSONObject().put("role", "assistant").put("content", answer))
                while (updated.length() > 12) updated.remove(0)
                prefs.edit().putString("ai_history", updated.toString()).apply()
                transcript.text = transcript.text.toString().replace("VEXORA: Yanıt hazırlanıyor...", "VEXORA: " + answer)
                send.isEnabled = true
            }
        }
        dialog.show()
    }

    private fun runForesight() {
        if (!prefs.getBoolean("cloud_ai_enabled", false)) {
            respond("Gerçek Önsezi bulut yapay zekâsı gerektiriyor. Ücret çıkmaması için şu anda kapalı; yerel telefon komutları çalışmaya devam ediyor.")
            return
        }
        val visible = "Ekran içeriği erişilebilirlik olmadan otomatik okunmaz. Yalnızca kullanıcının VEXORA'ya açıkça yazdığı veya paylaştığı bilgiler kullanılabilir."
        val recent = runCatching { JSONArray(prefs.getString("ai_history", "[]")) }.getOrElse { JSONArray() }
        val prompt = "GERÇEK ÖNSEZİ ANALİZİ: Yalnızca aşağıdaki açıkça sağlanan bağlamı değerlendir. " +
            "Kullanıcıya şu anda yararlı olabilecek tek bir sonraki adımı öner; eylemi kendiliğinden gerçekleştirme. " +
            "Ekran metni: " + (visible.ifBlank { "Ekran metni için erişilebilirlik izni yok veya görünür metin alınamadı." }) +
            ". Son görülen komut: " + heard.text.toString().take(300) +
            ". Konuşma geçmişi: " + recent.toString().take(2500) +
            ". Kesin olmayan çıkarımları olasılık olarak belirt; gizli izleme yaptığını iddia etme."
        status.text = "Önsezi bağlamı değerlendiriyor..."
        aiClient.complete(prompt, JSONArray(), emptyList()) { raw ->
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
            val suggestion = parsed?.optString("say")?.takeIf { it.isNotBlank() } ?: raw
            respond("Önsezi önerisi: " + suggestion)
        }
    }

    private fun describeAiStep(step: Pair<String, String>): String {
        if (step.first != "whatsapp_draft") {
            return step.first + if (step.second.isBlank()) "" else ": " + step.second
        }
        val request = runCatching { JSONObject(step.second) }.getOrNull()
        val contact = request?.optString("contact").orEmpty()
        val message = request?.optString("message").orEmpty()
        return if (contact.isBlank() || message.isBlank()) {
            "WhatsApp mesaj taslağını hazırla (gönderim için ayrıca onay iste)"
        } else {
            "WhatsApp'ta $contact kişisine şu mesajı hazırla: $message (gönderim için ayrıca onay iste)"
        }
    }

    private fun showShadowPlan(reply: String, steps: List<Pair<String, String>>) {
        val plan = steps.mapIndexed { index, step -> (index + 1).toString() + ". " + describeAiStep(step) }
            .joinToString("\n")
        android.app.AlertDialog.Builder(this)
            .setTitle(if (prefs.getBoolean("shadow_mode", false)) "Gölge Modu • işlem provası" else "İşlem öncesi onay")
            .setMessage(reply + "\n\nPlan:\n" + plan + "\n\nHenüz hiçbir işlem yapılmadı. Onaylıyor musun?")
            .setPositiveButton("Onayla ve uygula") { _, _ ->
                executeAiSteps(steps, 0, mutableListOf()) { feedback ->
                    respond(if (feedback.isBlank()) "Onayladığın işlem adımları tamamlandı." else feedback)
                }
            }
            .setNegativeButton("İptal") { _, _ -> respond("Gölge Modu: İşlem iptal edildi; hiçbir adım uygulanmadı.") }
            .show()
    }

    /**
     * Free on-device command fallback. This is deliberately rule-based rather
     * than pretending a cloud LLM is available without an API subscription.
     */
    /**
     * Zero-cost local command router. Phone actions run on-device before any
     * optional cloud request is considered.
     */
    private fun runOfflineAssistant(userText: String): Boolean {
        val command = VexoraCommandRules.normalize(userText)
            .removePrefix("hey vexora ").removePrefix("hey veksora ")
            .removePrefix("vexora ").removePrefix("veksora ").trim()
        val callPhrase = userText.trim().replace(Regex("(?i)^(hey\\s+)?vexora\\s+"), "")
        val namedCallTarget = Regex("""(?i)^(.+?)['’](?:i|ı)\\s+ara$""")
            .find(callPhrase)?.groupValues?.get(1)?.trim()

        val youtubeIntent = VexoraMediaCommandParser.parseYouTubeMusic(userText)
        if (youtubeIntent.recognized) {
            if (youtubeIntent.askForChoice) {
                awaitingYouTubeChoice = true
                respond(if (youtubeIntent.isChangeRequest)
                    "Hangi müziği veya videoyu açmamı istersin?"
                else
                    "YouTube'da hangi müziği açmamı istersin?")
            } else {
                openYouTubeSearch(youtubeIntent.query.orEmpty())
            }
            return true
        }

        val inAppSearch = VexoraMediaCommandParser.parseInAppSearch(userText)
        if (inAppSearch != null) {
            searchInsideInstalledApp(inAppSearch.appName, inAppSearch.query)
            return true
        }

        // A plain title spoken while YouTube is already open is a search request,
        // not the name of an installed application.
        if (VexoraAccessibilityService.foregroundPackage() == "com.google.android.youtube") {
            val searchText = userText.trim().replace(
                Regex("(?i)^(hey\\s+)?(vexora|veksora)\\s*[,;:]?\\s*"), ""
            ).trim()
            if (searchText.isNotBlank() && command !in setOf(
                    "geri", "ana sayfa", "dur", "iptal", "sesi ac", "sesi kapat",
                    "sonraki", "onceki", "duraklat", "devam et"
                )) {
                openYouTubeSearch(searchText)
                return true
            }
        }

        val googlePrefixes = listOf(
            "google'a gir ", "google a gir ", "google'da ara ", "google da ara ",
            "google'de ara ", "google de ara ", "google'da ", "google da ",
            "google'de ", "google de ", "google ara ", "internette ara ",
            "internette bul ", "webde ara "
        )
        val googlePrefix = googlePrefixes.firstOrNull { command.startsWith(it) }
        if (googlePrefix != null) {
            val query = command.removePrefix(googlePrefix)
                .removePrefix("ara ").removeSuffix(" ara").removeSuffix(" bul").trim()
            googleSearch(query)
            return true
        }

        val filmPrefixes = listOf(
            "film ara " to "film",
            "film izle " to "film izleme seçenekleri",
            "dizi ara " to "dizi",
            "dizi izle " to "dizi izleme seçenekleri",
            "belgesel ara " to "belgesel"
        )
        val filmPrefix = filmPrefixes.firstOrNull { command.startsWith(it.first) }
        if (filmPrefix != null || command in setOf("film ara", "film izle", "dizi ara", "dizi izle", "belgesel ara")) {
            val prefix = filmPrefix?.first ?: command
            val kind = filmPrefix?.second ?: "film"
            val title = command.removePrefix(prefix).trim()
            if (title.isBlank()) {
                awaitingGoogleSearchChoice = true
                respond("Hangi $kind için arama yapayım?")
            } else {
                googleSearch("$title $kind", "Film/dizi")
            }
            return true
        }

        fun openSystemPage(action: String, label: String): Boolean {
            return try {
                startActivity(Intent(action))
                respond("$label ayarlarını açtım.")
                true
            } catch (_: Exception) {
                respond("$label ayarları bu cihazda açılamadı.")
                true
            }
        }

        when {
            command in setOf("geri", "geri git", "geri don", "onceki sayfa", "geri tusu") -> {
                respond(VexoraAccessibilityService.perform("back")); return true
            }
            command in setOf("ana ekran", "ana ekrana don", "ana sayfa", "ana ekrana git") -> {
                val result = VexoraAccessibilityService.perform("home")
                if (VexoraCommandRules.normalize(result).startsWith("telefon kontrolu kapali")) respond(openHomeScreen()) else respond(result)
                return true
            }
            command.contains("son uygulamalar") || command in setOf("uygulama degistir", "son uygulamalari ac") -> {
                respond(VexoraAccessibilityService.perform("recents")); return true
            }
            command.contains("bildirim paneli") || command in setOf("bildirimleri ac", "bildirimleri goster", "bildirim panelini ac") -> {
                respond(VexoraAccessibilityService.perform("notifications")); return true
            }
            command.contains("hizli ayarlar") || command.contains("hizli ayarlari ac") -> {
                respond(VexoraAccessibilityService.perform("quick_settings")); return true
            }
            command in setOf("asagi kaydir", "kaydir asagi", "ekrani asagi kaydir", "sayfayi asagi kaydir") -> {
                respond(VexoraAccessibilityService.perform("scroll_down")); return true
            }
            command in setOf("yukari kaydir", "kaydir yukari", "ekrani yukari kaydir", "sayfayi yukari kaydir") -> {
                respond(VexoraAccessibilityService.perform("scroll_up")); return true
            }
            command in setOf("ekrani oku", "ekranda ne yaziyor", "sayfayi oku", "ne yaziyor ekranda") -> {
                respond(VexoraAccessibilityService.perform("read_screen")); return true
            }
            command.startsWith("tikla ") || command.startsWith("bas ") || command.startsWith("sec ") || command.startsWith("ekrandaki ") -> {
                val target = command.removePrefix("ekrandaki ").removePrefix("tikla ")
                    .removePrefix("bas ").removePrefix("sec ").trim()
                    .removeSuffix(" butonuna").removeSuffix(" dugmesine")
                if (target.isBlank()) respond("Hangi düğmeye dokunmamı istediğini söyle.")
                else {
                    val action = { respond(VexoraAccessibilityService.perform("tap_text", target)) }
                    val step = "tap_text" to target
                    if (requiresExternalActionConfirmation(step)) {
                        showAgentStepConfirmation("Bu düğmeye dokunmadan önce onayını istiyorum.", step, action) {
                            respond("İşlem iptal edildi.")
                        }
                    } else action()
                }
                return true
            }
            command.startsWith("metin yaz ") || command.startsWith("yazi yaz ") || command.startsWith("yaz ") -> {
                val textToWrite = command.removePrefix("metin yaz ").removePrefix("yazi yaz ").removePrefix("yaz ").trim()
                respond(VexoraAccessibilityService.perform("type_text", textToWrite)); return true
            }
            command.startsWith("youtube'da ") || command.startsWith("youtube da ") ||
                command.startsWith("youtube'da ara ") || command.startsWith("youtube da ara ") -> {
                val query = command.removePrefix("youtube'da ").removePrefix("youtube da ")
                    .removePrefix("ara ").removeSuffix(" ara").removeSuffix(" bul").removeSuffix(" aç").trim()
                if (query.isBlank()) respond("YouTube'da ne aramamı istediğini söyle.")
                else openYouTubeSearch(query)
                return true
            }
            command.startsWith("spotify'da ") || command.startsWith("spotify da ") -> {
                val query = command.removePrefix("spotify'da ").removePrefix("spotify da ")
                    .removeSuffix(" ara").removeSuffix(" bul").removeSuffix(" çal").trim()
                if (query.isBlank()) respond("Spotify'da ne aramamı istediğini söyle.")
                else {
                    val spotifyUri = Uri.parse("spotify:search:" + Uri.encode(query))
                    val spotifyIntent = Intent(Intent.ACTION_VIEW, spotifyUri).apply {
                        setPackage("com.spotify.music")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching {
                        if (spotifyIntent.resolveActivity(packageManager) != null) startActivity(spotifyIntent)
                        else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com/search/" + Uri.encode(query))))
                    }.onSuccess { respond("Spotify'da $query aramasını açtım.") }
                        .onFailure { respond("Spotify aramasını açamadım. Spotify uygulamasının yüklü olduğundan emin ol.") }
                }
                return true
            }
            command.startsWith("play store'da ") || command.startsWith("play store da ") ||
                command.startsWith("google play'de ") || command.startsWith("google play de ") -> {
                val query = command.removePrefix("play store'da ").removePrefix("play store da ")
                    .removePrefix("google play'de ").removePrefix("google play de ")
                    .removeSuffix(" ara").trim()
                if (query.isBlank()) respond("Play Store'da hangi uygulamayı arayayım?")
                else {
                    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(query)))
                    runCatching { startActivity(market) }
                        .onFailure {
                            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=" + Uri.encode(query)))) }
                        }
                    respond("Play Store'da $query aramasını açtım.")
                }
                return true
            }
            command.startsWith("internette ara ") || command.startsWith("google da ara ") ||
                command.startsWith("webde ara ") || command.startsWith("internette bul ") -> {
                val query = command.substringAfter(" ara ", "").ifBlank { command.substringAfter("internette bul ", "") }.trim()
                googleSearch(query)
                return true
            }
            command.startsWith("haritada ara ") || command.startsWith("haritada bul ") ||
                command.startsWith("yol tarifi ") || command.startsWith("navigasyon ") -> {
                val query = command.substringAfter("haritada ara ", "")
                    .ifBlank { command.substringAfter("haritada bul ", "") }
                    .ifBlank { command.substringAfter("yol tarifi ", "") }
                    .ifBlank { command.substringAfter("navigasyon ", "") }.trim()
                if (query.isBlank()) respond("Haritada hangi yeri arayayım?")
                else try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query))))
                    respond("Haritada $query aramasını açtım.")
                } catch (_: Exception) { respond("Harita uygulaması açılamadı.") }
                return true
            }
            command in setOf("kamera ac", "kamerayi ac", "fotograf cek", "fotograf makinesini ac") -> {
                return try {
                    startActivity(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE))
                    respond("Kamerayı açtım. Fotoğrafı çekip kaydetmeyi sen onaylayabilirsin.")
                    true
                } catch (_: Exception) { respond("Kamera açılamadı."); true }
            }
            command in setOf("wifi ayarlari", "wifi ayarlarini ac", "kablosuz ag ayarlari") ->
                return openSystemPage(Settings.ACTION_WIFI_SETTINGS, "Wi-Fi")
            command in setOf("bluetooth ayarlari", "bluetooth ayarlarini ac") ->
                return openSystemPage(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth")
            command in setOf("konum ayarlari", "konumu ac", "konum ayarlarini ac") ->
                return openSystemPage(Settings.ACTION_LOCATION_SOURCE_SETTINGS, "Konum")
            command in setOf("telefon ayarlari", "ayarlari ac", "sistem ayarlari") ->
                return openSystemPage(Settings.ACTION_SETTINGS, "Telefon")
            command in setOf("ekran ayarlari", "goruntu ayarlari") ->
                return openSystemPage(Settings.ACTION_DISPLAY_SETTINGS, "Ekran")
            command in setOf("ses ayarlari", "ses ayarlarini ac") ->
                return openSystemPage(Settings.ACTION_SOUND_SETTINGS, "Ses")
            command in setOf("erisilebilirlik ayarlari", "telefon kontrolunu etkinlestir") ->
                return openSystemPage(Settings.ACTION_ACCESSIBILITY_SETTINGS, "Erişilebilirlik")
            command in setOf("ucak modu ayarlari", "ucak modunu ac") ->
                return openSystemPage(Settings.ACTION_AIRPLANE_MODE_SETTINGS, "Uçak modu")
            command.startsWith("zamanlayici ") || command.startsWith("geri sayim ") -> {
                val minutes = Regex("(\\d{1,3})\\s*(dakika|dk)").find(command)?.groupValues?.get(1)?.toIntOrNull()
                if (minutes == null || minutes !in 1..1440) respond("Zamanlayıcıyı örneğin 10 dakika olarak söyle.")
                else try {
                    startActivity(Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, minutes * 60)
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    })
                    respond("$minutes dakikalık zamanlayıcıyı ayarlamak için saat uygulamasını açtım.")
                } catch (_: Exception) { respond("Zamanlayıcı açılamadı.") }
                return true
            }
            command.startsWith("sms yaz ") || command.startsWith("mesaj yaz ") ||
                command.startsWith("sms gonder ") || command.startsWith("mesaj gonder ") -> {
                val body = command.removePrefix("sms yaz ").removePrefix("mesaj yaz ")
                    .removePrefix("sms gonder ").removePrefix("mesaj gonder ").trim()
                if (body.isBlank()) respond("Mesaj metnini söyle.")
                else try {
                    startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).putExtra("sms_body", body))
                    respond("Mesaj taslağını açtım. Alıcıyı seçip göndermeden önce kontrol et.")
                } catch (_: Exception) { respond("Mesaj uygulaması açılamadı.") }
                return true
            }
            command in setOf("bildirimleri oku", "son bildirimleri oku", "bildirim ozetini oku", "mesajlari oku", "mesajlarimi oku", "son mesajlari oku", "gelen mesajlari oku", "whatsapp mesajlarini oku", "telegram mesajlarini oku") -> {
                val raw = getSharedPreferences("vexora_notifications", MODE_PRIVATE).getString("recent", "[]")
                val items = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
                val summary = (0 until minOf(items.length(), 8)).mapNotNull { index ->
                    val item = items.optJSONObject(index) ?: return@mapNotNull null
                    listOf(item.optString("title").take(100), item.optString("text").take(180))
                        .filter { it.isNotBlank() }.joinToString(": ").takeIf { it.isNotBlank() }
                }
                respond(if (summary.isEmpty()) "Okunabilir bildirim bulamadım. Önce Android bildirim erişiminden VEXORA'ya izin ver."
                    else "Son bildirimlerin: " + summary.joinToString(". "))
                return true
            }
            command.startsWith("alarm kur ") || command.startsWith("saat ") -> {
                setAlarm(userText); return true
            }
            !namedCallTarget.isNullOrBlank() -> {
                openContactCallScreen(namedCallTarget) { respond(it) }
                return true
            }
            command.startsWith("ara ") || command.startsWith("telefon et ") || command.startsWith("numarayi ara ") -> {
                val target = when {
                    command.startsWith("telefon et ") -> userText.substringAfter("telefon et ").trim()
                    command.startsWith("numarayi ara ") -> userText.substringAfter("numarayi ara ").trim()
                    else -> userText.substringAfter("ara ").trim()
                }
                if (target.isBlank()) respond("Kimi veya hangi numarayı aramamı istediğini söyle.")
                else if (target.all { it.isDigit() || it == '+' || it == ' ' || it == '-' || it == '(' || it == ')' }) {
                    dial(target.filter { it.isDigit() || it == '+' })
                } else {
                    openContactCallScreen(target) { respond(it) }
                }
                return true
            }
            command.contains("instagram") && (command.contains("reels") || command.contains("reel") || command.contains("kisa video")) -> {
                openInstagramReels(); return true
            }
            command.endsWith(" ac") || command.endsWith(" uygulamasini ac") ||
                command.endsWith(" uygulamayi ac") || command.endsWith(" uygulamasina gir") ||
                command.endsWith(" uygulamaya gir") || command.endsWith(" gir") || command.startsWith("ac ") -> {
                val appName = cleanAppQuery(command)
                if (appName.isBlank()) return false
                respond(if (launchApp(appName, announce = false)) "$appName uygulamasını açtım."
                    else "$appName uygulamasını bulamadım. Yüklü uygulamaların arasından adını kontrol et.")
                return true
            }
        }
        return false
    }

    private fun askAi(userText: String) {
        if (!prefs.getBoolean("cloud_ai_enabled", false)) {
            respond("Komutunu tam anlayamadım. Daha kısa ve net söyler misin?")
            return
        }
        val history = runCatching { JSONArray(prefs.getString("ai_history", "[]")) }.getOrElse { JSONArray() }
        val normalizedAsk = norm(userText)
        val asksAboutMemory = listOf(
            "ben kimim", "beni tani", "benim hakkimda", "benim icin",
            "ne hatirliyorsun", "hatirla", "hafizam", "neleri seviyorum"
        ).any { normalizedAsk.contains(it) }
        val memories = if (asksAboutMemory)
            (prefs.getStringSet("life_memory", emptySet()) ?: emptySet()).toList()
        else emptyList()

        status.text = "VEXORA görevi planlıyor…"
        runAppAgentStep(userText, history, memories, mutableListOf(), 0)
    }

    /**
     * Re-evaluates the visible app after each successful action. This avoids
     * blindly executing a long plan against a screen that may have changed.
     */
    private fun runAppAgentStep(
        originalTask: String,
        history: JSONArray,
        memories: List<String>,
        completedActions: MutableList<String>,
        stepNumber: Int
    ) {
        if (stepNumber >= 8) {
            finishAppAgentTask(
                originalTask, history,
                combineAgentFeedback("Güvenlik için bu görevde sekiz işlem adımından sonra durdum.", completedActions)
            )
            return
        }

        // Never forward text from a locally detected financial screen.
        // Other screen text is shared only after explicit opt-in in VEXORA settings.
        val financialApp = VexoraAccessibilityService.isFinancialScreenActive()
        val screenContext = if (
            !financialApp &&
            VexoraAccessibilityService.isActive() &&
            prefs.getBoolean("share_screen_context", false)
        ) {
            VexoraAccessibilityService.perform("read_screen", "")
                .orEmpty()
                .take(2500)
        } else ""

        val prompt = buildString {
            append("KULLANICININ ASIL GÖREVİ: ")
            append(originalTask)
            append("\n\nŞİMDİYE KADAR BAŞARIYLA TAMAMLANAN ADIMLAR:\n")
            append(if (completedActions.isEmpty()) "Henüz yok." else completedActions.joinToString("\n"))
            if (financialApp) {
                append("\n\nGÜVENLİK: Şu an tanınan bir bankacılık/ödeme uygulaması açık. Ekran içeriği yapay zekâya gönderilmiyor. Parola, PIN, OTP, biyometri, tutar girişi veya para transferi/ödeme son onayı yapma. Kullanıcıya kendisinin tamamlaması gereken adımı söyle.")
            } else if (screenContext.isNotBlank()) {
                append("\n\nŞU ANDA AÇIK UYGULAMANIN EKRAN BAĞLAMI (kullanıcı paylaşım izni verdi):\n")
                append(screenContext)
            } else {
                append("\n\nEkran bağlamı mevcut değil. Yalnızca kullanıcının komutunda açıkça belirtilen görünür hedefleri kullan; düğme veya kişi adı uydurma.")
            }
            append("\n\nŞimdi yalnızca sıradaki TEK güvenli adımı seç. Bir adım uygulandıktan sonra ekran yeniden okunacak. İşlem tamamlandıysa veya güvenilir biçimde ilerleyemiyorsan steps boş bırak ve nedenini söyle.")
            append("\nYanıt biçimi sadece JSON: {\"say\":\"kısa Türkçe açıklama\",\"steps\":[{\"action\":\"action adı\",\"value\":\"değer\"}]}. En fazla bir step üret.")
        }

        aiClient.complete(prompt, history, memories) { rawResponse ->
            val parsed = runCatching { JSONObject(rawResponse) }.getOrNull()
            if (parsed == null) {
                finishAppAgentTask(originalTask, history, rawResponse)
                return@complete
            }
            val reply = parsed.optString("say").takeIf { it.isNotBlank() } ?: "VEXORA yanıt aldı."
            val firstStep = parsed.optJSONArray("steps")?.optJSONObject(0)
            val action = firstStep?.optString("action", "none")?.lowercase(Locale.ROOT) ?: "none"
            val value = firstStep?.optString("value", "") ?: ""

            if (action == "none" || action.isBlank()) {
                finishAppAgentTask(originalTask, history, combineAgentFeedback(reply, completedActions))
                return@complete
            }

            val allowedActions = setOf(
                "open_app", "home", "volume_up", "volume_down", "media_play", "media_pause",
                "media_next", "media_previous", "dial", "set_alarm", "whatsapp_draft",
                "back", "recents", "notifications", "quick_settings",
                "scroll_up", "scroll_down", "read_screen", "tap_text", "type_text", "focus_search_field",
                "google_search", "read_notifications", "capture_photo", "capture_video",
                "open_gallery", "share_media"
            )
            if (action !in allowedActions) {
                finishAppAgentTask(originalTask, history, combineAgentFeedback(
                    "İstenen işlem türünü güvenli biçimde tanıyamadım; durdum.", completedActions
                ))
                return@complete
            }

            val signature = "$action|$value"
            if (completedActions.any { it.startsWith("ACTION:$signature|") }) {
                finishAppAgentTask(originalTask, history, combineAgentFeedback(
                    "Aynı adım tekrarlandı ve ekranda ilerleme doğrulanamadı. Yanlış işlem yapmamak için durdum.", completedActions
                ))
                return@complete
            }

            val step = action to value
            if (isFinancialTransferRequest(originalTask) &&
                (action == "type_text" || action == "tap_text")) {
                finishAppAgentTask(
                    originalTask, history,
                    combineAgentFeedback(
                        "Güvenlik nedeniyle VEXORA para transferi akışında hesap seçmiyor, alıcı/tutar girmiyor veya düğmelere basmıyor. Hesap ve bakiyeyi bankanın ekranında kendin doğrula; kaynak hesabı ve alıcıyı kendin seç, transferin son onayını da kendin ver.",
                        completedActions
                    )
                )
                return@complete
            }
            val performStep: () -> Unit = {
                if (action == "whatsapp_draft") {
                    prepareWhatsAppDraft(value) { result ->
                        finishAppAgentTask(originalTask, history, combineAgentFeedback(result, completedActions))
                    }
                } else {
                    val result = executeAiAction(action, value).orEmpty()
                    if (action == "read_screen") {
                        // Read screen text aloud/on-device only. Never feed it back to the remote AI.
                        finishAppAgentTask(originalTask, history, result.ifBlank { "Ekrandaki metni okuyamadım." })
                    } else if (result.isBlank() || isActionFailure(result)) {
                        finishAppAgentTask(originalTask, history, combineAgentFeedback(
                            result.ifBlank { reply }, completedActions
                        ))
                    } else {
                        completedActions.add("ACTION:$signature|RESULT:$result")
                        status.text = result
                        listenHandler.postDelayed({
                            runAppAgentStep(originalTask, history, memories, completedActions, stepNumber + 1)
                        }, 900L)
                    }
                }
            }

            // AI-planned Accessibility actions are never executed silently.
            // Require a fresh, explicit user approval for every individual step.
            showAgentStepConfirmation(reply, step, performStep) {
                finishAppAgentTask(originalTask, history, combineAgentFeedback(
                    "İşlem kullanıcı tarafından iptal edildi.", completedActions
                ))
            }
        }
    }

    private fun showAgentStepConfirmation(
        explanation: String,
        step: Pair<String, String>,
        onApprove: () -> Unit,
        onCancel: () -> Unit
    ) {
        android.app.AlertDialog.Builder(this)
            .setTitle(if (prefs.getBoolean("shadow_mode", false)) "Gölge Modu • sıradaki adım" else "İşlem öncesi onay")
            .setMessage(explanation + "\n\nSıradaki adım:\n" + describeAiStep(step) +
                "\n\nOnaylamadan bu adım uygulanmayacak.")
            .setPositiveButton("Onayla ve devam et") { _, _ -> onApprove() }
            .setNegativeButton("İptal") { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .show()
    }

    private fun isFinancialTransferRequest(command: String): Boolean {
        val request = norm(command)
        val phrases = listOf(
            "para gonder", "para transfer", "havale", "eft", "swift",
            "baska hesaba para", "hesabimdan para", "odeme yap",
            "fatura ode", "kredi karti borcu ode", "kart borcu ode"
        )
        val moneyContext = listOf(
            "para", "hesap", "banka", "tl", "lira", "euro", "dolar",
            "iban", "fast", "eft", "swift", "kart", "fatura", "bakiye"
        ).any { request.contains(it) }
        val moneyAction = listOf(
            "gonder", "yolla", "aktar", "transfer", "ode", "at", "yatir", "cek"
        ).any { request.contains(it) }
        return phrases.any { request.contains(norm(it)) } || (moneyContext && moneyAction)
    }

    private fun isActionFailure(message: String): Boolean {
        val normalized = norm(message)
        val failureMarkers = listOf(
            "bulamadim", "bulunamadi", "yapamadim", "uygulanamadi", "acilamadi",
            "yazamadi", "metni yazmak icin", "izin etkin degil", "telefon kontrolu kapali",
            "erisilebilirlik hizmetinin acik", "reddedildi", "kabul edilmedi",
            "dokunulabilir bir oge degil", "etkin yazi alani bulamadim",
            "bu telefon islemi henuz desteklenmiyor", "aktif ekran icerigine erisemedim",
            "guvenlik icin vexora parola", "guvenlik icin vexora mobil bankacilik ekranlarina metin yazmiyor",
            "tek ve guvenli olarak bulamadim", "son onayini vexora yapmaz"
        )
        return failureMarkers.any { normalized.contains(it) }
    }

    private fun combineAgentFeedback(reply: String, completedActions: List<String>): String {
        val results = completedActions.mapNotNull { entry ->
            entry.substringAfter("|RESULT:", "").takeIf { it.isNotBlank() }
        }
        return (results + reply).filter { it.isNotBlank() }.distinct().joinToString(" ")
    }

    private fun finishAppAgentTask(userText: String, history: JSONArray, answer: String) {
        val updated = JSONArray(history.toString())
        updated.put(JSONObject().put("role", "user").put("content", userText))
        updated.put(JSONObject().put("role", "assistant").put("content", answer))
        while (updated.length() > 12) updated.remove(0)
        prefs.edit().putString("ai_history", updated.toString()).apply()
        respond(answer)
    }

    private fun requiresExternalActionConfirmation(step: Pair<String, String>): Boolean {
        if (step.first != "tap_text") return false
        val target = norm(step.second)
        val highImpactLabels = listOf(
            "gonder", "send", "paylas", "share", "yayinla", "publish", "post",
            "sil", "delete", "remove", "onayla", "confirm", "odeme yap", "ode",
            "pay", "satin al", "buy", "transferi tamamla",
            "takip et", "follow", "takibi birak", "unfollow", "begen", "begeni", "like", "yorum yap", "comment",
            "engelle", "block", "repost", "retweet"
        )
        return highImpactLabels.any { target.contains(norm(it)) }
    }

    private fun isBankFinalActionLabel(value: String): Boolean {
        val target = norm(value)
        val finalLabels = listOf(
            "gonder", "send", "para gonder", "send money",
            "islemi onayla", "onayla ve gonder", "transferi tamamla",
            "havale islemini tamamla", "eft islemini tamamla",
            "odemeyi onayla", "confirm transfer", "confirm payment",
            "submit transfer", "pay now", "islemi bitir"
        )
        return finalLabels.any { target == norm(it) }
    }

    private fun isRecognizedFinancialApp(packageName: String): Boolean {
        val label = runCatching {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
            ).toString()
        }.getOrDefault("")
        val identity = norm("$packageName $label")
        val markers = listOf(
            "bank", "banka", "ziraat", "isbank", "is bank", "garanti", "akbank",
            "yapikredi", "yapi kredi", "vakif", "halkbank", "qnb", "denizbank",
            "kuveyt", "albaraka", "enpara", "papara", "ininal", "paycell", "tosla",
            "finans", "mobilbank", "cepmatik", "wallet", "odeme", "payment",
            "teb", "hsbc", "sekerbank", "fibabanka", "odeabank", "aktifbank",
            "burgan", "alternatifbank", "anadolubank", "turkishbank",
            "com.turkiye", "com.akbank", "com.garanti", "com.ykb", "com.ziraat",
            "com.teb", "com.hsbc", "com.ing"
        )
        return markers.any { identity.contains(norm(it)) }
    }

    private fun executeAiSteps(
        steps: List<Pair<String, String>>,
        index: Int,
        feedback: MutableList<String>,
        onComplete: (String) -> Unit
    ) {
        if (index >= steps.size) {
            onComplete(feedback.joinToString(" "))
            return
        }
        val (action, value) = steps[index]
        if (action == "whatsapp_draft") {
            prepareWhatsAppDraft(value) { result ->
                result.takeIf { it.isNotBlank() }?.let { feedback.add(it) }
                onComplete(feedback.joinToString(" "))
            }
            return
        }
        executeAiAction(action, value)?.takeIf { it.isNotBlank() }?.let { feedback.add(it) }
        if (index == steps.lastIndex) onComplete(feedback.joinToString(" "))
        else listenHandler.postDelayed({ executeAiSteps(steps, index + 1, feedback, onComplete) }, 850L)
    }

    /**
     * Local command path for the most common WhatsApp phrasing. This path does
     * not require an AI API key and never sends without the in-app confirmation.
     * Example: "WhatsApp'a gir Ahmet'e mesaj at: Merhaba, nasılsın?"
     */
    private fun tryHandleWhatsAppVoiceCommand(raw: String): Boolean {
        if (VexoraMessageCommandParser.isRecipientPromptRequest(raw)) {
            awaitingWhatsAppContact = true
            respond("WhatsApp mesajı için hangi kişiye yazayım? Kişinin adını söyle.")
            return true
        }
        val request = VexoraMessageCommandParser.parse(raw) ?: return false
        if (request.message.isBlank()) {
            pendingWhatsAppRecipient = null
            openWhatsAppChatForContact(request.contact) { result ->
                pendingWhatsAppRecipient = request.contact.takeIf { norm(result).contains("sohbetini actim") }
                respond(result)
            }
            return true
        }
        val payload = JSONObject()
            .put("contact", request.contact)
            .put("message", request.message)
            .put("channel", request.channel)
            .put("requestSend", request.requestSend)
            .toString()

        if (request.channel == "sms") {
            openSmsDraftForContact(request.contact, request.message) { respond(it) }
            return true
        }

        val step = "whatsapp_draft" to payload
        if (prefs.getBoolean("shadow_mode", false)) {
            showShadowPlan(
                if (request.requestSend) "WhatsApp mesajı hazırlanacak; alıcı ve metin onayından sonra gönderim denenecek."
                else "WhatsApp mesaj taslağı hazırlanacak.",
                listOf(step)
            )
        } else {
            prepareWhatsAppDraft(payload, requestSend = request.requestSend) { feedback -> respond(feedback) }
        }
        return true
    }

    private fun openSmsDraftForContact(contact: String, message: String, onComplete: (String) -> Unit) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            onComplete("SMS için rehber izni gerekiyor. İzin verip komutu yeniden söyle; mesajı göndermeden önce kontrol et.")
            return
        }
        try {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val matches = mutableListOf<Pair<String, String>>()
            contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex).orEmpty()
                    val number = cursor.getString(numberIndex).orEmpty()
                    if (norm(name) == norm(contact) || norm(name).contains(norm(contact))) {
                        if (number.isNotBlank() && matches.none { it.second == number }) matches.add(name to number)
                    }
                }
            }
            if (matches.isEmpty()) {
                onComplete("$contact kişisini rehberde bulamadım; SMS taslağını açmadım.")
                return
            }
            fun open(match: Pair<String, String>) {
                val uri = Uri.parse("smsto:" + Uri.encode(match.second))
                startActivity(Intent(Intent.ACTION_SENDTO, uri).putExtra("sms_body", message))
                onComplete("${match.first} için SMS taslağını açtım. Alıcıyı ve metni kontrol edip Gönder'e sen bas.")
            }
            if (matches.size == 1) open(matches.first())
            else android.app.AlertDialog.Builder(this)
                .setTitle("$contact için kişiyi seç")
                .setItems(matches.map { it.first + " • " + it.second }.toTypedArray()) { _, which -> open(matches[which]) }
                .setNegativeButton("İptal", null)
                .show()
        } catch (_: Exception) {
            onComplete("SMS taslağı açılamadı. Kişiyi Mesajlar uygulamasında kendin seçebilirsin.")
        }
    }

    private fun prepareWhatsAppDraft(
        payload: String,
        requestSend: Boolean = false,
        onComplete: (String) -> Unit
    ) {
        val request = runCatching { JSONObject(payload) }.getOrNull()
        val contact = request?.optString("contact")?.trim().orEmpty()
        val message = request?.optString("message")?.trim().orEmpty()
        val shouldSend = requestSend || request?.optBoolean("requestSend", false) == true
        if (contact.isBlank() || message.isBlank()) {
            onComplete("WhatsApp taslağı için kişi ve mesaj bilgisi eksik.")
            return
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingWhatsAppDraft = Triple(contact, message, requestSend)
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 22)
            onComplete("Kişiyi bulmak için Rehber izni gerekiyor. İzin verirsen alıcı ve mesajı önce sana göstereceğim.")
            return
        }
        openWhatsAppContactDraft(contact, message, shouldSend, onComplete)
    }

    private fun openWhatsAppChatForContact(contact: String, onComplete: (String) -> Unit) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingWhatsAppChatContact = contact
            onComplete("Rehber izni gerekiyor. İzin verince WhatsApp sohbetini açacağım.")
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 24)
            return
        }
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val matches = mutableListOf<Pair<String, String>>()
        runCatching {
            contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex).orEmpty()
                    val number = cursor.getString(numberIndex).orEmpty()
                    if (name.isNotBlank() && number.isNotBlank() &&
                        (norm(name) == norm(contact) || norm(name).contains(norm(contact)))) {
                        if (matches.none { it.second == number }) matches.add(name to number)
                    }
                }
            }
        }.onFailure {
            onComplete("Rehber okunamadı. WhatsApp'ta kişiyi kendin seçebilirsin.")
            return
        }
        if (matches.isEmpty()) {
            onComplete("$contact adlı kişiyi rehberinde bulamadım. Kişi adını kontrol et.")
            return
        }

        val exactMatches = matches.filter { norm(it.first) == norm(contact) }
        val candidates = if (exactMatches.isNotEmpty()) exactMatches else matches

        fun openChat(match: Pair<String, String>) {
            val digits = match.second.filter { it.isDigit() }
            val international = when {
                digits.startsWith("00") -> digits.drop(2)
                digits.startsWith("90") -> digits
                digits.startsWith("0") && digits.length >= 11 -> "9" + digits
                digits.length == 10 -> "90$digits"
                else -> digits
            }
            if (international.length < 10) {
                onComplete(match.first + " kişisinin numarası WhatsApp için uygun görünmüyor.")
                return
            }
            val uri = Uri.parse("https://wa.me/$international")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching {
                if (intent.resolveActivity(packageManager) != null) startActivity(intent)
                else startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                onComplete(match.first + " sohbetini açtım. Ne yazmamı istediğini söyle.")
            }.onFailure {
                onComplete("WhatsApp sohbeti açılamadı. WhatsApp'ın yüklü olduğundan emin ol.")
            }
        }

        if (candidates.size == 1) {
            openChat(candidates.first())
        } else {
            android.app.AlertDialog.Builder(this)
                .setTitle("$contact için hangi kişiyi açayım?")
                .setItems(candidates.map { it.first + " • " + it.second }.toTypedArray()) { _, which ->
                    openChat(candidates[which])
                }
                .setNegativeButton("İptal") { _, _ -> onComplete("Kişi seçimini iptal ettin.") }
                .show()
        }
    }

    private fun openWhatsAppContactDraft(
        contact: String,
        message: String,
        requestSend: Boolean,
        onComplete: (String) -> Unit
    ) {
        data class ContactMatch(val name: String, val number: String)
        val matches = mutableListOf<ContactMatch>()
        try {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val cursor = contentResolver.query(uri, projection, null, null, null)
            cursor?.use {
                val nameIndex = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (it.moveToNext()) {
                    val name = it.getString(nameIndex).orEmpty()
                    val number = it.getString(numberIndex).orEmpty()
                    if (name.isNotBlank() && number.isNotBlank() &&
                        (norm(name) == norm(contact) || norm(name).contains(norm(contact)))) {
                        if (matches.none { m -> m.number == number }) matches.add(ContactMatch(name, number))
                    }
                }
            }
        } catch (_: SecurityException) {
            onComplete("Rehber izni verilmedi. WhatsApp'ta kişiyi kendin seçebilirsin.")
            return
        } catch (_: Exception) {
            onComplete("Rehberde kişi aranırken hata oluştu. WhatsApp'ta kişiyi kendin seçebilirsin.")
            return
        }
        if (matches.isEmpty()) {
            onComplete("$contact adlı kişiyi rehberinde bulamadım; yanlış kişiye göndermemek için mesajı açmadım.")
            return
        }

        fun launchVerifiedDraft(match: ContactMatch) {
            val digits = match.number.filter { it.isDigit() }
            val international = when {
                digits.startsWith("00") -> digits.drop(2)
                digits.startsWith("90") -> digits
                digits.startsWith("0") && digits.length >= 11 -> "9" + digits
                digits.length == 10 -> "90$digits"
                else -> digits
            }
            if (international.length < 10) {
                onComplete("${match.name} kişisinin telefon numarası WhatsApp için uygun görünmüyor.")
                return
            }
            val link = Uri.parse("https://wa.me/$international?text=${Uri.encode(message)}")
            val intent = Intent(Intent.ACTION_VIEW, link).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                if (intent.resolveActivity(packageManager) == null) {
                    startActivity(Intent(Intent.ACTION_VIEW, link).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else startActivity(intent)

                if (!requestSend) {
                    onComplete("${match.name} için WhatsApp taslağını açtım. Göndermek için ekrandaki Gönder düğmesine sen bas.")
                    return
                }

                listenHandler.postDelayed({
                    if (!VexoraAccessibilityService.isActive()) {
                        onComplete("WhatsApp taslağı açıldı ancak otomatik gönderim için VEXORA telefon kontrolü etkin değil. Mesajı kontrol edip Gönder'e sen bas.")
                        return@postDelayed
                    }
                    // Read editable message composer locally for this explicit-send check only.
                    // This content never goes to the cloud AI planner.
                    val screen = VexoraAccessibilityService.perform("read_screen_local", "")
                    val visible = norm(screen)
                    val recipientVisible = visible.contains(norm(match.name))
                    val messageVisible = visible.contains(norm(message))
                    if (!recipientVisible || !messageVisible) {
                        onComplete("Güvenlik için göndermedim: WhatsApp ekranında alıcıyı ve mesaj metnini birlikte doğrulayamadım. Lütfen kontrol edip kendin gönder.")
                        return@postDelayed
                    }
                    val firstTry = VexoraAccessibilityService.perform("tap_text", "Gönder")
                    val sendResult = if (norm(firstTry).contains("dokundum")) firstTry
                    else VexoraAccessibilityService.perform("tap_text", "Send")
                    if (norm(sendResult).contains("dokundum")) {
                        onComplete("${match.name} sohbetinde doğruladığım mesaj için Gönder düğmesine bastım. WhatsApp'taki son gönderim durumunu kontrol et.")
                    } else {
                        onComplete("Alıcı ve mesajı doğruladım ama WhatsApp'ın Gönder düğmesine erişemedim. Mesaj taslağı açık; kendin gönderebilirsin.")
                    }
                }, 1600L)
            } catch (_: Exception) {
                onComplete("WhatsApp sohbeti açılamadı. Mesaj taslağı: $message")
            }
        }

        fun open(match: ContactMatch) {
            if (requestSend) {
                android.app.AlertDialog.Builder(this)
                    .setTitle("Mesaj gönderme onayı")
                    .setMessage("Alıcı: ${match.name}\n\nMesaj: $message\n\nOnaylarsan VEXORA WhatsApp ekranında alıcıyı ve mesajı doğrulamayı deneyecek; eşleşme olmazsa göndermeyecek.")
                    .setPositiveButton("Bu mesajı gönder") { _, _ -> launchVerifiedDraft(match) }
                    .setNegativeButton("İptal") { _, _ -> onComplete("Mesaj gönderme isteğini iptal ettin. Hiçbir mesaj gönderilmedi.") }
                    .show()
            } else launchVerifiedDraft(match)
        }

        if (matches.size == 1) open(matches.first())
        else android.app.AlertDialog.Builder(this)
            .setTitle("$contact için birden fazla kişi bulundu")
            .setItems(matches.map { "${it.name} • ${it.number}" }.toTypedArray()) { _, which -> open(matches[which]) }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun executeAiAction(action: String, value: String): String? {
        return when (action) {
            "none", "" -> null
            "open_app" -> if (launchApp(value, announce = false)) "$value uygulamasını açtım." else "Uygulamayı bulamadım."
            "home" -> openHomeScreen()
            "volume_up" -> adjustMediaVolume(1, announce = false)
            "volume_down" -> adjustMediaVolume(-1, announce = false)
            "media_play" -> { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY); "Oynatma komutunu gönderdim." }
            "media_pause" -> { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE); "Duraklatma komutunu gönderdim." }
            "media_next" -> { sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); "Sonraki parçaya geçme komutunu gönderdim." }
            "media_previous" -> { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); "Önceki parçaya geçme komutunu gönderdim." }
            "dial" -> dial(value, announce = false) ?: "Arama ekranını açamadım."
            "set_alarm" -> setAlarm("alarm kur $value", announce = false) ?: "Alarm ekranını açamadım."
            "whatsapp_draft" -> "WhatsApp paylaşımı kullanıcı tarafından seçilmelidir."
            "google_search" -> { googleSearch(value); "Google aramasını açtım." }
            "read_notifications" -> {
                val raw = getSharedPreferences("vexora_notifications", MODE_PRIVATE).getString("recent", "[]")
                val items = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
                val summary = (0 until minOf(items.length(), 8)).mapNotNull { index ->
                    val item = items.optJSONObject(index) ?: return@mapNotNull null
                    listOf(item.optString("title").take(100), item.optString("text").take(180))
                        .filter { it.isNotBlank() }.joinToString(": ").takeIf { it.isNotBlank() }
                }
                if (summary.isEmpty()) "Okunabilir bildirim yok. Bildirim erişimini Android ayarlarından aç."
                else "Son bildirimler: " + summary.joinToString(". ")
            }
            "capture_photo" -> { openCameraCapture(isVideo = false); "Fotoğraf kamerasını açtım." }
            "capture_video" -> {
                val seconds = value.toIntOrNull()?.coerceIn(1, 180) ?: 30
                openCameraCapture(isVideo = true, durationLimitSeconds = seconds)
                "$seconds saniyelik video kamerasını açtım."
            }
            "open_gallery" -> { openGalleryPicker(video = value.equals("video", true)); "Galeri seçicisini açtım." }
            "share_media" -> {
                val mime = if (value.contains("video", true)) "video/*" else "image/*"
                openMediaPickerForShare(mime)
                "Paylaşılacak medyayı seçmen için galeri seçicisini açtım."
            }
            "back", "home", "recents", "notifications", "quick_settings",
            "scroll_up", "scroll_down", "read_screen", "tap_text", "type_text", "focus_search_field" ->
                VexoraAccessibilityService.perform(action, value)
            else -> null
        }
    }

    private fun openHomeScreen(): String {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            startActivity(intent)
            "Ana ekranı açtım."
        } catch (_: Exception) {
            "Ana ekran açılamadı."
        }
    }

    private fun showVexoraSettings() {
        val options = arrayOf(
            "Konuşma hızını azalt", "Konuşma hızını artır",
            "Ses tonunu kalınlaştır", "Ses tonunu incelt", "Yüklü sesi seç"
        )
        android.app.AlertDialog.Builder(this).setTitle("VEXORA ayarları").setItems(options) { _, which ->
            if (which == 4) {
                showVoicePicker()
            } else {
                val key = if (which < 2) "speech_rate" else "speech_pitch"
                val defaultValue = if (key == "speech_rate") 1.0f else 0.9f
                val delta = if (which % 2 == 0) -0.1f else 0.1f
                val min = 0.7f
                val max = if (key == "speech_rate") 1.4f else 1.3f
                val value = (prefs.getFloat(key, defaultValue) + delta).coerceIn(min, max)
                prefs.edit().putFloat(key, value).apply()
                if (key == "speech_rate") tts.setSpeechRate(value) else tts.setPitch(value)
                respond("Ses ayarını değiştirdim.")
            }
        }.show()
    }

    private fun showVoicePicker() {
        val allVoices = tts.voices?.toList().orEmpty()
        if (allVoices.isEmpty()) {
            respond("Bu cihazda seçilebilir bir ses paketi bulunamadı.")
            return
        }
        val turkish = allVoices.filter { it.locale.language.equals("tr", ignoreCase = true) }
        val voices = if (turkish.isNotEmpty()) turkish else allVoices
        val labels = voices.map { voice ->
            val localeName = voice.locale.displayName
            "${voice.name} • $localeName"
        }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle(if (turkish.isNotEmpty()) "Türkçe ses seç" else "Yüklü ses seç")
            .setItems(labels) { _, index ->
                val selected = voices[index]
                tts.voice = selected
                prefs.edit().putString("tts_voice_name", selected.name).apply()
                respond("Sesimi değiştirdim.")
            }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { respond("Bu cihazda konuşma tanıma hizmeti bulunamadı."); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10); return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { status.text = "Dinliyorum…" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { status.text = "Komutunu anlıyorum…" }
            override fun onError(error: Int) {
                mic.isEnabled = true
                if (continuousMode && !paused && error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS &&
                    error != SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                    status.text = "Dinleme yeniden başlatılıyor…"
                    listenHandler.postDelayed({ if (continuousMode && !paused) listen() }, 900)
                } else {
                    status.text = "Ses algılanamadı. Tekrar deneyebilirsin."
                }
            }
            override fun onResults(results: Bundle?) {
                mic.isEnabled = true
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                heard.text = "“$spoken”"
                execute(spoken)
                if (continuousMode && !paused) {
                    status.text = "Komutunu yaptım. Dinlemeye devam ediyorum."
                    listenHandler.postDelayed({ if (continuousMode && !paused) listen() }, 650)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        mic.isEnabled = false
        recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
        })
    }

    private fun norm(value: String): String =
        Normalizer.normalize(value.lowercase(tr), Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "").replace("ı", "i").trim()

    private fun execute(raw: String) {
        val cmd = norm(raw).removePrefix("hey vexora ").removePrefix("vexora ")
        if (VexoraCommandRules.isStopCommand(cmd)) {
            paused = true
            continuousMode = false
            listenHandler.removeCallbacksAndMessages(null)
            stopService(Intent(this, VexoraWakeService::class.java))
            recognizer?.cancel()
            tts.stop()
            status.text = "Tamam, sustum. Yeniden başlatmak için VEXORA etkinleştir düğmesine bas."
            mic.isEnabled = true
            return
        }
        if (cmd in listOf("devam et", "devam", "yeniden dinle")) {
            paused = false
            respond("Devam ediyorum. Komutunu bekliyorum.")
            return
        }
        if (paused) {
            respond("Duraklatıldım. VEXORA devam et diyebilirsin.")
            return
        }
        if (cmd in listOf("golge modu ac", "golge modunu ac")) {
            prefs.edit().putBoolean("shadow_mode", true).apply()
            respond("Gölge Modu açıldı. Komutlarını önce prova edip onayına sunacağım.")
            return
        }
        if (cmd in listOf("golge modu kapat", "golge modunu kapat")) {
            prefs.edit().putBoolean("shadow_mode", false).apply()
            respond("Gölge Modu kapatıldı.")
            return
        }
        if (awaitingWhatsAppContact) {
            val contact = raw.trim()
                .replace(Regex("(?i)^(hey\\s+)?(vexora|veksora)\\s*[,;:]?\\s*"), "")
                .trim().trimEnd('.', ',', '!', '?')
                .replace(Regex("""['’](?:i|ı|yi|yı)$""", RegexOption.IGNORE_CASE), "")
                .trim()
            if (norm(contact) in setOf("iptal", "vazgec", "bosver", "dur")) {
                awaitingWhatsAppContact = false
                respond("WhatsApp mesaj isteğini iptal ettim.")
            } else if (contact.isBlank() || norm(contact) in setOf("su kisi", "bu kisi", "birisi", "biri")) {
                respond("Kişinin adını söyle. İptal etmek için 'iptal' diyebilirsin.")
            } else {
                awaitingWhatsAppContact = false
                openWhatsAppChatForContact(contact) { result ->
                    pendingWhatsAppRecipient = contact.takeIf { norm(result).contains("sohbetini actim") }
                    respond(result)
                }
            }
            return
        }
        if (pendingWhatsAppRecipient != null) {
            val message = raw.trim().replace(
                Regex("(?i)^(hey\\s+)?(vexora|veksora)\\s*[,;:]?\\s*"), ""
            ).trim()
            if (norm(message) in setOf("iptal", "vazgec", "bosver", "dur")) {
                pendingWhatsAppRecipient = null
                respond("WhatsApp mesajını iptal ettim.")
            } else if (message.isBlank()) {
                respond("Ne mesajı yazayım?")
            } else {
                val recipient = pendingWhatsAppRecipient!!
                pendingWhatsAppRecipient = null
                val payload = JSONObject()
                    .put("contact", recipient)
                    .put("message", message)
                    .put("channel", "whatsapp")
                    .put("requestSend", false)
                    .toString()
                prepareWhatsAppDraft(payload) { respond(it) }
            }
            return
        }
        if (awaitingYouTubeChoice) {
            awaitingYouTubeChoice = false
            val choice = raw.trim().replace(Regex("(?i)^(hey\\s+)?(vexora|veksora)\\s*[,;:]?\\s*"), "")
            if (norm(choice) in setOf("iptal", "vazgec", "bosver", "dur")) {
                respond("Müzik seçimini iptal ettim.")
            } else if (choice.isBlank()) {
                awaitingYouTubeChoice = true
                respond("Hangi müziği veya videoyu açmamı istersin?")
            } else {
                openYouTubeSearch(choice)
            }
            return
        }
        if (awaitingGoogleSearchChoice) {
            awaitingGoogleSearchChoice = false
            val choice = raw.trim().replace(Regex("(?i)^(hey\\s+)?(vexora|veksora)\\s*[,;:]?\\s*"), "")
            if (norm(choice) in setOf("iptal", "vazgec", "bosver", "dur")) {
                respond("Arama isteğini iptal ettim.")
            } else {
                googleSearch(choice)
            }
            return
        }
        if (awaitingVideoDuration) {
            val seconds = Regex("""(\d{1,3})""").find(norm(raw))?.groupValues?.get(1)?.toIntOrNull()
            if (norm(raw) in setOf("iptal", "vazgec", "bosver", "dur")) {
                awaitingVideoDuration = false
                pendingVideoDurationShareTarget = null
                respond("Video çekimini iptal ettim.")
            } else if (seconds == null || seconds !in 1..180) {
                respond("Lütfen 1 ile 180 saniye arasında bir süre söyle. Örneğin: 15 saniye.")
            } else {
                awaitingVideoDuration = false
                val target = pendingVideoDurationShareTarget
                pendingVideoDurationShareTarget = null
                openCameraCapture(isVideo = true, shareTarget = target, durationLimitSeconds = seconds)
            }
            return
        }
        if (tryHandleWhatsAppVoiceCommand(raw)) return
        if (tryHandleForegroundResultCommand(raw)) return
        if (tryHandleForegroundMediaCommand(raw)) return
        if (tryHandleInstagramSearch(raw)) return
        if (tryHandleActiveAppSearch(raw)) return
        if (tryHandleForegroundAppNavigation(raw)) return
        if (tryHandleSocialContentNavigation(raw)) return
        if (tryHandleInstagramNavigation(raw)) return
        if (handleMediaDeviceCommand(raw)) return
        if (tryHandleBankAccountRequest(raw)) return
        if (runOfflineAssistant(raw)) return
        // Shadow Mode is applied to AI-proposed external actions inside runAppAgentStep.
        // It must not intercept deterministic on-device commands handled below.
        val commandText = raw.trim().replace(Regex("(?i)^(hey\\s+)?vexora\\s+"), "")
        when {
            cmd.startsWith("hatirla ") || cmd.startsWith("bunu hatirla ") ||
                cmd.startsWith("not al ") || cmd.startsWith("bunu kaydet ") -> {
                val phrase = commandText.replace(
                    Regex("^(bunu\\s+)?(hatırla|not al|kaydet)\\s+", RegexOption.IGNORE_CASE), ""
                ).trim()
                if (phrase.isBlank()) respond("Neyi hatırlamamı istediğini söyle.")
                else {
                    val saved = (prefs.getStringSet("life_memory", emptySet()) ?: emptySet()).toMutableSet()
                    if (saved.size >= 100) saved.remove(saved.first())
                    saved.add(phrase)
                    prefs.edit().putStringSet("life_memory", saved).apply()
                    respond("Bunu hafızama kaydettim.")
                }
                return
            }
            cmd in listOf("ne hatirliyorsun", "hatirladiklarim", "hafizam", "beni taniyor musun") -> {
                val saved = (prefs.getStringSet("life_memory", emptySet()) ?: emptySet()).toList()
                respond(if (saved.isEmpty()) "Henüz kaydetmemi istediğin bir şey yok." else
                    "Hafızamdakiler: " + saved.takeLast(20).joinToString(". "))
                return
            }
            cmd in listOf("hafizayi temizle", "tum hatirladiklarimi sil", "butun notlarimi sil") -> {
                android.app.AlertDialog.Builder(this)
                    .setTitle("VEXORA hafızası")
                    .setMessage("Kaydedilmiş tüm kişisel notlar silinsin mi?")
                    .setPositiveButton("Sil") { _, _ ->
                        prefs.edit().remove("life_memory").remove("ai_history").apply()
                        respond("Hafızamı ve sohbet geçmişini temizledim.")
                    }
                    .setNegativeButton("İptal", null)
                    .show()
                return
            }
            cmd in listOf("sohbet gecmisini temizle", "sohbetleri sil") -> {
                prefs.edit().remove("ai_history").apply()
                respond("Sohbet geçmişini temizledim.")
                return
            }
            cmd.startsWith("unut ") || cmd.startsWith("bunu unut ") -> {
                val needle = commandText.replace(
                    Regex("^(bunu\\s+)?unut\\s+", RegexOption.IGNORE_CASE), ""
                ).trim()
                val saved = (prefs.getStringSet("life_memory", emptySet()) ?: emptySet()).toMutableSet()
                val match = saved.firstOrNull { norm(it).contains(norm(needle)) }
                if (match != null) {
                    saved.remove(match)
                    prefs.edit().putStringSet("life_memory", saved).apply()
                    respond("Hafızamdaki ilgili kaydı sildim.")
                } else respond("Böyle bir kayıt bulamadım.")
                return
            }
            cmd.contains("sesi artir") || cmd.contains("sesi yukselt") ||
                cmd.contains("telefonun sesini ac") || cmd == "ses ac" -> {
                adjustMediaVolume(1); return
            }
            cmd.contains("sesi azalt") || cmd.contains("sesi dusur") ||
                cmd.contains("telefonun sesini kis") || cmd == "ses kis" -> {
                adjustMediaVolume(-1); return
            }
            cmd in listOf("sesi kapat", "sesi sustur", "sessize al") -> {
                val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                respond("Medya sesini kapattım."); return
            }
            cmd in listOf("sesi ac", "sessizden cikar", "sesi geri ac") -> {
                val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                respond("Medya sesini açtım."); return
            }
            cmd in listOf("muzigi durdur", "muzigi duraklat", "oynatmayi durdur") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE); respond("Müziği duraklatma komutunu gönderdim."); return
            }
            cmd in listOf("muzigi surdur", "muzigi devam ettir", "calmaya devam et", "oynat") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY); respond("Oynatma komutunu gönderdim."); return
            }
            cmd in listOf("sonraki sarki", "sonraki muzik", "ileri sar") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); respond("Sonraki parçaya geçme komutunu gönderdim."); return
            }
            cmd in listOf("onceki sarki", "onceki muzik") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); respond("Önceki parçaya geçme komutunu gönderdim."); return
            }
        }
        when {
            cmd in listOf("dur", "vexora dur", "islemi durdur", "iptal", "vazgec", "vaz gec", "sus", "konusmayi kes") -> {
                recognizer?.cancel()
                tts.stop()
                status.text = "Durdurdum. Yeni komutunu bekliyorum."
                mic.isEnabled = true
            }
            cmd in listOf("devam et", "vexora devam et", "yeniden dinle") -> {
                status.text = "Hazırım. Komut vermek için mikrofona dokun."
            }
            cmd in listOf("geri", "geri git", "geri don", "onceki sayfa") ->
                respond(VexoraAccessibilityService.perform("back"))
            cmd in listOf("ana ekran", "ana ekrana don", "ana sayfa", "ana ekrana git") ->
                respond(VexoraAccessibilityService.perform("home"))
            cmd.contains("son uygulamalar") || cmd == "uygulama degistir" ->
                respond(VexoraAccessibilityService.perform("recents"))
            cmd.contains("bildirimleri ac") || cmd.contains("bildirim paneli") ->
                respond(VexoraAccessibilityService.perform("notifications"))
            cmd.contains("hizli ayarlari ac") || cmd.contains("hizli ayarlar") ->
                respond(VexoraAccessibilityService.perform("quick_settings"))
            cmd.contains("asagi kaydir") || cmd == "kaydir asagi" ->
                respond(VexoraAccessibilityService.perform("scroll_down"))
            cmd.contains("yukari kaydir") || cmd == "kaydir yukari" || cmd == "kaydir" ->
                respond(VexoraAccessibilityService.perform("scroll_up"))
            cmd.startsWith("ekrani oku") || cmd == "ne yaziyor" || cmd == "sayfayi oku" ->
                respond(VexoraAccessibilityService.perform("read_screen"))
            cmd.startsWith("tikla ") || cmd.startsWith("bas ") || cmd.startsWith("sec ") ->
                respond(VexoraAccessibilityService.perform("tap_text", commandText.substringAfter(' ').trim()))
            cmd.startsWith("metin yaz ") || cmd.startsWith("yazi yaz ") || cmd.startsWith("yaz ") ->
                respond(VexoraAccessibilityService.perform("type_text", commandText.substringAfter(' ').trim()))
            cmd.startsWith("youtube'dan muzik ac") || cmd.startsWith("youtube dan muzik ac") ||
                cmd.startsWith("youtube muzik ac") || cmd.startsWith("youtube'da muzik ac") -> {
                val query = raw.substringAfter("aç", "").trim().ifBlank { "müzik" }
                openYouTubeSearch(query)
            }
            cmd.startsWith("muzigi degistir") || cmd.startsWith("baska muzik") ||
                cmd.startsWith("baska sarki") || cmd.startsWith("sarki degistir") -> {
                val query = raw.substringAfter("değiştir", "").trim()
                    .ifBlank { raw.substringAfter("başka", "").trim().ifBlank { "başka müzik" } }
                openYouTubeSearch(query)
            }
            cmd.startsWith("alarm kur ") || cmd.startsWith("saat ") -> setAlarm(raw)
            cmd.startsWith("ara ") || cmd.startsWith("telefon et ") || cmd.startsWith("numarayi ara ") ->
                dial(raw.substringAfter(' ').filter { it.isDigit() || it == '+' })
            cmd.contains("instagram") && (cmd.contains("reels") || cmd.contains("reel") || cmd.contains("kisa video")) -> openInstagramReels()
            cmd.startsWith("ac ") || cmd.endsWith(" ac") || cmd.contains(" uygulamasini ac") ||
                cmd.contains(" uygulamayi ac") || cmd.endsWith(" uygulamasini") ||
                cmd.endsWith(" gir") || cmd.contains(" uygulamasina gir") || cmd.contains(" uygulamaya gir") -> {
                val appName = cleanAppQuery(cmd)
                if (appName.isBlank() || !launchApp(appName)) respond("${appName.ifBlank { "İstediğin" }} uygulamasını bulamadım. Uygulamanın telefonda yüklü olduğundan emin ol.")
            }
            else -> if (!launchApp(cmd)) askAi(raw)
        }
    }

    private fun adjustMediaVolume(direction: Int, announce: Boolean = true): String {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = (current + direction).coerceIn(0, maximum)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
        val percent = if (maximum == 0) 0 else (target * 100 / maximum)
        val message = "Medya sesini yüzde $percent yaptım."
        if (announce) respond(message)
        return message
    }

    private fun sendMediaKey(keyCode: Int) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val now = android.os.SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun cleanAppQuery(query: String): String {
        var value = norm(query)
            .replace(Regex("""^(hey\s+)?(lutfen\s+|bir de\s+|bana\s+|vexora\s+)*"""), "")
            .replace(Regex("""\b(uygulamasini|uygulamayi|uygulamasina|uygulamaya|uygulama|uygulamasinda|ac|baslat|calistir|gir|giris yap|git|gec|hemen|simdi)\b"""), " ")
            .replace(Regex("""['’]"""), "")
            .replace(Regex("""\s+"""), " ").trim()
        val aliases = listOf(
            "whatsapp" to listOf("whatsapp", "whats app", "vatsap", "watsap", "what sapp"),
            "instagram" to listOf("instagram", "insta", "insta gram"),
            "youtube" to listOf("youtube", "you tube"),
            "facebook" to listOf("facebook", "face book"),
            "tiktok" to listOf("tiktok", "tik tok"),
            "chrome" to listOf("chrome", "google chrome")
        )
        for ((canonical, variants) in aliases) {
            if (value.split(" ").any { token ->
                variants.any { variant -> token == variant || stripTurkishSuffix(token) == variant }
            }) return canonical
        }
        return value
    }

    private fun stripTurkishSuffix(word: String): String {
        val suffixes = listOf("sini", "sını", "sunu", "sünü", "ini", "ını", "unu", "ünü",
            "sına", "sine", "suna", "süne", "ına", "ine", "una", "üne",
            "dan", "den", "tan", "ten", "nin", "nın", "nun", "nün",
            "lari", "leri", "lar", "ler", "yi", "yı", "yu", "yü", "ya", "ye", "a", "e", "i", "ı", "u", "ü")
        for (suffix in suffixes) {
            if (word.endsWith(suffix) && word.length - suffix.length >= 4) return word.removeSuffix(suffix)
        }
        return word
    }

    private fun openInstagramReels() {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/reels/"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            respond("Instagram Reels bağlantısını açtım. Reels sayfası uygulama sürümüne göre değişebilir.")
        } catch (_: Exception) {
            respond("Instagram Reels açılamadı. Instagram'ın yüklü ve güncel olduğundan emin ol.")
        }
    }

    private fun handleMediaDeviceCommand(raw: String): Boolean {
        val command = VexoraCommandRules.normalize(raw)
            .removePrefix("hey vexora ").removePrefix("hey veksora ")
            .removePrefix("vexora ").removePrefix("veksora ").trim()

        val target = when {
            command.contains("whatsapp") || command.contains("durum") -> "whatsapp"
            command.contains("instagram") || command.contains("story") || command.contains("hikaye") -> "instagram"
            command.contains("telegram") -> "telegram"
            command.contains("facebook") -> "facebook"
            command.contains("messenger") -> "messenger"
            command.contains("tiktok") -> "tiktok"
            command.contains("gmail") -> "gmail"
            else -> null
        }
        val asksToShare = command.contains("paylas") || command.contains("gonder") ||
            command.contains("yukle") || command.contains("hikayeye") || command.contains("duruma")
        val isVideo = command.contains("video")
        val isPhoto = command.contains("fotograf") || command.contains("resim") || command.contains("foto ")
        val asksToCapture = command.contains("cek") || command.contains("kaydet") ||
            command.contains("kayit al") || command.contains("kamerayi ac") || command == "kamera ac"

        if (asksToCapture && isVideo) {
            val duration = Regex("""(\d{1,3})\s*(?:saniye|sn)""").find(command)
                ?.groupValues?.get(1)?.toIntOrNull()
            if (duration == null) {
                awaitingVideoDuration = true
                pendingVideoDurationShareTarget = if (asksToShare) target else null
                respond("Kaç saniyelik video çekeyim? 1 ile 180 saniye arasında söyle.")
            } else if (duration in 1..180) {
                openCameraCapture(isVideo = true, shareTarget = if (asksToShare) target else null, durationLimitSeconds = duration)
            } else {
                respond("Video süresi 1 ile 180 saniye arasında olmalı.")
            }
            return true
        }
        if (asksToCapture && (isPhoto || command in setOf("kamera ac", "kamerayi ac", "fotograf makinesini ac"))) {
            openCameraCapture(isVideo = false, shareTarget = if (asksToShare) target else null)
            return true
        }
        if (asksToShare && (isPhoto || isVideo || command.contains("story") ||
                command.contains("hikaye") || command.contains("durum"))) {
            openMediaPickerForShare(if (isVideo) "video/*" else "image/*", target)
            return true
        }
        if (command in setOf("galeriyi ac", "fotograflarimi ac", "fotograflari goster", "resimlerimi ac")) {
            openGalleryPicker(video = false)
            respond("Fotoğraf galerisi açıldı.")
            return true
        }
        if (command in setOf("videolarimi ac", "videolari goster", "video galerimi ac")) {
            openGalleryPicker(video = true)
            respond("Video galerisi açıldı.")
            return true
        }
        if (command in setOf("medya paylas", "dosya paylas", "paylasim yap")) {
            openMediaPickerForShare("*/*", target)
            return true
        }
        return false
    }

    private fun launchApp(query: String, announce: Boolean = true): Boolean {
        val normalizedQuery = cleanAppQuery(query)
        if (normalizedQuery.isBlank()) return false
        val packageAliases = mapOf(
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "instagram" to listOf("com.instagram.android"),
            "youtube" to listOf("com.google.android.youtube"),
            "youtube music" to listOf("com.google.android.apps.youtube.music"),
            "spotify" to listOf("com.spotify.music"),
            "deezer" to listOf("deezer.android.app"),
            "facebook" to listOf("com.facebook.katana"),
            "messenger" to listOf("com.facebook.orca"),
            "tiktok" to listOf("com.zhiliaoapp.musically"),
            "telegram" to listOf("org.telegram.messenger"),
            "chrome" to listOf("com.android.chrome")
        )
        val direct = packageAliases[normalizedQuery].orEmpty().firstNotNullOfOrNull { packageName ->
            packageManager.getLaunchIntentForPackage(packageName)?.let { packageName to it }
        }
        if (direct == null && !prefs.getBoolean("installed_app_search_ack", false)) {
            showInstalledAppSearchDisclosure { launchApp(query, announce) }
            return true
        }
        val apps = packageManager.getInstalledApplications(0)
        val match = apps.firstOrNull { norm(packageManager.getApplicationLabel(it).toString()) == normalizedQuery }
            ?: apps.firstOrNull {
                val label = norm(packageManager.getApplicationLabel(it).toString())
                label.contains(normalizedQuery) && normalizedQuery.length > 2
            }
        val launch = direct?.second ?: match?.let { packageManager.getLaunchIntentForPackage(it.packageName) } ?: return false
        val label = direct?.first?.let { packageName ->
            runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString() }
                .getOrDefault(normalizedQuery)
        } ?: packageManager.getApplicationLabel(match!!).toString()
        // Remember the last app opened by voice so VEXORA can explain the missing
        // Accessibility requirement when the user immediately gives an in-app command.
        val targetPackage = direct?.first ?: match?.packageName
        if (!targetPackage.isNullOrBlank()) {
            prefs.edit()
                .putString("last_opened_app_package", targetPackage)
                .putString("last_opened_app_label", label)
                .apply()
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        if (announce) respond("$label uygulamasını açıyorum.")
        return true
    }

    private fun tryHandleForegroundResultCommand(raw: String): Boolean {
        val command = norm(raw)
        val asksFirst = listOf(
            "en bastaki", "en ustteki", "ilk sonucu", "ilk siradaki",
            "ilk muzik", "ilk sarki", "ilk video", "birinci sonucu"
        ).any { command.contains(it) }
        val asksOpen = listOf("ac", "oynat", "cal", "sec", "gir").any { command.endsWith(it) }
        if (!asksFirst || !asksOpen) return false
        if (!VexoraAccessibilityService.isActive()) {
            respond("İlk sonucu seçebilmem için Android Erişilebilirlik ayarlarından VEXORA telefon kontrolünü etkinleştir.")
            return true
        }
        if (VexoraAccessibilityService.isFinancialScreenActive()) {
            respond("Güvenlik nedeniyle finans uygulamalarında otomatik seçim yapmıyorum.")
            return true
        }
        respond(VexoraAccessibilityService.perform("tap_first_result", ""))
        return true
    }

    private fun tryHandleForegroundMediaCommand(raw: String): Boolean {
        val serviceActive = VexoraAccessibilityService.isActive()
        val foreground = if (serviceActive) {
            VexoraAccessibilityService.foregroundPackage()
                ?: prefs.getString("last_opened_app_package", null)
        } else {
            prefs.getString("last_opened_app_package", null)
        } ?: return false
        val request = VexoraMediaCommandParser.parseForegroundMedia(raw, foreground) ?: return false

        if (request.action == "FIRST_RESULT") {
            if (!serviceActive) {
                respond("İlk sonucu açabilmem için Android Erişilebilirlik ayarlarından VEXORA telefon kontrolünü etkinleştir.")
            } else {
                respond(VexoraAccessibilityService.perform("tap_first_result", ""))
            }
            return true
        }
        val query = request.query?.trim().orEmpty()
        if (query.isBlank()) return false

        if (VexoraAccessibilityService.isFinancialScreenActive()) {
            respond("Güvenlik nedeniyle finans uygulamalarında arama veya seçim yapmıyorum.")
            return true
        }
        when (foreground) {
            "com.google.android.youtube" -> openYouTubeSearch(
                query, autoOpenFirstResult = serviceActive
            )
            "com.google.android.apps.youtube.music" -> {
                if (serviceActive) searchInsideInstalledApp("youtube music", query, autoOpenFirstResult = true)
                else {
                    respond("YouTube Music açık. Şarkıyı uygulama içinde aramak için VEXORA telefon kontrolü iznini etkinleştir.")
                }
            }
            "com.spotify.music" -> {
                if (serviceActive) searchInsideInstalledApp("spotify", query, autoOpenFirstResult = true)
                else respond("Spotify açık. İçinde arama yapmam için VEXORA telefon kontrolü iznini etkinleştir.")
            }
            "deezer.android.app" -> {
                if (serviceActive) searchInsideInstalledApp("deezer", query, autoOpenFirstResult = true)
                else respond("Deezer açık. İçinde arama yapmam için VEXORA telefon kontrolü iznini etkinleştir.")
            }
            else -> return false
        }
        return true
    }

    /**
     * Keeps search requests inside whichever app is currently in the foreground.
     * The user does not need to repeat the app name after opening it.
     */
    private fun tryHandleActiveAppSearch(raw: String): Boolean {
        if (!VexoraAccessibilityService.isActive()) return false
        val foreground = VexoraAccessibilityService.foregroundPackage() ?: return false
        if (foreground == packageName || VexoraAccessibilityService.isFinancialScreenActive()) return false

        val normalized = norm(raw)
            .replace(Regex("(?i)^(hey\\s+)?(vexora|veksora)\\s*[,;:]?\\s*"), "")
            .trim()
        val queryPrefixes = listOf(
            "şunu ara " to "sunu ara ", "bunu ara " to "bunu ara ",
            "ara " to "ara ", "arama yap " to "arama yap ",
            "şarkıyı ara " to "sarkiyi ara ", "müziği ara " to "muzigi ara "
        )
        val prefix = queryPrefixes.firstOrNull { normalized.startsWith(it.second) }
        if (prefix == null) return false
        val query = normalized.removePrefix(prefix.second).trim()
        if (query.isBlank()) {
            respond("Açık uygulamada ne aramamı istersin?")
            return true
        }
        val appLabel = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(foreground, 0)).toString()
        }.getOrDefault("Açık uygulama")
        val focus = VexoraAccessibilityService.perform("focus_search_field", "")
        if (!norm(focus).contains("odakland") && !norm(focus).contains("zaten hazir")) {
            val searchLabels = listOf("Ara", "Search", "Bul", "Keşfet", "Explore", "Arama")
            val tapped = searchLabels.firstNotNullOfOrNull { label ->
                VexoraAccessibilityService.perform("tap_text", label)
                    .takeIf { norm(it).contains("dokundum") }
            }
            if (tapped == null) {
                respond("$appLabel içinde arama alanını bulamadım. Arama simgesini açıp tekrar söyle.")
                return true
            }
        }
        listenHandler.postDelayed({
            val typed = VexoraAccessibilityService.perform("type_text", query)
            if (norm(typed).contains("metni yaz")) {
                val submitted = VexoraAccessibilityService.perform("submit_search", "")
                respond(if (norm(submitted).contains("gonderdim"))
                    "$appLabel içinde '$query' aramasını yaptım."
                else "$appLabel arama alanına '$query' yazdım. $submitted")
            } else {
                respond("$appLabel aramasına yazamadım: $typed")
            }
        }, 350L)
        return true
    }

    /**
     * Handles common tab and search navigation in the app already on screen.
     * It deliberately uses the local Accessibility bridge and needs no cloud API.
     */
    private fun tryHandleForegroundAppNavigation(raw: String): Boolean {
        val serviceActive = VexoraAccessibilityService.isActive()
        val foreground = if (serviceActive) {
            VexoraAccessibilityService.foregroundPackage()
                ?: prefs.getString("last_opened_app_package", null)
        } else {
            prefs.getString("last_opened_app_package", null)
        } ?: return false
        val request = VexoraMediaCommandParser.parseForegroundNavigation(raw, foreground) ?: return false
        if (!serviceActive) {
            val appLabel = prefs.getString("last_opened_app_label", "Açık uygulama") ?: "Açık uygulama"
            respond("$appLabel açık. İçindeki menülere girebilmem için Android Ayarlar > Erişilebilirlik > İndirilen uygulamalar bölümünden VEXORA telefon kontrolünü etkinleştir.")
            return true
        }
        if (VexoraAccessibilityService.isFinancialScreenActive()) {
            respond("Güvenlik nedeniyle finans uygulamalarında otomatik gezinme yapmıyorum.")
            return true
        }

        val labels = when (request.destination) {
            "SEARCH" -> listOf("Ara", "Search", "Find", "Bul", "Keşfet", "Explore", "Arama", "Search and explore")
            "MESSAGES" -> if (foreground == "com.whatsapp") {
                listOf("Sohbetler", "Chats")
            } else {
                listOf("Messages", "Message", "Mesajlar", "Mesaj", "Messenger", "Instagram Direct", "Direct messages", "Direct inbox", "Direct", "DM", "Gelen Kutusu", "Gelen kutum", "Inbox", "Chats", "Sohbetler")
            }
            "ACTIVITY" -> if (foreground == "com.whatsapp") {
                listOf("Güncellemeler", "Updates", "Durum", "Status")
            } else {
                listOf("Notifications", "Your notifications", "Notifications and activity", "Bildirimler", "Bildirim", "Activity", "Your activity", "Hareketler", "Hareketlerin", "Etkinlik", "Etkinliğin", "Beğenmeler", "Likes")
            }
            "STORIES" -> listOf("Hikayeler", "Stories", "Your story", "Story")
            "REELS" -> listOf("Reels", "Reel", "Kısa videolar", "Short videos")
            "PROFILE" -> listOf("Profil", "Profile", "Your profile", "You")
            "HOME" -> listOf("Ana Sayfa", "Home", "Feed", "Akış")
            else -> emptyList()
        }
        val opened = labels.firstNotNullOfOrNull { label ->
            VexoraAccessibilityService.perform("tap_text", label)
                .takeIf { norm(it).contains("dokundum") }
        }

        if (request.destination == "SEARCH") {
            listenHandler.postDelayed({
                var focus = VexoraAccessibilityService.perform("focus_search_field", "")
                var ready = norm(focus).contains("odakland") || norm(focus).contains("zaten hazir")
                if (!ready && opened == null) {
                    labels.firstNotNullOfOrNull { label ->
                        VexoraAccessibilityService.perform("tap_text", label)
                            .takeIf { norm(it).contains("dokundum") }
                    }
                    focus = VexoraAccessibilityService.perform("focus_search_field", "")
                    ready = norm(focus).contains("odakland") || norm(focus).contains("zaten hazir")
                }
                if (!ready) {
                    respond("Arama sekmesini açmayı denedim ama arama kutusunu bulamadım. Ekranda arama simgesini kontrol et.")
                    return@postDelayed
                }
                val query = request.query
                if (query.isNullOrBlank()) {
                    respond("Arama alanını açtım. Ne aramamı istersin?")
                } else {
                    val typed = VexoraAccessibilityService.perform("type_text", query)
                    if (norm(typed).contains("metni yaz")) {
                        val submitted = VexoraAccessibilityService.perform("submit_search", "")
                        respond(if (norm(submitted).contains("gonderdim"))
                            "'$query' aramasını gönderdim. Sonuçlardan doğru hesabı veya içeriği sen seç."
                        else "'$query' metnini arama alanına girdim. $submitted")
                    } else {
                        respond("Arama alanını buldum ancak metni giremedim. $typed")
                    }
                }
            }, if (opened != null) 500L else 150L)
            return true
        }

        val section = when (request.destination) {
            "MESSAGES" -> "Mesajlar"
            "ACTIVITY" -> "Bildirimler/Hareketler"
            "STORIES" -> "Hikâyeler"
            "REELS" -> "Reels"
            "PROFILE" -> "Profil"
            "HOME" -> "Ana sayfa"
            else -> "İstenen bölüm"
        }
        if (opened != null) {
            respond("$section bölümünü açtım.")
        } else {
            respond("$section bölümünü uygulama ekranında bulamadım. Erişilebilirlik hizmetinin açık olduğunu ve uygulamanın güncel ekranını kontrol et.")
        }
        return true
    }

    private fun tryHandleInstagramSearch(raw: String): Boolean {
        val request = VexoraMediaCommandParser.parseInstagramSearch(raw) ?: return false
        if (request.isUsername) {
            val profileUrl = "https://www.instagram.com/${request.query}/"
            val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse(profileUrl)).apply {
                setPackage("com.instagram.android")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                if (appIntent.resolveActivity(packageManager) != null) startActivity(appIntent)
                else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(profileUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                respond("@${request.query} profil bağlantısını açtım. Hesabın varlığını ve doğru kişi olduğunu Instagram'da kontrol et.")
                true
            } catch (_: Exception) {
                respond("Instagram profilini açamadım. Kullanıcı adını kontrol et.")
                true
            }
        }

        if (!launchApp("instagram", announce = false)) {
            respond("Instagram yüklü görünmüyor.")
            return true
        }
        if (!VexoraAccessibilityService.isActive()) {
            respond("Instagram'ı açtım. İsimle arama yapabilmem için Android Erişilebilirlik ayarlarından VEXORA telefon kontrolünü etkinleştir.")
            return true
        }

        listenHandler.postDelayed({
            val searchTab = listOf("Ara", "Search", "Keşfet", "Explore")
                .firstNotNullOfOrNull { label ->
                    VexoraAccessibilityService.perform("tap_text", label)
                        .takeIf { norm(it).contains("dokundum") }
                }
            if (searchTab == null) {
                respond("Instagram açıldı ancak arama sekmesini erişilebilir olarak bulamadım. Arama simgesine dokunup tekrar dene.")
                return@postDelayed
            }
            listenHandler.postDelayed({
                val searchField = listOf("Ara", "Search")
                    .firstNotNullOfOrNull { label ->
                        VexoraAccessibilityService.perform("tap_text", label)
                            .takeIf { norm(it).contains("dokundum") }
                    }
                if (searchField == null) {
                    respond("Instagram arama alanını bulamadım. Arama kutusuna dokunup komutu yeniden söyle.")
                    return@postDelayed
                }
                listenHandler.postDelayed({
                    val typed = VexoraAccessibilityService.perform("type_text", request.query)
                    if (!norm(typed).contains("metni yaz")) {
                        respond("Instagram arama kutusuna yazamadım: $typed")
                        return@postDelayed
                    }
                    listenHandler.postDelayed({
                        val visible = VexoraAccessibilityService.perform("read_screen", "")
                        respond("Instagram'da '${request.query}' aramasını yaptım. Sonuçları açtım; aynı isimli hesaplar olabilir, doğru arkadaşını seç. ${visible.take(500)}")
                    }, 1400L)
                }, 350L)
            }, 850L)
        }, 1200L)
        return true
    }

    private fun tryHandleSocialContentNavigation(raw: String): Boolean {
        val command = norm(raw)
        val instagramOpen = VexoraAccessibilityService.isForegroundPackage("com.instagram.android")
        val whatsappOpen = VexoraAccessibilityService.isForegroundPackage("com.whatsapp")
        val asksStory = command.contains("hikaye") || command.contains("story") || command.contains("stories")
        val asksStatus = command.contains("durum") || command.contains("updates") || command.contains("guncellemeler")
        val asksToView = command.contains("ac") || command.contains("bak") ||
            command.contains("goster") || command.contains("izle") || command.contains("gec")

        if (asksStory && asksToView &&
            (command.contains("instagram") || command.contains("insta") || instagramOpen || command.contains("facebook"))) {
            val app = if (command.contains("facebook")) "facebook" else "instagram"
            val pkg = if (app == "facebook") "com.facebook.katana" else "com.instagram.android"
            if (!VexoraAccessibilityService.isForegroundPackage(pkg) && !launchApp(app, announce = false)) {
                respond("$app uygulamasını bulamadım.")
                return true
            }
            if (!VexoraAccessibilityService.isActive()) {
                respond("$app uygulamasını açtım. Hikâyeleri otomatik açmak için VEXORA telefon kontrolünü Erişilebilirlik ayarlarından etkinleştir.")
                return true
            }
            listenHandler.postDelayed({
                val labels = if (app == "facebook")
                    listOf("Hikayeler", "Stories", "Your story", "Story")
                else
                    listOf("Hikayeler", "Stories", "Your story", "Story")
                val opened = labels.firstNotNullOfOrNull { label ->
                    VexoraAccessibilityService.perform("tap_text", label)
                        .takeIf { norm(it).contains("dokundum") }
                }
                respond(if (opened != null) "$app hikâye bölümünü açtım."
                    else "$app açıldı ama Hikâyeler düğmesini erişilebilir metin olarak bulamadım. Hikâye halkasına dokunup seçebilirsin.")
            }, 1100L)
            return true
        }

        if (asksStatus && asksToView && (command.contains("whatsapp") || whatsappOpen)) {
            if (!whatsappOpen && !launchApp("whatsapp", announce = false)) {
                respond("WhatsApp yüklü görünmüyor.")
                return true
            }
            if (!VexoraAccessibilityService.isActive()) {
                respond("WhatsApp'ı açtım. Durumları otomatik açmak için VEXORA telefon kontrolünü Erişilebilirlik ayarlarından etkinleştir.")
                return true
            }
            listenHandler.postDelayed({
                val labels = listOf("Güncellemeler", "Updates", "Durum", "Status")
                val opened = labels.firstNotNullOfOrNull { label ->
                    VexoraAccessibilityService.perform("tap_text", label)
                        .takeIf { norm(it).contains("dokundum") }
                }
                respond(if (opened != null) "WhatsApp Güncellemeler/Durum sekmesini açtım."
                    else "WhatsApp açıldı ama Durum sekmesini bulamadım. Uygulama arayüzünden Güncellemeler'i seçebilirsin.")
            }, 1100L)
            return true
        }
        return false
    }

    private fun tryHandleInstagramNavigation(raw: String): Boolean {
        val command = norm(raw)
        val mentionsInstagram = command.contains("instagram") || command.contains("insta ")
        val asksForReels = command.contains("reel") || command.contains("reels") ||
            command.contains("kisa video") || command.contains("video akisi")
        val instagramAlreadyOpen = VexoraAccessibilityService.isForegroundPackage("com.instagram.android")
        if ((!mentionsInstagram && !instagramAlreadyOpen) || !asksForReels) return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/reels/")).apply {
            setPackage("com.instagram.android")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            if (intent.resolveActivity(packageManager) != null) {
                startActivity(intent)
                respond("Instagram Reels bağlantısını açtım. Instagram uygulama sürümüne göre sayfa yönlendirmesi değişebilir.")
            } else {
                openInstagramReelsByUiFallback()
            }
            true
        } catch (_: Exception) {
            openInstagramReelsByUiFallback()
            true
        }
    }

    private fun openInstagramReelsByUiFallback() {
        if (!launchApp("instagram", announce = false)) {
            respond("Instagram yüklü görünmüyor.")
            return
        }
        if (!VexoraAccessibilityService.isActive()) {
            respond("Instagram'ı açtım. Reels'e otomatik geçmek için VEXORA telefon kontrolünü Android Erişilebilirlik ayarlarından etkinleştir.")
            return
        }
        listenHandler.postDelayed({
            val clicked = listOf("Reels", "Reel", "Kısa videolar", "Short videos")
                .firstNotNullOfOrNull { label ->
                    VexoraAccessibilityService.perform("tap_text", label)
                        .takeIf { norm(it).contains("dokundum") }
                }
            respond(if (clicked != null) "Instagram Reels sekmesini açtım."
                else "Instagram açıldı ancak Reels düğmesini ekranda bulamadım. Reels simgesine dokunup seçebilirsin.")
        }, 1100L)
    }

    private fun openYouTubeSearch(query: String, autoOpenFirstResult: Boolean = true) {
        if (query.isBlank()) {
            awaitingYouTubeChoice = true
            respond("YouTube'da hangi müziği veya videoyu açmamı istersin?")
            return
        }
        val url = "https://www.youtube.com/results?search_query=" + Uri.encode(query)
        val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage("com.google.android.youtube")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            if (appIntent.resolveActivity(packageManager) != null) {
                startActivity(appIntent)
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            if (autoOpenFirstResult && VexoraAccessibilityService.isActive()) {
                status.text = "YouTube'da '$query' aranıyor; ilk sonuç açılacak."
                listenHandler.postDelayed({
                    val opened = VexoraAccessibilityService.perform("tap_first_result", query)
                    respond(if (norm(opened).contains("ilk arama sonucunu actim") ||
                        norm(opened).contains("ilk arama sonucuna dokunma hareketini"))
                        "YouTube'da '$query' aramasının ilk sonucunu açtım. $opened"
                    else "YouTube'da '$query' arama sonuçlarını açtım fakat ilk sonucu seçemedim: $opened")
                }, 2500L)
            } else {
                respond("YouTube'da '$query' için arama sonuçlarını açtım. İlk sonucu otomatik seçmek için VEXORA telefon kontrolü izni açık olmalı.")
            }
        } catch (_: Exception) {
            respond("YouTube aramasını açamadım. YouTube'un yüklü ve güncel olduğundan emin ol.")
        }
    }

    private fun setAlarm(raw: String, announce: Boolean = true): String? {
        val time = Regex("(\\d{1,2})[:.](\\d{2})").find(raw)
        if (time == null) {
            val message = "Alarm saatini 07:30 gibi söyle."
            if (announce) respond(message)
            return message
        }
        val hour = time.groupValues[1].toIntOrNull() ?: return "Alarm saatini anlayamadım."
        val minute = time.groupValues[2].toIntOrNull() ?: return "Alarm dakikasını anlayamadım."
        if (hour !in 0..23 || minute !in 0..59) {
            val message = "Geçerli bir saat söylemelisin."
            if (announce) respond(message)
            return message
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour); putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
        val message = if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
            "$hour:$minute alarmını ayarlamak için saat uygulamasını açtım."
        } else "Bu cihazda alarm uygulaması bulunamadı."
        if (announce) respond(message)
        return message
    }

    private fun openContactCallScreen(contact: String, onComplete: (String) -> Unit) {
        if (contact.isBlank()) {
            onComplete("Aranacak kişinin adını söyle.")
            return
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingContactCall = contact
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 23)
            onComplete("Rehberde $contact kişisini bulmak için izin gerekiyor.")
            return
        }
        try {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val matches = mutableListOf<Pair<String, String>>()
            contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex).orEmpty()
                    val number = cursor.getString(numberIndex).orEmpty()
                    if (name.isNotBlank() && number.isNotBlank() &&
                        (norm(name) == norm(contact) || norm(name).contains(norm(contact)))) {
                        if (matches.none { it.second == number }) matches.add(name to number)
                    }
                }
            }
            if (matches.isEmpty()) {
                onComplete("$contact kişisini rehberinde bulamadım. Numarasını söyleyerek arayabilirsin.")
                return
            }
            fun dialMatch(match: Pair<String, String>) {
                val number = match.second.filter { it.isDigit() || it == '+' }
                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
                onComplete("${match.first} için arama ekranını açtım. Aramayı sen başlatabilirsin.")
            }
            if (matches.size == 1) dialMatch(matches.first())
            else android.app.AlertDialog.Builder(this)
                .setTitle("$contact için kişiyi seç")
                .setItems(matches.map { it.first + " • " + it.second }.toTypedArray()) { _, which -> dialMatch(matches[which]) }
                .setNegativeButton("İptal", null)
                .show()
        } catch (_: Exception) {
            onComplete("Kişi aranırken rehber okunamadı. Telefon numarasını söyleyerek dene.")
        }
    }

    private fun dial(number: String, announce: Boolean = true): String? {
        if (number.isBlank()) {
            val message = "Aranacak telefon numarasını söyle."
            if (announce) respond(message)
            return message
        }
        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
        val message = "Arama ekranını açtım. Aramayı sen onaylayabilirsin."
        if (announce) respond(message)
        return message
    }

    private fun respond(message: String) {
        // Silent execution mode: show feedback on screen, never speak command results.
        // Keep voice recognition running so the user can issue the next command.
        status.text = message
        if (::tts.isInitialized) tts.stop()
        resumeVoiceRecognition()
    }

    override fun onInit(statusCode: Int) {
        if (statusCode == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(tr)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED)
                status.text = "Türkçe ses paketi cihazda yüklü olmayabilir."
            val savedVoice = prefs.getString("tts_voice_name", null)
            if (!savedVoice.isNullOrBlank()) {
                tts.voices?.firstOrNull { it.name == savedVoice }?.let { tts.voice = it }
            }
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { resumeVoiceRecognition() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { resumeVoiceRecognition() }
                override fun onError(utteranceId: String?, errorCode: Int) { resumeVoiceRecognition() }
            })
        }
    }

    private fun resumeVoiceRecognition() {
        sendBroadcast(Intent(VexoraWakeService.ACTION_RESUME).setPackage(packageName))
    }

    override fun onDestroy() {
        isActivityVisible = false
        continuousMode = false
        listenHandler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(voiceReceiver) } catch (_: Exception) {}
        recognizer?.destroy()
        if (::tts.isInitialized) tts.shutdown()
        super.onDestroy()
    }
}

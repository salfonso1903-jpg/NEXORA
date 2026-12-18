package ai.vexora.assistant

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.app.Activity
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import android.media.AudioManager
import android.view.KeyEvent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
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

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private var recognizer: SpeechRecognizer? = null
    private lateinit var tts: TextToSpeech
    private lateinit var status: TextView
    private lateinit var heard: TextView
    private lateinit var mic: Button
    private val tr = Locale("tr", "TR")
    private var paused = false
    private var continuousMode = false
    private val listenHandler = Handler(Looper.getMainLooper())
    private val voiceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == VexoraWakeService.ACTION_READY) {
                status.text = "Seni dinliyorum. Komutunu söyle."
                if (::tts.isInitialized) tts.speak("Buradayım. Komutunu söyle.", TextToSpeech.QUEUE_FLUSH, null, "vexora-ready")
                return
            }
            if (intent?.action == VexoraWakeService.ACTION_ERROR) {
                val error = intent.getStringExtra(VexoraWakeService.EXTRA_TEXT).orEmpty()
                status.text = error
                if (::tts.isInitialized) tts.speak(error, TextToSpeech.QUEUE_FLUSH, null, "vexora-error")
                return
            }
            val spoken = intent?.getStringExtra(VexoraWakeService.EXTRA_TEXT).orEmpty()
            if (spoken.isNotBlank()) {
                heard.text = spoken
                if (intent.getBooleanExtra(VexoraWakeService.EXTRA_OWNER_VERIFIED, false)) {
                    execute(spoken)
                } else {
                    authenticateOwnerForCommand(spoken)
                }
            }
        }
    }
    private val prefs by lazy { getSharedPreferences("vexora_private", MODE_PRIVATE) }
    private val aiClient by lazy { VexoraAiClient(this) }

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
            text = "Türkçe sesli kişisel asistan"; textSize = 16f; gravity = Gravity.CENTER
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
                    status.text = "VEXORA etkin. Başlamak için VEXORA diye seslen."
                }
            }
        }
        root.addView(mic, LinearLayout.LayoutParams(-1, 58))
        root.addView(Button(this).apply {
            text = if (VoiceIdentityStore.isEnrolled(this@MainActivity)) "Ses profilimi yenile" else "Sesimi kaydet ve güvenliği kur"
            setOnClickListener { enrollOwnerVoice() }
        }, LinearLayout.LayoutParams(-1, 54))
        root.addView(Button(this).apply {
            text = "Banka hesabı analizi • nasıl kullanılır?"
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
            text = "Yapay zekâ bağlantısı"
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
            text = "VEXORA için izinleri ayarla"
            textSize = 16f
            setOnClickListener { requestVexoraPermissions() }
        }, LinearLayout.LayoutParams(-1, 56))
        root.addView(Button(this).apply {
            text = "Telefon kontrol iznini aç"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }, LinearLayout.LayoutParams(-1, 52))
        root.addView(TextView(this).apply {
            text = "Başlamak için VEXORA de; sonra komutlarını söyle. Durdurmak için VEXORA dur de."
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
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(voiceReceiver, vf, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(voiceReceiver, vf)
    }

    private fun tryHandleBankAccountRequest(raw: String): Boolean {
        val command = norm(raw)
        val intentPhrases = listOf(
            "banka hesaplarini karsilastir", "banka hesabi bul",
            "uygun hesabi bul", "hangi hesabimdan gondereyim",
            "en uygun banka hesabini bul"
        )
        if (intentPhrases.none { command.contains(it) }) return false
        val service = VexoraAccessibilityService.instance
        val activePackage = service?.activePackageName().orEmpty()
        if (service == null || activePackage.isBlank() || !isRecognizedFinancialApp(activePackage)) {
            respond("Önce banka uygulamasını açıp hesap bakiyesi ekranına gel. Sonra aynı komutu söyle.")
            return true
        }
        val amountMatch = Regex("""([0-9][0-9. ]*(?:,[0-9]{1,2})?)\s*(?:tl|lira)?""")
            .findAll(command).lastOrNull()
        val requested = amountMatch?.groupValues?.getOrNull(1)?.let { BankAccountReader.parseAmount(it) }
        if (requested == null || requested <= 0.0) {
            respond("Karşılaştıracağım tutarı da söyle. Örnek: VEXORA, 1.250 TL için uygun hesabı bul.")
            return true
        }
        val accounts = BankAccountReader.readCandidates(service.readVisibleLines())
            .filter { it.currency == "TRY" && it.availableBalance >= requested }
            .sortedBy { it.availableBalance }
        if (accounts.isEmpty()) {
            respond("Bu ekranda gönderilecek tutarı karşılayan, açıkça etiketlenmiş kullanılabilir TL bakiyesi bulamadım. Yanlış hesap önermemek için durdum.")
            return true
        }
        val best = accounts.first()
        val message = "En uygun görünen hesap: ${best.accountName}. Kullanılabilir bakiye ${BankAccountReader.formatTry(best.availableBalance)} TL. İstenen tutar ${BankAccountReader.formatTry(requested)} TL. Banka uygulamasında hesabı kendin seç ve transfer ayrıntılarını kontrol et."
        respond(message)
        return true
    }

    private fun showBankAccountSourcePicker() {
        val service = VexoraAccessibilityService.instance
        if (service == null) {
            respond("Önce VEXORA telefon kontrol iznini Android Erişilebilirlik ayarlarından etkinleştir.")
            return
        }
        val activePackage = service.activePackageName()
        if (activePackage.isBlank() || !isRecognizedFinancialApp(activePackage)) {
            respond("Önce desteklediğin banka uygulamasını kendin aç. Sonra bu düğmeye tekrar bas.")
            return
        }
        val amountInput = EditText(this).apply {
            hint = "Gönderilecek tutar (ör. 1250,50)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Uygun hesap bakiyesini bul")
            .setMessage("VEXORA yalnızca bankanın erişilebilir ekranda gösterdiği hesap ve kullanılabilir bakiye bilgilerini cihazında inceler. Ekran metni hiçbir yapay zekâ servisine gönderilmez.")
            .setView(amountInput)
            .setPositiveButton("Hesapları karşılaştır") { _, _ ->
                val requested = BankAccountReader.parseAmount(amountInput.text.toString())
                if (requested == null || requested <= 0.0) {
                    respond("Geçerli bir tutar gir. Örnek: 1250,50")
                    return@setPositiveButton
                }
                val lines = service.readVisibleLines()
                val accounts = BankAccountReader.readCandidates(lines)
                    .filter { it.currency == "TRY" && it.availableBalance >= requested }
                    .sortedBy { it.availableBalance }
                if (accounts.isEmpty()) {
                    val any = BankAccountReader.readCandidates(lines)
                    val reason = if (any.isEmpty())
                        "Bu banka ekranında güvenilir kullanılabilir bakiye bulamadım. Hesaplar veya bakiye erişilebilir metin olarak sunulmuyor olabilir."
                    else
                        "Okuyabildiğim hesaplarda $requested TL tutarını karşılayan doğrulanmış TL bakiyesi yok."
                    respond(reason + " Yanlış hesap önermemek için seçim yapmadım.")
                    return@setPositiveButton
                }
                val best = accounts.first()
                val details = accounts.take(6).joinToString("\n") {
                    "• ${it.accountName}: ${BankAccountReader.formatTry(it.availableBalance)} TL"
                }
                android.app.AlertDialog.Builder(this)
                    .setTitle("En uygun hesap önerisi")
                    .setMessage("İstenen tutar: ${BankAccountReader.formatTry(requested)} TL\n\nEn düşük yeterli kullanılabilir bakiyesi olan hesap:\n${best.accountName} — ${BankAccountReader.formatTry(best.availableBalance)} TL\n\nDiğer uygun hesaplar:\n$details\n\nBu yalnızca ekranda okunabilen bilgilere dayalı öneridir. Hesabı bankanın içinde sen seç; alıcıyı, tutarı ve transferin son onayını kendin doğrula.")
                    .setPositiveButton("Tamam", null)
                    .show()
                status.text = "En uygun görünen hesabı buldum: ${best.accountName}. Banka ekranında seçimi sen yap."
                if (::tts.isInitialized) tts.speak(status.text, TextToSpeech.QUEUE_FLUSH, null, "vexora-bank-choice")
            }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private var pendingOwnerCommand: String? = null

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
        openAccessibilitySetup()
    }

    private fun openAccessibilitySetup() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Telefon kontrol izni")
            .setMessage("VEXORA'nın ekrandaki öğeleri okuyup dokunabilmesi ve kaydırabilmesi için Android Erişilebilirlik ayarından VEXORA hizmetini sen etkinleştirmelisin. Android güvenlik nedeniyle bu izni uygulama kendi kendine veremez.")
            .setPositiveButton("Ayarlara git") { _, _ ->
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNegativeButton("Daha sonra", null)
            .show()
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
        if (requestCode == 21) {
            val audioGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (audioGranted) openAccessibilitySetup()
            else respond("Sesli komutlar için mikrofon izni gerekli.")
        }
    }

    private fun showAiSettings() {
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 8, 28, 0)
        }
        val endpoint = EditText(this).apply {
            hint = "API adresi (OpenAI uyumlu)"
            setSingleLine(true)
            setText(aiClient.endpoint())
        }
        val model = EditText(this).apply {
            hint = "Model adı"
            setSingleLine(true)
            setText(aiClient.model())
        }
        val key = EditText(this).apply {
            hint = if (aiClient.isConfigured()) "API anahtarı kayıtlı (değiştirmek için gir)" else "API anahtarı"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        fields.addView(endpoint)
        fields.addView(model)
        fields.addView(key)
        android.app.AlertDialog.Builder(this)
            .setTitle("VEXORA yapay zekâ bağlantısı")
            .setMessage("Doğal sohbet için OpenAI uyumlu bir servis gerekir. API anahtarı Android Keystore ile şifrelenerek cihazda saklanır.")
            .setView(fields)
            .setPositiveButton("Kaydet") { _, _ ->
                runCatching {
                    aiClient.saveConfig(endpoint.text.toString(), model.text.toString(), key.text.toString())
                }.onSuccess { respond("Yapay zekâ bağlantı ayarlarını kaydettim.") }
                    .onFailure { respond("Ayar kaydedilemedi: ${it.message}") }
            }
            .setNegativeButton("İptal", null)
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
            if (!aiClient.isConfigured()) {
                transcript.text = transcript.text.toString() + "\n\nAPI bağlantısı kurulmamış. Önce Yapay zekâ bağlantısı bölümünden HTTPS servis adresi, model ve API anahtarı gir."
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
        if (!aiClient.isConfigured()) {
            respond("Gerçek Önsezi için önce yapay zekâ bağlantısını kurmalısın.")
            return
        }
        val accessibility = VexoraAccessibilityService.instance
        val activePackage = accessibility?.activePackageName().orEmpty()
        val visible = if (prefs.getBoolean("share_screen_context", false) &&
            activePackage.isNotBlank() && !isRecognizedFinancialApp(activePackage)) {
            accessibility?.readVisibleText().orEmpty().take(1800)
        } else "Ekran metni paylaşımı kapalı veya finans uygulamasında; yalnızca sohbet geçmişini kullan."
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
    private fun runOfflineAssistant(userText: String): Boolean {
        val command = norm(userText)
            .removePrefix("hey vexora ")
            .removePrefix("vexora ")
            .trim()
        val accessibility = VexoraAccessibilityService.instance

        when {
            command in setOf("geri", "geri git", "geri don", "onceki sayfa") -> {
                respond(if (accessibility?.back() == true) "Geri gittim." else "Geri komutunu uygulayamadım.")
                return true
            }
            command in setOf("ana ekran", "ana ekrana don", "ana sayfa", "ana ekrana git") -> {
                respond(if (accessibility?.home() == true) "Ana ekrana döndüm." else "Ana ekran komutunu uygulayamadım.")
                return true
            }
            command.contains("asagi kaydir") || command == "kaydir asagi" -> {
                respond(if (accessibility?.scrollDown() == true) "Aşağı kaydırdım." else "Aşağı kaydıramadım.")
                return true
            }
            command.contains("yukari kaydir") || command == "kaydir yukari" -> {
                respond(if (accessibility?.scrollUp() == true) "Yukarı kaydırdım." else "Yukarı kaydıramadım.")
                return true
            }
            command in setOf("ekrani oku", "ekranda ne yaziyor", "sayfayi oku") -> {
                val visible = accessibility?.readVisibleText().orEmpty()
                respond(visible.ifBlank { "Bu ekranda okunabilir metin bulamadım." })
                return true
            }
            command.endsWith(" ac") -> {
                val appName = command.removeSuffix(" ac")
                    .removeSuffix(" uygulamasini")
                    .trim()
                if (appName.isBlank()) return false
                respond(if (launchApp(appName, announce = false)) "$appName uygulamasını açtım."
                    else "$appName uygulamasını bulamadım.")
                return true
            }
        }
        return false
    }

    private fun askAi(userText: String) {
        if (!aiClient.isConfigured()) {
            if (!runOfflineAssistant(userText)) {
                respond("Ücretsiz çevrimdışı moddayım. Uygulama açma, geri gitme, kaydırma ve ekranı okuma gibi temel komutları yapabilirim; serbest yapay zekâ sohbeti ve karmaşık uygulama görevleri için ücretli API kullanmıyorum.")
            }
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

        val accessibility = VexoraAccessibilityService.instance
        val activePackage = accessibility?.activePackageName().orEmpty()
        val financialApp = activePackage.isNotBlank() && isRecognizedFinancialApp(activePackage)
        val screenContext = if (prefs.getBoolean("share_screen_context", false) &&
            activePackage.isNotBlank() && !financialApp) {
            accessibility?.readVisibleText()?.take(1800).orEmpty()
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
                "open_app", "back", "home", "scroll_up", "scroll_down",
                "volume_up", "volume_down", "media_play", "media_pause",
                "media_next", "media_previous", "read_screen", "tap_text",
                "type_text", "dial", "set_alarm", "whatsapp_draft"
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

            if (prefs.getBoolean("shadow_mode", false) ||
                requiresExternalActionConfirmation(step) || action == "whatsapp_draft") {
                showAgentStepConfirmation(reply, step, performStep) {
                    finishAppAgentTask(originalTask, history, combineAgentFeedback(
                        "İşlem kullanıcı tarafından iptal edildi.", completedActions
                    ))
                }
            } else {
                performStep()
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
        val moneyContext = listOf("para", "hesap", "banka", "tl", "lira", "euro", "dolar")
            .any { request.contains(it) }
        val moneyAction = listOf("gonder", "yolla", "aktar", "transfer", "ode")
            .any { request.contains(it) }
        return phrases.any { request.contains(norm(it)) } || (moneyContext && moneyAction)
    }

    private fun isActionFailure(message: String): Boolean {
        val normalized = norm(message)
        val failureMarkers = listOf(
            "bulamadim", "bulunamadi", "yapamadim", "uygulanamadi", "acilamadi",
            "yazamadi", "metni yazmak icin", "izin etkin degil",
            "guvenlik icin vexora mobil bankacilik ekranlarina metin yazmiyor",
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
        val normalized = norm(raw)
        val looksLikeWhatsAppMessage = normalized.contains("whatsapp") &&
            Regex("""mesaj\s+(at|gonder|yaz)""").containsMatchIn(normalized)
        if (!looksLikeWhatsAppMessage) return false

        val pattern = Regex(
            """whatsapp(?:['’](?:a|ta|tan|dan)|a|ta|tan|dan)?\s+(?:uygulamasina\s+)?(?:gir\s*,?\s*)?(.+?)\s+mesaj\s+(?:at|gönder|gonder)\s*[:,]?\s*(.+)$""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val match = pattern.find(raw)
        if (match == null) {
            respond("Kişiyi ve mesajı şu şekilde söyle: WhatsApp'a gir Ahmet'e mesaj at: Merhaba.")
            return true
        }
        var contact = match.groupValues[1].trim().trim(',', ':', ';', ' ')
        contact = contact.replace(Regex("""['’](?:ye|ya|e|a)$""", RegexOption.IGNORE_CASE), "").trim()
        var message = match.groupValues[2].trim()
        message = message.replace(
            Regex("""^(?:şunu yaz|sunu yaz|şöyle yaz|soyle yaz|mesaj olarak)\s*[:,]?\s*""", RegexOption.IGNORE_CASE),
            ""
        ).trim()
        val normalizedContact = norm(contact)
        if (contact.isBlank() || normalizedContact in setOf("su kisi", "su kisiye", "bu kisi", "bu kisiye", "birine", "kisi")) {
            respond("Hangi kişiye mesaj atacağımı belirt. Örneğin: WhatsApp'a gir Ahmet'e mesaj at: Merhaba.")
            return true
        }
        if (message.isBlank()) {
            respond("Mesaj metni eksik. Mesajı da söylemelisin.")
            return true
        }
        val payload = JSONObject().put("contact", contact).put("message", message).toString()
        val step = "whatsapp_draft" to payload
        if (prefs.getBoolean("shadow_mode", false)) {
            showShadowPlan("WhatsApp mesaj taslağı hazırlanacak. Henüz mesaj gönderilmeyecek.", listOf(step))
        } else {
            prepareWhatsAppDraft(payload) { feedback -> respond(feedback) }
        }
        return true
    }

    private fun prepareWhatsAppDraft(payload: String, onComplete: (String) -> Unit) {
        val request = runCatching { JSONObject(payload) }.getOrNull()
        val contact = request?.optString("contact")?.trim().orEmpty()
        val message = request?.optString("message")?.trim().orEmpty()
        if (contact.isBlank() || message.isBlank()) {
            onComplete("WhatsApp mesajı için kişi adı ve mesaj metni net değil. İkisini de söyleyebilir misin?")
            return
        }
        val accessibility = VexoraAccessibilityService.instance
        if (accessibility == null) {
            onComplete("Telefon kontrol izni etkin değil. VEXORA için Android Erişilebilirlik iznini açmalısın.")
            return
        }
        val whatsappPackage = listOf("com.whatsapp", "com.whatsapp.w4b")
            .firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
        if (whatsappPackage == null) {
            onComplete("Bu telefonda WhatsApp veya WhatsApp Business bulunamadı.")
            return
        }
        try {
            val launch = packageManager.getLaunchIntentForPackage(whatsappPackage)
                ?: throw IllegalStateException("WhatsApp başlatılamadı.")
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
        } catch (error: Exception) {
            onComplete("WhatsApp açılamadı: ${error.message ?: "bilinmeyen hata"}")
            return
        }

        listenHandler.postDelayed({
            if (!accessibility.isWhatsAppForeground()) {
                onComplete("WhatsApp ekranı doğrulanamadı. İşlemi güvenli şekilde durdurdum.")
                return@postDelayed
            }
            val searchOpened = accessibility.clickAnyUniqueText(
                listOf("Ara", "Search", "Sohbetlerde ara", "Search in WhatsApp")
            )
            if (!searchOpened) {
                onComplete("WhatsApp arama düğmesini tek ve kesin olarak bulamadım. Yanlış kişiye gitmemek için durdurdum.")
                return@postDelayed
            }
            listenHandler.postDelayed({
                if (!accessibility.typeIntoUnambiguousField(contact)) {
                    onComplete("WhatsApp kişi arama alanını güvenle seçemedim. İşlemi durdurdum.")
                    return@postDelayed
                }
                listenHandler.postDelayed({
                    val selectedContact = contact.takeIf { accessibility.clickUniqueText(it) }
                    if (selectedContact == null) {
                        onComplete("“$contact” kişisini tek ve kesin sonuç olarak bulamadım. Benzer isimli kişiye yanlışlıkla mesaj gitmesin diye durdurdum.")
                        return@postDelayed
                    }
                    listenHandler.postDelayed({
                        if (!accessibility.isWhatsAppForeground() || !accessibility.visibleTextContains(selectedContact)) {
                            onComplete("Açılan sohbetin $selectedContact kişisine ait olduğunu doğrulayamadım. Mesaj yazmadım.")
                            return@postDelayed
                        }
                        if (!accessibility.typeIntoUnambiguousField(message)) {
                            onComplete("Mesaj alanını güvenle seçemedim. Mesaj taslağı yazılmadı.")
                            return@postDelayed
                        }
                        listenHandler.postDelayed({
                            if (!accessibility.isWhatsAppForeground() ||
                                !accessibility.visibleTextContains(selectedContact) ||
                                !accessibility.visibleTextContains(message)) {
                                onComplete("Mesaj taslağını ve sohbeti doğrulayamadım. Gönderim yapılmadı.")
                                return@postDelayed
                            }
                            android.app.AlertDialog.Builder(this)
                                .setTitle("WhatsApp mesajını gönder?")
                                .setMessage("Alıcı: $selectedContact\n\nMesaj:\n$message\n\nVEXORA mesajı hazırladı. Gönderme işlemi yalnızca bu onaydan sonra yapılır.")
                                .setPositiveButton("Mesajı gönder") { _, _ ->
                                    val current = VexoraAccessibilityService.instance
                                    if (current == null || !current.isWhatsAppForeground() ||
                                        !current.visibleTextContains(selectedContact) || !current.visibleTextContains(message)) {
                                        onComplete("WhatsApp ekranı değiştiği için mesajı göndermedim.")
                                    } else if (current.clickExactText("Gönder") || current.clickExactText("Send")) {
                                        onComplete("WhatsApp'taki Gönder düğmesine bastım. Teslim durumunu WhatsApp konuşmasından kontrol et.")
                                    } else {
                                        onComplete("Mesaj taslağı hazır. Gönder düğmesini güvenle ayırt edemediğim için göndermedim; WhatsApp'ta kendin gönderebilirsin.")
                                    }
                                }
                                .setNegativeButton("İptal") { _, _ ->
                                    onComplete("Mesaj iptal edildi; WhatsApp'ta gönderilmedi.")
                                }
                                .setOnCancelListener { onComplete("Mesaj iptal edildi; WhatsApp'ta gönderilmedi.") }
                                .show()
                        }, 500L)
                    }, 900L)
                }, 1200L)
            }, 600L)
        }, 1700L)
    }

    private fun executeAiAction(action: String, value: String): String? {
        val accessibility = VexoraAccessibilityService.instance
        return when (action) {
            "none", "" -> null
            "open_app" -> if (launchApp(value, announce = false)) "$value uygulamasını açtım." else "Uygulamayı bulamadım."
            "back" -> if (accessibility?.back() == true) "Geri gittim." else "Geri komutunu uygulayamadım."
            "home" -> if (accessibility?.home() == true) "Ana ekrana döndüm." else "Ana ekrana dönemedim."
            "scroll_up" -> if (accessibility?.scrollUp() == true) "Yukarı kaydırdım." else "Yukarı kaydıramadım."
            "scroll_down" -> if (accessibility?.scrollDown() == true) "Aşağı kaydırdım." else "Aşağı kaydıramadım."
            "volume_up" -> adjustMediaVolume(1, announce = false)
            "volume_down" -> adjustMediaVolume(-1, announce = false)
            "media_play" -> { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY); "Oynatma komutunu gönderdim." }
            "media_pause" -> { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE); "Duraklatma komutunu gönderdim." }
            "media_next" -> { sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); "Sonraki parçaya geçtim." }
            "media_previous" -> { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); "Önceki parçaya geçtim." }
            "read_screen" -> accessibility?.readVisibleText()?.takeIf { it.isNotBlank() }
                ?: "Ekrandaki metni okuyamadım."
            "tap_text" -> if (isRecognizedFinancialApp(accessibility?.activePackageName().orEmpty()) &&
                isBankFinalActionLabel(value)) {
                "Mobil bankacılıkta para gönderme veya ödeme son onayını VEXORA yapmaz. Son adımı bankanın ekranında sen tamamlamalısın."
            } else if (accessibility?.clickUniqueText(value) == true) "$value öğesine dokundum." else "İstenen öğeyi ekranda tek ve güvenli olarak bulamadım."
            "type_text" -> if (isRecognizedFinancialApp(accessibility?.activePackageName().orEmpty())) {
                "Güvenlik için VEXORA mobil bankacılık ekranlarına metin yazmıyor. Tutar ve alıcı bilgilerini bankanın uygulamasına kendin gir."
            } else if (accessibility?.typeIntoUnambiguousField(value) == true) "Metni yazdım." else "Metni yazmak için tek ve açık bir alan bulunamadı."
            "dial" -> dial(value, announce = false) ?: "Arama ekranını açamadım."
            "set_alarm" -> setAlarm("alarm kur $value", announce = false) ?: "Alarm ekranını açamadım."
            else -> null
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
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        })
    }

    private fun norm(value: String): String =
        Normalizer.normalize(value.lowercase(tr), Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "").replace("ı", "i").trim()

    private fun execute(raw: String) {
        val cmd = norm(raw).removePrefix("hey vexora ").removePrefix("vexora ")
        if (cmd in listOf("dur", "islemi durdur", "iptal", "vazgec")) {
            paused = true
            continuousMode = false
            listenHandler.removeCallbacksAndMessages(null)
            stopService(Intent(this, VexoraWakeService::class.java))
            recognizer?.cancel()
            tts.stop()
            status.text = "Durdurdum. Yeniden başlatmak için sürekli dinlemeyi başlat."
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
        if (tryHandleWhatsAppVoiceCommand(raw)) return
        if (tryHandleBankAccountRequest(raw)) return
        if (prefs.getBoolean("shadow_mode", false)) {
            askAi(raw)
            return
        }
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
        val service = VexoraAccessibilityService.instance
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
                respond(if (service?.back() == true) "Geri gidiyorum." else "Geri komutunu uygulayamadım.")
            cmd in listOf("ana ekran", "ana ekrana don", "ana sayfa", "ana ekrana git") ->
                respond(if (service?.home() == true) "Ana ekrana dönüyorum." else "Ana ekran komutu uygulanamadı.")
            cmd.contains("son uygulamalar") || cmd == "uygulama degistir" ->
                respond(if (service?.recents() == true) "Son uygulamaları açıyorum." else "Bu işlem yapılamadı.")
            cmd.contains("bildirimleri ac") || cmd.contains("bildirim paneli") ->
                respond(if (service?.notifications() == true) "Bildirim panelini açıyorum." else "Bildirim paneli açılamadı.")
            cmd.contains("hizli ayarlari ac") || cmd.contains("hizli ayarlar") ->
                respond(if (service?.quickSettings() == true) "Hızlı ayarları açıyorum." else "Hızlı ayarlar açılamadı.")
            cmd.contains("asagi kaydir") || cmd == "kaydir asagi" ->
                respond(if (service?.scrollDown() == true) "Aşağı kaydırıyorum." else "Kaydırma yapılamadı. Erişilebilirlik iznini kontrol et.")
            cmd.contains("yukari kaydir") || cmd == "kaydir yukari" || cmd == "kaydir" ->
                respond(if (service?.scrollUp() == true) "Yukarı kaydırıyorum." else "Kaydırma yapılamadı. Erişilebilirlik iznini kontrol et.")
            cmd.startsWith("ekrani oku") || cmd == "ne yaziyor" || cmd == "sayfayi oku" -> {
                val visible = service?.readVisibleText().orEmpty()
                respond(if (visible.isBlank()) "Ekrandaki yazıları okuyamadım. Erişilebilirlik iznini kontrol et." else visible.take(1200))
            }
            cmd.startsWith("tikla ") || cmd.startsWith("bas ") || cmd.startsWith("sec ") || cmd.startsWith("ekrandaki ") -> {
                val target = cmd.substringAfter(' ').removePrefix("yazisina ").removeSuffix(" yazisina tikla").trim()
                respond(if (service?.clickText(target) == true) "$target öğesine dokunuyorum." else "$target yazısını ekranda bulamadım.")
            }
            cmd.startsWith("yaz ") || cmd.startsWith("metin yaz ") -> {
                val value = if (cmd.startsWith("metin yaz ")) raw.substringAfter("metin yaz ", "") else raw.substringAfter("yaz ", "")
                respond(if (service?.typeText(value.trim()) == true) "Metni yazdım." else "Metin yazılamadı. Önce yazı alanını seç.")
            }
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
            cmd.startsWith("ac ") || cmd.endsWith(" ac") || cmd.endsWith(" uygulamasini ac") -> {
                val appName = cmd.removePrefix("ac ").removeSuffix(" uygulamasini ac").removeSuffix(" ac").trim()
                if (!launchApp(appName)) respond("$appName uygulamasını bulamadım.")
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

    private fun launchApp(query: String, announce: Boolean = true): Boolean {
        val normalizedQuery = norm(query)
        if (normalizedQuery.isBlank()) return false
        val apps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
        val match = apps.firstOrNull { norm(packageManager.getApplicationLabel(it).toString()) == normalizedQuery }
            ?: apps.firstOrNull {
                val label = norm(packageManager.getApplicationLabel(it).toString())
                label.contains(normalizedQuery) && normalizedQuery.length > 2
            }
        val launch = match?.let { packageManager.getLaunchIntentForPackage(it.packageName) } ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        if (announce) respond(packageManager.getApplicationLabel(match).toString() + " uygulamasını açıyorum.")
        return true
    }

    private fun openYouTubeSearch(query: String) {
        val url = "https://www.youtube.com/results?search_query=" + Uri.encode(query)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
            respond("YouTube'da $query aramasını açıyorum.")
        } catch (_: Exception) {
            respond("YouTube aramasını açamadım.")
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
        status.text = message
        if (::tts.isInitialized) {
            sendBroadcast(Intent(VexoraWakeService.ACTION_PAUSE).setPackage(packageName))
            val result = tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "vexora-reply")
            if (result == TextToSpeech.ERROR) resumeVoiceRecognition()
        } else {
            resumeVoiceRecognition()
        }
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
        continuousMode = false
        listenHandler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(voiceReceiver) } catch (_: Exception) {}
        recognizer?.destroy()
        if (::tts.isInitialized) tts.shutdown()
        super.onDestroy()
    }
}

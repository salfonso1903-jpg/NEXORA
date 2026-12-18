package ai.vexora.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.*
import android.accessibilityservice.AccessibilityService
import android.speech.tts.TextToSpeech
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private var recognizer: SpeechRecognizer? = null
    private lateinit var tts: TextToSpeech
    private lateinit var status: TextView
    private lateinit var heard: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        val box = LinearLayout(this).apply {
            orientation = 1; gravity = Gravity.CENTER; setPadding(32, 48, 32, 48)
            setBackgroundColor(0xFF071426.toInt())
        }
        box.addView(TextView(this).apply {
            text = "VEXORA"; textSize = 34f; gravity = Gravity.CENTER; setTextColor(0xFF58D7FF.toInt())
        })
        status = TextView(this).apply {
            text = "Sesli asistan hazır"; textSize = 18f; gravity = Gravity.CENTER
            setTextColor(-1); setPadding(0, 24, 0, 16)
        }
        box.addView(status)
        heard = TextView(this).apply {
            text = "Komutunu söylemek için mikrofona dokun."; textSize = 16f
            gravity = Gravity.CENTER; setTextColor(0xFFCAD8E8.toInt()); setPadding(0, 12, 0, 24)
        }
        box.addView(heard)
        box.addView(Button(this).apply { text = "🎙 Konuş"; setOnClickListener { listen() } })
        box.addView(Button(this).apply {
            text = "Telefon kontrol iznini aç"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        setContentView(box)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10)
    }

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.text = "Bu cihazda konuşma tanıma yok."; return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) { status.text = "Dinliyorum…" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() { status.text = "Komut işleniyor…" }
            override fun onError(e: Int) { status.text = "Ses anlaşılamadı. Tekrar dene." }
            override fun onResults(b: Bundle?) {
                val s = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                heard.text = s; command(s)
            }
            override fun onPartialResults(b: Bundle?) {}
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
        })
    }

    private fun command(raw: String) {
        val s = raw.lowercase(Locale("tr", "TR"))
        when {
            "youtube" in s -> open("com.google.android.youtube")
            "instagram" in s -> open("com.instagram.android")
            "whatsapp" in s -> open("com.whatsapp")
            "geri" in s -> {
                VexoraAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                say("Geri gidiyorum.")
            }
            "ana ekran" in s || "ana sayfa" in s -> {
                VexoraAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                say("Ana ekrana dönüyorum.")
            }
            "aşağı kaydır" in s -> say(if (VexoraAccessibilityService.instance?.swipeDown() == true) "Aşağı kaydırıyorum." else "Telefon kontrol iznini açmalısın.")
            "kaydır" in s || "geç" in s -> say(if (VexoraAccessibilityService.instance?.swipeUp() == true) "Kaydırıyorum." else "Telefon kontrol iznini açmalısın.")
            s.startsWith("tıkla ") || s.startsWith("bas ") || s.startsWith("seç ") -> {
                val target = s.substringAfter(' ').trim()
                val ok = VexoraAccessibilityService.instance?.clickText(target) == true
                say(if (ok) "$target seçiliyor." else "$target yazısını bulamadım. Erişilebilirlik iznini kontrol et.")
            }
            else -> say("Bu komutu henüz tanımıyorum. YouTube, Instagram, WhatsApp, geri, ana ekran, kaydır veya tıkla komutlarını dene.")
        }
    }

    private fun open(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) { startActivity(intent); say("Uygulamayı açıyorum.") }
        else say("Bu uygulama bulunamadı veya açılamadı.")
    }

    private fun say(s: String) {
        status.text = s
        if (::tts.isInitialized) tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "reply")
    }
    override fun onInit(code: Int) { if (code == TextToSpeech.SUCCESS) tts.language = Locale("tr", "TR") }
    override fun onDestroy() {
        recognizer?.destroy()
        if (::tts.isInitialized) tts.shutdown()
        super.onDestroy()
    }
}

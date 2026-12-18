package ai.vexora.assistant

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

class VexoraAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: VexoraAccessibilityService? = null
            private set
    }

    private var backgroundTts: TextToSpeech? = null
    private val onlineAi by lazy { VexoraAiClient(this) }
    private val commandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (MainActivity.isActivityVisible) return
            val command = intent?.getStringExtra(VexoraWakeService.EXTRA_TEXT).orEmpty()
            if (command.isBlank()) return
            handleBackgroundCommand(command)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        backgroundTts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) backgroundTts?.language = Locale("tr", "TR")
        }
        val filter = IntentFilter(VexoraWakeService.ACTION_COMMAND)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(commandReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(commandReceiver, filter)
        }
    }

    private fun speakBackground(message: String) {
        backgroundTts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "vexora-background")
    }

    private fun handleOnlineBackgroundCommand(raw: String) {
        if (!onlineAi.isConfigured()) {
            speakBackground("Çevrim içi yapay zekâ bağlantısı kurulmamış. VEXORA ayarlarından API bağlantısını kur.")
            return
        }
        val screen = readVisibleText().take(1800)
        val prompt = """
            Kullanıcı VEXORA'ya şu sesli komutu verdi: $raw
            Görünür ekran metni: ${screen.ifBlank { "Ekran metni alınamadı." }}
            Komutu çevrim içi olarak değerlendir. Yalnızca şu JSON biçiminde cevap ver:
            {"say":"kısa Türkçe yanıt","steps":[{"action":"none","value":""}]}
            Tek bir güvenli sonraki adım seç. İzin verilen eylemler: none, open_app, back, home,
            scroll_up, scroll_down, read_screen, tap_text, type_text.
            Ekranda olmayan öğeyi tahmin etme. Mesaj gönderme, ödeme, satın alma, silme veya
            hesap değişikliği yapma. Bu işlemlerde yalnızca taslak/öneri sun ve onay iste.
        """.trimIndent()
        speakBackground("Çevrim içi yapay zekâya bağlanıyorum.")
        onlineAi.complete(prompt, org.json.JSONArray(), emptyList()) { response ->
            val parsed = runCatching { org.json.JSONObject(response) }.getOrNull()
            if (parsed == null) {
                speakBackground(response.take(500))
                return@complete
            }
            val say = parsed.optString("say").takeIf { it.isNotBlank() }.orEmpty()
            val step = parsed.optJSONArray("steps")?.optJSONObject(0)
            val action = step?.optString("action", "none") ?: "none"
            val value = step?.optString("value", "").orEmpty()
            val result = when (action) {
                "open_app" -> {
                    val apps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
                    val target = normalizeLabel(value)
                    val app = apps.firstOrNull { normalizeLabel(packageManager.getApplicationLabel(it).toString()) == target }
                        ?: apps.firstOrNull { normalizeLabel(packageManager.getApplicationLabel(it).toString()).contains(target) && target.length > 2 }
                    val launch = app?.let { packageManager.getLaunchIntentForPackage(it.packageName) }
                    if (launch != null) { launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(launch); "Uygulamayı açtım." }
                    else "Uygulamayı bulamadım."
                }
                "back" -> if (back()) "Geri gittim." else "Geri komutunu uygulayamadım."
                "home" -> if (home()) "Ana ekrana döndüm." else "Ana ekrana dönemedim."
                "scroll_up" -> if (scrollUp()) "Yukarı kaydırdım." else "Kaydıramadım."
                "scroll_down" -> if (scrollDown()) "Aşağı kaydırdım." else "Kaydıramadım."
                "read_screen" -> readVisibleText().take(1000).ifBlank { "Ekranı okuyamadım." }
                "tap_text" -> if (clickUniqueText(value)) "Ekrandaki öğeye dokundum." else "Öğeyi güvenle bulamadım."
                "type_text" -> if (typeIntoUnambiguousField(value)) "Metni yazdım." else "Güvenli bir metin alanı bulamadım."
                else -> ""
            }
            speakBackground(listOf(say, result).filter { it.isNotBlank() }.joinToString(" "))
        }
    }

    private fun handleBackgroundCommand(raw: String) {
        val command = normalizeLabel(raw)
            .removePrefix("hey vexora ").removePrefix("vexora ").trim()
        when {
            command in listOf("dur", "vexora dur", "iptal", "dinlemeyi durdur") -> {
                stopService(Intent(this, VexoraWakeService::class.java))
                speakBackground("Dinlemeyi durdurdum.")
            }
            command in listOf("geri", "geri git", "geri don") ->
                speakBackground(if (back()) "Geri gidiyorum." else "Geri komutunu uygulayamadım.")
            command in listOf("ana ekran", "ana ekrana don", "ana sayfa") ->
                speakBackground(if (home()) "Ana ekrana dönüyorum." else "Ana ekran komutu uygulanamadı.")
            command in listOf("son uygulamalar", "uygulama degistir") ->
                speakBackground(if (recents()) "Son uygulamaları açıyorum." else "Bu işlem yapılamadı.")
            command.contains("bildirim paneli") || command == "bildirimleri ac" ->
                speakBackground(if (notifications()) "Bildirimleri açıyorum." else "Bildirimler açılamadı.")
            command.contains("hizli ayarlar") ->
                speakBackground(if (quickSettings()) "Hızlı ayarları açıyorum." else "Hızlı ayarlar açılamadı.")
            command.contains("asagi kaydir") || command == "kaydir" ->
                speakBackground(if (scrollDown()) "Aşağı kaydırıyorum." else "Kaydıramadım.")
            command.contains("yukari kaydir") ->
                speakBackground(if (scrollUp()) "Yukarı kaydırıyorum." else "Kaydıramadım.")
            command.startsWith("ekrani oku") || command == "ne yaziyor" || command == "sayfayi oku" -> {
                val text = readVisibleText()
                speakBackground(if (text.isBlank()) "Ekrandaki yazıları okuyamadım." else text.take(1000))
            }
            command.startsWith("tikla ") || command.startsWith("bas ") || command.startsWith("sec ") -> {
                val target = command.substringAfter(' ').trim()
                speakBackground(if (clickUniqueText(target)) "$target öğesine dokunuyorum." else "$target öğesini tek ve güvenli biçimde bulamadım.")
            }
            command.startsWith("yaz ") || command.startsWith("metin yaz ") -> {
                val value = raw.substringAfter("yaz ", "").trim()
                speakBackground(if (value.isNotBlank() && typeIntoUnambiguousField(value)) "Metni yazdım." else "Metni güvenli bir yazı alanına yerleştiremedim.")
            }
            command.startsWith("ac ") || command.endsWith(" uygulamasini ac") ||
                command.endsWith(" uygulamasına aç") || command.endsWith(" gir") -> {
                val appName = command.removePrefix("ac ").removeSuffix(" uygulamasini ac")
                    .removeSuffix(" uygulamasına aç").removeSuffix(" gir").trim()
                val apps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
                val match = apps.firstOrNull { normalizeLabel(packageManager.getApplicationLabel(it).toString()) == appName }
                    ?: apps.firstOrNull { normalizeLabel(packageManager.getApplicationLabel(it).toString()).contains(appName) && appName.length > 2 }
                val launch = match?.let { packageManager.getLaunchIntentForPackage(it.packageName) }
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(launch)
                    speakBackground("${packageManager.getApplicationLabel(match)} uygulamasını açıyorum.")
                } else speakBackground("$appName uygulamasını bulamadım.")
            }
            else -> handleOnlineBackgroundCommand(raw)
        }
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun recents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun notifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun quickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    fun scrollUp(): Boolean = scroll(true)
    fun scrollDown(): Boolean = scroll(false)

    private fun scroll(up: Boolean): Boolean {
        val root = rootInActiveWindow ?: return swipe(up)
        fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isScrollable) return node
            for (i in 0 until node.childCount) {
                val found = findScrollable(node.getChild(i))
                if (found != null) return found
            }
            return null
        }
        val target = findScrollable(root)
        val action = if (up) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        return if (target != null && target.performAction(action)) true else swipe(up)
    }

    private fun swipe(up: Boolean): Boolean {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val from = if (up) .78f else .28f
        val to = if (up) .28f else .78f
        val path = Path().apply {
            moveTo(x, metrics.heightPixels * from)
            lineTo(x, metrics.heightPixels * to)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 350)).build()
        return dispatchGesture(gesture, null, null)
    }

    fun clickText(target: String): Boolean = clickUniqueText(target)

    fun typeText(value: String): Boolean = typeIntoUnambiguousField(value)

    private fun normalizeLabel(value: String): String =
        java.text.Normalizer.normalize(value.lowercase(Locale("tr", "TR")), java.text.Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "").replace("ı", "i").trim()

    fun activePackageName(): String = rootInActiveWindow?.packageName?.toString().orEmpty()

    fun isWhatsAppForeground(): Boolean =
        activePackageName() in setOf("com.whatsapp", "com.whatsapp.w4b")

    fun visibleTextContains(target: String): Boolean {
        val needle = normalizeLabel(target)
        if (needle.isBlank()) return false
        return normalizeLabel(readVisibleText()).contains(needle)
    }

    fun clickAnyUniqueText(targets: List<String>): Boolean {
        for (target in targets) if (clickUniqueText(target)) return true
        return false
    }

    fun clickExactText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val needle = normalizeLabel(target)
        if (needle.isBlank()) return false
        val exact = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val labels = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                .map(::normalizeLabel)
            if (labels.any { it == needle }) exact.add(node)
            for (i in 0 until node.childCount) visit(node.getChild(i))
        }
        visit(root)
        if (exact.size != 1) return false
        var candidate: AccessibilityNodeInfo? = exact.first()
        while (candidate != null) {
            if (candidate.isClickable && candidate.isEnabled)
                return candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            candidate = candidate.parent
        }
        return false
    }

    /**
     * Clicks only when the requested label has one unambiguous exact match,
     * or exactly one partial match. This avoids tapping the wrong person
     * when WhatsApp shows duplicate or similarly named contacts.
     */
    fun clickUniqueText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val needle = normalizeLabel(target)
        if (needle.isBlank()) return false
        val exact = mutableListOf<AccessibilityNodeInfo>()
        val partial = mutableListOf<AccessibilityNodeInfo>()

        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val labels = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                .map(::normalizeLabel).filter { it.isNotBlank() }
            if (labels.any { it == needle }) exact.add(node)
            else if (labels.any { it.contains(needle) }) partial.add(node)
            for (i in 0 until node.childCount) visit(node.getChild(i))
        }
        visit(root)
        val matches = when {
            exact.size == 1 -> exact
            exact.size > 1 -> return false
            partial.size == 1 -> partial
            else -> return false
        }
        var candidate: AccessibilityNodeInfo? = matches.first()
        while (candidate != null) {
            if (candidate.isClickable && candidate.isEnabled)
                return candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            candidate = candidate.parent
        }
        return false
    }

    /**
     * Sets text only when there is one editable field, or one currently focused
     * editable field. This prevents writing into an arbitrary field on complex screens.
     */
    fun typeIntoUnambiguousField(value: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val editable = mutableListOf<AccessibilityNodeInfo>()
        val sensitiveHints = listOf(
            "sifre", "parola", "password", "pin", "cvv", "cvc", "otp",
            "tek kullanimlik", "dogrulama kodu", "guvenlik kodu",
            "verification code", "security code", "sms kodu"
        )
        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val descriptor = normalizeLabel(
                listOfNotNull(
                    node.hintText?.toString(),
                    node.contentDescription?.toString(),
                    node.viewIdResourceName
                ).joinToString(" ")
            )
            val sensitive = node.isPassword || sensitiveHints.any { descriptor.contains(normalizeLabel(it)) }
            if (node.isEditable && node.isEnabled && !sensitive) editable.add(node)
            for (i in 0 until node.childCount) visit(node.getChild(i))
        }
        visit(root)
        val focused = editable.filter { it.isFocused }
        val field = when {
            focused.size == 1 -> focused.first()
            focused.size > 1 -> return false
            editable.size == 1 -> editable.first()
            else -> return false
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun readVisibleLines(): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val lines = LinkedHashSet<String>()
        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null || node.isPassword) return
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines.add(it) }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines.add(it) }
            for (i in 0 until node.childCount) collect(node.getChild(i))
        }
        collect(root)
        return lines.take(100)
    }

    fun readVisibleText(): String {
        val root = rootInActiveWindow ?: return ""
        val lines = LinkedHashSet<String>()
        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null || node.isPassword) return
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines.add(it) }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines.add(it) }
            for (i in 0 until node.childCount) collect(node.getChild(i))
        }
        collect(root)
        return lines.take(35).joinToString(". ")
    }

    override fun onDestroy() {
        try { unregisterReceiver(commandReceiver) } catch (_: Exception) {}
        backgroundTts?.stop()
        backgroundTts?.shutdown()
        backgroundTts = null
        if (instance === this) instance = null
        super.onDestroy()
    }
}

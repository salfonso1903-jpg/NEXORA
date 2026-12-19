package ai.vexora.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.text.Normalizer
import java.util.Locale

/**
 * User-enabled bridge for ordinary UI navigation.
 *
 * It only acts after the user explicitly enables VEXORA in Android Accessibility settings.
 * Protected/system-secure screens and recognized financial apps are deliberately excluded.
 * Screen text is read locally and is never forwarded by this service.
 */
class VexoraAccessibilityService : AccessibilityService() {
    @Volatile private var lastForegroundPackage: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        lastForegroundPackage = runCatching { currentRoot()?.packageName?.toString() }.getOrNull()
        active = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageId = event.packageName?.toString().orEmpty()
        val isWindowChange = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        if (isWindowChange && packageId.isNotBlank() &&
            packageId != packageName && packageId != "com.android.systemui" &&
            packageId != "android") {
            lastForegroundPackage = packageId
        }
    }
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (active === this) active = null
        lastForegroundPackage = null
        super.onDestroy()
    }

    private fun currentRoot(): AccessibilityNodeInfo? = rootInActiveWindow

    private fun nodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val result = ArrayList<AccessibilityNodeInfo>()
        val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        while (pending.isNotEmpty() && result.size < 500) {
            val node = pending.removeFirst()
            result.add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { pending.add(it) }
        }
        return result
    }

    private fun normalized(value: CharSequence?): String =
        Normalizer.normalize(value?.toString()?.lowercase(Locale("tr", "TR")).orEmpty(), Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "")
            .replace("ı", "i")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun fieldDescriptor(node: AccessibilityNodeInfo): String {
        val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString().orEmpty() else ""
        return listOf(
            node.text?.toString().orEmpty(),
            node.contentDescription?.toString().orEmpty(),
            node.viewIdResourceName.orEmpty(),
            hint
        ).joinToString(" ")
    }

    private fun isSensitiveField(node: AccessibilityNodeInfo): Boolean =
        VexoraSafetyRules.isSensitiveField(node.isPassword, fieldDescriptor(node))

    private fun isFinancialScreen(root: AccessibilityNodeInfo?): Boolean {
        if (root == null) return false
        val packageId = root.packageName?.toString().orEmpty()
        val visibleText = nodes(root).asSequence()
            .filter { it.isVisibleToUser }
            .map { listOf(it.text?.toString().orEmpty(), it.contentDescription?.toString().orEmpty()).joinToString(" ") }
            .joinToString(" ")
        return VexoraSafetyRules.isFinancialContext(packageId, visibleText)
    }

    private fun clickText(query: String): String {
        val root = currentRoot() ?: return "Aktif ekranı okuyamıyorum. Erişilebilirlik hizmetinin açık olduğundan emin ol."
        if (isFinancialScreen(root)) return "Güvenlik için bankacılık ve ödeme ekranlarında otomatik dokunma kapalı."
        if (query.isBlank()) return "Hangi düğmeye dokunmamı istediğini söyle."
        val wanted = normalized(query)
        val candidates = nodes(root).filter { node ->
            node.isVisibleToUser && (
                normalized(node.text) == wanted ||
                normalized(node.contentDescription) == wanted ||
                normalized(node.viewIdResourceName) == wanted ||
                normalized(node.text).contains(wanted) ||
                normalized(node.contentDescription).contains(wanted) ||
                normalized(node.viewIdResourceName).contains(wanted)
            )
        }
        if (candidates.isEmpty()) return "Ekranda '$query' öğesini bulamadım."

        // Prefer an exact, clickable match so a caption containing the same word
        // does not win over the actual navigation control.
        val ordered = candidates.sortedByDescending { node ->
            if (normalized(node.text) == wanted || normalized(node.contentDescription) == wanted ||
                normalized(node.viewIdResourceName) == wanted) 2 else 1
        }
        for (match in ordered) {
            var target: AccessibilityNodeInfo? = match
            while (target != null) {
                if (target.isClickable && target.isEnabled) {
                    if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return "'$query' öğesine dokundum."
                    }
                    break
                }
                target = target.parent
            }
            // Some app navigation icons expose a label but no clickable node.
            // A guarded tap on that label's visible bounds is a final fallback.
            val bounds = android.graphics.Rect()
            match.getBoundsInScreen(bounds)
            if (bounds.width() > 4 && bounds.height() > 4) {
                val path = Path().apply {
                    val centerX = bounds.exactCenterX()
                    val centerY = bounds.exactCenterY()
                    moveTo(centerX, centerY)
                    lineTo(centerX + 1f, centerY + 1f)
                }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
                    .build()
                if (dispatchGesture(gesture, null, null)) {
                    return "'$query' öğesine dokunma hareketini gönderdim."
                }
            }
        }
        return "'$query' bulundu ancak Android dokunma işlemini kabul etmedi."
    }

    /**
     * Opens the first visible result card in the current app. Used only after an
     * explicit "open the first/top result" request or a media-play request.
     */
    private fun clickFirstSearchResult(expectedQuery: String): String {
        val root = currentRoot() ?: return "Arama sonuçlarını okuyamıyorum."
        if (root.packageName?.toString() == packageName) return "Ön planda kontrol edilecek başka bir uygulama yok."
        if (isFinancialScreen(root)) return "Güvenlik için finans ekranlarında otomatik seçim yapmıyorum."
        val rootBounds = android.graphics.Rect()
        root.getBoundsInScreen(rootBounds)
        val rootHeight = rootBounds.height()
        if (rootHeight <= 0) return "Sonuçların bulunduğu alanı belirleyemedim."

        val excluded = setOf(
            "home", "shorts", "subscriptions", "library", "you", "search",
            "ara", "ana sayfa", "kisalar", "abonelikler", "kitaplik",
            "bildirimler", "notifications", "comments", "share", "like",
            "music", "muzik", "songs", "videos", "all", "live", "recent",
            "filters", "filtreler", "hepsi", "tum", "sarkilar", "videolar"
        )
        data class Candidate(
            val label: String,
            val top: Int,
            val textLength: Int,
            val queryScore: Int,
            val target: AccessibilityNodeInfo
        )

        val candidates = nodes(root).mapNotNull { node ->
            if (!node.isVisibleToUser || node.isEditable || isSensitiveField(node)) return@mapNotNull null
            val label = node.text?.toString()?.trim().orEmpty()
                .ifBlank { node.contentDescription?.toString()?.trim().orEmpty() }
            val normalizedLabel = normalized(label)
            if (label.length < 5 || normalizedLabel in excluded ||
                excluded.any { normalizedLabel.startsWith(it + " ") }) return@mapNotNull null

            val labelBounds = android.graphics.Rect()
            node.getBoundsInScreen(labelBounds)
            if (labelBounds.isEmpty ||
                labelBounds.top < rootBounds.top + (rootHeight * 0.14f).toInt() ||
                labelBounds.bottom > rootBounds.bottom - (rootHeight * 0.06f).toInt()) {
                return@mapNotNull null
            }

            var target: AccessibilityNodeInfo? = node
            var clickable: AccessibilityNodeInfo? = null
            var depth = 0
            while (target != null && depth < 7) {
                if (target.isClickable && target.isEnabled) {
                    clickable = target
                    break
                }
                target = target.parent
                depth++
            }
            val hit = clickable ?: return@mapNotNull null
            val hitBounds = android.graphics.Rect()
            hit.getBoundsInScreen(hitBounds)
            if (hitBounds.width() < 40 || hitBounds.height() < 25 ||
                hitBounds.top < rootBounds.top + (rootHeight * 0.12f).toInt()) return@mapNotNull null

            val queryTokens = normalized(expectedQuery).split(" ").filter { it.length > 2 }.distinct()
            val score = queryTokens.count { normalizedLabel.contains(it) }
            Candidate(label, labelBounds.top, label.length, score, hit)
        }.distinctBy { "${it.label}|${it.top}" }

        val first = candidates.sortedWith(
            compareByDescending<Candidate> { it.queryScore }
                .thenBy { it.top }
                .thenByDescending { it.textLength }
        ).firstOrNull() ?: return "Ekranda açılabilir bir arama sonucu bulamadım."

        if (first.target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return "İlk arama sonucunu açtım: ${first.label.take(100)}"
        }
        val bounds = android.graphics.Rect()
        first.target.getBoundsInScreen(bounds)
        val path = Path().apply {
            moveTo(bounds.exactCenterX(), bounds.exactCenterY())
            lineTo(bounds.exactCenterX() + 1f, bounds.exactCenterY() + 1f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
            .build()
        return if (dispatchGesture(gesture, null, null))
            "İlk arama sonucuna dokunma hareketini gönderdim: ${first.label.take(100)}"
        else "İlk arama sonucuna dokunamadım."
    }

    private fun focusSearchField(): String {
        val root = currentRoot() ?: return "Aktif ekranda arama alanı bulamadım."
        if (isFinancialScreen(root)) return "Güvenlik için finans ekranlarında arama alanına otomatik odaklanmıyorum."
        val fields = nodes(root).filter { it.isVisibleToUser && it.isEditable && it.isEnabled && !isSensitiveField(it) }
        if (fields.isEmpty()) return "Ekranda erişilebilir bir arama kutusu bulamadım."
        val target = fields.firstOrNull {
            val descriptor = normalized(fieldDescriptor(it))
            descriptor.contains("ara") || descriptor.contains("search") ||
                descriptor.contains("query") || descriptor.contains("bul")
        } ?: fields.first()
        if (target.isFocused) return "Arama alanı zaten hazır."
        return if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            "Arama alanına odaklandım."
        else "Arama alanına odaklanamadım."
    }

    private fun typeText(text: String): String {
        val root = currentRoot() ?: return "Aktif ekranda yazı alanı bulamadım."
        if (isFinancialScreen(root)) return "Güvenlik için bankacılık ve ödeme ekranlarına otomatik metin yazmıyorum."
        if (text.isBlank()) return "Yazılacak metni söyle."
        val editable = nodes(root).firstOrNull { it.isVisibleToUser && it.isEditable && it.isFocused && it.isEnabled }
            ?: return "Etkin yazı alanı bulamadım. Önce yazmak istediğin kutuya dokun."
        if (isSensitiveField(editable)) {
            return "Güvenlik için VEXORA parola, PIN, OTP, CVV veya doğrulama kodu alanlarına otomatik yazı yazmaz."
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return if (editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            "Metni yazı alanına girdim. Göndermeden önce kontrol et."
        else "Bu alana metin yazılamadı."
    }

    private fun submitSearch(): String {
        val root = currentRoot() ?: return "Arama ekranı bulunamadı."
        if (isFinancialScreen(root)) return "Güvenlik için finans ekranlarında arama gönderemem."
        val field = nodes(root).firstOrNull {
            it.isVisibleToUser && it.isEditable && it.isFocused && it.isEnabled && !isSensitiveField(it)
        } ?: return "Gönderilecek etkin arama alanı bulamadım."
        return if (Build.VERSION.SDK_INT >= 30 &&
            field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
            "Arama isteğini gönderdim."
        } else {
            "Arama metni alana yazıldı. Sonuçları görmek için klavyedeki Ara tuşuna dokun."
        }
    }

    private fun scroll(direction: String): String {
        val root = currentRoot() ?: return "Kaydırılacak ekran bulunamadı."
        if (isFinancialScreen(root)) return "Güvenlik için bankacılık ve ödeme ekranlarında otomatik kaydırma kapalı."
        val forward = direction == "down"
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val scrollable = nodes(root).firstOrNull { it.isVisibleToUser && it.isScrollable }
        if (scrollable != null && scrollable.performAction(action)) {
            return if (forward) "Aşağı kaydırdım." else "Yukarı kaydırdım."
        }
        val bounds = android.graphics.Rect()
        root.getBoundsInScreen(bounds)
        if (bounds.width() <= 0 || bounds.height() <= 0) return "Ekran kaydırma alanı bulunamadı."
        val x = bounds.centerX().toFloat()
        val fromY = if (forward) bounds.top + bounds.height() * 0.78f else bounds.top + bounds.height() * 0.25f
        val toY = if (forward) bounds.top + bounds.height() * 0.25f else bounds.top + bounds.height() * 0.78f
        val path = Path().apply { moveTo(x, fromY); lineTo(x, toY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 380))
            .build()
        return if (dispatchGesture(gesture, null, null))
            if (forward) "Aşağı kaydırma hareketini yaptım." else "Yukarı kaydırma hareketini yaptım."
        else "Kaydırma hareketi Android tarafından kabul edilmedi."
    }

    private fun readScreen(): String {
        val root = currentRoot() ?: return "Aktif ekran içeriğine erişemedim."
        if (isFinancialScreen(root)) return "Güvenlik için banka ve ödeme ekranlarının içeriğini okumuyorum."
        val lines = nodes(root).asSequence()
            .filter { it.isVisibleToUser && !it.isEditable && !isSensitiveField(it) }
            .map { it.text?.toString()?.trim().orEmpty().ifBlank { it.contentDescription?.toString()?.trim().orEmpty() } }
            .filter { it.length > 1 && !VexoraSafetyRules.isSensitiveDisplayText(it) }
            .distinct()
            .take(60)
            .toList()
        return if (lines.isEmpty()) "Ekranda okunabilir metin bulamadım."
        else "Ekranda gördüklerim: " + lines.joinToString(". ").take(2500)
    }

    /**
     * Local-only confirmation aid. Unlike readScreen(), this may include ordinary
     * editable message fields so an explicitly confirmed message can be verified
     * before tapping Send. Credential fields, numeric-code lines and finance screens
     * remain excluded. This action is never included in remote AI screen context.
     */
    private fun readScreenForLocalVerification(): String {
        val root = currentRoot() ?: return "Doğrulama için aktif ekran okunamadı."
        if (isFinancialScreen(root)) return "Güvenlik için finans ekranında doğrulama yapılamaz."
        val lines = nodes(root).asSequence()
            .filter { it.isVisibleToUser && !isSensitiveField(it) }
            .map {
                it.text?.toString()?.trim().orEmpty()
                    .ifBlank { it.contentDescription?.toString()?.trim().orEmpty() }
            }
            .filter { it.length > 1 && !VexoraSafetyRules.isSensitiveDisplayText(it) }
            .distinct()
            .take(60)
            .toList()
        return if (lines.isEmpty()) "Doğrulama için okunabilir metin bulunamadı."
        else lines.joinToString(" • ").take(2500)
    }

    private fun global(action: String): String {
        val actionId = when (action) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            else -> return "Bu sistem hareketini tanımadım."
        }
        return if (performGlobalAction(actionId)) {
            when (action) {
                "back" -> "Geri gittim."
                "home" -> "Ana ekranı açtım."
                "recents" -> "Son uygulamaları açtım."
                "notifications" -> "Bildirim panelini açtım."
                else -> "Hızlı ayarları açtım."
            }
        } else "Android bu sistem hareketine izin vermedi."
    }

    companion object {
        @Volatile private var active: VexoraAccessibilityService? = null

        fun perform(action: String, value: String = ""): String {
            val service = active
                ?: return "Telefon kontrolü kapalı. Android Ayarlar > Erişilebilirlik bölümünden VEXORA hizmetini etkinleştir."
            return runCatching { service.execute(action, value) }.getOrElse {
                "Erişilebilirlik işlemi başarısız oldu: ${it.message ?: "bilinmeyen hata"}"
            }
        }

        fun isActive(): Boolean = active != null

        fun foregroundPackage(): String? {
            val service = active ?: return null
            return runCatching {
                service.currentRoot()?.packageName?.toString()
                    ?.takeIf { it.isNotBlank() && it != service.packageName }
                    ?: service.lastForegroundPackage
            }.getOrNull()
        }

        fun isForegroundPackage(packageName: String): Boolean =
            foregroundPackage() == packageName

        fun isFinancialScreenActive(): Boolean {
            val service = active ?: return false
            return runCatching { service.isFinancialScreen(service.currentRoot()) }.getOrDefault(false)
        }

        private fun VexoraAccessibilityService.execute(action: String, value: String): String =
            when (action) {
                "back", "home", "recents", "notifications", "quick_settings" -> global(action)
                "tap_text" -> clickText(value)
                "tap_first_result" -> clickFirstSearchResult(value)
                "type_text" -> typeText(value)
                "focus_search_field" -> focusSearchField()
                "submit_search" -> submitSearch()
                "scroll_down" -> scroll("down")
                "scroll_up" -> scroll("up")
                "read_screen" -> readScreen()
                "read_screen_local" -> readScreenForLocalVerification()
                else -> "Bu telefon işlemi henüz desteklenmiyor."
            }
    }
}

package ai.vexora.assistant

import android.accessibilityservice.AccessibilityService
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

    override fun onServiceConnected() { super.onServiceConnected(); instance = this }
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

    fun clickText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val needle = target.lowercase(Locale("tr", "TR"))
        fun visit(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            val label = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                .joinToString(" ").lowercase(Locale("tr", "TR"))
            if (label.contains(needle)) {
                var candidate: AccessibilityNodeInfo? = node
                while (candidate != null) {
                    if (candidate.isClickable && candidate.isEnabled)
                        return candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    candidate = candidate.parent
                }
            }
            for (i in 0 until node.childCount) if (visit(node.getChild(i))) return true
            return false
        }
        return visit(root)
    }

    fun typeText(value: String): Boolean {
        val root = rootInActiveWindow ?: return false
        fun findFocused(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isFocused && node.isEditable) return node
            for (i in 0 until node.childCount) {
                val found = findFocused(node.getChild(i))
                if (found != null) return found
            }
            return null
        }
        val field = findFocused(root) ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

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
        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isEditable && node.isEnabled) editable.add(node)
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

    fun readVisibleText(): String {
        val root = rootInActiveWindow ?: return ""
        val lines = LinkedHashSet<String>()
        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null) return
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines.add(it) }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines.add(it) }
            for (i in 0 until node.childCount) collect(node.getChild(i))
        }
        collect(root)
        return lines.take(35).joinToString(". ")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }
}

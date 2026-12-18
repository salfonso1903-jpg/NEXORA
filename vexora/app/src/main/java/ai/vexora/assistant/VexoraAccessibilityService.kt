package ai.vexora.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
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

    fun swipeUp(): Boolean = swipe(.78f, .28f)
    fun swipeDown(): Boolean = swipe(.28f, .78f)

    private fun swipe(from: Float, to: Float): Boolean {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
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

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }
}

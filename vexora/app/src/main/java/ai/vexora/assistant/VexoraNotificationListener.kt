package ai.vexora.assistant

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Optional, user-authorized notification bridge.
 * Banking, payment, authentication and one-time-code notifications are excluded.
 * Notification text is stored locally only and is never uploaded by this service.
 */
class VexoraNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && body.isBlank()) return
        val searchable = (sbn.packageName + " " + title + " " + body).lowercase()
        val blocked = listOf(
            "bank", "banka", "payment", "ödeme", "odeme", "wallet", "cüzdan",
            "cuzdan", "otp", "one-time", "verification code", "doğrulama kodu",
            "dogrulama kodu", "şifre", "sifre", "password", "pin", "cvv",
            "security code", "güvenlik kodu", "guvenlik kodu", "transfer"
        )
        if (blocked.any { searchable.contains(it) }) return

        val prefs = getSharedPreferences("vexora_notifications", Context.MODE_PRIVATE)
        val current = runCatching { JSONArray(prefs.getString("recent", "[]")) }.getOrDefault(JSONArray())
        val item = JSONObject()
            .put("package", sbn.packageName.take(160))
            .put("title", title.take(240))
            .put("text", body.take(600))
            .put("time", sbn.postTime)
        val next = JSONArray()
        next.put(item)
        for (i in 0 until minOf(current.length(), 29)) {
            val old = current.optJSONObject(i) ?: continue
            next.put(old)
        }
        prefs.edit().putString("recent", next.toString()).apply()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = Unit
}

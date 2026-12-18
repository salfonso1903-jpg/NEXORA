package ai.vexora.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * VEXORA cloud AI client. The provider key stays in Supabase Edge Function secrets;
 * this Android client only carries the public Supabase publishable key and a short-lived user JWT.
 */
class VexoraAiClient(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("vexora_cloud_session", Context.MODE_PRIVATE)

    fun isConfigured(): Boolean = true
    fun endpoint(): String = "$PROJECT_URL/functions/v1/vexora-ai"
    fun model(): String = "server-managed"

    // Kept for compatibility with the existing settings screen; provider credentials are never stored here.
    fun saveConfig(endpoint: String, model: String, apiKey: String) {
        require(endpoint.isBlank() || endpoint.startsWith("https://")) { "Yalnızca HTTPS adresi kullanılabilir." }
        require(apiKey.isBlank()) { "OpenAI anahtarı uygulamaya girilmez; Supabase sunucu secret alanında saklanır." }
    }

    fun complete(userText: String, conversation: JSONArray, memories: List<String>, callback: (String) -> Unit) {
        executor.execute {
            val result = runCatching {
                val token = getValidAccessToken()
                val messages = JSONArray()
                val historyStart = (conversation.length() - VexoraRequestPolicy.MAX_HISTORY_MESSAGES).coerceAtLeast(0)
                for (i in historyStart until conversation.length()) {
                    val item = conversation.optJSONObject(i) ?: continue
                    val role = item.optString("role")
                    val text = item.optString("content")
                    if (VexoraRequestPolicy.isValidMessage(role, text)) {
                        messages.put(JSONObject().put("role", role).put("content", text))
                    }
                }
                val prompt = buildString {
                    append(VexoraRequestPolicy.trimUserText(userText))
                    val safeMemories = memories.take(VexoraRequestPolicy.MAX_MEMORY_ITEMS)
                    if (safeMemories.isNotEmpty()) {
                        append("\n\nKullanıcının daha önce kaydettiği bağlam (yalnızca sorarsa kullan):\n")
                        append(safeMemories.joinToString("\n") {
                            "- " + it.take(VexoraRequestPolicy.MAX_MEMORY_ITEM_CHARS)
                        })
                    }
                }.take(10000)
                messages.put(JSONObject().put("role", "user").put("content", prompt))
                val connection = (URL(endpoint()).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 45000
                    doOutput = true
                    setRequestProperty("apikey", PUBLISHABLE_KEY)
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    connection.outputStream.use {
                        it.write(JSONObject().put("messages", messages).toString().toByteArray(Charsets.UTF_8))
                    }
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    val json = runCatching { JSONObject(response) }.getOrNull()
                    if (code !in 200..299) throw IllegalStateException(json?.optString("error")?.takeIf { it.isNotBlank() } ?: "VEXORA sunucusu HTTP $code yanıtı verdi.")
                    json?.optString("content")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalStateException("VEXORA sunucusu boş yanıt verdi.")
                } finally {
                    connection.disconnect()
                }
            }.getOrElse { "Çevrim içi yapay zekâ bağlantı hatası: ${it.message ?: "Bilinmeyen hata"}" }
            Handler(Looper.getMainLooper()).post { callback(result) }
        }
    }

    private fun getValidAccessToken(): String {
        val current = prefs.getString("access_token", null)
        val expiresAt = prefs.getLong("expires_at", 0L)
        if (!current.isNullOrBlank() && System.currentTimeMillis() < expiresAt - 60_000L) return current

        val refresh = prefs.getString("refresh_token", null)
        if (!refresh.isNullOrBlank()) {
            val refreshed = runCatching {
                requestJson("$PROJECT_URL/auth/v1/token?grant_type=refresh_token",
                    JSONObject().put("refresh_token", refresh))
            }.getOrNull()
            if (refreshed != null && refreshed.has("access_token")) {
                saveSession(refreshed)
                return refreshed.getString("access_token")
            }
        }

        val session = requestJson("$PROJECT_URL/auth/v1/signup", JSONObject().put("data", JSONObject()))
        val access = session.optString("access_token")
        if (access.isBlank()) throw IllegalStateException("Anonim oturum açılamadı. Supabase Auth ayarlarını kontrol et.")
        saveSession(session)
        return access
    }

    private fun requestJson(url: String, body: JSONObject): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("apikey", PUBLISHABLE_KEY)
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val error = runCatching { JSONObject(text).optString("msg").ifBlank { JSONObject(text).optString("message") } }.getOrNull()
                throw IllegalStateException(error?.takeIf { it.isNotBlank() } ?: "Supabase oturum servisi HTTP $code yanıtı verdi.")
            }
            return JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    private fun saveSession(session: JSONObject) {
        val access = session.optString("access_token")
        val refresh = session.optString("refresh_token")
        val expiresIn = session.optLong("expires_in", 3600L)
        prefs.edit()
            .putString("access_token", access)
            .putString("refresh_token", refresh)
            .putLong("expires_at", System.currentTimeMillis() + expiresIn * 1000L)
            .apply()
    }

    companion object {
        private const val PROJECT_URL = "https://uziefomdqnwdbbgudklt.supabase.co"
        private const val PUBLISHABLE_KEY = "sb_publishable_ohN6XXu2lI2S41yF-fH4Rw_s02h3qPR"
        private val executor = Executors.newSingleThreadExecutor()
    }
}

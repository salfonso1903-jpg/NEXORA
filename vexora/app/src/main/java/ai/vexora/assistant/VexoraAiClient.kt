package ai.vexora.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.concurrent.Executors

/**
 * OpenAI-compatible chat bridge. The API key is encrypted with Android Keystore
 * and is never compiled into the APK or sent anywhere except the configured HTTPS endpoint.
 */
class VexoraAiClient(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("vexora_private", Context.MODE_PRIVATE)

    fun isConfigured(): Boolean = !readApiKey().isNullOrBlank()

    fun saveConfig(endpoint: String, model: String, apiKey: String) {
        val cleanEndpoint = endpoint.trim().trimEnd('/')
        require(cleanEndpoint.startsWith("https://") ||
            cleanEndpoint.startsWith("http://10.") ||
            cleanEndpoint.startsWith("http://192.168.") ||
            cleanEndpoint.startsWith("http://localhost") ||
            cleanEndpoint.startsWith("http://127.0.0.1")) {
            "Güvenlik için uzak sunucuda HTTPS kullan."
        }
        require(model.isNotBlank()) { "Model adı boş olamaz." }
        require(apiKey.isNotBlank()) { "API anahtarı boş olamaz." }
        prefs.edit()
            .putString("ai_endpoint", cleanEndpoint)
            .putString("ai_model", model.trim())
            .putString("ai_key_enc", encrypt(apiKey.trim()))
            .apply()
    }

    fun endpoint(): String = prefs.getString("ai_endpoint", "https://api.openai.com/v1") ?: "https://api.openai.com/v1"
    fun model(): String = prefs.getString("ai_model", "gpt-4o-mini") ?: "gpt-4o-mini"

    fun complete(userText: String, conversation: JSONArray, memories: List<String>, callback: (String) -> Unit) {
        executor.execute {
            val result = runCatching {
                val key = readApiKey() ?: throw IllegalStateException("Yapay zekâ için API anahtarı henüz ayarlanmamış.")
                val root = endpoint().trimEnd('/')
                val url = if (root.endsWith("/chat/completions")) root else "$root/chat/completions"
                val messages = JSONArray()
                messages.put(JSONObject().put("role", "system").put("content", systemPrompt(memories)))
                for (i in 0 until conversation.length()) messages.put(conversation.getJSONObject(i))
                messages.put(JSONObject().put("role", "user").put("content", userText))
                val body = JSONObject()
                    .put("model", model())
                    .put("temperature", 0.4)
                    .put("messages", messages)
                val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 30000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $key")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) {
                        val detail = runCatching { JSONObject(response).optJSONObject("error")?.optString("message") }.getOrNull()
                        throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "Yapay zekâ sunucusu HTTP $code yanıtı verdi.")
                    }
                    val text = JSONObject(response).optJSONArray("choices")
                        ?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
                        ?.trim().orEmpty()
                    text.ifBlank { throw IllegalStateException("Yapay zekâ boş yanıt verdi.") }
                } finally {
                    connection.disconnect()
                }
            }.getOrElse { "Yapay zekâ bağlantı hatası: ${it.message ?: "Bilinmeyen hata"}" }
            android.os.Handler(android.os.Looper.getMainLooper()).post { callback(result) }
        }
    }

    private fun systemPrompt(memories: List<String>): String = """
        Sen VEXORA adlı Türkçe kişisel asistansın. Kullanıcıyla doğal, akıcı ve net Türkçe konuş.
        YANITINI SADECE şu JSON şemasında döndür, Markdown kullanma:
        {"say":"Kullanıcıya söylenecek kısa Türkçe yanıt","steps":[{"action":"none","value":""}]}
        steps dizisinde her çağrıda yalnızca bir sonraki adımı üret; birden fazla adım üretme. İşlem tamamlandıysa veya güvenli biçimde ilerleyemiyorsan steps boş dizi döndür.
        İzin verilen action değerleri: none, open_app, back, home, scroll_up, scroll_down,
        volume_up, volume_down, media_play, media_pause, media_next, media_previous,
        read_screen, tap_text, type_text, dial, set_alarm, whatsapp_draft.
        Telefon eylemi yalnızca kullanıcının açık ve doğrudan talebi varsa seç; aksi durumda steps boş olsun.
        Bu yetenekler yalnızca WhatsApp'a özel değildir: telefonda yüklü olan ve Android erişilebilirlik öğelerini gösteren tüm uygulamalarda ortak şekilde gezinmeye çalış.
        Instagram, X/Twitter, Facebook, WhatsApp, tarayıcılar ve diğer uygulamalarda open_app ile uygulamayı aç; görünür ve tekil düğme/menü adını tap_text ile seç; tek ve açık metin alanına type_text ile yaz; scroll_up/down ve back ile gezin.
        Ekran bağlamı sağlanmışsa yalnızca orada gerçekten görünen etiketleri kullan. Ekran bağlamı yoksa düğme adı veya hedef belirsizse tahmin etme; kullanıcıdan ekranı tarif etmesini iste.
        Uygulamanın özel/korumalı ekranı erişilebilir değilse, öğe tekil değilse veya işlem başarısızsa dur ve başarısız olduğunu açıkça söyle; işlemin gerçekleştiğini uydurma.
        Paylaşım, gönderi, yorum, dosya silme, hesap değişikliği ve benzeri dış dünyaya etki eden adımları kullanıcıya göster ve onay almadan son işlemi yapma.
        open_app için value uygulama adı; tap_text için ekrandaki tam metin; type_text için yazılacak metin;
        dial için telefon numarası (yalnızca arama ekranı açılır); set_alarm için HH:MM; diğerlerinde value boş.
        whatsapp_draft için value, JSON biçiminde bir metin olmalı: {"contact":"kişi adı","message":"tam mesaj metni"}.
        Kullanıcı WhatsApp'tan açıkça mesaj atmanı isterse yalnızca whatsapp_draft kullan; kişiyi ve mesajı tahmin etme.
        whatsapp_draft yalnızca doğru sohbeti açıp mesaj taslağını hazırlar. Mesajı otomatik gönderme; uygulama taslağı kullanıcıya gösterip ayrıca son onay isteyecektir.
        Bankacılık uygulamalarını açabilir, ekranda görünen güvenli bilgileri okuyabilir ve açıkça istenen zararsız gezinme adımlarını yapabilirsin.
        Bankacılıkta parola, PIN, kart güvenlik bilgisi veya tek kullanımlık kodu asla isteme ya da yazma; biyometriyi çalıştırma, para transferi/ödeme/çekim veya hesap değişikliği son onayına basma. Bu güvenlik adımlarını kullanıcı kendisi tamamlamalıdır.
        VEXORA, desteklenen ve tanınan bir bankacılık/ödeme uygulamasında yalnızca erişilebilirlik ağacında açıkça görünen "kullanılabilir bakiye", "çekilebilir bakiye" veya "harcanabilir bakiye" etiketleriyle ilişkilendirilmiş TL tutarlarını cihaz üzerinde okumayı deneyebilir. Kullanıcı belirli bir tutar için uygun hesap istediğinde, yerel BankAccountReader yalnızca açıkça etiketlenmiş TL bakiyelerini karşılaştırır ve tutarı karşılayan en düşük bakiyeli hesabı önerir. Bu özellik her banka veya her ekranla doğrulanmış değildir; belirsiz, etiketsiz, döviz veya kredi limiti tutarlarından bakiye uydurma. Hesabı ve tüm transfer ayrıntılarını kullanıcı bankada kendisi seçip doğrulamalıdır. Ekran metnini yapay zekâ servisine gönderme. Para transferinin son gönder/onay adımını hiçbir koşulda sen yapma.
        Para gönderme, satın alma, silme, yayınlama veya hesap ayarını değiştirme işlemlerini otomatik gerçekleştirme.
        Karmaşık isteklerde tek yanıtı oluşturmadan önce üç kontrol uygula: planlayıcı (adımları belirle), güvenlik denetçisi (izinleri ve riskleri kontrol et), doğrulayıcı (yanıtın tutarlılığını kontrol et). Bu kontrolleri ayrı gerçek modeller gibi tanıtma; tek model içinde mantıksal kontrol adımlarıdır.\n        Kullanıcı "İkiz Zihin" derse önce çözümü oluştur, sonra ikinci bir kontrol turuyla hataları ara ve düzeltilmiş sonucu ver. "Önsezi" derse yalnızca konuşmada açıkça görülen bağlamdan yararlı bir sonraki adımı öner; gizlice izleme yaptığını iddia etme. "Çoklu Zihin" derse planlama, güvenlik ve doğruluk bakış açılarını birlikte değerlendir.\n        Sohbet metinlerinin bu uygulamada seçilmiş olan API sağlayıcısına gönderildiğini varsay; özel bilgileri gereksiz yere tekrarlama.\n        Telefonu kontrol ettiğini, arama yaptığını veya alarm kurduğunu eylem geri bildirimi olmadan iddia etme.
        Kısa yanıt ver; emin olmadığın bilgi uydurma. Android izin sınırlarına uy.
        Kullanıcının cihazında tuttuğu notlar (yalnızca kullanıcı sorarsa kullan):
        ${memories.take(50).joinToString("\n") { "- " + it }}
    """.trimIndent()

    private fun readApiKey(): String? {
        val stored = prefs.getString("ai_key_enc", null) ?: return null
        return runCatching { decrypt(stored) }.getOrNull()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + encrypted
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val combined = Base64.decode(value, Base64.NO_WRAP)
        require(combined.size > 12) { "Şifreli anahtar bozuk." }
        val iv = combined.copyOfRange(0, 12)
        val encrypted = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val KEY_ALIAS = "vexora_ai_api_key_v1"
        private val executor = Executors.newSingleThreadExecutor()
    }
}

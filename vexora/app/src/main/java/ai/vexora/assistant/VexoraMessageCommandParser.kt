package ai.vexora.assistant

import java.text.Normalizer
import java.util.Locale

internal data class VexoraMessageRequest(
    val contact: String,
    val message: String,
    val channel: String,
    val requestSend: Boolean
)

/**
 * Deterministic parser for concise Turkish message commands.
 * The caller still verifies the selected contact and asks before sending.
 */
internal object VexoraMessageCommandParser {
    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(Locale("tr", "TR")), Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "")
            .replace("ı", "i")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun isRecipientPromptRequest(raw: String): Boolean {
        val command = normalize(raw)
            .replace("'", " ")
            .replace("’", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val withoutChannel = command.replace(
            Regex("""^(?:whatsapp|whats app)(?:\\s+(?:ta|da|dan|tan|a|de|te))?\\s+"""),
            ""
        ).trim()
        return Regex("""^(?:(?:(?:su|bu)\\s+)?kisiye|birine|birisine|biri)\\s+mesaj\\s+(?:gonder|at|yaz)$""")
            .matches(withoutChannel) ||
            Regex("""^(?:whatsapp\\s+)?mesaj\\s+(?:gonder|at|yaz)$""").matches(command)
    }

    fun parse(raw: String): VexoraMessageRequest? {
        val match = Regex(
            """(?is)^(.+?)\s+mesaj\s+(at|gönder|gonder|yaz)\s*[:,]?\s*(.*)$"""
        ).find(raw.trim()) ?: return null

        var recipient = match.groupValues[1].trim()
        val verb = normalize(match.groupValues[2])
        val message = match.groupValues[3].trim().trimStart(':', ',', ';', '-').trim()
        val prefix = Regex(
            """(?i)^\s*(?:lütfen|lutfen)?\s*(?:(?:whatsapp(?:['’](?:tan|dan|ta|te|da|de|a)|\s+(?:dan|tan|da|de|ta|te|a)|tan|dan|ta|te|da|de|a)?(?:\s+uygulamasina)?(?:\s+gir)?)|(?:sms(?:\s+ile)?))\s*"""
        )
        recipient = prefix.replace(recipient, "").trim()
        recipient = recipient.replace(
            Regex("""(?i)\s+whatsapp(?:['’]?(?:tan|dan|ta|a))?$"""),
            ""
        ).trim()
        recipient = recipient.replace(
            Regex("""(?i)\s+(?:kişisine|kisina|kişiye|kisiye)$"""),
            ""
        ).trim().trim(',', ':', ';', ' ')
        recipient = recipient.replace(Regex("""['’](?:ye|ya|e|a)$""", RegexOption.IGNORE_CASE), "").trim()

        if (recipient.isBlank()) return null
        val normalizedRecipient = normalize(recipient)
        if (normalizedRecipient in setOf("bu kisi", "su kisi", "su", "bu", "birine", "biri", "kisi")) return null

        val channel = if (normalize(raw).contains("sms")) "sms" else "whatsapp"
        return VexoraMessageRequest(
            contact = recipient,
            message = message,
            channel = channel,
            requestSend = verb != "yaz"
        )
    }
}

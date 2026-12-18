package ai.vexora.assistant

import java.text.NumberFormat
import java.util.Locale

data class BankAccountCandidate(
    val accountName: String,
    val availableBalance: Double,
    val currency: String
)

/**
 * Conservative, on-device parser for visible banking accessibility labels.
 * It never guesses a balance from unlabeled numbers or sends screen text off-device.
 */
object BankAccountReader {
    private val amountRegex = Regex("""(?<![\\w])(?:₺\\s*)?([0-9]{1,3}(?:[. ][0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:,[0-9]{1,2})?)(?:\\s*(TL|TRY|₺))?(?![\\w])""", RegexOption.IGNORE_CASE)
    private val availableMarkers = listOf("kullanilabilir bakiye", "kullanilabilir", "cekilebilir bakiye", "harcanabilir bakiye")
    private val balanceMarkers = listOf("hesap bakiyesi", "bakiye")
    private val excludedMarkers = listOf("kredi limiti", "ek hesap limiti", "borc", "son odeme", "asgari odeme", "bekleyen", "provizyon", "limit")

    fun parseAmount(raw: String): Double? {
        val cleaned = raw.trim().replace("₺", "").replace("TL", "", ignoreCase = true).replace(" ", "")
        if (cleaned.isBlank()) return null
        val normalized = when {
            cleaned.contains(',') -> cleaned.replace(".", "").replace(',', '.')
            cleaned.count { it == '.' } > 1 -> cleaned.replace(".", "")
            else -> cleaned
        }
        return normalized.toDoubleOrNull()
    }

    fun readCandidates(lines: List<String>): List<BankAccountCandidate> {
        val result = mutableListOf<BankAccountCandidate>()
        val normalized = lines.map { it.trim() }
        for (index in normalized.indices) {
            val line = normalized[index]
            val lower = normalize(line)
            if (excludedMarkers.any { lower.contains(it) }) continue
            val isAvailable = availableMarkers.any { lower.contains(it) }
            val isBalance = balanceMarkers.any { lower.contains(it) }
            if (!isAvailable && !isBalance) continue
            val match = amountRegex.findAll(line).lastOrNull() ?: continue
            val value = parseAmount(match.groupValues[1]) ?: continue
            if (!value.isFinite() || value < 0.0) continue
            val currencyText = match.groupValues.getOrNull(2).orEmpty().uppercase(Locale.ROOT)
            val hasLira = line.contains("₺") || Regex("\\b(TL|TRY)\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)
            if (!hasLira && currencyText.isBlank()) continue
            val accountName = (index - 1 downTo maxOf(0, index - 3))
                .map { normalized[it] }
                .firstOrNull { candidate ->
                    val n = normalize(candidate)
                    candidate.isNotBlank() && !availableMarkers.any { n.contains(it) } &&
                        !balanceMarkers.any { n.contains(it) } &&
                        !amountRegex.containsMatchIn(candidate) &&
                        !excludedMarkers.any { n.contains(it) }
                } ?: "Hesap adı ekranda okunamadı"
            val candidate = BankAccountCandidate(accountName, value, "TRY")
            if (result.none { it.accountName == candidate.accountName && it.availableBalance == candidate.availableBalance }) {
                result.add(candidate)
            }
        }
        return result
    }

    fun formatTry(value: Double): String =
        NumberFormat.getNumberInstance(Locale("tr", "TR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }.format(value)

    private fun normalize(value: String): String =
        java.text.Normalizer.normalize(value.lowercase(Locale("tr", "TR")), java.text.Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "").replace("ı", "i").trim()
}

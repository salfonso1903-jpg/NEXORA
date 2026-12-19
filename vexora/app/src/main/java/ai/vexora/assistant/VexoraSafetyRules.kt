package ai.vexora.assistant

import java.text.Normalizer
import java.util.Locale

/**
 * Conservative local checks for financial screens and credential fields.
 * This is a usability guardrail, not a promise to identify every financial app.
 */
internal object VexoraSafetyRules {
    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(Locale("tr", "TR")), Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "")
            .replace("ı", "i")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private val financialPackageMarkers = listOf(
        "bank", "banka", "ziraat", "isbank", "garanti", "akbank", "yapikredi",
        "vakif", "halkbank", "qnb", "denizbank", "kuveyt", "albaraka", "enpara",
        "papara", "ininal", "paycell", "tosla", "finans", "wallet", "payment",
        "odeme", "teb", "hsbc", "sekerbank", "fibabanka", "odeabank", "aktifbank",
        "burgan", "alternatifbank", "anadolubank", "turkishbank", "ingbank"
    )

    private val financialScreenMarkers = listOf(
        "iban", "havale", "eft", "swift", "para transferi", "para gonder",
        "bakiye", "hesap hareketleri", "alici iban", "gonderilecek tutar",
        "transfer tutari", "odeme yap", "odemeyi onayla", "kart numarasi", "cvv", "cvc"
    )

    private val sensitiveFieldMarkers = listOf(
        "sifre", "parola", "password", "passcode", "pin", "otp", "cvv", "cvc",
        "guvenlik kodu", "sms kodu", "dogrulama kodu", "tek kullanimlik",
        "verification code", "security code", "card number", "kart numarasi", "hesap numarasi"
    )

    fun isFinancialContext(packageIdentity: String, visibleText: String): Boolean {
        val packageText = normalize(packageIdentity)
        if (financialPackageMarkers.any { packageText.contains(normalize(it)) }) return true

        val screenText = normalize(visibleText)
        return financialScreenMarkers.any { screenText.contains(normalize(it)) }
    }

    fun isSensitiveField(password: Boolean, descriptor: String): Boolean {
        if (password) return true
        val field = normalize(descriptor)
        return sensitiveFieldMarkers.any { field.contains(normalize(it)) }
    }

    /** Do not forward likely one-time codes, account/card numbers, or credential-like lines. */
    fun isSensitiveDisplayText(value: String): Boolean {
        if (sensitiveFieldMarkers.any { normalize(value).contains(normalize(it)) }) return true
        return Regex("""(?<!\d)\d{4,19}(?!\d)""").containsMatchIn(value)
    }
}

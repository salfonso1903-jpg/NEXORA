package ai.vexora.assistant

import java.text.Normalizer
import java.util.Locale

/**
 * Small, deterministic command rules that must work even when cloud AI is unavailable.
 */
object VexoraCommandRules {
    private val turkish = Locale("tr", "TR")

    fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(turkish), Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "")
            .replace("ı", "i")
            .replace(Regex("[.,!?;:]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun isStopCommand(value: String): Boolean {
        val command = normalize(value)
            .removePrefix("hey vexora ")
            .removePrefix("hey veksora ")
            .removePrefix("vexora ")
            .removePrefix("veksora ")
            .trim()
        return command in setOf(
            "dur", "sus", "sessiz ol", "konusma", "yeter",
            "islemi durdur", "iptal", "vazgec"
        )
    }
}

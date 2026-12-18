package ai.vexora.assistant

/**
 * Small deterministic guardrails shared by the online AI client and unit tests.
 * These checks are not a substitute for server-side authentication or user confirmation.
 */
internal object VexoraRequestPolicy {
    const val MAX_USER_TEXT_CHARS = 6000
    const val MAX_HISTORY_MESSAGES = 10
    const val MAX_MESSAGE_CHARS = 6000
    const val MAX_MEMORY_ITEMS = 20
    const val MAX_MEMORY_ITEM_CHARS = 250

    fun isAllowedRole(role: String): Boolean = role == "user" || role == "assistant"

    fun isValidMessage(role: String, content: String): Boolean =
        isAllowedRole(role) && content.isNotBlank() && content.length <= MAX_MESSAGE_CHARS

    fun trimUserText(value: String): String = value.trim().take(MAX_USER_TEXT_CHARS)

    fun trimHistoryCount(count: Int): Int = count.coerceAtMost(MAX_HISTORY_MESSAGES)
}

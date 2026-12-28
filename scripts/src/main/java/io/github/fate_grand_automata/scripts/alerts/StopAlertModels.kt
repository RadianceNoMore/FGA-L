package io.github.fate_grand_automata.scripts.alerts

import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum

enum class StopAlertMethod {
    Webhook,
    GoogleAppsScript
}

enum class StopAlertCategory {
    Normal,
    Error,
    Manual
}

class StopAlertException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

data class StopAlertConfig(
    val enabled: Boolean = false,
    val method: StopAlertMethod = StopAlertMethod.Webhook,
    val webhookUrl: String = "",
    val webhookSecret: String = "",
    val appsScriptUrl: String = "",
    val appsScriptToken: String = "",
    val appsScriptRecipientEmail: String = "",
    val optedOutModes: Set<ScriptModeEnum> = emptySet(),
    val notifyOnNormalStop: Boolean = true,
    val notifyOnError: Boolean = true,
    val notifyOnManualStop: Boolean = false
) {
    fun effectiveWebhookUrl(): String = webhookUrl.trim()

    fun effectiveAppsScriptUrl(): String = appsScriptUrl.trim()

    fun isConfigured(): Boolean = when (method) {
        StopAlertMethod.Webhook -> {
            val url = effectiveWebhookUrl()
            url.startsWith("https://", ignoreCase = true) ||
                url.startsWith("http://", ignoreCase = true)
        }
        StopAlertMethod.GoogleAppsScript ->
            effectiveAppsScriptUrl().startsWith("https://", ignoreCase = true)
    }

    fun shouldNotify(mode: ScriptModeEnum, category: StopAlertCategory): Boolean {
        if (!enabled || !isConfigured()) return false
        if (mode in optedOutModes) return false

        return when (category) {
            StopAlertCategory.Normal -> notifyOnNormalStop
            StopAlertCategory.Error -> notifyOnError
            StopAlertCategory.Manual -> notifyOnManualStop
        }
    }
}

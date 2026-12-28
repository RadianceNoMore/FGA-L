package io.github.fate_grand_automata.scripts.alerts

import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum

enum class StopAlertMethod {
    Webhook,
    GoogleAccount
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
    val googleClientId: String = "",
    val googleClientSecret: String = "",
    val googleAccessToken: String = "",
    val googleRefreshToken: String = "",
    val googleTokenExpiryEpochSec: Long = 0L,
    val googleConnectedEmail: String = "",
    val googleRecipientEmail: String = "",
    val optedOutModes: Set<ScriptModeEnum> = emptySet(),
    val notifyOnNormalStop: Boolean = true,
    val notifyOnError: Boolean = true,
    val notifyOnManualStop: Boolean = false
) {
    fun effectiveWebhookUrl(): String = webhookUrl.trim()

    fun effectiveGoogleRecipient(): String =
        googleRecipientEmail.trim().ifEmpty { googleConnectedEmail.trim() }

    fun isGoogleConnected(): Boolean =
        googleRefreshToken.isNotBlank() || googleAccessToken.isNotBlank()

    fun isConfigured(): Boolean = when (method) {
        StopAlertMethod.Webhook -> {
            val url = effectiveWebhookUrl()
            url.startsWith("https://", ignoreCase = true) ||
                url.startsWith("http://", ignoreCase = true)
        }
        StopAlertMethod.GoogleAccount -> {
            googleClientId.trim().isNotBlank() &&
                isGoogleConnected() &&
                effectiveGoogleRecipient().isNotBlank()
        }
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

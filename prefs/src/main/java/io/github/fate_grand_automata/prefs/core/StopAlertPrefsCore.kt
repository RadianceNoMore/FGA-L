package io.github.fate_grand_automata.prefs.core

import io.github.fate_grand_automata.scripts.alerts.StopAlertConfig
import io.github.fate_grand_automata.scripts.alerts.StopAlertMethod
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum

class StopAlertPrefsCore(maker: PrefMaker) {
    val enabled = maker.bool("stop_alert_enabled", false)
    val method = maker.enum("stop_alert_method", StopAlertMethod.Webhook)

    val webhookUrl = maker.string("stop_alert_webhook_url", "")
    val webhookSecret = maker.string("stop_alert_webhook_secret", "")

    val googleClientId = maker.string("stop_alert_google_client_id", "")
    val googleClientSecret = maker.string("stop_alert_google_client_secret", "")
    val googleAccessToken = maker.string("stop_alert_google_access_token", "")
    val googleRefreshToken = maker.string("stop_alert_google_refresh_token", "")
    val googleTokenExpiryEpochSec = maker.string("stop_alert_google_token_expiry", "0")
    val googleConnectedEmail = maker.string("stop_alert_google_connected_email", "")
    val googleRecipientEmail = maker.string("stop_alert_google_recipient_email", "")

    val optedOutModes = maker.stringSet("stop_alert_opted_out_modes")

    val notifyOnNormalStop = maker.bool("stop_alert_notify_normal", true)
    val notifyOnError = maker.bool("stop_alert_notify_error", true)
    val notifyOnManualStop = maker.bool("stop_alert_notify_manual", false)

    fun saveGoogleAccount(
        accessToken: String,
        refreshToken: String?,
        expiryEpochSec: Long,
        email: String
    ) {
        googleAccessToken.set(accessToken)
        if (!refreshToken.isNullOrBlank()) {
            googleRefreshToken.set(refreshToken)
        }
        googleTokenExpiryEpochSec.set(expiryEpochSec.toString())
        googleConnectedEmail.set(email)
    }

    fun updateGoogleAccessToken(accessToken: String, expiryEpochSec: Long) {
        googleAccessToken.set(accessToken)
        googleTokenExpiryEpochSec.set(expiryEpochSec.toString())
    }

    fun clearGoogleAccount() {
        googleAccessToken.set("")
        googleRefreshToken.set("")
        googleTokenExpiryEpochSec.set("0")
        googleConnectedEmail.set("")
    }

    fun toConfig(): StopAlertConfig = StopAlertConfig(
        enabled = enabled.get(),
        method = method.get(),
        webhookUrl = webhookUrl.get(),
        webhookSecret = webhookSecret.get(),
        googleClientId = googleClientId.get(),
        googleClientSecret = googleClientSecret.get(),
        googleAccessToken = googleAccessToken.get(),
        googleRefreshToken = googleRefreshToken.get(),
        googleTokenExpiryEpochSec = googleTokenExpiryEpochSec.get().toLongOrNull() ?: 0L,
        googleConnectedEmail = googleConnectedEmail.get(),
        googleRecipientEmail = googleRecipientEmail.get(),
        optedOutModes = optedOutModes.get()
            .mapNotNull { runCatching { ScriptModeEnum.valueOf(it) }.getOrNull() }
            .toSet(),
        notifyOnNormalStop = notifyOnNormalStop.get(),
        notifyOnError = notifyOnError.get(),
        notifyOnManualStop = notifyOnManualStop.get()
    )
}

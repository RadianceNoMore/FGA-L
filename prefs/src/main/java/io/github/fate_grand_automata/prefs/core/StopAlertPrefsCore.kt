package io.github.fate_grand_automata.prefs.core

import io.github.fate_grand_automata.scripts.alerts.StopAlertConfig
import io.github.fate_grand_automata.scripts.alerts.StopAlertMethod
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum

class StopAlertPrefsCore(maker: PrefMaker) {
    val enabled = maker.bool("stop_alert_enabled", false)
    val method = maker.enum("stop_alert_method", StopAlertMethod.Webhook)

    val webhookUrl = maker.string("stop_alert_webhook_url", "")
    val webhookSecret = maker.string("stop_alert_webhook_secret", "")

    val appsScriptUrl = maker.string("stop_alert_apps_script_url", "")
    val appsScriptToken = maker.string("stop_alert_apps_script_token", "")
    val appsScriptRecipientEmail = maker.string("stop_alert_apps_script_recipient_email", "")

    val optedOutModes = maker.stringSet("stop_alert_opted_out_modes")

    val notifyOnNormalStop = maker.bool("stop_alert_notify_normal", true)
    val notifyOnError = maker.bool("stop_alert_notify_error", true)
    val notifyOnManualStop = maker.bool("stop_alert_notify_manual", false)

    fun toConfig(): StopAlertConfig = StopAlertConfig(
        enabled = enabled.get(),
        method = method.get(),
        webhookUrl = webhookUrl.get(),
        webhookSecret = webhookSecret.get(),
        appsScriptUrl = appsScriptUrl.get(),
        appsScriptToken = appsScriptToken.get(),
        appsScriptRecipientEmail = appsScriptRecipientEmail.get(),
        optedOutModes = optedOutModes.get()
            .mapNotNull { runCatching { ScriptModeEnum.valueOf(it) }.getOrNull() }
            .toSet(),
        notifyOnNormalStop = notifyOnNormalStop.get(),
        notifyOnError = notifyOnError.get(),
        notifyOnManualStop = notifyOnManualStop.get()
    )
}

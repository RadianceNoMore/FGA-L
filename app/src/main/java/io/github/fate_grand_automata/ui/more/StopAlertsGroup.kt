package io.github.fate_grand_automata.ui.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.alerts.StopAlertMethod
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.fate_grand_automata.ui.icon
import io.github.fate_grand_automata.ui.prefs.EditTextPreference
import io.github.fate_grand_automata.ui.prefs.ListPreference
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.prefs.PreferenceGroupHeader
import io.github.fate_grand_automata.ui.prefs.SwitchPreference
import io.github.fate_grand_automata.ui.prefs.remember

fun LazyListScope.stopAlertsGroup(
    prefsCore: PrefsCore,
    vm: MoreOptionsViewModel
) {
    val alerts = prefsCore.stopAlerts

    item {
        alerts.enabled.SwitchPreference(
            title = stringResource(R.string.p_stop_alerts_enable),
            summary = stringResource(R.string.p_stop_alerts_enable_summary),
            icon = icon(Icons.Default.NotificationsActive)
        )
    }

    item {
        val methodEntries = mapOf(
            StopAlertMethod.Webhook to stringResource(R.string.p_stop_alerts_method_webhook),
            StopAlertMethod.GoogleAccount to stringResource(R.string.p_stop_alerts_method_google)
        )
        alerts.method.ListPreference(
            title = stringResource(R.string.p_stop_alerts_method),
            entries = methodEntries,
            icon = icon(Icons.Default.Send)
        )
    }

    item {
        val selectedMethod by alerts.method.remember()
        val context = LocalContext.current

        when (selectedMethod) {
            StopAlertMethod.Webhook -> {
                Column {
                    PreferenceGroupHeader(stringResource(R.string.p_stop_alerts_webhook_section))

                    alerts.webhookUrl.EditTextPreference(
                        title = stringResource(R.string.p_stop_alerts_webhook_url),
                        singleLine = true,
                        icon = icon(Icons.Default.Link),
                        summary = { value ->
                            value.ifBlank { context.getString(R.string.p_stop_alerts_not_set) }
                        }
                    )

                    alerts.webhookSecret.EditTextPreference(
                        title = stringResource(R.string.p_stop_alerts_webhook_secret),
                        singleLine = true,
                        icon = icon(Icons.Default.VpnKey),
                        visualTransformation = PasswordVisualTransformation(),
                        summary = { value ->
                            if (value.isBlank()) context.getString(R.string.p_stop_alerts_optional_not_set)
                            else "••••••••"
                        }
                    )
                }
            }

            StopAlertMethod.GoogleAccount -> {
                val connectedEmail by alerts.googleConnectedEmail.remember()
                val refreshToken by alerts.googleRefreshToken.remember()
                val accessToken by alerts.googleAccessToken.remember()
                val isConnected = refreshToken.isNotBlank() || accessToken.isNotBlank()
                val authInProgress by vm.googleAuthInProgress
                val authStatus by vm.googleAuthStatus

                Column {
                    PreferenceGroupHeader(stringResource(R.string.p_stop_alerts_google_section))

                    Text(
                        text = stringResource(R.string.p_stop_alerts_google_setup_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )

                    alerts.googleClientId.EditTextPreference(
                        title = stringResource(R.string.p_stop_alerts_google_client_id),
                        singleLine = true,
                        icon = icon(Icons.Default.VpnKey),
                        summary = { value ->
                            value.ifBlank { context.getString(R.string.p_stop_alerts_not_set) }
                        }
                    )

                    alerts.googleClientSecret.EditTextPreference(
                        title = stringResource(R.string.p_stop_alerts_google_client_secret),
                        singleLine = true,
                        icon = icon(Icons.Default.VpnKey),
                        visualTransformation = PasswordVisualTransformation(),
                        summary = { value ->
                            if (value.isBlank()) context.getString(R.string.p_stop_alerts_optional_not_set)
                            else "••••••••"
                        }
                    )

                    alerts.googleRecipientEmail.EditTextPreference(
                        title = stringResource(R.string.p_stop_alerts_google_recipient),
                        singleLine = true,
                        icon = icon(Icons.Default.Email),
                        summary = { value ->
                            value.ifBlank {
                                if (connectedEmail.isNotBlank()) {
                                    context.getString(R.string.p_stop_alerts_google_recipient_default, connectedEmail)
                                } else {
                                    context.getString(R.string.p_stop_alerts_google_recipient_fallback)
                                }
                            }
                        }
                    )

                    Preference(
                        title = stringResource(R.string.p_stop_alerts_google_account_status),
                        summary = if (isConnected) {
                            connectedEmail.ifBlank { stringResource(R.string.p_stop_alerts_google_connected) }
                        } else {
                            stringResource(R.string.p_stop_alerts_google_not_connected)
                        },
                        icon = icon(Icons.Default.AccountCircle)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { vm.connectGoogleAccount(context) },
                            enabled = !authInProgress
                        ) {
                            if (authInProgress) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                stringResource(
                                    if (isConnected) R.string.p_stop_alerts_google_reconnect
                                    else R.string.p_stop_alerts_google_connect
                                )
                            )
                        }

                        if (isConnected) {
                            OutlinedButton(
                                onClick = { vm.disconnectGoogleAccount() },
                                enabled = !authInProgress
                            ) {
                                Text(stringResource(R.string.p_stop_alerts_google_disconnect))
                            }
                        }
                    }

                    if (authStatus.isNotBlank()) {
                        Text(
                            text = authStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }

    item {
        val sending by vm.testAlertSending
        val status by vm.testAlertStatus

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Button(
                onClick = { vm.sendTestAlert() },
                enabled = !sending
            ) {
                if (sending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(stringResource(R.string.p_stop_alerts_send_test))
            }

            if (status.isNotBlank()) {
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }

    item {
        HorizontalDivider()
        PreferenceGroupHeader(stringResource(R.string.p_stop_alerts_categories_section))
    }

    item {
        alerts.notifyOnNormalStop.SwitchPreference(
            title = stringResource(R.string.p_stop_alerts_cat_normal),
            summary = stringResource(R.string.p_stop_alerts_cat_normal_summary)
        )
    }

    item {
        alerts.notifyOnError.SwitchPreference(
            title = stringResource(R.string.p_stop_alerts_cat_error),
            summary = stringResource(R.string.p_stop_alerts_cat_error_summary)
        )
    }

    item {
        alerts.notifyOnManualStop.SwitchPreference(
            title = stringResource(R.string.p_stop_alerts_cat_manual),
            summary = stringResource(R.string.p_stop_alerts_cat_manual_summary)
        )
    }

    item {
        HorizontalDivider()
        PreferenceGroupHeader(stringResource(R.string.p_stop_alerts_modes_section))
    }

    item {
        var optedOut by alerts.optedOutModes.remember()

        Column {
            ScriptModeEnum.entries.forEach { mode ->
                val isModeEnabled = mode.name !in optedOut
                val toggleMode: (Boolean) -> Unit = { checked ->
                    val next = optedOut.toMutableSet()
                    if (checked) next.remove(mode.name) else next.add(mode.name)
                    optedOut = next
                }

                Preference(
                    title = stringResource(mode.labelRes()),
                    onClick = { toggleMode(!isModeEnabled) }
                ) {
                    Switch(
                        checked = isModeEnabled,
                        onCheckedChange = toggleMode
                    )
                }
            }
        }
    }
}

private fun ScriptModeEnum.labelRes(): Int = when (this) {
    ScriptModeEnum.Battle -> R.string.p_script_mode_battle
    ScriptModeEnum.FP -> R.string.p_script_mode_fp
    ScriptModeEnum.Lottery -> R.string.p_script_mode_lottery
    ScriptModeEnum.PresentBox -> R.string.p_script_mode_gift_box
    ScriptModeEnum.SupportImageMaker -> R.string.p_script_mode_support_image_maker
    ScriptModeEnum.CEBomb -> R.string.p_stop_alerts_mode_ce_bomb
    ScriptModeEnum.ServantLevel -> R.string.p_stop_alerts_mode_servant_level
    ScriptModeEnum.SkillLevel -> R.string.p_stop_alerts_mode_skill_level
}

package io.github.fate_grand_automata.ui.more

import android.content.Intent
import android.net.Uri
import android.widget.Toast

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.alerts.GoogleAppsScriptTemplate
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
            StopAlertMethod.GoogleAppsScript to stringResource(R.string.p_stop_alerts_method_apps_script)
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

            StopAlertMethod.GoogleAppsScript -> {
                val clipboard = LocalClipboardManager.current

                Column {
                    PreferenceGroupHeader(stringResource(R.string.p_stop_alerts_apps_script_section))

                    Text(
                        text = stringResource(R.string.p_stop_alerts_apps_script_setup_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val copiedMessage = stringResource(R.string.p_stop_alerts_apps_script_copied)
                        Button(
                            onClick = {
                                clipboard.setText(AnnotatedString(GoogleAppsScriptTemplate.CODE_GS))
                                Toast.makeText(context, copiedMessage, Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Text(stringResource(R.string.p_stop_alerts_apps_script_copy))
                        }

                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(GoogleAppsScriptTemplate.EDITOR_URL)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                runCatching { context.startActivity(intent) }
                            }
                        ) {
                            Text(stringResource(R.string.p_stop_alerts_apps_script_open))
                        }
                    }

                    alerts.appsScriptUrl.EditTextPreference(
                        title = stringResource(R.string.p_stop_alerts_apps_script_url),
                        singleLine = true,
                        icon = icon(Icons.Default.Link),
                        summary = { value ->
                            value.ifBlank { context.getString(R.string.p_stop_alerts_not_set) }
                        }
                    )

                    alerts.appsScriptToken.EditTextPreference(
                        title = stringResource(R.string.p_stop_alerts_apps_script_token),
                        singleLine = true,
                        icon = icon(Icons.Default.VpnKey),
                        visualTransformation = PasswordVisualTransformation(),
                        summary = { value ->
                            if (value.isBlank()) context.getString(R.string.p_stop_alerts_optional_not_set)
                            else "••••••••"
                        }
                    )

                    alerts.appsScriptRecipientEmail.EditTextPreference(
                        title = stringResource(R.string.p_stop_alerts_apps_script_recipient),
                        singleLine = true,
                        icon = icon(Icons.Default.Email),
                        summary = { value ->
                            value.ifBlank { context.getString(R.string.p_stop_alerts_apps_script_recipient_default) }
                        }
                    )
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

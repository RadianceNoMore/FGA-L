package io.github.fate_grand_automata.util

import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.alerts.GoogleAppsScriptAlertSender
import io.github.fate_grand_automata.scripts.alerts.ScriptStopEvent
import io.github.fate_grand_automata.scripts.alerts.StopAlertConfig
import io.github.fate_grand_automata.scripts.alerts.StopAlertException
import io.github.fate_grand_automata.scripts.alerts.StopAlertFormatter
import io.github.fate_grand_automata.scripts.alerts.StopAlertMethod
import io.github.fate_grand_automata.scripts.alerts.WebhookAlertSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StopAlertNotifier @Inject constructor(
    private val prefsCore: PrefsCore
) {
    private val appInfo: String
        get() = "FGA-L ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})"

    suspend fun sendIfEnabled(event: ScriptStopEvent) {
        val config = prefsCore.stopAlerts.toConfig()
        if (!config.shouldNotify(event.mode, event.category)) {
            return
        }

        withContext(Dispatchers.IO) {
            runCatching {
                dispatch(config, event, isTest = false)
            }.onSuccess {
                Timber.i("Stop alert sent via %s for %s (%s)", config.method, event.mode, event.category)
            }.onFailure { e ->
                Timber.w("Failed to send stop alert via %s: %s", config.method, e.message ?: e::class.simpleName)
            }
        }
    }

    suspend fun sendTestAlert(): Result<Unit> {
        val config = prefsCore.stopAlerts.toConfig()
        if (!config.isConfigured()) {
            val msg = when (config.method) {
                StopAlertMethod.Webhook -> "Enter a valid http:// or https:// Webhook URL first."
                StopAlertMethod.GoogleAppsScript -> "Enter a valid https:// Google Apps Script Web App URL first."
            }
            return Result.failure(StopAlertException(msg))
        }

        return withContext(Dispatchers.IO) {
            runCatching {
                val testEvent = StopAlertFormatter.formatTestEvent()
                dispatch(config, testEvent, isTest = true)
            }
        }
    }

    private fun dispatch(
        config: StopAlertConfig,
        event: ScriptStopEvent,
        isTest: Boolean
    ) {
        when (config.method) {
            StopAlertMethod.Webhook -> {
                WebhookAlertSender.send(
                    config = config,
                    event = event,
                    appInfo = appInfo,
                    isTest = isTest
                )
            }

            StopAlertMethod.GoogleAppsScript -> {
                GoogleAppsScriptAlertSender.send(
                    config = config,
                    event = event,
                    appInfo = appInfo,
                    isTest = isTest
                )
            }
        }
    }
}

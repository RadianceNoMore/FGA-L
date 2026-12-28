package io.github.fate_grand_automata.scripts.alerts

import io.github.fate_grand_automata.scripts.alerts.StopAlertFormatter.displayName

object WebhookAlertSender {
    fun send(
        config: StopAlertConfig,
        event: ScriptStopEvent,
        appInfo: String,
        isTest: Boolean = false,
        httpClient: AlertHttpClient = UrlConnectionAlertHttpClient()
    ) {
        val url = config.effectiveWebhookUrl()
        if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
            throw StopAlertException("Webhook URL must start with https:// or http://")
        }

        val subject = if (isTest) "[FGA] Test stop alert" else StopAlertFormatter.formatSubject(event)
        val body = StopAlertFormatter.formatBody(event)
        val payload = buildPayloadJson(
            event = event,
            subject = subject,
            body = body,
            appInfo = appInfo,
            isTest = isTest
        )

        val headers = buildMap {
            val secret = config.webhookSecret.trim()
            if (secret.isNotEmpty()) {
                put("Authorization", "Bearer $secret")
            }
        }

        val response = try {
            httpClient.postJson(url, payload, headers)
        } catch (e: Exception) {
            throw StopAlertException("Webhook request failed: ${e.message ?: e::class.simpleName}", e)
        }

        if (!response.isSuccessful) {
            val snippet = response.body.trim().take(200)
            throw StopAlertException(
                if (snippet.isNotEmpty()) "Webhook returned HTTP ${response.statusCode}: $snippet"
                else "Webhook returned HTTP ${response.statusCode}"
            )
        }
    }

    fun buildPayloadJson(
        event: ScriptStopEvent,
        subject: String,
        body: String,
        appInfo: String,
        isTest: Boolean
    ): String = buildString {
        append('{')
        appendField("subject", subject).append(',')
        appendField("body", body).append(',')
        appendField("mode", event.mode.displayName()).append(',')
        appendField("category", event.category.displayName()).append(',')
        appendField("reason", event.reasonSummary).append(',')
        appendField("timestamp", event.timestampIso).append(',')
        appendField("app", appInfo).append(',')
        append("\"test\":").append(isTest)
        append('}')
    }

    private fun StringBuilder.appendField(key: String, value: String): StringBuilder {
        append('"').append(escapeJson(key)).append("\":\"")
        append(escapeJson(value)).append('"')
        return this
    }

    internal fun escapeJson(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append(String.format("\\u%04x", ch.code))
                } else {
                    append(ch)
                }
            }
        }
    }
}

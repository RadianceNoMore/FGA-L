package io.github.fate_grand_automata.scripts.alerts

import io.github.fate_grand_automata.scripts.alerts.StopAlertFormatter.displayName
import java.net.URI

/**
 * Sends stop alerts to a Google Apps Script web app, which emails them from the
 * Google account that deployed the script.
 *
 * Apps Script answers the initial POST with a 302/303 redirect to
 * https://script.googleusercontent.com/macros/echo?... and that URL must be fetched
 * with GET. Redirects are therefore handled here instead of by the HTTP client.
 */
object GoogleAppsScriptAlertSender {
    private const val MAX_REDIRECT_HOPS = 3

    private const val ACCESS_DENIED_MESSAGE =
        "Google Apps Script redirected to a Google sign-in page. Redeploy the Apps Script web app " +
            "with \"Execute as: Me\" and \"Who has access: Anyone\", then paste the new /exec URL."

    fun send(
        config: StopAlertConfig,
        event: ScriptStopEvent,
        appInfo: String,
        isTest: Boolean = false,
        httpClient: AlertHttpClient = UrlConnectionAlertHttpClient()
    ) {
        val url = config.effectiveAppsScriptUrl()
        if (!url.startsWith("https://", ignoreCase = true)) {
            throw StopAlertException("Google Apps Script URL must start with https://")
        }

        val subject = if (isTest) "[FGA] Test stop alert" else StopAlertFormatter.formatSubject(event)
        val body = StopAlertFormatter.formatBody(event)
        val payload = buildPayloadJson(
            config = config,
            event = event,
            subject = subject,
            body = body,
            appInfo = appInfo,
            isTest = isTest
        )

        var response = request(httpClient, post = true, url = url, payload = payload)
        var currentUrl = url
        var hops = 0

        while (response.isRedirect) {
            val location = response.header("Location")?.trim().orEmpty()
            if (location.isEmpty()) {
                throw StopAlertException("Google Apps Script returned HTTP ${response.statusCode} without a redirect location")
            }
            if (hops >= MAX_REDIRECT_HOPS) {
                throw StopAlertException("Google Apps Script redirected more than $MAX_REDIRECT_HOPS times")
            }

            val nextUrl = resolveRedirect(currentUrl, location)
            if (isGoogleSignIn(nextUrl)) {
                throw StopAlertException(ACCESS_DENIED_MESSAGE)
            }
            if (!nextUrl.startsWith("https://", ignoreCase = true) && !nextUrl.startsWith("http://", ignoreCase = true)) {
                throw StopAlertException("Google Apps Script redirected to an unsupported URL")
            }

            // 307/308 keep the POST method and body; 301/302/303 are fetched with GET.
            val keepPost = response.statusCode == 307 || response.statusCode == 308
            hops++
            currentUrl = nextUrl
            response = request(httpClient, post = keepPost, url = nextUrl, payload = payload)
        }

        if (!response.isSuccessful) {
            val snippet = response.body.trim().take(200)
            throw StopAlertException(
                if (snippet.isNotEmpty()) "Google Apps Script returned HTTP ${response.statusCode}: $snippet"
                else "Google Apps Script returned HTTP ${response.statusCode}"
            )
        }

        val failure = scriptError(response.body)
        if (failure != null) {
            throw StopAlertException("Google Apps Script error: $failure")
        }
    }

    private fun request(
        httpClient: AlertHttpClient,
        post: Boolean,
        url: String,
        payload: String
    ): AlertHttpResponse = try {
        if (post) {
            httpClient.postJson(url, payload, followRedirects = false)
        } else {
            httpClient.get(url, followRedirects = false)
        }
    } catch (e: Exception) {
        throw StopAlertException("Google Apps Script request failed: ${e.message ?: e::class.simpleName}", e)
    }

    internal fun resolveRedirect(currentUrl: String, location: String): String =
        try {
            URI(currentUrl).resolve(location).toString()
        } catch (e: Exception) {
            location
        }

    internal fun isGoogleSignIn(url: String): Boolean {
        val host = try {
            URI(url).host?.lowercase()
        } catch (e: Exception) {
            null
        } ?: return false
        return host == "accounts.google.com" || host.endsWith(".accounts.google.com")
    }

    /**
     * Returns the script's error message when the body is JSON with "ok": false, otherwise null.
     */
    internal fun scriptError(body: String): String? {
        val trimmed = body.trim()
        if (!trimmed.startsWith("{")) return null
        val okFalse = Regex("\"ok\"\\s*:\\s*false\\b").containsMatchIn(trimmed)
        if (!okFalse) return null
        val error = Regex("\"error\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(trimmed)
            ?.groupValues?.get(1)
            ?.replace("\\\"", "\"")
        return error?.takeIf { it.isNotBlank() } ?: "the script reported ok: false"
    }

    fun buildPayloadJson(
        config: StopAlertConfig,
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

        val to = config.appsScriptRecipientEmail.trim()
        if (to.isNotEmpty()) {
            append(',')
            appendField("to", to)
        }
        val token = config.appsScriptToken.trim()
        if (token.isNotEmpty()) {
            append(',')
            appendField("token", token)
        }
        append('}')
    }

    private fun StringBuilder.appendField(key: String, value: String): StringBuilder {
        append('"').append(WebhookAlertSender.escapeJson(key)).append("\":\"")
        append(WebhookAlertSender.escapeJson(value)).append('"')
        return this
    }
}

/**
 * The Apps Script source users paste into their own Google Apps Script project.
 * Kept identical to docs/stop-alerts-apps-script.gs.
 */
object GoogleAppsScriptTemplate {
    const val EDITOR_URL = "https://script.google.com/home/start"

    val CODE_GS: String = """
// FGA-L stop alerts: Google Apps Script web app.
// Paste this into a new project at https://script.google.com, then
// Deploy > New deployment > Web app > Execute as: Me > Who has access: Anyone.
// Copy the Web app URL (ending in /exec) into FGA-L > More Options > Alerts.

// Optional: set a shared secret here and enter the same value as the token in FGA-L.
const EXPECTED_TOKEN = "";

function doPost(e) {
  try {
    const data = JSON.parse(e.postData.contents);

    if (EXPECTED_TOKEN && data.token !== EXPECTED_TOKEN) {
      return jsonResponse({ ok: false, error: "Invalid token" });
    }

    const to = (data.to && String(data.to).trim()) || Session.getActiveUser().getEmail();
    if (!to) {
      return jsonResponse({ ok: false, error: "No recipient email. Set a recipient in FGA-L." });
    }

    const subject = data.subject ? String(data.subject) : "[FGA] Script stopped";
    const body = data.body ? String(data.body) : JSON.stringify(data);

    MailApp.sendEmail({ to: to, subject: subject, body: body });
    return jsonResponse({ ok: true });
  } catch (err) {
    return jsonResponse({ ok: false, error: String(err && err.message ? err.message : err) });
  }
}

function jsonResponse(payload) {
  return ContentService
    .createTextOutput(JSON.stringify(payload))
    .setMimeType(ContentService.MimeType.JSON);
}
""".trimIndent() + "\n"
}

package io.github.fate_grand_automata.util

import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.alerts.GmailOAuthClient
import io.github.fate_grand_automata.scripts.alerts.ScriptStopEvent
import io.github.fate_grand_automata.scripts.alerts.StopAlertException
import io.github.fate_grand_automata.scripts.alerts.StopAlertFormatter
import io.github.fate_grand_automata.scripts.alerts.StopAlertMethod
import io.github.fate_grand_automata.scripts.alerts.WebhookAlertSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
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
                StopAlertMethod.GoogleAccount -> "Enter your OAuth Client ID and connect your Google account first."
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
        config: io.github.fate_grand_automata.scripts.alerts.StopAlertConfig,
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

            StopAlertMethod.GoogleAccount -> {
                val subject = if (isTest) "[FGA] Test stop alert" else StopAlertFormatter.formatSubject(event)
                val body = StopAlertFormatter.formatBody(event)
                GmailOAuthClient.sendMessage(
                    config = config,
                    subject = subject,
                    body = body,
                    onTokenRefreshed = { newToken, newExpiry ->
                        prefsCore.stopAlerts.updateGoogleAccessToken(newToken, newExpiry)
                    }
                )
            }
        }
    }

    suspend fun connectGoogleAccount(
        openBrowser: suspend (String) -> Unit
    ): Result<String> {
        val clientId = prefsCore.stopAlerts.googleClientId.get().trim()
        val clientSecret = prefsCore.stopAlerts.googleClientSecret.get().trim()
        if (clientId.isEmpty()) {
            return Result.failure(StopAlertException("Enter your Google OAuth Client ID first."))
        }

        return withContext(Dispatchers.IO) {
            runCatching {
                val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
                server.soTimeout = OAUTH_CALLBACK_TIMEOUT_MS
                val redirectUri = "http://127.0.0.1:${server.localPort}/callback"
                val codeVerifier = GmailOAuthClient.generateCodeVerifier()
                val codeChallenge = GmailOAuthClient.computeCodeChallenge(codeVerifier)
                val expectedState = GmailOAuthClient.generateState()
                val authUrl = GmailOAuthClient.buildAuthorizationUrl(
                    clientId = clientId,
                    redirectUri = redirectUri,
                    codeChallenge = codeChallenge,
                    state = expectedState
                )

                val authCode = try {
                    withContext(Dispatchers.Main) {
                        openBrowser(authUrl)
                    }
                    awaitLoopbackAuthCode(server, expectedState)
                } finally {
                    runCatching { server.close() }
                }

                val tokenResp = GmailOAuthClient.exchangeCodeForTokens(
                    clientId = clientId,
                    clientSecret = clientSecret,
                    code = authCode,
                    codeVerifier = codeVerifier,
                    redirectUri = redirectUri
                )
                val email = GmailOAuthClient.fetchUserEmail(tokenResp.accessToken)
                prefsCore.stopAlerts.saveGoogleAccount(
                    accessToken = tokenResp.accessToken,
                    refreshToken = tokenResp.refreshToken,
                    expiryEpochSec = tokenResp.expiryEpochSec,
                    email = email
                )
                email
            }
        }
    }

    fun disconnectGoogleAccount() {
        prefsCore.stopAlerts.clearGoogleAccount()
    }

    private fun awaitLoopbackAuthCode(server: ServerSocket, expectedState: String): String {
        while (true) {
            server.accept().use { socket ->
                socket.soTimeout = 10_000
                val reader = BufferedReader(InputStreamReader(socket.inputStream, StandardCharsets.UTF_8))
                val requestLine = reader.readLine() ?: continue
                // Drain headers
                while (true) {
                    val header = reader.readLine()
                    if (header.isNullOrEmpty()) break
                }

                val path = requestLine.split(' ').getOrNull(1).orEmpty()
                if (!path.startsWith("/callback")) {
                    writeHttpResponse(socket, 404, "Not found")
                    continue
                }

                val query = path.substringAfter('?', "")
                val params = parseQuery(query)
                val error = params["error"]
                if (!error.isNullOrBlank()) {
                    writeHttpResponse(socket, 200, "Google sign-in was cancelled or denied ($error). You can return to FGA.")
                    throw StopAlertException("Google sign-in denied: $error")
                }

                val returnedState = params["state"]
                val code = params["code"]
                if (returnedState != expectedState || code.isNullOrBlank()) {
                    writeHttpResponse(socket, 400, "Invalid OAuth callback state. Please try again from FGA.")
                    throw StopAlertException("Invalid OAuth callback state or missing authorization code")
                }

                writeHttpResponse(socket, 200, "Google account connected to Fate/Grand Automata! You can close this tab and return to FGA.")
                return code
            }
        }
    }

    private fun parseQuery(query: String): Map<String, String> = buildMap {
        if (query.isBlank()) return@buildMap
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name())
                val v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                put(k, v)
            }
        }
    }

    private fun writeHttpResponse(socket: java.net.Socket, statusCode: Int, message: String) {
        val statusText = if (statusCode == 200) "OK" else "Error"
        val html = "<!doctype html><html><body style='font-family:sans-serif;padding:24px;text-align:center'><h2>$message</h2></body></html>"
        val bodyBytes = html.toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: text/html; charset=UTF-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        runCatching {
            socket.outputStream.write(headers.toByteArray(StandardCharsets.US_ASCII))
            socket.outputStream.write(bodyBytes)
            socket.outputStream.flush()
        }
    }

    companion object {
        private const val OAUTH_CALLBACK_TIMEOUT_MS = 180_000
    }
}

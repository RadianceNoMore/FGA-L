package io.github.fate_grand_automata.scripts.alerts

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom

data class GoogleTokenResponse(
    val accessToken: String,
    val refreshToken: String?,
    val expiryEpochSec: Long
)

object GmailOAuthClient {
    const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    const val USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v2/userinfo"
    const val GMAIL_SEND_ENDPOINT = "https://gmail.googleapis.com/gmail/v1/users/me/messages/send"
    const val OAUTH_SCOPES = "https://www.googleapis.com/auth/gmail.send https://www.googleapis.com/auth/userinfo.email"

    private const val TOKEN_REFRESH_SKEW_SEC = 60L
    private const val CRLF = "\r\n"
    private val secureRandom = SecureRandom()

    fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return encodeBase64Url(bytes)
    }

    fun generateState(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return encodeBase64Url(bytes)
    }

    fun computeCodeChallenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
        return encodeBase64Url(digest)
    }

    fun buildAuthorizationUrl(
        clientId: String,
        redirectUri: String,
        codeChallenge: String,
        state: String
    ): String {
        val params = linkedMapOf(
            "client_id" to clientId.trim(),
            "redirect_uri" to redirectUri,
            "response_type" to "code",
            "scope" to OAUTH_SCOPES,
            "access_type" to "offline",
            "prompt" to "consent",
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
            "state" to state
        )
        val query = params.entries.joinToString("&") { (k, v) ->
            "${UrlConnectionAlertHttpClient.urlEncode(k)}=${UrlConnectionAlertHttpClient.urlEncode(v)}"
        }
        return "$AUTH_ENDPOINT?$query"
    }

    fun exchangeCodeForTokens(
        clientId: String,
        clientSecret: String,
        code: String,
        codeVerifier: String,
        redirectUri: String,
        httpClient: AlertHttpClient = UrlConnectionAlertHttpClient(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): GoogleTokenResponse {
        val fields = linkedMapOf(
            "grant_type" to "authorization_code",
            "client_id" to clientId.trim(),
            "code" to code,
            "code_verifier" to codeVerifier,
            "redirect_uri" to redirectUri
        )
        if (clientSecret.isNotBlank()) {
            fields["client_secret"] = clientSecret.trim()
        }

        val response = try {
            httpClient.postForm(TOKEN_ENDPOINT, fields)
        } catch (e: Exception) {
            throw StopAlertException("Google token exchange failed: ${e.message ?: e::class.simpleName}", e)
        }

        if (!response.isSuccessful) {
            val err = extractJsonString(response.body, "error_description")
                ?: extractJsonString(response.body, "error")
                ?: "HTTP ${response.statusCode}"
            throw StopAlertException("Google sign-in rejected: $err")
        }

        val accessToken = extractJsonString(response.body, "access_token")
            ?.takeIf { it.isNotBlank() }
            ?: throw StopAlertException("Google token response missing access_token")
        val refreshToken = extractJsonString(response.body, "refresh_token")?.takeIf { it.isNotBlank() }
        val expiresIn = extractJsonLong(response.body, "expires_in") ?: 3600L

        return GoogleTokenResponse(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiryEpochSec = nowEpochSec + expiresIn
        )
    }

    fun refreshAccessToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String,
        httpClient: AlertHttpClient = UrlConnectionAlertHttpClient(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): GoogleTokenResponse {
        if (refreshToken.isBlank()) {
            throw StopAlertException("Google account needs to be reconnected (no refresh token)")
        }
        val fields = linkedMapOf(
            "grant_type" to "refresh_token",
            "client_id" to clientId.trim(),
            "refresh_token" to refreshToken.trim()
        )
        if (clientSecret.isNotBlank()) {
            fields["client_secret"] = clientSecret.trim()
        }

        val response = try {
            httpClient.postForm(TOKEN_ENDPOINT, fields)
        } catch (e: Exception) {
            throw StopAlertException("Google token refresh failed: ${e.message ?: e::class.simpleName}", e)
        }

        if (!response.isSuccessful) {
            val err = extractJsonString(response.body, "error_description")
                ?: extractJsonString(response.body, "error")
                ?: "HTTP ${response.statusCode}"
            throw StopAlertException("Google token refresh rejected: $err")
        }

        val accessToken = extractJsonString(response.body, "access_token")
            ?.takeIf { it.isNotBlank() }
            ?: throw StopAlertException("Google refresh response missing access_token")
        val expiresIn = extractJsonLong(response.body, "expires_in") ?: 3600L

        return GoogleTokenResponse(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiryEpochSec = nowEpochSec + expiresIn
        )
    }

    fun fetchUserEmail(
        accessToken: String,
        httpClient: AlertHttpClient = UrlConnectionAlertHttpClient()
    ): String {
        val response = try {
            httpClient.get(
                url = USERINFO_ENDPOINT,
                headers = mapOf("Authorization" to "Bearer $accessToken")
            )
        } catch (e: Exception) {
            throw StopAlertException("Failed to read Google account email: ${e.message ?: e::class.simpleName}", e)
        }

        if (!response.isSuccessful) {
            throw StopAlertException("Google userinfo returned HTTP ${response.statusCode}")
        }

        return extractJsonString(response.body, "email")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: throw StopAlertException("Google userinfo response missing email")
    }

    fun sendMessage(
        config: StopAlertConfig,
        subject: String,
        body: String,
        httpClient: AlertHttpClient = UrlConnectionAlertHttpClient(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        onTokenRefreshed: (accessToken: String, expiryEpochSec: Long) -> Unit = { _, _ -> }
    ) {
        val recipient = config.effectiveGoogleRecipient()
        if (recipient.isBlank()) {
            throw StopAlertException("Recipient email is empty")
        }
        if (config.googleClientId.trim().isBlank()) {
            throw StopAlertException("Google OAuth Client ID is empty")
        }

        var accessToken = config.googleAccessToken.trim()
        var refreshed = false

        if (accessToken.isEmpty() || nowEpochSec >= config.googleTokenExpiryEpochSec - TOKEN_REFRESH_SKEW_SEC) {
            val token = refreshAccessToken(
                clientId = config.googleClientId,
                clientSecret = config.googleClientSecret,
                refreshToken = config.googleRefreshToken,
                httpClient = httpClient,
                nowEpochSec = nowEpochSec
            )
            accessToken = token.accessToken
            refreshed = true
            onTokenRefreshed(token.accessToken, token.expiryEpochSec)
        }

        val rawMime = buildRawMimeMessage(to = recipient, subject = subject, body = body)
        val encodedRaw = encodeBase64Url(rawMime.toByteArray(StandardCharsets.UTF_8))
        val payload = "{\"raw\":\"$encodedRaw\"}"

        var response = executeGmailSend(payload, accessToken, httpClient)
        if (response.statusCode == 401 && !refreshed && config.googleRefreshToken.isNotBlank()) {
            val token = refreshAccessToken(
                clientId = config.googleClientId,
                clientSecret = config.googleClientSecret,
                refreshToken = config.googleRefreshToken,
                httpClient = httpClient,
                nowEpochSec = nowEpochSec
            )
            accessToken = token.accessToken
            onTokenRefreshed(token.accessToken, token.expiryEpochSec)
            response = executeGmailSend(payload, accessToken, httpClient)
        }

        if (!response.isSuccessful) {
            val err = extractJsonString(response.body, "message")
                ?: "HTTP ${response.statusCode}"
            throw StopAlertException("Gmail send failed (${response.statusCode}): $err")
        }
    }

    private fun executeGmailSend(
        payload: String,
        accessToken: String,
        httpClient: AlertHttpClient
    ): AlertHttpResponse = try {
        httpClient.postJson(
            url = GMAIL_SEND_ENDPOINT,
            jsonBody = payload,
            headers = mapOf("Authorization" to "Bearer $accessToken")
        )
    } catch (e: Exception) {
        throw StopAlertException("Gmail API request failed: ${e.message ?: e::class.simpleName}", e)
    }

    fun buildRawMimeMessage(
        to: String,
        subject: String,
        body: String
    ): String {
        val cleanTo = StopAlertFormatter.sanitizeHeaderValue(to).replace("<", "").replace(">", "").trim()
        val encodedSubject = encodeSubjectHeader(subject)
        val normalizedBody = body.replace("\r\n", "\n").replace("\r", "\n").replace("\n", CRLF)
        return buildString {
            append("To: <").append(cleanTo).append('>').append(CRLF)
            append("Subject: ").append(encodedSubject).append(CRLF)
            append("MIME-Version: 1.0").append(CRLF)
            append("Content-Type: text/plain; charset=UTF-8").append(CRLF)
            append(CRLF)
            append(normalizedBody)
        }
    }

    internal fun encodeSubjectHeader(subject: String): String {
        val clean = StopAlertFormatter.sanitizeHeaderValue(subject)
        val isAscii = clean.all { it.code in 0x20..0x7E }
        return if (isAscii) clean else "=?UTF-8?B?${encodeBase64Standard(clean.toByteArray(StandardCharsets.UTF_8))}?="
    }

    fun encodeBase64Url(bytes: ByteArray): String =
        encodeBase64(bytes, urlSafe = true, pad = false)

    internal fun encodeBase64Standard(bytes: ByteArray): String =
        encodeBase64(bytes, urlSafe = false, pad = true)

    private fun encodeBase64(bytes: ByteArray, urlSafe: Boolean, pad: Boolean): String {
        val table = if (urlSafe) {
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        } else {
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        }
        val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0

            sb.append(table[(b0 ushr 2) and 0x3F])
            sb.append(table[((b0 and 0x03) shl 4) or ((b1 ushr 4) and 0x0F)])
            if (hasB1) {
                sb.append(table[((b1 and 0x0F) shl 2) or ((b2 ushr 6) and 0x03)])
            } else if (pad) {
                sb.append('=')
            }
            if (hasB2) {
                sb.append(table[b2 and 0x3F])
            } else if (pad) {
                sb.append('=')
            }
            i += 3
        }
        return sb.toString()
    }

    internal fun extractJsonString(json: String, key: String): String? {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        val raw = regex.find(json)?.groupValues?.get(1) ?: return null
        return unescapeJsonString(raw)
    }

    internal fun extractJsonLong(json: String, key: String): Long? {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?\\d+)")
        return regex.find(json)?.groupValues?.get(1)?.toLongOrNull()
    }

    private fun unescapeJsonString(raw: String): String = buildString(raw.length) {
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    '"' -> { append('"'); i += 2 }
                    '\\' -> { append('\\'); i += 2 }
                    '/' -> { append('/'); i += 2 }
                    'b' -> { append('\b'); i += 2 }
                    'f' -> { append('\u000C'); i += 2 }
                    'n' -> { append('\n'); i += 2 }
                    'r' -> { append('\r'); i += 2 }
                    't' -> { append('\t'); i += 2 }
                    'u' -> {
                        if (i + 5 < raw.length) {
                            val code = raw.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                append(code.toChar())
                                i += 6
                            } else {
                                append(next); i += 2
                            }
                        } else {
                            append(next); i += 2
                        }
                    }
                    else -> { append(next); i += 2 }
                }
            } else {
                append(ch)
                i += 1
            }
        }
    }
}

package io.github.fate_grand_automata.scripts.alerts

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class AlertHttpResponse(
    val statusCode: Int,
    val body: String,
    /** Response headers keyed by lower-cased header name. */
    val headers: Map<String, String> = emptyMap()
) {
    val isSuccessful: Boolean
        get() = statusCode in 200..299

    val isRedirect: Boolean
        get() = statusCode in REDIRECT_STATUS_CODES

    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    companion object {
        val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
    }
}

interface AlertHttpClient {
    fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true
    ): AlertHttpResponse

    fun postJson(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true
    ): AlertHttpResponse

    fun postForm(
        url: String,
        formFields: Map<String, String>,
        headers: Map<String, String> = emptyMap()
    ): AlertHttpResponse
}

class UrlConnectionAlertHttpClient(
    private val timeoutMs: Int = 15_000
) : AlertHttpClient {
    override fun get(url: String, headers: Map<String, String>, followRedirects: Boolean): AlertHttpResponse =
        execute(method = "GET", url = url, contentType = null, body = null, headers = headers, followRedirects = followRedirects)

    override fun postJson(
        url: String,
        jsonBody: String,
        headers: Map<String, String>,
        followRedirects: Boolean
    ): AlertHttpResponse =
        execute(
            method = "POST",
            url = url,
            contentType = "application/json; charset=UTF-8",
            body = jsonBody,
            headers = headers,
            followRedirects = followRedirects
        )

    override fun postForm(url: String, formFields: Map<String, String>, headers: Map<String, String>): AlertHttpResponse {
        val encoded = formFields.entries.joinToString("&") { (k, v) ->
            "${urlEncode(k)}=${urlEncode(v)}"
        }
        return execute(
            method = "POST",
            url = url,
            contentType = "application/x-www-form-urlencoded; charset=UTF-8",
            body = encoded,
            headers = headers,
            followRedirects = true
        )
    }

    private fun execute(
        method: String,
        url: String,
        contentType: String?,
        body: String?,
        headers: Map<String, String>,
        followRedirects: Boolean
    ): AlertHttpResponse {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = followRedirects
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (contentType != null) {
                setRequestProperty("Content-Type", contentType)
            }
            if (body != null) {
                doOutput = true
            }
        }
        try {
            if (body != null) {
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = when {
                code in 200..299 -> conn.inputStream
                code in AlertHttpResponse.REDIRECT_STATUS_CODES -> runCatching { conn.inputStream }.getOrNull() ?: conn.errorStream
                else -> conn.errorStream
            }
            val responseBody = if (stream != null) {
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
            } else ""
            val responseHeaders = buildMap {
                conn.headerFields?.forEach { (name, values) ->
                    if (name != null && !values.isNullOrEmpty()) {
                        put(name.lowercase(), values.joinToString(", "))
                    }
                }
            }
            return AlertHttpResponse(code, responseBody, responseHeaders)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        fun urlEncode(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8.name())
    }
}

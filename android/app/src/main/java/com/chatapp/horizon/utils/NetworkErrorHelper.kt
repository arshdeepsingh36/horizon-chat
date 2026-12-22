package com.chatapp.horizon.utils

import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Formats HTTP and network exceptions into clear, user-friendly messages with actionable details.
 */
object NetworkErrorHelper {

    fun isTransientColdStart(httpCode: Int? = null, error: Throwable? = null): Boolean {
        if (httpCode != null && httpCode in setOf(502, 503, 504)) return true
        return error is SocketTimeoutException || error is ConnectException
    }

    fun formatHttpError(code: Int, rawBody: String?, fallback: String = "Request failed"): String {
        val parsed = extractMessage(rawBody)
        val prefix = when (code) {
            400 -> "Invalid request"
            401 -> "Session expired or invalid credentials"
            403 -> "Access denied"
            404 -> "Not found"
            409 -> "Account already exists"
            429 -> "Too many requests — please wait a moment"
            502, 503, 504 -> "Server is waking up (HTTP $code)"
            in 500..599 -> "Server error (HTTP $code)"
            else -> "$fallback (HTTP $code)"
        }
        return if (!parsed.isNullOrEmpty() && !parsed.equals(prefix, ignoreCase = true)) {
            "$prefix: $parsed"
        } else {
            prefix
        }
    }

    fun formatException(e: Throwable): String {
        return when (e) {
            is UnknownHostException -> "No internet connection or DNS unavailable. Check your Wi-Fi / mobile data."
            is SocketTimeoutException -> "Server took too long to respond (waking up from sleep). Please try again."
            is ConnectException -> "Unable to reach server. It may be starting up — please retry in a moment."
            is SSLException -> "Secure connection (SSL) failed: ${e.localizedMessage ?: "certificate error"}"
            is IOException -> "Network error: ${e.localizedMessage ?: "connection interrupted"}"
            else -> e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Unexpected error (${e.javaClass.simpleName})"
        }
    }

    private fun extractMessage(rawBody: String?): String? {
        if (rawBody.isNullOrBlank()) return null
        val trimmed = rawBody.trim()
        if (trimmed.startsWith("{")) {
            try {
                val obj = JSONObject(trimmed)
                val msg = obj.optString("error").ifBlank { obj.optString("message") }.ifBlank { obj.optString("detail") }
                if (msg.isNotBlank()) return msg
            } catch (_: Exception) { }
        }
        return if (trimmed.length <= 160 && !trimmed.startsWith("<")) trimmed else null
    }
}

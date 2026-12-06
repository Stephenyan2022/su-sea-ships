package com.stmac.radarui

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

object Net {
    const val USER_AGENT = "su-sea-ships/1.2 (https://github.com/Stephenyan2022/su-sea-ships; personal non-commercial observation screen)"
    const val MAX_BODY = 8_000_000
}

sealed class Fetch<out T> {
    data class Ok<T>(val value: T, val source: String, val atMillis: Long) : Fetch<T>()
    data class Cooling(val waitMs: Long) : Fetch<Nothing>()
    data class Failed(val reason: String) : Fetch<Nothing>()
}

object RetryAfter {
    fun millis(header: String?, nowMs: Long = System.currentTimeMillis()): Long {
        if (header.isNullOrBlank()) return 90_000L
        val text = header.trim()
        text.toLongOrNull()?.let { seconds ->
            return (seconds * 1000L).coerceIn(5_000L, 1_800_000L)
        }
        return try {
            val parsed = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(text)
            if (parsed == null) 90_000L else (parsed.time - nowMs).coerceIn(5_000L, 21_600_000L)
        } catch (_: Exception) {
            90_000L
        }
    }
}

object HttpText {
    data class Result(val code: Int, val body: String, val retryAfter: String?)

    fun get(url: String, timeoutMs: Int = 20_000): Result = exchange(url, null, null, timeoutMs)

    fun post(url: String, body: String, contentType: String, timeoutMs: Int = 30_000): Result =
        exchange(url, body, contentType, timeoutMs)

    private fun exchange(url: String, payload: String?, contentType: String?, timeoutMs: Int): Result {
        val connection = (URL(url).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = if (payload == null) "GET" else "POST"
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", Net.USER_AGENT)
            connection.setRequestProperty("Accept", "application/json")
            if (payload != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", contentType)
                connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { readLimited(it).toString(Charsets.UTF_8) }.orEmpty()
            return Result(code, body, connection.getHeaderField("Retry-After"))
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(stream: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) return out.toByteArray()
            total += n
            if (total > Net.MAX_BODY) throw IOException("response too large")
            out.write(buffer, 0, n)
        }
    }
}

object HttpBytes {
    data class Result(val code: Int, val bytes: ByteArray)

    fun get(url: String, timeoutMs: Int = 12_000): Result {
        val connection = (URL(url).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", Net.USER_AGENT)
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { readLimited(it) } ?: ByteArray(0)
            return Result(code, bytes)
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(stream: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) return out.toByteArray()
            total += n
            if (total > 2_000_000) throw IOException("tile too large")
            out.write(buffer, 0, n)
        }
    }
}

object TextFile {
    fun read(file: File): String? {
        if (!file.exists() || file.length() > 6_000_000) return null
        return try {
            file.readText()
        } catch (_: IOException) {
            null
        }
    }

    fun write(file: File, text: String) {
        if (text.length > 6_000_000) return
        file.parentFile?.mkdirs()
        file.writeText(text)
    }
}

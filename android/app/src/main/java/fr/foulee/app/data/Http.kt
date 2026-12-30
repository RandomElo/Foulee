package fr.foulee.app.data

import java.io.IOException
import java.net.CookieHandler
import java.net.CookieManager
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** HttpURLConnection wrapper. The cookie jar matters: the Garmin login is a few requests in one session. */
object Http {
    class Response(val code: Int, val body: String)

    init {
        if (CookieHandler.getDefault() == null) CookieHandler.setDefault(CookieManager())
    }

    /** More than any real answer of Garmin or of the home server: past it, the answer is refused instead of filling the memory. */
    private const val MAX_BYTES = 16 * 1024 * 1024

    private fun java.io.InputStream.readBounded(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > MAX_BYTES) throw IOException("Réponse HTTP trop grosse")
            out.write(buffer, 0, n)
        }
    }

    /** [followRedirects] is off for the home server: its key must never follow a redirect to somewhere else. */
    fun request(method: String, url: String, headers: Map<String, String> = emptyMap(), body: String? = null, readTimeoutMs: Int = 30_000, followRedirects: Boolean = true): Response {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = followRedirects
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = readTimeoutMs
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = connection.responseCode
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            return Response(code, stream?.use { String(it.readBounded(), Charsets.UTF_8) } ?: "")
        } finally {
            connection.disconnect()
        }
    }

    /**
     * HTTP straight to an IP address, with the real name in the Host header. For when the system resolver cannot find the name but the DNS
     * servers can. With [tls] (always, in the app) the certificate must be the one of [host]: nothing, key included, is sent before that.
     */
    fun rawRequest(
        ip: String,
        port: Int,
        host: String,
        method: String,
        path: String,
        headers: Map<String, String>,
        body: String?,
        readTimeoutMs: Int,
        tls: SSLSocketFactory? = null
    ): Response {
        java.net.Socket().use { plain ->
            plain.connect(java.net.InetSocketAddress(ip, port), 15_000)
            plain.soTimeout = readTimeoutMs
            val socket = if (tls == null) plain else secure(tls, plain, host, port)
            val payload = body?.toByteArray()
            val head = StringBuilder("$method $path HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n")
            headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
            if (payload != null) head.append("Content-Length: ${payload.size}\r\n")
            head.append("\r\n")
            socket.getOutputStream().apply {
                write(head.toString().toByteArray())
                if (payload != null) write(payload)
                flush()
            }
            return parse(socket.getInputStream().readBounded())
        }
    }

    private fun secure(factory: SSLSocketFactory, plain: java.net.Socket, host: String, port: Int): java.net.Socket {
        val socket = factory.createSocket(plain, host, port, true) as SSLSocket
        socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        socket.startHandshake()
        return socket
    }

    private fun unreadable() = IOException("Réponse HTTP illisible")

    private fun parse(raw: ByteArray): Response {
        val text = String(raw, Charsets.ISO_8859_1)
        val split = text.indexOf("\r\n\r\n")
        if (split < 0) throw unreadable()
        val lines = text.substring(0, split).split("\r\n")
        val code = lines.first().split(" ").getOrNull(1)?.toIntOrNull() ?: throw unreadable()
        fun header(name: String) = lines.drop(1).firstOrNull { it.startsWith("$name:", ignoreCase = true) }?.substringAfter(':')?.trim()
        var from = split + 4
        if (header("Transfer-Encoding")?.contains("chunked", ignoreCase = true) == true) {
            val out = java.io.ByteArrayOutputStream()
            while (true) {
                val eol = text.indexOf("\r\n", from)
                if (eol < 0) throw IOException("Réponse HTTP tronquée")
                val size = text.substring(from, eol).substringBefore(';').trim().toIntOrNull(16)?.takeIf { it >= 0 } ?: throw unreadable()
                if (size == 0) return Response(code, String(out.toByteArray(), Charsets.UTF_8))
                if (size > raw.size - eol - 2) throw IOException("Réponse HTTP tronquée")
                out.write(raw, eol + 2, size)
                from = eol + 2 + size + 2
            }
        }
        val announced = header("Content-Length")?.let { it.toLongOrNull() ?: throw unreadable() }
        if (announced != null && announced != (raw.size - from).toLong()) throw IOException("Réponse HTTP tronquée ou incohérente")
        return Response(code, String(raw, from, raw.size - from, Charsets.UTF_8))
    }

    /** RFC 3986 percent-encoding, as OAuth 1.0 requires. */
    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")

    fun query(params: Map<String, String>): String = params.entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }

    fun parseQuery(text: String): Map<String, String> =
        text.split("&").filter { it.contains("=") }.associate { part ->
            val (key, value) = part.split("=", limit = 2)
            java.net.URLDecoder.decode(key, "UTF-8") to java.net.URLDecoder.decode(value, "UTF-8")
        }
}

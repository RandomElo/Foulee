package fr.foulee.app.sync

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Profile pictures of the top fans, kept in the cache of the app: downloaded once, never sent anywhere. */
object Avatars {
    private const val MAX_BYTES = 2_000_000
    private const val TIMEOUT_MS = 5_000

    /** Null without a picture or when it cannot be read: the initials are drawn instead. */
    fun load(folder: File, url: String?): Bitmap? {
        if (url == null || !url.startsWith("https://")) return null
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(folder.apply { mkdirs() }, name)
        if (!file.exists()) runCatching { download(url)?.let(file::writeBytes) }
        return if (file.exists()) BitmapFactory.decodeFile(file.path) else null
    }

    private fun download(url: String): ByteArray? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (out.size() <= MAX_BYTES) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                out.toByteArray().takeIf { it.size <= MAX_BYTES }
            }
        } finally {
            connection.disconnect()
        }
    }
}

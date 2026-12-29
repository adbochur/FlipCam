package app.flipcam.update

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

object Download {
    private const val MAX_APK_BYTES = 200L * 1024 * 1024
    private const val MAX_TEXT_BYTES = 64L * 1024

    fun text(url: String): String = open(url) { input ->
        val out = java.io.ByteArrayOutputStream()
        copyLimited(input, out, MAX_TEXT_BYTES)
        out.toString("UTF-8")
    }

    /** Downloads to [target] and returns the SHA-256 of what was written, in lower-case hex. */
    fun file(url: String, target: File): String = open(url) { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        target.outputStream().use { file ->
            copyLimited(java.security.DigestInputStream(input, digest), file, MAX_APK_BYTES)
        }
        hex(digest.digest())
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun copyLimited(input: InputStream, output: java.io.OutputStream, limit: Long) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return
            total += n
            if (total > limit) throw IOException("download is larger than expected")
            output.write(buffer, 0, n)
        }
    }

    private fun <T> open(url: String, block: (InputStream) -> T): T {
        require(url.startsWith("https://")) { "not HTTPS" }
        // HttpsURLConnection follows https-to-https redirects and refuses a downgrade to http.
        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.useCaches = false
        try {
            val code = connection.responseCode
            if (code != 200) throw IOException("HTTP $code")
            return connection.inputStream.use(block)
        } finally {
            connection.disconnect()
        }
    }
}

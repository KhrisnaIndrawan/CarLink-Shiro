package com.carlink.app.diagnostics

import com.carlink.app.diagnostics.ShiroIssues.Response
import com.carlink.app.update.ReleaseRepo
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

/** Fixed GitHub endpoints only. Never follow a redirect with a bearer token or an OAuth form. */
internal object GitHubHttp : ShiroIssues.Transport, GitHubDeviceFlow.Transport {
    override fun request(url: String, token: String, post: String?): Response {
        require(url.startsWith("https://api.github.com/"))
        return exchange(url, token, post, "application/json")
    }

    override fun submit(url: String, form: Map<String, String>): Response {
        require(url == GitHubDeviceFlow.START || url == GitHubDeviceFlow.TOKEN)
        val body = form.entries.joinToString("&") { (key, value) -> "$key=" + URLEncoder.encode(value, "UTF-8") }
        return exchange(url, null, body, "application/x-www-form-urlencoded")
    }

    private fun exchange(url: String, token: String?, body: String?, type: String): Response {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 10_000
            // A lost response from a single-use token exchange can require signing in again.
            connection.readTimeout = if (url == GitHubDeviceFlow.TOKEN) 30_000 else 15_000
            connection.setRequestProperty("User-Agent", "CarLink-Shiro-Diagnostics")
            connection.setRequestProperty("Accept", if (token == null) "application/json" else ReleaseRepo.ACCEPT)
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.setRequestProperty("Content-Type", "$type; charset=UTF-8")
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            val limited = code == 403 && (connection.getHeaderField("X-RateLimit-Remaining") == "0" ||
                connection.getHeaderField("Retry-After") != null)
            val input = when {
                code in 200..299 -> connection.inputStream
                token == null && code == 400 -> connection.errorStream
                else -> null
            } ?: return Response(code, "", limited)
            val maxSize = if (token == null) 16_384 else 2_500_000
            val text = StringBuilder()
            input.bufferedReader(Charsets.UTF_8).use { reader ->
                val buf = CharArray(8192)
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    if (text.length + n > maxSize) throw IOException("GitHub response too large")
                    text.append(buf, 0, n)
                }
            }
            return Response(code, text.toString(), limited)
        } finally {
            connection.disconnect()
        }
    }
}

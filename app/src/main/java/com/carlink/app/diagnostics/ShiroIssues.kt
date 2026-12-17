package com.carlink.app.diagnostics

import com.carlink.app.update.ReleaseRepo
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Credentials go only to api.github.com, never to the browser, QR code or APK updater. */
internal class ShiroIssues(private val transport: Transport = Https()) {
    data class Response(val status: Int, val body: String, val limited: Boolean = false)
    fun interface Transport {
        fun request(url: String, token: String, post: String?): Response
    }

    sealed interface Result {
        data object Ready : Result
        data class Posted(val number: Int) : Result
        data object NoAccess : Result
        data object Retry : Result
        data object Rejected : Result
    }

    /** The repository read checks authentication without creating a public test post. */
    fun check(token: String): Result {
        if (!validFormat(token)) return Result.NoAccess
        return request(API, token) { response ->
            val repo = JSONObject(response.body)
            if (response.status == 200 && repo.optString("full_name") == ReleaseRepo.SHIRO.ownerRepo &&
                repo.optBoolean("has_issues")) Result.Ready else Result.Rejected
        }
    }

    fun send(token: String, batch: FailureBatch, retry: Boolean, allowed: () -> Boolean = { true }): Result {
        if (!validFormat(token)) return Result.NoAccess
        if (!allowed()) return Result.Retry
        // A timeout may have happened after GitHub saved the issue. Check before posting again.
        if (retry) {
            val lookup = request("$API/issues?state=all&sort=created&direction=desc&per_page=30", token) { response ->
                val issues = JSONArray(response.body)
                for (i in 0 until issues.length()) {
                    val issue = issues.getJSONObject(i)
                    if (!issue.has("pull_request") && issue.optString("body").contains(batch.marker)) {
                        return@request posted(issue)
                    }
                }
                Result.Ready
            }
            if (lookup != Result.Ready) return lookup
        }
        if (!allowed()) return Result.Retry
        val json = JSONObject().put("title", batch.title).put("body", batch.body())
        return request("$API/issues", token, json.toString()) { response ->
            if (response.status == 201) posted(JSONObject(response.body)) else Result.Rejected
        }
    }

    private fun posted(issue: JSONObject): Result {
        val number = issue.optInt("number")
        return if (number > 0 && issue.optString("html_url") == "${ReleaseRepo.SHIRO.issuesUrl}/$number") {
            Result.Posted(number)
        } else Result.Rejected
    }

    private fun request(url: String, token: String, post: String? = null, read: (Response) -> Result): Result = try {
        val reply = transport.request(url, token, post)
        when {
            reply.limited || reply.status == 429 || reply.status == 408 || reply.status >= 500 -> Result.Retry
            reply.status in listOf(401, 403, 404) -> Result.NoAccess
            reply.status !in 200..299 -> Result.Rejected
            else -> read(reply)
        }
    } catch (_: IOException) {
        Result.Retry
    } catch (_: SecurityException) {
        Result.Retry
    } catch (_: JSONException) {
        Result.Retry
    }

    private class Https : Transport {
        override fun request(url: String, token: String, post: String?): Response {
            val connection = URL(url).openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("Accept", ReleaseRepo.ACCEPT)
                connection.setRequestProperty("User-Agent", "CarLink-Shiro-Diagnostics")
                connection.setRequestProperty("Authorization", "Bearer $token")
                if (post != null) {
                    val bytes = post.toByteArray(Charsets.UTF_8)
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    connection.outputStream.use { it.write(bytes) }
                }
                val code = connection.responseCode
                val limited = code == 403 && (connection.getHeaderField("X-RateLimit-Remaining") == "0" ||
                    connection.getHeaderField("Retry-After") != null)
                if (code !in 200..299) return Response(code, "", limited)
                val text = StringBuilder()
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                    val buf = CharArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (text.length + n > 2_500_000) throw IOException("Issue response too large")
                        text.append(buf, 0, n)
                    }
                }
                return Response(code, text.toString())
            } finally {
                connection.disconnect()
            }
        }
    }

    companion object {
        private val API = "https://api.github.com/repos/${ReleaseRepo.SHIRO.ownerRepo}"
        private val FINE_GRAINED = Regex("github_pat_[a-zA-Z0-9_]{20,220}")
        fun validFormat(token: String): Boolean = FINE_GRAINED.matches(token)
    }
}

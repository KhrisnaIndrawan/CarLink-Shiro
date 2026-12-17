package com.carlink.app.diagnostics

import com.carlink.app.update.ReleaseRepo
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** Bearer credentials go only to api.github.com, never to the browser, QR code or APK updater. */
internal class ShiroIssues(private val transport: Transport = GitHubHttp) {
    class Response(val status: Int, val body: String, val limited: Boolean = false)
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
        if (ReportCredential.isUserToken(token)) {
            val access = checkInstallation(token)
            if (access != Result.Ready) return access
        } else if (!validFormat(token)) return Result.NoAccess
        return request(API, token) { response ->
            val repo = JSONObject(response.body)
            if (response.status == 200 && repo.optString("full_name") == ReleaseRepo.SHIRO.ownerRepo &&
                repo.optBoolean("has_issues")) Result.Ready else Result.Rejected
        }
    }

    // A public repository can be read even if the app was never installed there.
    private fun checkInstallation(token: String): Result {
        val user = request(USER, token) {
            if (JSONObject(it.body).optLong("id") == OWNER_ID) Result.Ready else Result.NoAccess
        }
        if (user != Result.Ready) return user
        var id = 0L
        val access = request("$USER/installations", token) { response ->
            val installations = JSONObject(response.body).getJSONArray("installations")
            for (i in 0 until installations.length()) {
                val app = installations.getJSONObject(i)
                if (app.optLong("target_id") == OWNER_ID && app.optLong("app_id") == APP_ID && app.isNull("suspended_at") &&
                    app.optString("repository_selection") == "selected" &&
                    app.optJSONObject("permissions")?.optString("issues") == "write") {
                    id = app.optLong("id")
                    break
                }
            }
            if (id > 0L) Result.Ready else Result.NoAccess
        }
        if (access != Result.Ready) return access
        return request("$USER/installations/$id/repositories", token) { response ->
            val repos = JSONObject(response.body)
            val repo = repos.optJSONArray("repositories")?.optJSONObject(0)
            if (repos.optInt("total_count") == 1 && repo?.optLong("id") == REPOSITORY_ID &&
                repo.optString("full_name") == ReleaseRepo.SHIRO.ownerRepo) Result.Ready else Result.NoAccess
        }
    }

    fun send(token: String, batch: FailureBatch, retry: Boolean, allowed: () -> Boolean = { true }): Result {
        if (!validFormat(token) && !ReportCredential.isUserToken(token)) return Result.NoAccess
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

    companion object {
        const val REPOSITORY_ID = 1500180417L
        private const val APP_ID = 6263121L
        private const val OWNER_ID = 17492185L
        private const val USER = "https://api.github.com/user"
        private val API = "https://api.github.com/repos/${ReleaseRepo.SHIRO.ownerRepo}"
        private val FINE_GRAINED = Regex("github_pat_[a-zA-Z0-9_]{20,220}")
        fun validFormat(token: String): Boolean = FINE_GRAINED.matches(token)
    }
}

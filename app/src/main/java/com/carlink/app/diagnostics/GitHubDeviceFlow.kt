package com.carlink.app.diagnostics

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** The phone visits GitHub directly. Only the short user code may reach the UI. */
internal class GitHubDeviceFlow(
    private val transport: Transport = GitHubHttp,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    fun interface Transport {
        fun submit(url: String, form: Map<String, String>): ShiroIssues.Response
    }

    sealed interface Result
    class Approved(val credential: ReportCredential) : Result
    enum class Error : Result { DENIED, EXPIRED, NETWORK, UNAVAILABLE }

    suspend fun signIn(showCode: (String) -> Unit): Result {
        val start = elapsed()
        val reply = withContext(Dispatchers.IO) { post(START, "scope" to "offline_access") }
            ?: return Error.NETWORK
        val device = reply.optString("device_code")
        val code = reply.optString("user_code")
        val expires = reply.optLong("expires_in")
        var interval = reply.optLong("interval", 5)
        if (reply.optString("verification_uri") != VERIFY || !DEVICE_CODE.matches(device) ||
            !USER_CODE.matches(code) || expires !in 1..3600L || interval !in 1..expires) return Error.UNAVAILABLE
        val deadline = start + expires * 1000L
        showCode(code)
        var failures = 0
        while (true) {
            val remaining = deadline - elapsed()
            if (remaining <= 0 || interval > expires) return Error.EXPIRED
            wait(minOf(interval * 1000L * (1 shl failures), remaining))
            currentCoroutineContext().ensureActive()
            if (elapsed() >= deadline) return Error.EXPIRED
            val answer = withContext(Dispatchers.IO) {
                post(TOKEN, "device_code" to device, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                    "repository_id" to ShiroIssues.REPOSITORY_ID.toString())
            }
            if (answer == null) {
                // Keep the same code across a short connection interruption on the head unit.
                if (++failures >= 3) return Error.NETWORK
                continue
            }
            failures = 0
            when (answer.optString("error")) {
                "authorization_pending" -> continue
                "slow_down" -> interval = maxOf(interval + 5, answer.optLong("interval"))
                else -> return result(answer)
            }
        }
    }

    /** GitHub rotates both credentials. The caller must save the new pair before uploading. */
    fun refresh(credential: ReportCredential): Result {
        val refresh = credential.refresh ?: return Error.DENIED
        val answer = post(TOKEN, "grant_type" to "refresh_token", "refresh_token" to refresh)
            ?: return Error.NETWORK
        return result(answer)
    }

    private fun result(reply: JSONObject): Result = when (reply.optString("error")) {
        "access_denied", "bad_refresh_token", "invalid_grant" -> Error.DENIED
        "expired_token", "incorrect_device_code", "token_expired" -> Error.EXPIRED
        "temporarily_unavailable", "server_error" -> Error.NETWORK
        "" -> ReportCredential.fromGitHub(reply, System.currentTimeMillis())?.let(::Approved) ?: Error.UNAVAILABLE
        else -> Error.UNAVAILABLE
    }

    private fun post(url: String, vararg params: Pair<String, String>): JSONObject? = try {
        val response = transport.submit(url, mapOf("client_id" to CLIENT_ID, *params))
        when {
            response.status == 200 -> JSONObject(response.body)
            response.status == 400 -> {
                val problem = JSONObject(response.body)
                JSONObject().put("error", problem.optString("error")).put("interval", problem.optLong("interval"))
            }
            response.status in listOf(408, 429) || response.status >= 500 || response.limited -> null
            else -> JSONObject().put("error", "unavailable")
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: JSONException) {
        null
    }

    companion object {
        // Public identifier of the private CarLink Shiro Reports GitHub App. No client secret.
        private const val CLIENT_ID = "Iv23liqemDDbh2wJUmGG"
        const val VERIFY = "https://github.com/login/device"
        const val START = "https://github.com/login/device/code"
        const val TOKEN = "https://github.com/login/oauth/access_token"
        private val DEVICE_CODE = Regex("[a-zA-Z0-9]{40}")
        private val USER_CODE = Regex("[A-Z0-9]{4}-[A-Z0-9]{4}")
    }
}

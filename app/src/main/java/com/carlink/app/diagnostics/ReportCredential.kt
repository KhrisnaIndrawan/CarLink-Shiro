package com.carlink.app.diagnostics

import org.json.JSONException
import org.json.JSONObject

/** Exists in memory only, or inside the Keystore-encrypted outbox value. */
internal class ReportCredential private constructor(
    val token: String,
    val refresh: String?,
    private val expiresAt: Long,
) {
    fun needsRefresh(now: Long) = refresh != null && now >= expiresAt - 60_000L

    fun encode(): String = if (refresh == null) token else JSONObject()
        .put("access", token)
        .put("refresh", refresh)
        .put("expires", expiresAt)
        .toString()

    companion object {
        private val ACCESS = Regex("ghu_[a-zA-Z0-9_]{20,512}")
        private val REFRESH = Regex("ghr_[a-zA-Z0-9_]{20,512}")
        fun isUserToken(value: String) = ACCESS.matches(value)

        fun personal(token: String): ReportCredential? =
            if (ShiroIssues.validFormat(token)) ReportCredential(token, null, 0) else null

        private fun device(access: String, refresh: String, expiresAt: Long): ReportCredential? {
            if (!isUserToken(access) || !REFRESH.matches(refresh) || expiresAt <= 0) return null
            return ReportCredential(access, refresh, expiresAt)
        }

        fun fromGitHub(json: JSONObject, now: Long): ReportCredential? {
            val seconds = json.optLong("expires_in")
            if (seconds !in 1..86400L || !json.optString("token_type").equals("bearer", ignoreCase = true)) return null
            return device(json.optString("access_token"), json.optString("refresh_token"), now + seconds * 1000L)
        }

        fun decode(plain: String): ReportCredential? {
            // Shiro 1.0.20 encrypted a fine-grained token directly.
            if (!plain.startsWith('{')) return personal(plain)
            return try {
                val json = JSONObject(plain)
                device(json.optString("access"), json.optString("refresh"), json.optLong("expires"))
            } catch (_: JSONException) {
                null
            }
        }
    }
}

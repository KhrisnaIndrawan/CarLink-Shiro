package com.carlink.app.diagnostics

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException

internal enum class ReportProblem { ACCESS, STORAGE, REJECTED, RETRY, SCHEDULER }

internal data class ReportingStatus(
    val enabled: Boolean,
    val queued: Int,
    val lastIssue: Int?,
    val problem: ReportProblem?,
)

/**
 * One immutable batch being delivered and one collecting new events. The only stored credential
 * is Keystore ciphertext. A disabled or reconfigured queue must ignore the old job's result.
 */
internal class ReportOutbox(private val prefs: SharedPreferences) {
    class Delivery(val credential: String, val batch: FailureBatch, val retry: Boolean)

    private fun batch(key: String): FailureBatch? {
        val raw = prefs.getString(key, null) ?: return null
        return try {
            FailureBatch.decode(raw)
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun status() = ReportingStatus(
        enabled = prefs.contains(CREDENTIAL),
        queued = (batch(PENDING)?.total ?: 0) + (batch(SENDING)?.total ?: 0),
        lastIssue = prefs.getInt(LAST_ISSUE, 0).takeIf { it > 0 },
        problem = ReportProblem.entries.find { it.name == prefs.getString(PROBLEM, null) },
    )
    private val current = MutableStateFlow(status())
    val state = current.asStateFlow()

    @Synchronized fun enable(credential: String) {
        prefs.edit().putString(CREDENTIAL, credential).remove(PROBLEM).apply()
        current.value = status()
    }

    @Synchronized fun disable(problem: ReportProblem? = null) {
        prefs.edit().remove(CREDENTIAL).remove(PENDING).remove(SENDING).putString(PROBLEM, problem?.name).apply()
        current.value = status()
    }

    @Synchronized fun enqueue(event: FailureSummary, now: Long) {
        if (!current.value.enabled) return
        val pending = batch(PENDING)?.add(event, now) ?: FailureBatch.first(event, now)
        prefs.edit().putString(PENDING, pending.encode()).apply()
        current.value = status()
    }

    @Synchronized fun delay(now: Long): Long? {
        if (!current.value.enabled) return null
        val pending = batch(SENDING) ?: batch(PENDING) ?: return null
        val last = prefs.getLong(LAST_POST, 0)
        val collect = if (now < pending.first) 0L else (FailureBatch.BATCH_DELAY - (now - pending.first)).coerceAtLeast(0)
        val cooldown = if (last <= 0 || last > now) 0L else last + FailureBatch.COOLDOWN - now
        return maxOf(collect, cooldown)
    }

    /** Commit the receipt before any network write, even if the process is killed immediately afterwards. */
    @Synchronized fun take(now: Long): Delivery? {
        if (delay(now) != 0L) return null
        val credential = prefs.getString(CREDENTIAL, null) ?: return null
        batch(SENDING)?.let { return Delivery(credential, it, retry = true) }
        val pending = batch(PENDING) ?: return null
        if (!prefs.edit().putString(SENDING, pending.encode()).remove(PENDING).commit()) {
            disable(ReportProblem.STORAGE)
            return null
        }
        return Delivery(credential, pending, retry = false)
    }

    @Synchronized fun isCurrent(delivery: Delivery): Boolean =
        prefs.getString(CREDENTIAL, null) == delivery.credential && batch(SENDING)?.receipt == delivery.batch.receipt

    /** Refresh tokens are single use. Persist the replacement even if Android stopped this job. */
    @Synchronized fun rotate(delivery: Delivery, encrypted: String?): Delivery? {
        if (!isCurrent(delivery)) return null
        if (encrypted == null || !prefs.edit().putString(CREDENTIAL, encrypted).commit()) {
            disable(ReportProblem.STORAGE)
            return null
        }
        return Delivery(encrypted, delivery.batch, delivery.retry)
    }

    @Synchronized fun finish(delivery: Delivery, result: ShiroIssues.Result?, now: Long): Boolean {
        if (!isCurrent(delivery)) return false
        when (result) {
            is ShiroIssues.Result.Posted -> prefs.edit().remove(SENDING).remove(PROBLEM)
                .putInt(LAST_ISSUE, result.number).putLong(LAST_POST, now).apply()
            ShiroIssues.Result.Retry -> prefs.edit().putString(PROBLEM, ReportProblem.RETRY.name).apply()
            ShiroIssues.Result.NoAccess -> disable(ReportProblem.ACCESS)
            ShiroIssues.Result.Rejected, ShiroIssues.Result.Ready -> disable(ReportProblem.REJECTED)
            null -> disable(ReportProblem.STORAGE)
        }
        current.value = status()
        return result == ShiroIssues.Result.Retry
    }

    @Synchronized fun scheduled(success: Boolean) {
        if (!current.value.enabled || (success && current.value.problem != ReportProblem.SCHEDULER)) return
        prefs.edit().putString(PROBLEM, if (success) null else ReportProblem.SCHEDULER.name).apply()
        current.value = status()
    }

    private companion object {
        const val CREDENTIAL = "encrypted_token"
        const val SENDING = "sending"
        const val PENDING = "pending"
        const val PROBLEM = "problem"
        const val LAST_ISSUE = "issue"
        const val LAST_POST = "posted_at"
    }
}

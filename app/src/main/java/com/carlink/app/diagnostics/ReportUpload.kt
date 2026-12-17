package com.carlink.app.diagnostics

import com.carlink.app.diagnostics.ShiroIssues.Result

/** Run under the upload mutex on the job's IO dispatcher. */
internal class ReportUpload(
    private val outbox: ReportOutbox,
    private val issues: ShiroIssues = ShiroIssues(),
    private val auth: GitHubDeviceFlow = GitHubDeviceFlow(),
    private val open: (String) -> String? = ReportKey::open,
    private val seal: (String) -> String? = ReportKey::seal,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun deliver(active: () -> Boolean): Boolean {
        var delivery = outbox.take(now()) ?: return false
        val credential = open(delivery.credential)?.let(ReportCredential::decode)
            ?: return outbox.finish(delivery, null, now())

        fun allowed() = active() && outbox.isCurrent(delivery)
        fun send(token: String) = issues.send(token, delivery.batch, delivery.retry, ::allowed)
        if (!allowed()) return false
        if (!credential.needsRefresh(now())) {
            val result = send(credential.token)
            // The head unit's clock may be behind GitHub's. Allow one renewal on lost access.
            if (credential.refresh == null || result != Result.NoAccess) {
                return outbox.finish(delivery, result, now())
            }
        }
        if (!allowed()) return false
        val result = when (val next = auth.refresh(credential)) {
            is GitHubDeviceFlow.Approved -> {
                // A cancelled request may already have consumed the refresh token on GitHub.
                if (!outbox.isCurrent(delivery)) return false
                val encoded = next.credential.encode()
                val encrypted = seal(encoded)?.takeIf { open(it) == encoded }
                delivery = outbox.rotate(delivery, encrypted) ?: return false
                if (!allowed()) return false
                send(next.credential.token)
            }
            GitHubDeviceFlow.Error.NETWORK -> Result.Retry
            else -> Result.NoAccess
        }
        return outbox.finish(delivery, result, now())
    }
}

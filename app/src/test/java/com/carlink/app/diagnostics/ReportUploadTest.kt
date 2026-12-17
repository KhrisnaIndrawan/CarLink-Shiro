package com.carlink.app.diagnostics

import android.app.Application
import android.content.Context
import com.carlink.app.diagnostics.ShiroIssues.Response
import com.carlink.core.connection.FailureReason
import com.carlink.core.core.Engine
import com.carlink.core.core.Transport
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class ReportUploadTest {
    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("upload", Context.MODE_PRIVATE)
    private val outbox by lazy { ReportOutbox(prefs) }
    private val now = System.currentTimeMillis()
    private val event = FailureSummary(FailureSummary.Kind.FAILED, Engine.CARPLAY, Transport.USB, null,
        FailureReason.PHONE_DID_NOT_ANSWER, null, 10021, 29)
    private val original = "ghu_" + "a".repeat(36)
    private val rotated = "ghu_" + "b".repeat(36)
    private val personal = "github_pat_" + "c".repeat(76)
    private val refresh = "ghr_" + "d".repeat(72)
    private val keys = mutableMapOf<String, String>()
    private var renewals = 0
    private var writes = 0
    private var active = true

    private fun pair(access: String, renewal: String): JSONObject = JSONObject().put("access_token", access)
        .put("refresh_token", renewal).put("expires_in", 28800).put("token_type", "bearer")

    private fun enable(expired: Boolean = true, legacy: Boolean = false) {
        keys["old"] = if (legacy) personal else ReportCredential.fromGitHub(
            pair(original, refresh), if (expired) now - 30_000_000L else now)!!.encode()
        outbox.enable("old")
        outbox.enqueue(event, now - FailureBatch.BATCH_DELAY)
    }

    private fun renewed() = Response(200, pair(rotated, "ghr_" + "t".repeat(72)).toString())

    private fun deliver(
        oauth: () -> Response = ::renewed,
        seal: (String) -> String? = { keys["new"] = it; "new" },
        use: (String) -> Unit = {},
    ): Boolean {
        val auth = GitHubDeviceFlow(transport = { url, params ->
            assertEquals(GitHubDeviceFlow.TOKEN, url)
            assertEquals(setOf("client_id", "grant_type", "refresh_token"), params.keys)
            assertEquals("refresh_token", params["grant_type"])
            assertEquals(refresh, params["refresh_token"])
            renewals++
            oauth()
        })
        val issues = ShiroIssues { url, token, post ->
            assertTrue(url.startsWith("https://api.github.com/repos/KhrisnaIndrawan/CarLink-Shiro/issues"))
            use(token)
            when {
                token == original -> Response(401, "")
                post == null -> Response(200, "[]")
                else -> {
                    assertTrue(token == rotated || token == personal)
                    assertFalse(listOf(original, refresh, rotated, personal).any { it in post })
                    writes++
                    Response(201, """{"number":5,"html_url":"https://github.com/KhrisnaIndrawan/CarLink-Shiro/issues/5"}""")
                }
            }
        }
        return ReportUpload(outbox, issues, auth, keys::get, seal) { now }.deliver { active }
    }

    @Test fun encryptedLegacyTokensWorkWithoutRenewal() {
        enable(legacy = true)
        assertFalse(deliver(use = { assertEquals(personal, it) }))
        assertEquals(0, renewals)
        assertEquals(1, writes)
        assertNull(ReportCredential.decode(original))
        assertNull(ReportCredential.decode("garbage"))
        assertNull(ReportCredential.decode("""{"access":"$original"}"""))
    }

    @Test fun expiredPairIsReplacedOnDiskBeforeTheFirstWrite() {
        enable()
        assertFalse(deliver(use = {
            assertEquals(rotated, it)
            assertEquals("new", prefs.getString("encrypted_token", null))
            assertFalse(prefs.all.toString().contains(rotated))
        }))
        assertEquals(1, renewals)
        assertEquals(1, writes)
        assertEquals(ReportingStatus(true, 0, 5, null), outbox.state.value)
    }

    @Test fun staleDeviceClockGetsOneRefreshAfterAGitHubDenial() {
        enable(expired = false)
        val tokens = mutableListOf<String>()
        assertFalse(deliver(use = { tokens.add(it) }))
        assertEquals(listOf(original, rotated), tokens)
        assertEquals(1, renewals)
        assertEquals(1, writes)
    }

    @Test fun networkFailurePreservesTheBatchAndRevocationClearsIt() {
        enable()
        assertTrue(deliver(oauth = { throw SocketTimeoutException() }))
        assertEquals(ReportingStatus(true, 1, null, ReportProblem.RETRY), outbox.state.value)
        val receipt = outbox.take(now)!!.batch.receipt
        assertTrue(deliver(oauth = { Response(503, "") }))
        assertEquals(receipt, outbox.take(now)!!.batch.receipt)
        assertFalse(deliver(oauth = { Response(200, """{"error":"bad_refresh_token"}""") }))
        assertEquals(ReportingStatus(false, 0, null, ReportProblem.ACCESS), outbox.state.value)
        assertEquals(0, writes)
    }

    @Test fun retryAfterAnOfflineRefreshUsesTheSameReceiptAndNeverPostsTwice() {
        enable()
        val receipt = outbox.take(now)!!.batch.receipt
        assertTrue(deliver(oauth = { throw SocketTimeoutException() }))
        assertEquals(receipt, outbox.take(now)!!.batch.receipt)
        assertFalse(deliver())
        assertFalse(deliver())
        assertEquals(2, renewals)
        assertEquals(1, writes)
        assertEquals(ReportingStatus(true, 0, 5, null), outbox.state.value)
    }

    @Test fun interruptedJobRetainsRotatedPairAndRetriesTheSameBatch() {
        enable()
        val receipt = outbox.take(now)!!.batch.receipt
        assertFalse(deliver(oauth = { active = false; renewed() }))
        assertEquals(0, writes)
        val next = ReportOutbox(prefs).take(now)!!
        assertEquals("new", next.credential)
        assertEquals(receipt, next.batch.receipt)
        assertTrue(next.retry)
        active = true
        assertFalse(deliver())
        assertEquals(1, renewals)
        assertEquals(1, writes)
    }

    @Test fun disableOrReenrollmentDuringRefreshCannotBringBackAnOldQueue() {
        enable()
        assertFalse(deliver(oauth = {
            outbox.disable()
            outbox.enable("another")
            renewed()
        }))
        assertEquals("another", prefs.getString("encrypted_token", null))
        assertEquals(ReportingStatus(true, 0, null, null), outbox.state.value)
        assertEquals(0, writes)
    }

    @Test fun aFailedKeystoreRoundTripStopsBeforePosting() {
        enable()
        assertFalse(deliver(seal = { "unreadable" }))
        assertEquals(ReportingStatus(false, 0, null, ReportProblem.STORAGE), outbox.state.value)
        assertEquals(0, writes)
    }
}

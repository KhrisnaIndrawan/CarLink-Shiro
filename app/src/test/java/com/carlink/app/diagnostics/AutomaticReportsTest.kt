package com.carlink.app.diagnostics

import android.app.Application
import android.content.Context
import com.carlink.app.diagnostics.ShiroIssues.Response
import com.carlink.app.diagnostics.ShiroIssues.Result
import com.carlink.core.connection.FailureReason
import com.carlink.core.connection.Problem
import com.carlink.core.connection.ProgressStage
import com.carlink.core.connection.SessionRequest
import com.carlink.core.connection.SessionState
import com.carlink.core.core.Engine
import com.carlink.core.core.Transport
import com.carlink.core.settings.WirelessPath
import com.shilapi.xcertplay.airplay.CarPlayRetrySignal
import org.json.JSONArray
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
class AutomaticReportsTest {
    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("test-outbox", Context.MODE_PRIVATE)
    private val token = "github_pat_" + "x".repeat(50)
    private val repo = "KhrisnaIndrawan/CarLink-Shiro"
    private val api = "https://api.github.com/repos/$repo"
    private val now = 1_760_500_000_000L
    private val due = now + FailureBatch.BATCH_DELAY
    private val session = SessionRequest(Engine.CARPLAY, Transport.WIRELESS, "00:11:22:33:44:55", "PersonalPhone")
    private val detail = "ssid=PrivateName address=10.0.0.31 password=privateText $token"
    private val connected = SessionState.Active(session, WirelessPath.WIFI_DIRECT, 1, SessionState.Phase.Connected)
    private val retrying = connected.copy(phase = SessionState.Phase.Retrying(1, FailureReason.LINK_TOO_WEAK,
        ProgressStage.WAITING_FOR_PHONE, detail))
    private val failed = SessionState.Failed(session, WirelessPath.CAR_HOTSPOT, FailureReason.PHONE_DID_NOT_ANSWER, detail)
    private val drop = transition(connected, retrying)!!
    private val fail = transition(retrying, failed)!!
    private val batch = FailureBatch.first(drop, now).add(drop, now + 200).add(fail, now + 700)

    private fun transition(a: SessionState, b: SessionState) = FailureSummary.transition(a, b, 10020, 29)
    private fun issue(number: Int) = JSONObject().put("number", number)
        .put("html_url", "https://github.com/$repo/issues/$number").put("body", batch.body())

    @Test fun onlyCountRealFailuresAndTheFirstLossOfAnActiveSession() {
        assertEquals(FailureSummary.Kind.DROPPED, drop.kind)
        assertEquals(WirelessPath.WIFI_DIRECT, drop.path)
        assertEquals(FailureSummary.Kind.FAILED, fail.kind)
        assertEquals(WirelessPath.CAR_HOTSPOT, fail.path)
        assertEquals(FailureReason.PHONE_DID_NOT_ANSWER, fail.reason)
        assertNull(transition(SessionState.Idle, connected))
        assertNull(transition(connected, SessionState.Idle))
        assertNull(transition(retrying, retrying))
        assertNull(transition(connected.copy(phase = SessionState.Phase.Starting), retrying))
        assertNull(transition(connected, retrying.copy(request = session.copy(phoneName = "AnotherPhone"))))
        assertNull(transition(SessionState.Idle, SessionState.Blocked(session, listOf(Problem.PERMISSIONS))))
    }

    @Test fun reportTheObservedChannelSignalButIgnorePlannedDisplayChanges() {
        fun loss(signal: CarPlayRetrySignal) = transition(connected,
            retrying.copy(phase = (retrying.phase as SessionState.Phase.Retrying).copy(signal = signal)))
        assertNull(loss(CarPlayRetrySignal.DISPLAY_CHANGE))
        val eof = loss(CarPlayRetrySignal.EVENT_PEER_EOF)!!
        val io = loss(CarPlayRetrySignal.EVENT_IO_FAILED)!!
        val summary = FailureBatch.first(eof, now).add(io, now + 500)
        assertEquals(2, summary.counts.size)
        assertEquals(summary, FailureBatch.decode(summary.encode()))
        assertTrue(summary.body().contains("EVENT_PEER_EOF"))
        assertTrue(summary.body().contains("EVENT_IO_FAILED"))
        assertFalse(summary.body().contains("PrivateName"))
    }

    @Test fun eventStorageAndNetworkPayloadHaveOnlyAllowlistedInformation() {
        assertEquals(3, batch.total)
        assertEquals(batch, FailureBatch.decode(batch.encode()))
        assertEquals(2, batch.counts[drop])
        assertTrue(batch.body().contains("**2 × DROPPED** · CarPlay · WIRELESS · WIFI_DIRECT"))
        assertTrue(batch.body().contains("Shiro 1.0.20 · Android API 29"))
        assertTrue(batch.body().contains("Reason `LINK_TOO_WEAK`"))
        assertTrue(batch.body().contains("2025-10-15 03:46 UTC"))
        assertTrue(batch.body().contains("CAR_HOTSPOT\n- Reason `PHONE_DID_NOT_ANSWER`"))
        assertTrue(batch.body().contains("https://github.com/$repo/blob/main/docs/SHIRO.md#reading-the-codes"))
        for (text in listOf(batch.body(), batch.encode(), batch.title)) {
            for (secret in listOf(session.phoneName!!, session.phoneAddress!!, token, "PrivateName", "10.0.0.31", "privateText")) {
                assertFalse(text.contains(secret))
            }
        }
        val usb = FailureBatch.first(fail.copy(transport = Transport.USB, path = null, stage = null), now)
        assertEquals(usb, FailureBatch.decode(usb.encode()))
    }

    @Test fun offlineStorageIsBoundedButKeepsCounting() {
        var offline = FailureBatch.first(drop, now)
        repeat(100) { offline = offline.add(fail.copy(sdk = it + 1), now + it) }
        assertEquals(101, offline.total)
        assertEquals(FailureBatch.MAX_ROWS, offline.counts.size)
        assertEquals(101 - FailureBatch.MAX_ROWS, offline.other)
        assertEquals(offline, FailureBatch.decode(offline.encode()))
    }

    @Test fun offByDefaultAndAnInterruptedDeliverySurvivesRestartWithoutLosingNewFailures() {
        val first = ReportOutbox(prefs)
        first.enqueue(drop, now)
        assertTrue(prefs.all.isEmpty())
        assertNull(first.delay(now))
        first.enable("encrypted")
        first.enqueue(drop, now)
        assertNull(first.take(due - 1))
        first.enqueue(drop, now + 2)
        val original = first.take(due)!!
        assertFalse(original.retry)
        val restarted = ReportOutbox(prefs)
        restarted.enqueue(fail, due + 1)
        val second = restarted.take(due + 2)!!
        assertTrue(second.retry)
        assertEquals(original.batch, second.batch)
        assertEquals(2, second.batch.total)
        assertEquals(3, restarted.state.value.queued)
        assertTrue(restarted.finish(second, Result.Retry, due + 3))
        assertEquals(ReportProblem.RETRY, restarted.state.value.problem)
        val retry = restarted.take(due + 4)!!
        assertEquals(original.batch.receipt, retry.batch.receipt)
        assertFalse(restarted.finish(retry, Result.Posted(47), due + 5))
        assertEquals(ReportingStatus(true, 1, 47, null), restarted.state.value)
        val next = due + 5 + FailureBatch.COOLDOWN
        assertNull(restarted.take(next - 1))
        val pending = ReportOutbox(prefs).take(next)!!
        assertFalse(pending.retry)
        assertEquals(mapOf(fail to 1), pending.batch.counts)
    }

    @Test fun revocationDropsPendingReportsAndIgnoresStaleNetworkRepliesEvenAfterReenrollment() {
        val outbox = ReportOutbox(prefs)
        outbox.enable("old key")
        outbox.enqueue(drop, now)
        val old = outbox.take(due)!!
        outbox.enqueue(fail, due)
        outbox.disable()
        assertFalse(outbox.isCurrent(old))
        assertEquals(ReportingStatus(false, 0, null, null), ReportOutbox(prefs).state.value)
        assertFalse(prefs.all.containsValue("old key"))
        outbox.enable("new key")
        outbox.enqueue(fail, now)
        assertFalse(outbox.finish(old, Result.Posted(7), due))
        assertFalse(outbox.finish(old, Result.NoAccess, due))
        assertEquals(ReportingStatus(true, 1, null, null), outbox.state.value)
        val delivery = outbox.take(due)!!
        assertEquals("new key", delivery.credential)
        assertFalse(outbox.finish(delivery, Result.NoAccess, due))
        assertEquals(ReportingStatus(false, 0, null, ReportProblem.ACCESS), outbox.state.value)
        assertFalse(prefs.all.containsValue("new key"))
    }

    @Test fun aClockCorrectionDoesNotKeepReportsWaitingForeverAndKeyLossStopsDelivery() {
        val outbox = ReportOutbox(prefs)
        outbox.enable("unreadable")
        outbox.enqueue(drop, now)
        val delivery = outbox.take(now - 86_400_000L)!!
        outbox.finish(delivery, null, now)
        assertEquals(ReportingStatus(false, 0, null, ReportProblem.STORAGE), outbox.state.value)
    }

    @Test fun schedulingFailuresKeepTheWholeBatchAndClearWhenTheRetryIsScheduled() {
        val outbox = ReportOutbox(prefs)
        outbox.enable("encrypted")
        outbox.enqueue(drop, now)
        outbox.scheduled(false)
        assertEquals(ReportingStatus(true, 1, null, ReportProblem.SCHEDULER), outbox.state.value)
        outbox.scheduled(true)
        assertEquals(ReportingStatus(true, 1, null, null), outbox.state.value)
        outbox.disable()
        outbox.scheduled(false)
        assertNull(outbox.state.value.problem)
    }

    @Test fun setupChecksTheForkWithoutPublishingAnything() {
        var calls = 0
        val issues = ShiroIssues { url, secret, body ->
            calls++
            assertEquals(api, url)
            assertEquals(token, secret)
            assertNull(body)
            Response(200, JSONObject().put("full_name", repo).put("has_issues", true).toString())
        }
        assertEquals(Result.NoAccess, issues.check("ghp_" + "a".repeat(42)))
        assertEquals(Result.NoAccess, issues.check("$token\nHeader"))
        assertEquals(Result.NoAccess, issues.check(""))
        assertEquals(Result.Ready, issues.check(token))
        assertEquals(1, calls)
        val otherRepo = ShiroIssues { _, _, _ -> Response(200, """{"full_name":"other/project","has_issues":true}""") }
        assertEquals(Result.Rejected, otherRepo.check(token))
    }

    @Test fun onlySubmitTitleAndBodyToTheForkAndVerifyItsReceipt() {
        var writes = 0
        val issues = ShiroIssues { url, secret, body ->
            writes++
            assertEquals("$api/issues", url)
            assertEquals(token, secret)
            val json = JSONObject(body!!)
            assertEquals(2, json.length())
            assertEquals(batch.title, json.getString("title"))
            assertEquals(batch.body(), json.getString("body"))
            assertFalse(body.contains(secret))
            Response(201, issue(51).toString())
        }
        assertEquals(Result.Retry, issues.send(token, batch, false) { false })
        assertEquals(Result.Retry, issues.send(token, batch, true) { false })
        assertEquals(Result.Posted(51), issues.send(token, batch, false))
        assertEquals(1, writes)
        val wrong = ShiroIssues { _, _, _ -> Response(201, issue(51).put("html_url", "https://example.org/51").toString()) }
        assertEquals(Result.Rejected, wrong.send(token, batch, false))
    }

    @Test fun ambiguousUploadLooksForAnExistingReceiptEvenOnAClosedIssue() {
        val saved = issue(52).put("state", "closed")
        val issues = ShiroIssues { url, _, post ->
            assertTrue(url.startsWith("$api/issues?state=all"))
            assertNull(post)
            Response(200, JSONArray().put(issue(53).put("pull_request", JSONObject())).put(saved).toString())
        }
        assertEquals(Result.Posted(52), issues.send(token, batch, true))
        var calls = 0
        val absent = ShiroIssues { _, _, post ->
            calls++
            if (post == null) Response(200, "[]") else Response(201, issue(55).toString())
        }
        assertEquals(Result.Posted(55), absent.send(token, batch, true))
        assertEquals(2, calls)
    }

    @Test fun retryNetworkAndRateErrorsButStopOnAuthorizationOrValidationErrors() {
        fun send(code: Int, limited: Boolean = false) =
            ShiroIssues { _, _, _ -> Response(code, "", limited) }.send(token, batch, false)
        for (code in listOf(401, 403, 404)) assertEquals(Result.NoAccess, send(code))
        for (code in listOf(408, 429, 502, 503, 201)) assertEquals(Result.Retry, send(code))
        assertEquals(Result.Retry, send(403, limited = true))
        for (code in listOf(302, 307, 422)) assertEquals(Result.Rejected, send(code))
        val timeout = ShiroIssues { _, _, _ -> throw SocketTimeoutException() }
        assertEquals(Result.Retry, timeout.send(token, batch, true))
    }
}

package com.carlink.app.diagnostics

import android.app.Application
import com.carlink.app.diagnostics.GitHubDeviceFlow.Approved
import com.carlink.app.diagnostics.GitHubDeviceFlow.Error
import com.carlink.app.diagnostics.ShiroIssues.Response
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class GitHubDeviceFlowTest {
    private val secret = "b".repeat(40)
    private val access = "ghu_" + "v".repeat(36)
    private val refresh = "ghr_" + "w".repeat(72)
    private val challenge get() = JSONObject().put("device_code", secret).put("user_code", "TEST-1234")
        .put("verification_uri", "https://github.com/login/device").put("expires_in", 899).put("interval", 5)
    private val pair get() = JSONObject().put("access_token", access).put("refresh_token", refresh)
        .put("expires_in", 28800).put("token_type", "bearer")
    private val delays = mutableListOf<Long>()
    private fun flow(transport: GitHubDeviceFlow.Transport) =
        GitHubDeviceFlow(transport, { delays.sum() }) { delays.add(it) }

    @Test fun onlyTheTwoOAuthEndpointsCanReceiveFormsAndOnlyTheApiCanReceiveBearerTokens() {
        for (url in listOf("https://github.com.invalid/login/oauth/access_token", "https://github.com/login/device",
            "https://api.github.com/user", "http://github.com/login/device/code")) {
            assertThrows(IllegalArgumentException::class.java) {
                GitHubHttp.submit(url, mapOf("refresh_token" to refresh))
            }
        }
        for (url in listOf("https://api.github.com.invalid/user", "http://api.github.com/user", GitHubDeviceFlow.TOKEN)) {
            assertThrows(IllegalArgumentException::class.java) { GitHubHttp.request(url, access, null) }
        }
    }

    @Test fun onlyTheShortCodeIsDisplayedAndPollingHonorsSlowDown() = runBlocking {
        var polls = 0
        val api = flow { url, body ->
            assertEquals("Iv23liqemDDbh2wJUmGG", body["client_id"])
            if (url == "https://github.com/login/device/code") {
                assertEquals(setOf("client_id", "scope"), body.keys)
                assertEquals("offline_access", body["scope"])
                Response(200, challenge.toString())
            } else {
                assertEquals("https://github.com/login/oauth/access_token", url)
                assertEquals(setOf("client_id", "device_code", "grant_type", "repository_id"), body.keys)
                assertEquals(secret, body["device_code"])
                assertEquals("1500180417", body["repository_id"])
                assertEquals("urn:ietf:params:oauth:grant-type:device_code", body["grant_type"])
                when (++polls) {
                    1 -> Response(200, """{"error":"authorization_pending"}""")
                    2 -> Response(400, """{"error":"slow_down","interval":12}""")
                    3 -> Response(200, """{"error":"slow_down"}""")
                    else -> Response(200, pair.toString())
                }
            }
        }
        val codes = mutableListOf<String>()
        val result = api.signIn { codes.add(it) } as Approved
        assertEquals(listOf("TEST-1234"), codes)
        assertEquals(listOf(5000L, 5000L, 12000L, 17000L), delays)
        assertEquals(access, result.credential.token)
        assertEquals(refresh, result.credential.refresh)
        assertFalse(result.credential.needsRefresh(System.currentTimeMillis()))
        assertTrue(result.credential.needsRefresh(System.currentTimeMillis() + 28_800_000))
        assertFalse(result.toString().contains(access))
        assertFalse(result.credential.toString().contains(refresh))
    }

    @Test fun cancellationWhileWaitingDoesNotPollOrPersistAnything() = runBlocking {
        val waiting = CompletableDeferred<Unit>()
        var calls = 0
        val api = GitHubDeviceFlow({ _, _ -> calls++; Response(200, challenge.toString()) },
            wait = { waiting.complete(Unit); awaitCancellation() })
        val job = launch { api.signIn {} }
        waiting.await()
        job.cancelAndJoin()
        assertEquals(1, calls)
    }

    @Test fun expirationStopsBeforeTheNextRequest() = runBlocking {
        var calls = 0
        val api = flow { _, _ ->
            if (++calls == 1) Response(200, challenge.put("expires_in", 9).toString())
            else Response(200, """{"error":"authorization_pending"}""")
        }
        assertEquals(Error.EXPIRED, api.signIn {})
        assertEquals(2, calls)
        assertEquals(listOf(5000L, 4000L), delays)
    }

    @Test fun aBriefDisconnectKeepsTheSameCodeAndBacksOff() = runBlocking {
        var polls = 0
        var shown = 0
        val result = flow { url, _ ->
            if (url == GitHubDeviceFlow.START) Response(200, challenge.toString())
            else when (++polls) {
                1 -> throw SocketTimeoutException()
                2 -> Response(503, "")
                3 -> Response(200, """{"error":"authorization_pending"}""")
                else -> Response(200, pair.toString())
            }
        }.signIn { shown++ }
        assertTrue(result is Approved)
        assertEquals(1, shown)
        assertEquals(listOf(5000L, 10000L, 20000L, 5000L), delays)
    }

    @Test fun untrustedChallengeFieldsNeverReachTheScreen() = runBlocking {
        for (bad in listOf(challenge.put("user_code", secret), challenge.put("verification_uri", "https://other.invalid"),
            challenge.put("interval", 0), challenge.put("expires_in", -1), challenge.put("device_code", ""))) {
            assertEquals(Error.UNAVAILABLE, flow { _, _ -> Response(200, bad.toString()) }.signIn { error("shown") })
        }
        assertEquals(Error.NETWORK, flow { _, _ -> throw SocketTimeoutException() }.signIn { error("shown") })
        assertEquals(Error.UNAVAILABLE, flow { _, _ -> Response(302, challenge.toString()) }.signIn { error("shown") })
    }

    @Test fun deniedExpiredAndInvalidRepliesStayOff() = runBlocking {
        suspend fun answer(response: Response) = flow { url, _ ->
            if (url == GitHubDeviceFlow.START) Response(200, challenge.toString()) else response
        }.signIn {}
        assertEquals(Error.DENIED, answer(Response(200, """{"error":"access_denied"}""")))
        assertEquals(Error.EXPIRED, answer(Response(400, """{"error":"expired_token"}""")))
        assertEquals(Error.UNAVAILABLE, answer(Response(200, """{"error":"device_flow_disabled"}""")))
        assertEquals(Error.UNAVAILABLE, answer(Response(200, pair.put("refresh_token", "").toString())))
        assertEquals(Error.UNAVAILABLE, answer(Response(200, pair.put("access_token", access + "\n").toString())))
        assertEquals(Error.UNAVAILABLE, answer(Response(200, pair.put("token_type", "unknown").toString())))
        assertEquals(Error.UNAVAILABLE, answer(Response(400, pair.toString())))
        assertEquals(Error.NETWORK, answer(Response(503, pair.toString())))
        assertEquals(Error.NETWORK, answer(Response(429, "")))
    }

    @Test fun onlyOwnerWithTheSingleForkAndIssueWriteAccessCanEnroll() {
        val install = JSONObject("""{"id":42,"app_id":6263121,"target_id":17492185,"repository_selection":"selected",
            "permissions":{"metadata":"read","issues":"write"}}""")
        val user = "https://api.github.com/user"
        val repo = "KhrisnaIndrawan/CarLink-Shiro"
        fun check(owner: Int = 17492185, app: JSONObject = install, count: Int = 1, id: Long = 1500180417): ShiroIssues.Result {
            return ShiroIssues { url, token, post ->
                assertEquals(access, token)
                assertNull(post)
                Response(200, when (url) {
                    user -> """{"id":$owner}"""
                    "$user/installations" -> """{"installations":[$app]}"""
                    "$user/installations/42/repositories" ->
                        """{"repositories":[{"id":$id,"full_name":"$repo"}],"total_count":$count}"""
                    "https://api.github.com/repos/$repo" -> """{"full_name":"$repo","has_issues":true}"""
                    else -> error("Unexpected request")
                })
            }.check(access)
        }
        assertEquals(ShiroIssues.Result.Ready, check())
        assertEquals(ShiroIssues.Result.NoAccess, check(owner = 50))
        assertEquals(ShiroIssues.Result.NoAccess, check(count = 2))
        assertEquals(ShiroIssues.Result.NoAccess, check(id = 99))
        for ((key, value) in listOf("app_id" to 55, "target_id" to 44, "suspended_at" to "now",
            "repository_selection" to "all", "permissions" to JSONObject().put("issues", "read"))) {
            assertEquals(ShiroIssues.Result.NoAccess, check(app = JSONObject(install.toString()).put(key, value)))
        }
    }
}

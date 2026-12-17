package com.carlink.app.update

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class ShiroReleaseTest {
    private val api = "https://api.github.com/repos/KhrisnaIndrawan/CarLink-Shiro/releases"
    private val web = "https://github.com/KhrisnaIndrawan/CarLink-Shiro/releases"
    private val tag = "v1.0.18-shiro.1"
    private val name = "CarLink-Shiro-1.0.18-release.apk"
    private val apk = "$web/download/$tag/$name"
    private val previous = AppVersion(1, 0, 17)
    private val current = AppVersion(1, 0, 18)
    private val stable = """
        {
          "tag_name": "$tag", "name": "CarLink Shiro 1.0.18", "body": "Wireless fixes",
          "draft": false, "prerelease": false,
          "assets": [
            {"name": "$name", "size": 14272337, "browser_download_url": "$apk"},
            {"name": "$name.sha256", "size": 99, "browser_download_url": "$apk.sha256"}
          ]
        }
    """.trimIndent()
    private val limited = HttpText(403, "", rateLimited = true)

    private fun check(
        answer: HttpText = HttpText(200, stable),
        installed: AppVersion = previous,
        beta: Boolean = false,
        headers: (String, Boolean) -> HttpHead = { url, _ -> error("unexpected HEAD $url") },
    ): CheckOutcome {
        val http = object : UpdateHttp {
            override fun getText(url: String, accept: String?): HttpText {
                assertEquals(if (beta) "$api?per_page=20" else "$api/latest", url)
                assertEquals("application/vnd.github+json", accept)
                return answer
            }
            override fun head(url: String, followRedirects: Boolean) = headers(url, followRedirects)
            override fun download(url: String, destination: File, isCancelled: () -> Boolean, onProgress: (Long, Long?) -> Unit) =
                error("checks never download an APK")
        }
        return GitHubReleaseSource(http, installed, ReleaseRepo.SHIRO, listOf("arm64-v8a", "armeabi-v7a")) { beta }.latest()
    }

    @Test fun shiroOffersItsUniversalApkOnlyForNewerAndroidVersions() {
        val release = (check() as CheckOutcome.Newer).release
        assertEquals(ReleaseInfo(tag, current, "CarLink Shiro 1.0.18", "Wireless fixes", apk, 14272337L, "$apk.sha256"), release)
        assertEquals(CheckOutcome.UpToDate, check(installed = current))
        assertEquals(CheckOutcome.UpToDate, check(installed = AppVersion(1, 0, 19)))
        assertEquals(CheckOutcome.UpToDate, check(HttpText(200, stable.replace("-shiro.1", "-shiro.2")), current))
        assertTrue(ReleaseParser.parse(stable, repo = ReleaseRepo.UPSTREAM) is ParsedRelease.Unusable)
    }

    @Test fun malformedOrForeignReleasesCannotMasqueradeAsAnUpdate() {
        for (json in listOf(
            stable.replace("-shiro.1", ""),
            stable.replace("-shiro.1", "-shiro.1-beta"),
            stable.replace("-shiro.1", "-shiro.0"),
            stable.replace("1.0.18", "1.0.100"),
            stable.replace("KhrisnaIndrawan/CarLink-Shiro", "F-e-n-y-x/CarLink"),
            stable.replace(name, "CarLink-1.0.18.apk"),
            stable.replace("$apk.sha256", "https://example.org/$name.sha256"),
            stable.replace("/download/$tag/", "/download/v1.0.16-shiro.1/"),
            stable.replace(".apk.sha256", ".apk.txt"),
            stable.replace("\"prerelease\": false", "\"prerelease\": true"),
            stable.replace("\"draft\": false", "\"draft\": true"),
            "<html>Sign in</html>",
        )) assertTrue(json, check(HttpText(200, json)) is CheckOutcome.Failed)
        assertTrue(check(HttpText(404, "")) is CheckOutcome.Failed)
    }

    @Test fun testVersionsUseTheForkListAndSkipDraftsAndForeignAssets() {
        val test = stable.replace("1.0.18", "1.0.19").replace("\"prerelease\": false", "\"prerelease\": true")
        val draft = stable.replace("1.0.18", "1.0.20").replace("\"draft\": false", "\"draft\": true")
        val other = stable.replace("1.0.18", "1.1.0").replace("KhrisnaIndrawan/CarLink-Shiro", "F-e-n-y-x/CarLink")
        val answer = HttpText(200, "[$draft,$other,$stable,$test]")
        val release = (check(answer, current, beta = true) as CheckOutcome.Newer).release
        assertEquals("v1.0.19-shiro.1", release.tag)
        assertEquals(apk.replace("1.0.18", "1.0.19"), release.apkUrl)
        assertEquals(CheckOutcome.RateLimited, check(limited, beta = true))
    }

    @Test fun rateLimitedStableChecksRequireTheExactForkRedirectAndBothAssets() {
        val requests = mutableListOf<Pair<String, Boolean>>()
        val outcome = check(limited) { url, follow ->
            requests += url to follow
            when (url) {
                "$web/latest" -> HttpHead(302, "$web/tag/$tag")
                apk -> HttpHead(200, size = 14272337L)
                "$apk.sha256" -> HttpHead(200, size = 99L)
                else -> error("unexpected URL $url")
            }
        }
        assertEquals(listOf("$web/latest" to false, apk to true, "$apk.sha256" to true), requests)
        assertEquals((check() as CheckOutcome.Newer).release.copy(notes = ""), (outcome as CheckOutcome.Newer).release)
        assertEquals(CheckOutcome.UpToDate, check(limited, current) { url, _ ->
            assertEquals("$web/latest", url)
            HttpHead(302, "$web/tag/$tag")
        })
    }

    @Test fun fallbackRejectsBadRedirectsAndIncompleteDownloads() {
        assertEquals(CheckOutcome.RateLimited, check(limited) { _, _ ->
            HttpHead(302, "https://github.com/F-e-n-y-x/CarLink/releases/tag/$tag")
        })
        assertTrue(check(limited) { _, _ -> HttpHead(302, "$web/tag/$tag/extra") } is CheckOutcome.Failed)
        for (missing in listOf(apk, "$apk.sha256")) {
            assertTrue(check(limited) { url, _ ->
                when (url) {
                    "$web/latest" -> HttpHead(302, "$web/tag/$tag")
                    missing -> HttpHead(404)
                    else -> HttpHead(200)
                }
            } is CheckOutcome.Failed)
        }
        assertTrue(check(limited) { _, _ -> throw IOException("offline") } is CheckOutcome.Failed)
    }
}

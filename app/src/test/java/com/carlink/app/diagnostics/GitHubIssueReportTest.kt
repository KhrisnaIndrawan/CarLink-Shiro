package com.carlink.app.diagnostics

import com.carlink.app.update.ReleaseRepo
import com.carlink.core.connection.ConnectionProfiles
import com.carlink.core.connection.FailureReason
import com.carlink.core.connection.PathHealth
import com.carlink.core.connection.ProjectionMetrics
import com.carlink.core.connection.SessionRequest
import com.carlink.core.connection.SessionState
import com.carlink.core.core.Engine
import com.carlink.core.core.LinkProblem
import com.carlink.core.core.Transport
import com.carlink.core.settings.WirelessPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLDecoder
import java.util.TimeZone

class GitHubIssueReportTest {
    private val now = 1_760_500_000_000L
    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    private val device = GitHubIssueReport.Device("FYT", "UIS7862", "ums512", "s9863a", "10", 29, 1280, 720, 1280, 720)

    private val failedSession = GitHubIssueReport.Session(Engine.ANDROID_AUTO, Transport.WIRELESS, WirelessPath.WIFI_DIRECT, "Pixel 8",
        failed = true, problem = LinkProblem.PHONE_DID_NOT_ANSWER, reason = FailureReason.PHONE_DID_NOT_ANSWER,
        detail = "no RFCOMM answer within 30000 ms", sessionNumber = 7, atMillis = now - 20_000)

    private fun facts(
        session: GitHubIssueReport.Session? = failedSession,
        log: List<LogLine> = emptyList(),
        secrets: List<String> = emptyList(),
        title: String? = "Your phone didn’t answer",
        others: List<GitHubIssueReport.Session> = emptyList(),
    ) = GitHubIssueReport.Facts("1.2.0", 10200, device, listOfNotNull(session) + others, title,
        "Unlock your phone, make sure its Bluetooth is on and connected to this screen, then try again.",
        "Hyundai", GitHubIssueReport.StereoBluetooth("FYT_MODULE", "signals FYT_SETTING,FYT_SERIAL_PORT; DiAuto: none"),
        log, secrets, now, utc)

    /** Query parameters of [url], decoded as a browser form would be. */
    private fun params(url: String): Map<String, String> = url.substringAfter('?').split('&').associate { pair ->
        pair.substringBefore('=') to URLDecoder.decode(pair.substringAfter('='), "UTF-8")
    }

    private fun line(ageMillis: Long, source: LogSource, text: String, level: Char? = null) =
        LogLine(now - ageMillis, source, level, text)

    @Test fun shiroLinksOpenTheForkAndNeverSendTheReviewedReportToUpstream() {
        val report = GitHubIssueReport.build(facts(log = busyLog()), ReleaseRepo.SHIRO)
        val path = "/KhrisnaIndrawan/CarLink-Shiro/issues/new?template=bug_report.yml&title="
        assertTrue(report.url.startsWith("https://github.com$path"))
        assertTrue(report.url.length <= GitHubIssueReport.URL_BUDGET)
        assertEquals("Android Auto", params(report.url)["projection"])
        assertFalse(params(report.url).getValue("log").contains("Share log"))
        listOf(report.quickUrl to GitHubIssueReport.QUICK_URL_BUDGET,
            report.mediumUrl to GitHubIssueReport.MEDIUM_URL_BUDGET,
            report.shortUrl to GitHubIssueReport.SHORT_URL_BUDGET).forEach { (url, limit) ->
            assertTrue("${url.length} > $limit", url.length <= limit)
            assertTrue(url.startsWith("https://github.com/login?return_to="))
            val inner = URLDecoder.decode(url.substringAfter("return_to="), "UTF-8")
            assertTrue(inner.startsWith(path))
            assertTrue(params(inner).getValue("what_happened").contains("PHONE_DID_NOT_ANSWER"))
            assertFalse(inner.contains("F-e-n-y-x"))
        }
    }

    @Test fun shiroMasksSecretsInTitleLogAndPhonePreview() {
        val token = "github_pat_" + "x".repeat(50)
        val classic = "ghp_" + "y".repeat(36)
        val ssid = "PrivateHotspot"
        val privateText = "$ssid $token $classic"
        val report = GitHubIssueReport.build(facts(title = privateText,
            session = failedSession.copy(detail = privateText, phoneName = ssid),
            log = listOf(line(1_000, LogSource.CARLINK, "SessionManager: $privateText #s7")),
            secrets = listOf(ssid)), ReleaseRepo.SHIRO)
        for (value in listOf(report.title, report.url, report.shortUrl, report.mediumUrl, report.quickUrl, report.qrText)) {
            for (secret in listOf(token, classic, ssid)) assertFalse(value.contains(secret))
        }
        assertTrue(report.title.contains("[hidden]"))
    }

    @Test fun buildsTheNewIssueLinkWithTheFormsFieldIds() {
        val report = GitHubIssueReport.build(facts(log = listOf(line(1_000, LogSource.CARLINK, "SessionManager: ANDROID_AUTO failed #s7"))),
            ReleaseRepo.UPSTREAM)
        assertTrue(report.url.startsWith("https://github.com/F-e-n-y-x/CarLink/issues/new?template=bug_report.yml&title="))
        val p = params(report.url)
        assertEquals(listOf("template", "title", "version", "screen", "phone", "projection", "connection", "car_brand", "what_happened", "log"),
            p.keys.toList())
        assertEquals("Android Auto · wireless · couldn't connect: Your phone didn’t answer", p["title"])
        assertEquals("1.2.0 (10200)", p["version"])
        assertEquals("FYT UIS7862 (hardware ums512, board s9863a), Android 10 (SDK 29), 1280x720 px at 160 dpi = 1280x720 dp", p["screen"])
        assertEquals("Pixel 8 (add its Android version)", p["phone"])
        assertEquals("Android Auto", p["projection"])
        assertEquals("Wireless, Wi-Fi Direct (Automatic)", p["connection"])
        assertEquals("Hyundai", p["car_brand"])
        val what = p.getValue("what_happened")
        assertTrue(what, what.startsWith("Home said: Your phone didn’t answer. Unlock your phone"))
        listOf("#s7", "Android Auto", "WIFI_DIRECT", "LinkProblem: PHONE_DID_NOT_ANSWER", "FailureReason: PHONE_DID_NOT_ANSWER",
            "Engine detail: no RFCOMM answer within 30000 ms", "2025-10-15 03:46:20 +0000", "Stereo Bluetooth: FYT_MODULE",
            "FYT_SERIAL_PORT").forEach { assertTrue(it, what.contains(it)) }
        val log = p.getValue("log")
        assertTrue(log, log.startsWith("```text\n") && log.endsWith("\n```"))
        assertTrue(log, log.contains("-- last session #s7, CarLink --\n") && log.contains("SessionManager: ANDROID_AUTO failed #s7"))
    }

    /** They repeat the session's own lines; the shared log's summary is their only reader. */
    @Test fun leavesTheTryRecordsOut() {
        val failed = line(1_000, LogSource.CARLINK, "CarLink: ANDROID_AUTO failed: PHONE_DID_NOT_ANSWER (no answer) #s7")
        val record = line(1_000, LogSource.CARLINK, "CarLink: try ANDROID_AUTO WIRELESS WIFI_DIRECT stage=WAITING_FOR_PHONE ms=30000 " +
            "picture=none result=FAILED reason=PHONE_DID_NOT_ANSWER detail=no answer #s7")
        assertEquals(GitHubIssueReport.build(facts(log = listOf(failed))), GitHubIssueReport.build(facts(log = listOf(record, failed))))
    }

    @Test fun titleWithoutAFailureSaysDiagnostics() {
        assertEquals("Report from Diagnostics", GitHubIssueReport.title(facts(session = null)))
        assertEquals("Report from Diagnostics", GitHubIssueReport.title(facts(session = failedSession.copy(failed = false))))
        assertEquals("CarPlay · USB · couldn't connect: Couldn’t start CarPlay",
            GitHubIssueReport.title(facts(session = failedSession.copy(engine = Engine.CARPLAY, transport = Transport.USB),
                title = "Couldn’t start CarPlay.")))
        // No session: nothing is guessed for the phone or the dropdowns.
        val p = params(GitHubIssueReport.build(facts(session = null)).url)
        assertFalse(p.containsKey("phone") || p.containsKey("projection") || p.containsKey("connection"))
        assertTrue(p.getValue("what_happened").startsWith("No failure on screen"))
    }

    @Test fun encodesLikeABrowserForm() {
        assertEquals("a+b%2Bc%2F%C3%A9%0A%23%26%3D%3F%60-_.~", GitHubIssueReport.encode("a b+c/é\n#&=?`-_.~"))
        val text = "Line 1 & 2 = 100% \"quoted\" #s3\n```\n· …"
        assertEquals(text, URLDecoder.decode(GitHubIssueReport.encode(text), "UTF-8"))
        // Nothing outside the unreserved set, '+' and '%' survives encoding.
        assertTrue(GitHubIssueReport.encode(text).all { it.isLetterOrDigit() || it in "+%-_.~" })
    }

    @Test fun projectionAndConnectionAreTextInputsThatNameEveryValue() {
        val form = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, ".github/ISSUE_TEMPLATE/bug_report.yml") }.first { it.isFile }.readLines()
        // A text input keeps the prefilled value (dropdowns arrived contradicting the session, #74/#75/#78-#80);
        // its description lists the values the builder writes, so a reporter typing it uses the same words.
        fun field(id: String): String {
            val start = form.indexOfFirst { it.trim() == "id: $id" }
            check(start >= 0) { "no field $id" }
            val type = form[start - 1].trim()
            assertEquals("$id is a text input", "- type: input", type)
            return form.drop(start + 1).takeWhile { !it.trim().startsWith("- type:") }
                .first { it.trim().startsWith("description:") }
        }
        // Every value the builder can produce for the two fields.
        val routes: List<Pair<Transport, WirelessPath?>> =
            listOf<Pair<Transport, WirelessPath?>>(Transport.USB to null, Transport.WIRELESS to null) +
                WirelessPath.entries.map { Transport.WIRELESS to it }
        val sessions: List<GitHubIssueReport.Session> = Engine.entries.flatMap { e ->
            routes.map { (t, p) -> GitHubIssueReport.Session(e, t, p, "Phone", failed = true) }
        }
        val projections = sessions.mapNotNull { GitHubIssueReport.projection(it) }.toSet()
        val connections = sessions.mapNotNull { GitHubIssueReport.connection(it) }.toSet()
        assertEquals(setOf("CarPlay", "Android Auto"), projections)
        projections.forEach { assertTrue(it, field("projection").contains(it)) }
        assertEquals(6, connections.size)
        connections.forEach { assertTrue(it, field("connection").contains(it)) }
        // The text fields the builder fills exist too.
        listOf("version", "screen", "phone", "car_brand", "what_happened", "log").forEach { id ->
            assertTrue(id, form.any { it.trim() == "id: $id" })
        }
    }

    @Test fun neverSendsAnAddressOrAWifiPassword() {
        val secret = "hunter2-Car!Pass"
        val mac = "AA:BB:CC:DD:EE:FF"
        val log = listOf(
            line(1_000, LogSource.CARLINK, "Bluetooth: Pixel 8 ($mac) connected #s7"),
            line(2_000, LogSource.ANDROID_AUTO, "Joining hotspot, password=$secret", 'W'),
            line(3_000, LogSource.CARPLAY, "credentials ready: $secret failed", 'E'),
            line(4_000, LogSource.CARLINK, "Same Wi-Fi saved psk: \"$secret\""),
        )
        val session = failedSession.copy(phoneName = "Pixel 8 $mac", detail = "peer ${mac.lowercase()} refused passphrase=$secret")
        val report = GitHubIssueReport.build(facts(session = session, log = log, secrets = listOf(secret)))
        for (url in listOf(report.url, report.shortUrl)) {
            val decoded = URLDecoder.decode(url, "UTF-8")
            assertFalse(decoded, decoded.contains(secret))
            assertFalse(decoded, decoded.contains(mac, ignoreCase = true))
            assertFalse(url.contains(GitHubIssueReport.encode(secret)))
        }
        val decoded = URLDecoder.decode(report.url, "UTF-8")
        assertTrue(decoded.contains("[address]") && decoded.contains("[hidden]"))
        // Without the saved list, `password=`-style values are still masked by LogMasking.
        val unlisted = URLDecoder.decode(GitHubIssueReport.build(facts(log = log.take(2))).url, "UTF-8")
        assertFalse(unlisted.contains(secret))
    }

    /** A long, busy log: 400 lines of each kind of section, newest first. */
    private fun busyLog(): List<LogLine> {
        val lines = ArrayList<LogLine>()
        repeat(400) { i ->
            val age = 1_000L + i * 1_000
            lines += line(age, LogSource.CARLINK, "SessionManager: step $i of the session #s7")
            lines += line(age + 100, LogSource.ANDROID_AUTO, "Handshake error $i: SSL read returned -1", 'E')
            lines += line(age + 200, LogSource.CARPLAY, "WIRELESS_TIMING phase-$i start+${i}ms session+${i}ms")
            lines += line(age + 300, LogSource.CARPLAY, "ordinary line $i")
        }
        return lines
    }

    @Test fun staysWithinTheBudgetAndSaysHowManyLinesShareLogHas() {
        val log = busyLog()
        val report = GitHubIssueReport.build(facts(log = log), ReleaseRepo.UPSTREAM)
        assertTrue("${report.url.length}", report.url.length <= GitHubIssueReport.URL_BUDGET)
        assertTrue("${report.url.length}", report.url.length > GitHubIssueReport.URL_BUDGET - 400)
        val excerpt = params(report.url).getValue("log")
        assertEquals(log.size - report.logLines.size, report.omittedLines)
        assertTrue(excerpt, excerpt.contains("… ${report.omittedLines} more lines in the full log.\nFull log: in CarLink open Settings"))
        assertTrue(excerpt, excerpt.endsWith("paste it).\n```"))
        // The session's lines come first and are printed oldest first.
        assertTrue(excerpt.contains("-- last session #s7, CarLink --"))
        val steps = Regex("step (\\d+) of").findAll(excerpt).map { it.groupValues[1].toInt() }.toList()
        assertEquals(steps.sortedDescending(), steps)
        assertTrue(steps.contains(0))
    }

    @Test fun trimsTheLowestPriorityFirst() {
        val log = listOf(
            line(1_000, LogSource.CARPLAY, "ordinary newest line"),
            line(2_000, LogSource.CARPLAY, "WIRED_TIMING first-frame plug+3400ms session+3100ms"),
            line(3_000, LogSource.ANDROID_AUTO, "Connection failed: phone closed the socket", 'E'),
            line(4_000, LogSource.CARLINK, "SessionManager: ANDROID_AUTO failed #s7"),
            line(11 * 60_000L, LogSource.ANDROID_AUTO, "Old error outside the window", 'E'),
        )
        val f = facts(log = log)
        fun sections(room: Int) = GitHubIssueReport.logExcerpt(f, room).text.lines().filter { it.startsWith("-- ") }
        val all = sections(100_000)
        assertEquals(listOf("-- last session #s7, CarLink --", "-- engine errors and warnings, last 10 min --", "-- timing --",
            "-- latest lines --"), all)
        // The old error appears only among the latest lines, never as a recent engine problem.
        val full = GitHubIssueReport.logExcerpt(f, 100_000).text
        assertTrue(full.indexOf("Old error") > full.indexOf("-- latest lines --"))
        // Shrinking the room drops (d), then (c), then (b), and keeps (a) to the end.
        val sizes = (200..2_000 step 10).map { sections(it) }
        val seen = sizes.map { it.size }.distinct()
        assertEquals(listOf(0, 1, 2, 3, 4), seen)
        sizes.forEach { s -> assertEquals(all.take(s.size), s) }
    }

    @Test fun shortLinkForTheQrCodeCarriesTheErrorAndALogExcerptWithinAQrCode() {
        val report = GitHubIssueReport.build(facts(log = busyLog(),
            session = failedSession.copy(detail = "x".repeat(5_000))), ReleaseRepo.UPSTREAM)
        assertTrue("${report.shortUrl.length}", report.shortUrl.length <= GitHubIssueReport.SHORT_URL_BUDGET)
        val p = params("https://github.com" + java.net.URLDecoder.decode(report.shortUrl.substringAfter("return_to="), "UTF-8"))
        assertNotNull("the scanned report has the error log", p["log"])
        assertTrue("${report.quickUrl.length}", report.quickUrl.length <= GitHubIssueReport.QUICK_URL_BUDGET)
        assertTrue("${report.qrText.length}", report.qrText.length <= GitHubIssueReport.QR_TEXT_BUDGET)
        assertTrue("the text code carries the error", report.qrText.contains("PHONE_DID_NOT_ANSWER"))
        com.google.zxing.qrcode.QRCodeWriter().encode(report.qrText, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M,
                com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8"))
        assertTrue("QR links open the browser, not the GitHub app", report.quickUrl.startsWith("https://github.com/login?return_to=%2F"))
        val inner = java.net.URLDecoder.decode(report.quickUrl.substringAfter("return_to="), "UTF-8")
        assertTrue(inner.startsWith("/F-e-n-y-x/CarLink/issues/new?template="))
        val quick = params("https://github.com$inner")
        assertFalse("the quick code has no log lines", quick["log"].orEmpty().contains("```"))
        quick["log"]?.let { assertTrue("it asks for the log file", it.contains("Share log")) }
        assertTrue("the digest survives trimming", quick.getValue("what_happened").startsWith(GitHubIssueReport.digest(facts(log = busyLog(),
            session = failedSession.copy(detail = "x".repeat(5_000))))))
        assertTrue("${report.mediumUrl.length}", report.mediumUrl.length <= GitHubIssueReport.MEDIUM_URL_BUDGET)
        // It must fit an error-correction-M QR code, as the stereo draws it (a too-long link drew a blank square).
        com.google.zxing.qrcode.QRCodeWriter().encode(report.shortUrl, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M))
        assertNotNull(p["title"]); assertNotNull(p["version"]); assertNotNull(p["screen"])
        assertTrue(p.getValue("what_happened").contains("problem=PHONE_DID_NOT_ANSWER"))
    }

    @Test fun shiroQuickReportKeepsTheWirelessStepAndTheTwoDifferentFrequencies() {
        val session = failedSession.copy(engine = Engine.CARPLAY, phoneName = "iPhone",
            problem = LinkProblem.PHONE_DID_NOT_JOIN, reason = FailureReason.PHONE_DID_NOT_JOIN)
        val log = listOf(
            line(30_000, LogSource.CARLINK, "CarLink: start CARPLAY WIRELESS known=true #s7"),
            line(29_900, LogSource.CARLINK, "CarLink: CARPLAY starting on Wi-Fi Direct (attempt 1) #s7"),
            line(29_800, LogSource.CARPLAY, "WIRELESS_TIMING bring-up start+0ms"),
            line(29_500, LogSource.CARPLAY, "Wi-Fi P2P channel requestedMHz=5200 actualMHz=2437 matched=false"),
            line(29_100, LogSource.CARPLAY, "WIRELESS_TIMING rfcomm-connected start+700ms"),
            line(28_600, LogSource.CARPLAY, "WIRELESS_TIMING start-session start+1200ms session+0ms other=HiddenPhone"),
            line(28_500, LogSource.CARPLAY, "WIRELESS_TIMING hidden-device start+1300ms"),
            line(18_724, LogSource.CARLINK, "CarLink: CARPLAY stopped in 393 ms #s7"),
        ).asReversed()
        val input = facts(session, log, title = "Your iPhone did not join the car's Wi-Fi").copy(
            device = GitHubIssueReport.Device("Alps", "ac8257_demo", "ac8257", "ac8257_demo", "12.0", 28,
                2000, 1200, 1333, 800, densityDpi = 240),
            hardware = com.carlink.core.connection.DeviceSignals(3833, false, 8, listOf("arm64-v8a"), 2000, null),
            stereoBluetooth = GitHubIssueReport.StereoBluetooth("NONE", ""))
        val digest = GitHubIssueReport.digest(input)
        assertTrue(digest, digest.contains("step=start-session rfcomm=up reqMHz=5200 liveMHz=2437 frame=unseen end=11276ms"))
        assertTrue(digest.contains("module=NONE"))
        val report = GitHubIssueReport.build(input, ReleaseRepo.SHIRO)
        assertTrue("${report.quickUrl.length}", report.quickUrl.length <= GitHubIssueReport.QUICK_URL_BUDGET)
        val quick = params(URLDecoder.decode(report.quickUrl.substringAfter("return_to="), "UTF-8"))
        assertTrue(quick.getValue("what_happened").startsWith(digest))
        assertFalse(report.quickUrl.contains("HiddenPhone"))
        assertFalse(report.quickUrl.contains("hidden-device"))
        assertTrue(params(report.url).getValue("what_happened").contains("liveMHz=2437"))
    }

    @Test fun hotspotDigestDescribesOnlyTheMostRecentBringUpInThatSession() {
        val session = failedSession.copy(engine = Engine.CARPLAY, path = WirelessPath.CAR_HOTSPOT,
            problem = LinkProblem.BLUETOOTH, reason = FailureReason.BLUETOOTH)
        val log = listOf(
            line(100_000, LogSource.CARLINK, "CarLink: start CARPLAY WIRELESS known=true #s7"),
            line(99_000, LogSource.CARPLAY, "WIRELESS_TIMING rfcomm-connected start+5ms"),
            line(98_000, LogSource.CARPLAY, "wireless endpoint addressCount=1 family=IPv4 port=7000 channel=36 security=WPA2"),
            line(40_000, LogSource.CARPLAY, "WIRELESS_TIMING bring-up start+0ms"),
            line(39_000, LogSource.CARPLAY, "WIRELESS_TIMING rfcomm-dial start+10ms"),
            line(38_000, LogSource.CARPLAY, "WIRELESS_TIMING bonjour-started start+50ms"),
            line(9_523, LogSource.CARLINK, "CarLink: CARPLAY stopped in 338 ms #s7"),
            line(8_000, LogSource.CARLINK, "CarLink: start ANDROID_AUTO WIRELESS known=true #s8"),
            line(7_000, LogSource.CARPLAY, "WIRELESS_TIMING tcp-accepted start+500ms"),
        ).asReversed()
        val digest = GitHubIssueReport.digest(facts(session, log))
        assertTrue(digest, digest.contains("step=bonjour-started rfcomm=dial mdns=unseen frame=unseen end=90477ms"))
        assertFalse(digest.contains("ch=36"))
        assertFalse(GitHubIssueReport.digest(facts(session.copy(sessionNumber = 5), log)).contains("step="))
    }

    private val hotspot = failedSession.copy(engine = Engine.CARPLAY, path = WirelessPath.CAR_HOTSPOT,
        phoneName = "iPhone", phoneModel = "iPhone14,2", phoneOs = "27.2.1",
        problem = LinkProblem.PHONE_NEVER_REACHED_CAR, reason = FailureReason.PHONE_NEVER_REACHED_CAR)

    private fun drive() = facts(hotspot.copy(failed = false, problem = null, reason = null, detail = null,
        metrics = ProjectionMetrics.Snapshot(7, 4_860_000, 5_480, 0, 0, 0,
            ProjectionMetrics.Music(1, 0, 78, 0, 0, 22, 0), ProjectionMetrics.Hotspot(1100, 2400, 3100, 4333),
            ProjectionMetrics.OutputSample(1_655_000, ProjectionMetrics.Music(1, 0, 54, 0, 0, 12, 0))),
        history = PathHealth("CAR_HOTSPOT", 20, 18, 5_881, true)), title = null).copy(
        versionName = "1.0.26", versionCode = 10026, carBrand = "Honda",
        device = GitHubIssueReport.Device("Alps", "ac8257_demo", "ac8257", "ac8257_demo", "12.0", 28,
            2000, 1200, 1333, 800, densityDpi = 240),
        hardware = com.carlink.core.connection.DeviceSignals(3833, false, 8, listOf("arm64-v8a"), 2000, null),
        stereoBluetooth = GitHubIssueReport.StereoBluetooth("NONE", ""))

    @Test fun the81MinuteDriveAndItsAudioCountersReachAllQrSizesAndTheBrowserWithNoJournal() {
        val input = drive()
        val report = GitHubIssueReport.build(input, ReleaseRepo.SHIRO)
        val summary = GitHubIssueReport.digest(input)
        for (value in listOf("frame=seen", "up=4860s", "firstFrame=5480ms", "drops=0", "reconnects=0",
            "startRetries=0", "underruns=1", "lateDrops=0", "maxGap=78ms", "rebuffers=0", "ok=18/20",
            "median=5881ms", "wifiConfig=1100ms", "startSession=2400ms", "peer=3100ms", "tcp=4333ms",
            "sampleEnd=1655s", "sampleGap=54ms", "sampleWrite=12ms")) {
            assertTrue("$value missing in $summary", value in summary)
        }
        assertFalse("end=" in summary)
        for ((url, limit) in listOf(report.quickUrl to GitHubIssueReport.QUICK_URL_BUDGET,
            report.mediumUrl to GitHubIssueReport.MEDIUM_URL_BUDGET, report.shortUrl to GitHubIssueReport.SHORT_URL_BUDGET)) {
            assertTrue("link size ${url.length}", url.length <= limit)
            assertTrue(GitHubIssueReport.qrModules(url) <= 177)
            val p = params(URLDecoder.decode(url.substringAfter("return_to="), "UTF-8"))
            assertTrue(p.getValue("what_happened"), p.getValue("what_happened").startsWith(summary))
            assertTrue(p.getValue("phone").contains("iPhone14,2"))
        }
        assertTrue(report.qrText.contains(summary))
        assertTrue(report.qrText.length <= GitHubIssueReport.QR_TEXT_BUDGET)
        val text = params(report.url).getValue("what_happened")
        for (value in listOf("81 min 0 s", "first picture 5480 ms", "underruns 1", "longest write 22 ms",
            "18/20", "90%", "median time to picture 5881 ms", "tcp=4333ms", "ended 1655 s after request",
            "longest gap 54 ms", "longest write 12 ms")) assertTrue(text, value in text)
        val s = input.session!!
        val noAudio = input.copy(sessions = listOf(s.copy(metrics = s.metrics!!.copy(music = null, outputSample = null))))
        assertFalse(GitHubIssueReport.digest(noAudio).contains("underruns="))
        assertFalse(GitHubIssueReport.build(noAudio, ReleaseRepo.SHIRO).quickUrl == report.quickUrl)
    }

    @Test fun phoneHistoryUsesTheRightPathAndKeyWithoutExposingEitherPhonesAddress() {
        val first = SessionRequest(Engine.CARPLAY, Transport.WIRELESS, "AA:BB:CC:DD:EE:01", "iPhone")
        val other = first.copy(phoneAddress = "AA:BB:CC:DD:EE:02")
        val profiles = ConnectionProfiles()
        repeat(21) { profiles.recordSuccess(first, WirelessPath.CAR_HOTSPOT, 5_000) }
        profiles.recordFailure(first, WirelessPath.CAR_HOTSPOT, "TIMEOUT", null, "Private failure")
        profiles.recordSuccess(first, WirelessPath.WIFI_DIRECT, 9_000)
        profiles.recordSuccess(other, WirelessPath.CAR_HOTSPOT, 8_000)
        val health = profiles.health.value
        val matched = IssueReporter.history(first, WirelessPath.CAR_HOTSPOT, health)
        assertEquals(PathHealth("CAR_HOTSPOT", 20, 19, 5_000, false), matched)
        assertNull(IssueReporter.history(first.copy(phoneAddress = null), WirelessPath.CAR_HOTSPOT, health))
        assertNull(IssueReporter.history(first, WirelessPath.SAME_WIFI, health))
        assertNull(IssueReporter.history(first.copy(phoneAddress = "00:00:00:00:00:03"), WirelessPath.CAR_HOTSPOT, health))
        val facts = drive().let { it.copy(sessions = listOf(it.session!!.copy(history = matched))) }
        val report = GitHubIssueReport.build(facts, ReleaseRepo.SHIRO)
        assertTrue(GitHubIssueReport.digest(facts).contains("ok=19/20 median=5000ms"))
        for (secret in listOf(first.phoneAddress!!, other.phoneAddress!!, "Private failure")) {
            assertFalse(report.fields.toString().contains(secret))
            assertFalse(report.qrText.contains(secret))
            assertFalse(URLDecoder.decode(URLDecoder.decode(report.quickUrl, "UTF-8"), "UTF-8").contains(secret))
        }
    }

    @Test fun anOverfullShiroQrDropsWholeOptionalFieldsAndPreservesTheFailure() {
        val input = drive()
        val s = input.session!!
        val extreme = input.copy(device = input.device.copy(model = "車".repeat(95)),
            sessions = listOf(s.copy(failed = true, phoneModel = "phone".repeat(80),
                problem = LinkProblem.PHONE_NEVER_REACHED_CAR, reason = FailureReason.PHONE_NEVER_REACHED_CAR,
                metrics = s.metrics!!.copy(connectedMs = 90_000_000, drops = 100, reconnects = 99,
                    music = ProjectionMetrics.Music(10000, 1010, 1000, 1010, 1400, 100, 3000)))))
        val report = GitHubIssueReport.build(extreme, ReleaseRepo.SHIRO)
        val digest = GitHubIssueReport.digest(extreme)
        for ((url, limit) in listOf(report.quickUrl to GitHubIssueReport.QUICK_URL_BUDGET,
            report.mediumUrl to GitHubIssueReport.MEDIUM_URL_BUDGET, report.shortUrl to GitHubIssueReport.SHORT_URL_BUDGET)) {
            assertTrue("link size ${url.length}", url.length <= limit)
            val what = params(URLDecoder.decode(url.substringAfter("return_to="), "UTF-8")).getValue("what_happened")
            assertTrue(what, "problem=PHONE_NEVER_REACHED_CAR" in what)
            assertTrue(what, "up=90000s" in what && "underruns=10000" in what)
            assertTrue(what, what.startsWith(digest) || digest.startsWith("$what "))
        }
    }

    @Test fun shiroHotspotReportPreservesTheLastHandoffAndSessionRetriesInTheSmallQr() {
        val log = listOf(
            line(100_000, LogSource.CARLINK, "CarLink: start CARPLAY WIRELESS known=true #s7"),
            line(99_900, LogSource.CARLINK, "CarLink: CARPLAY starting on CAR_HOTSPOT (attempt 1) #s7"),
            line(99_800, LogSource.CARPLAY, "WIRELESS_TIMING bring-up start+1ms"),
            line(98_000, LogSource.CARPLAY, "WIRELESS_TIMING peer-mdns start+850ms"),
            line(97_500, LogSource.CARPLAY, "wireless snapshot association=not_exposed apArp=initial"),
            line(68_000, LogSource.CARLINK, "CarLink: CARPLAY retrying at JOINING_WIFI (attempt 1, PHONE_NEVER_REACHED_CAR) #s7"),
            line(34_000, LogSource.CARLINK, "CarLink: CARPLAY retrying at JOINING_WIFI (attempt 2, PHONE_NEVER_REACHED_CAR) #s7"),
            line(33_000, LogSource.CARPLAY, "WIRELESS_TIMING bring-up start+0ms"),
            line(32_900, LogSource.CARPLAY, "wireless snapshot interfaceState=up association=not_exposed apArp=empty"),
            line(32_700, LogSource.CARPLAY, "WIRELESS_TIMING bonjour-started start+300ms"),
            line(32_500, LogSource.CARPLAY, "WIRELESS_TIMING rfcomm-connected start+500ms"),
            line(32_400, LogSource.CARPLAY, "wireless endpoint addressCount=1 family=IPv4 port=7000 channel=0 security=WPA_WPA2"),
            line(31_700, LogSource.CARPLAY, "WIRELESS_TIMING wifi-config start+1300ms"),
            line(31_400, LogSource.CARPLAY, "WIRELESS_TIMING start-session start+1600ms session+0ms"),
            line(28_400, LogSource.CARPLAY, "wireless bonjour: control browse repeated"),
            line(22_400, LogSource.CARPLAY, "wireless bonjour: control browse repeated"),
            line(21_000, LogSource.CARPLAY, "wireless snapshot interfaceState=up association=not_exposed apArp=later"),
            line(16_400, LogSource.CARPLAY, "iap2 tx=0x4301 carplay-start-session again: awaiting AirPlay TCP"),
            line(12_000, LogSource.CARPLAY, "wireless startup elapsedMs=21000 authenticated=true wifiConfigs=2 startRequests=2 tcpAccepted=0"),
            line(11_900, LogSource.CARPLAY, "wireless snapshot apArp=HiddenName ip=192.0.2.55"),
            line(9_531, LogSource.CARLINK, "CarLink: CARPLAY stopped in 300 ms #s7"),
        ).asReversed()
        val input = facts(hotspot, log, title = "Couldn’t connect over Wi-Fi").copy(
            device = GitHubIssueReport.Device("Alps", "ac8257_demo", "ac8257", "ac8257_demo", "12.0", 28,
                2000, 1200, 1333, 800, densityDpi = 240),
            hardware = com.carlink.core.connection.DeviceSignals(3833, false, 8, listOf("arm64-v8a"), 2000, null),
            stereoBluetooth = GitHubIssueReport.StereoBluetooth("NONE", ""))
        val report = GitHubIssueReport.build(input, ReleaseRepo.SHIRO)
        val digest = GitHubIssueReport.digest(input)
        for (field in listOf("step=start-session", "rfcomm=up", "ch=auto", "arp=later", "mdns=unseen",
            "starts=2", "browse=2", "retries=2", "frame=unseen", "end=90469ms")) {
            assertTrue("$field missing in $digest", field in digest)
        }
        assertTrue("${report.quickUrl.length}", report.quickUrl.length <= GitHubIssueReport.QUICK_URL_BUDGET)
        val quick = params(URLDecoder.decode(report.quickUrl.substringAfter("return_to="), "UTF-8"))
        assertTrue(quick.getValue("what_happened").startsWith(digest))
        assertTrue(quick.getValue("phone").contains("iPhone14,2"))
        assertFalse(digest.contains("HiddenName"))
        assertFalse(digest.contains("192.0.2.55"))
        assertTrue(params(report.url).getValue("what_happened").contains("arp=later"))
    }

    @Test fun aManualReportDistinguishesAFrameFromAStopAndNeverBorrowsOne() {
        val session = hotspot.copy(failed = false, problem = null, reason = null, detail = null)
        val log = listOf(
            line(21_000, LogSource.CARPLAY, "WIRELESS_TIMING first-frame start+90ms"),
            line(20_000, LogSource.CARLINK, "CarLink: start CARPLAY WIRELESS known=true #s7"),
            line(19_900, LogSource.CARLINK, "CarLink: CARPLAY starting on CAR_HOTSPOT (attempt 1) #s7"),
            line(19_000, LogSource.CARPLAY, "WIRELESS_TIMING peer-mdns start+900ms"),
            line(18_500, LogSource.CARPLAY, "WIRELESS_TIMING start-session start+1400ms"),
            line(6_000, LogSource.CARLINK, "CarLink: CARPLAY connected on CAR_HOTSPOT in 500 ms #s5"),
            line(5_522, LogSource.CARLINK, "CarLink: CARPLAY stopped in 294 ms #s7"),
            line(5_000, LogSource.CARLINK, "CarLink: start CARPLAY USB known=true #s8"),
            line(4_500, LogSource.CARPLAY, "WIRELESS_TIMING first-frame start+400ms"),
        ).asReversed()
        val stopped = facts(session, log.drop(2), title = null)
        val digest = GitHubIssueReport.digest(stopped)
        for (field in listOf("no-failure", "step=start-session", "mdns=seen", "frame=unseen", "end=14478ms"))
            assertTrue("$field missing in $digest", field in digest)
        val frame = line(12_000, LogSource.CARPLAY, "WIRELESS_TIMING first-frame start+7900ms")
        val picture = stopped.copy(log = (stopped.log + frame).sortedByDescending { it.timeMillis })
        val report = GitHubIssueReport.build(picture, ReleaseRepo.SHIRO)
        val what = params(URLDecoder.decode(report.quickUrl.substringAfter("return_to="), "UTF-8")).getValue("what_happened")
        assertTrue(what, what.contains("frame=seen"))
        assertTrue(what, what.contains("step=first-frame"))
        assertFalse(GitHubIssueReport.digest(facts(session, log)).contains("frame="))
        assertFalse(GitHubIssueReport.digest(facts(session.copy(sessionNumber = 8), stopped.log)).contains("frame="))
        assertFalse(GitHubIssueReport.digest(facts(session.copy(path = WirelessPath.WIFI_DIRECT), picture.log)).contains("frame="))
        val hostOnly = stopped.copy(log = stopped.log.filter { it.source == LogSource.CARLINK })
        assertTrue(GitHubIssueReport.digest(hostOnly).contains("frame=unseen"))
    }

    @Test fun aConnectedHostKeepsPictureEvidenceWhenTheEngineLogRotates() {
        val session = hotspot.copy(failed = false, problem = null, reason = null, detail = null)
        val log = listOf(
            line(20_000, LogSource.CARLINK, "CarLink: start CARPLAY WIRELESS known=true #s7"),
            line(16_000, LogSource.CARLINK, "CarLink: CARPLAY connected on CAR_HOTSPOT in 4000 ms #s7"),
            line(5_522, LogSource.CARLINK, "CarLink: CARPLAY stopped in 294 ms #s7"),
        ).asReversed()
        val digest = GitHubIssueReport.digest(facts(session, log))
        assertTrue(digest, digest.contains("frame=seen"))
        assertFalse(GitHubIssueReport.digest(facts(session.copy(path = WirelessPath.WIFI_DIRECT), log)).contains("frame=seen"))
    }

    @Test fun aRetryKeepsTheEarlierPictureButUsesOnlyTheLatestHotspotDetails() {
        val log = listOf(
            line(60_000, LogSource.CARLINK, "CarLink: start CARPLAY WIRELESS known=true #s7"),
            line(59_000, LogSource.CARLINK, "CarLink: CARPLAY starting on CAR_HOTSPOT (attempt 1) #s7"),
            line(57_000, LogSource.CARPLAY, "WIRELESS_TIMING peer-mdns start+2000ms"),
            line(55_000, LogSource.CARLINK, "CarLink: CARPLAY connected on CAR_HOTSPOT in 5000 ms #s7"),
            line(37_000, LogSource.CARLINK, "CarLink: CARPLAY retrying at STARTING_PROJECTION (attempt 1) #s7"),
            line(34_000, LogSource.CARPLAY, "WIRELESS_TIMING bring-up start+0ms"),
            line(33_500, LogSource.CARPLAY, "WIRELESS_TIMING bonjour-started start+500ms"),
            line(33_300, LogSource.CARPLAY, "wireless snapshot interfaceState=up apArp=unavailable"),
            line(33_000, LogSource.CARPLAY, "iap2 tx=0x4301 carplay-start-session"),
            line(33_000, LogSource.CARPLAY, "WIRELESS_TIMING start-session start+1000ms"),
            line(18_000, LogSource.CARPLAY, "iap2 tx=0x4301 carplay-start-session again: awaiting AirPlay TCP"),
        ).asReversed()
        val digest = GitHubIssueReport.digest(facts(hotspot, log))
        for (field in listOf("step=start-session", "mdns=unseen", "arp=unavailable", "starts=2", "retries=1", "frame=seen"))
            assertTrue("$field missing in $digest", field in digest)
    }

    @Test fun digestNamesTheFailureTheStopPointAndTheDevice() {
        val log = listOf(
            line(30_000, LogSource.CARLINK, "CarLink: start ANDROID_AUTO WIRELESS known=true #s7"),
            line(29_000, LogSource.ANDROID_AUTO, "WIRELESS_TIMING begin start+0ms"),
            line(27_000, LogSource.ANDROID_AUTO, "WIRELESS_TIMING group-created start+1210ms"),
        ).sortedByDescending { it.timeMillis }
        val digest = GitHubIssueReport.digest(facts(log = log).copy(
            hardware = com.carlink.core.connection.DeviceSignals(1_900, true, 4, listOf("armeabi-v7a"), 1_300, null),
            quirkProfile = "unisoc-sc9863a"))
        assertEquals("Digest: AA/WIRELESS/WIFI_DIRECT failed problem=PHONE_DID_NOT_ANSWER " +
            "stop=group-created +3000ms ram=1900MB(low) module=FYT_MODULE quirks=unisoc-sc9863a", digest)
        assertEquals("Digest: module=FYT_MODULE", GitHubIssueReport.digest(facts(session = null)))
        assertTrue(GitHubIssueReport.digest(facts(session = failedSession.copy(reason = FailureReason.entries.first {
            it.name != "PHONE_DID_NOT_ANSWER" }))).contains(" reason="))
    }

    @Test fun qrCodeShowsTheFullestLinkThatStillScans() {
        val report = GitHubIssueReport.build(facts(log = busyLog()))
        fun sizeFor(url: String) = GitHubIssueReport.qrModules(url) * GitHubIssueReport.MIN_QR_MODULE_DP / 0.8f + 1f
        // The sheet's 360 dp code: only the quick link keeps modules of 2.8 dp.
        assertEquals(report.quickUrl, report.qrUrlFor(360f))
        // Larger codes take the fullest link that still has big enough modules.
        assertEquals(report.mediumUrl, report.qrUrlFor(sizeFor(report.mediumUrl)))
        assertEquals(report.shortUrl, report.qrUrlFor(sizeFor(report.shortUrl)))
        assertEquals(report.quickUrl, report.qrUrlFor(sizeFor(report.mediumUrl) - 2f))
        assertTrue(GitHubIssueReport.qrModules(report.quickUrl) <= GitHubIssueReport.qrModules(report.mediumUrl))
        assertTrue(GitHubIssueReport.qrModules(report.mediumUrl) < GitHubIssueReport.qrModules(report.shortUrl))
    }

    @Test fun noBrowserFallsBackToTheQrCode() {
        assertEquals(GitHubIssueReport.Route.BROWSER, GitHubIssueReport.route(browserAvailable = true))
        assertEquals(GitHubIssueReport.Route.QR_CODE, GitHubIssueReport.route(browserAvailable = false))
    }

    @Test fun sessionLinesStopAtAnOlderProcess() {
        val log = listOf(
            line(1_000, LogSource.CARLINK, "connected on USB in 3400 ms #s2"),
            line(2_000, LogSource.CARLINK, "starting #s2"),
            line(3_000, LogSource.CARLINK, "earlier session #s1"),
            line(4_000, LogSource.CARLINK, "older process #s5"),
            line(5_000, LogSource.CARLINK, "older process, same number #s2"),
        )
        assertEquals(2, GitHubIssueReport.sessionTag(log))
        assertEquals(listOf("connected on USB in 3400 ms #s2", "starting #s2"), GitHubIssueReport.sessionLines(log).map { it.text })
    }

    @Test fun screenShowsTheRealDensity() {
        assertEquals("A B (hardware h, board b), Android 14 (SDK 34), 1920x1200 px at 240 dpi (panel 320 dpi) = 1280x800 dp",
            GitHubIssueReport.screen(GitHubIssueReport.Device("A", "B", "h", "b", "14", 34, 1920, 1200, 1280, 800, 240, 320)))
    }

    @Test fun phoneFieldUsesWhatThePhoneReportedAndNoOwnerNames() {
        val iphone = GitHubIssueReport.Session(Engine.CARPLAY, Transport.USB, null, "iPhone", failed = false)
        assertEquals("iPhone (add its model and iOS version)", GitHubIssueReport.phone(iphone))
        assertEquals("iPhone13,1, iOS 26.5.2", GitHubIssueReport.phone(iphone.copy(phoneModel = "iPhone13,1", phoneOs = "26.5.2")))
        val android = GitHubIssueReport.Session(Engine.ANDROID_AUTO, Transport.WIRELESS, null, "Ayush's S25 Ultra", failed = false)
        assertEquals("S25 Ultra (add its Android version)", GitHubIssueReport.phone(android))
        assertEquals("samsung SM-S928B (add its Android version)", GitHubIssueReport.phone(android.copy(phoneModel = "samsung SM-S928B")))
        assertEquals("iPhone", GitHubIssueReport.phoneLabel("iPhone de Carlos"))
        assertEquals("iPhone", GitHubIssueReport.phoneLabel("Carlos’ iPhone"))
        assertEquals("BT4652", GitHubIssueReport.phoneLabel("BT4652"))
        assertNull(GitHubIssueReport.phoneLabel("  "))
    }

    @Test fun readsThePhonesModelAndVersionFromTheEngineLogs() {
        val log = listOf(
            line(1_000, LogSource.CARPLAY, "Phone display peer model=iPhone13,1 ios=26.5.2 airplay=950.7.1"),
            line(2_000, LogSource.ANDROID_AUTO, "AapControl.serviceDiscoveryRequest | Service Discovery Request: Android brand=Ayush's Pixel 8"),
            line(9_000, LogSource.CARPLAY, "Phone display peer model=not_reported ios=not_reported airplay=1"),
        )
        assertEquals("iPhone13,1" to "26.5.2", GitHubIssueReport.phoneFromLog(log, Engine.CARPLAY, now - 5_000))
        assertEquals("Pixel 8" to null, GitHubIssueReport.phoneFromLog(log, Engine.ANDROID_AUTO, now - 5_000))
        // Before the session started, or nothing reported: unknown.
        assertNull(GitHubIssueReport.phoneFromLog(log, Engine.CARPLAY, now - 500))
        assertNull(GitHubIssueReport.phoneFromLog(log.drop(2), Engine.CARPLAY, 0))
    }

    @Test fun collapsesRepeatedLines() {
        val log = listOf(
            line(1_000, LogSource.CARLINK, "Switcher: show=false"),
            line(2_000, LogSource.CARLINK, "Switcher: show=true"),
            line(3_000, LogSource.CARLINK, "Switcher: show=false"),
            line(4_000, LogSource.CARPLAY, "Switcher: show=false"),
            line(5_000, LogSource.CARLINK, "Switcher: show=false"),
        )
        val groups = GitHubIssueReport.collapse(log)
        assertEquals(listOf(3, 1, 1), groups.map { it.lines.size })
        assertEquals("03:46:39.000 CL - Switcher: show=false ×3 (03:46:35–03:46:39)",
            GitHubIssueReport.format(groups[0], emptyList(), utc))
        val excerpt = GitHubIssueReport.logExcerpt(facts(log = log), 100_000)
        assertEquals(3, excerpt.lines.size)
        assertEquals(0, excerpt.omitted)
    }

    @Test fun multiLineEntryKeepsItsFirstLine() {
        // #15/#16: the Bluetooth probe's many lines filled the whole excerpt.
        val probe = line(1_000, LogSource.CARLINK, "External Bluetooth probe: classification=NONE\n  signals=none\n  hardware=ums512")
        assertEquals("03:46:39.000 CL - External Bluetooth probe: classification=NONE (+2 lines in the full log)",
            GitHubIssueReport.format(probe, emptyList(), utc))
    }

    @Test fun timelineOfEachEnginesLastSession() {
        val log = listOf(
            line(1_000, LogSource.CARLINK, "CarLink: start CARPLAY USB known=true #s9"),
            line(2_000, LogSource.ANDROID_AUTO, "WIRELESS_TIMING first-frame start+4100ms"),
            line(3_000, LogSource.CARLINK, "CarLink: ANDROID_AUTO connected on WIFI_DIRECT in 4300 ms #s8"),
            line(4_000, LogSource.CARPLAY, "WIRED_TIMING iphone-found plug+100ms session+0ms"),
            line(6_000, LogSource.ANDROID_AUTO, "WIRELESS_TIMING group-created start+900ms"),
            line(7_000, LogSource.CARLINK, "CarLink: start ANDROID_AUTO WIRELESS known=true #s8"),
            line(8_000, LogSource.CARLINK, "CarLink: start ANDROID_AUTO USB known=true #s7"),
        )
        assertEquals("start ANDROID_AUTO WIRELESS known=true +0ms · group-created +1000ms · " +
            "ANDROID_AUTO connected on WIFI_DIRECT in 4300 ms +4000ms · first-frame +5000ms",
            GitHubIssueReport.timeline(log, Engine.ANDROID_AUTO))
        // The CarPlay session started later: only its own line; the earlier CarPlay milestone is not part of it.
        assertEquals("start CARPLAY USB known=true +0ms", GitHubIssueReport.timeline(log, Engine.CARPLAY))
        assertNull(GitHubIssueReport.timeline(emptyList(), Engine.CARPLAY))
    }

    @Test fun labelsEachEnginesSessionAndKeepsThePromptWithinBudget() {
        val carPlay = GitHubIssueReport.Session(Engine.CARPLAY, Transport.USB, null, "iPhone", failed = false, detail = "phase Connected",
            sessionNumber = 3, atMillis = now - 3_600_000, phoneModel = "iPhone13,1", phoneOs = "26.5.2")
        val f = facts(others = listOf(carPlay)).copy(settings = "connection AUTOMATIC; overlay granted",
            hardware = com.carlink.core.connection.DeviceSignals(2_900, true, 8, listOf("arm64-v8a"), 1_500, "Mali-G52"),
            log = listOf(line(1_000, LogSource.ANDROID_AUTO,
                "VideoDecoder.logThroughput | Throughput over 5003ms: rendered=279 (55fps), dropped=0, codec=c2.qti.hevc.decoder")))
        val what = GitHubIssueReport.whatHappened(f, short = false)
        assertTrue(what, what.contains("Session #s7 · Android Auto · WIRELESS WIFI_DIRECT · failed · 2025-10-15 03:46:20 +0000 (the form's fields above describe this one)"))
        assertTrue(what, what.contains("Session #s3 · CarPlay · USB · no failure · 2025-10-15 02:46:40 +0000\n- Phone: iPhone13,1, OS 26.5.2"))
        assertTrue(what, what.contains("Settings: connection AUTOMATIC; overlay granted"))
        assertTrue(what, what.contains("- Hardware: RAM 2900 MB (low-RAM device), 8 CPU cores up to 1500 MHz, GPU Mali-G52"))
        assertTrue(what, what.contains("- AA 03:46:39 Throughput over 5003ms: rendered=279 (55fps)"))
        assertTrue(what, what.endsWith("What I did and what I expected (please fill in):"))
        // A tight budget drops the other session and the performance block first, never the prompt.
        val budget = GitHubIssueReport.encode(what).length - GitHubIssueReport.encode(what.substringAfter("Performance:")).length
        val tight = GitHubIssueReport.whatHappened(f, short = false, budget = budget)
        assertFalse(tight, tight.contains("#s3") || tight.contains("Performance"))
        assertTrue(tight, tight.contains("#s7") && tight.endsWith("What I did and what I expected (please fill in):"))
    }

    @Test fun theSameReportWithinHoursCountsAsSent() {
        val report = GitHubIssueReport.build(facts())
        val key = GitHubIssueReport.sameReportKey(report)
        val hour = 3_600_000L
        assertTrue(GitHubIssueReport.sentRecently(key, key, now - 2 * hour, now))
        assertFalse("a day later is a new report", GitHubIssueReport.sentRecently(key, key, now - 24 * hour, now))
        assertFalse("a clock that went back", GitHubIssueReport.sentRecently(key, key, now + hour, now))
        assertFalse(GitHubIssueReport.sentRecently(key, null, now - hour, now))
        // Another path or problem is another report; a new log is not.
        val otherPath = GitHubIssueReport.build(facts(session = failedSession.copy(path = WirelessPath.CAR_HOTSPOT)))
        assertFalse(GitHubIssueReport.sentRecently(GitHubIssueReport.sameReportKey(otherPath), key, now - hour, now))
        val otherProblem = GitHubIssueReport.build(facts(title = "Add your Wi-Fi password"))
        assertFalse(GitHubIssueReport.sentRecently(GitHubIssueReport.sameReportKey(otherProblem), key, now - hour, now))
        val newerLog = GitHubIssueReport.build(facts(log = listOf(line(1_000, LogSource.CARLINK, "SessionManager: ANDROID_AUTO failed #s7"))))
        assertTrue(GitHubIssueReport.sentRecently(GitHubIssueReport.sameReportKey(newerLog), key, now - hour, now))
    }

    @Test fun aMeasuredDriveFillsTheShiroQrEvenWithAnOlderFailureOfTheOtherEngine() {
        val request = SessionRequest(Engine.CARPLAY, Transport.WIRELESS, "AA:BB", "iPhone")
        val current = LastSession(SessionState.Active(request, WirelessPath.CAR_HOTSPOT, 1, SessionState.Phase.Connected),
            now - 1_000, drive().session!!.metrics, stopped = true)
        val previous = LastSession(SessionState.Failed(request.copy(engine = Engine.ANDROID_AUTO),
            WirelessPath.WIFI_DIRECT, FailureReason.PHONE_DID_NOT_ANSWER, null), now - 60_000)
        val sessions = IssueReporter.sessions(mapOf(Engine.CARPLAY to current, Engine.ANDROID_AUTO to previous), emptyList())
        assertEquals(listOf(Engine.CARPLAY, Engine.ANDROID_AUTO), sessions.map { it.engine })
        assertEquals("session stopped", sessions.first().detail)
        assertEquals(7, sessions.first().sessionNumber)
        val input = drive().copy(sessions = sessions)
        val report = GitHubIssueReport.build(input, ReleaseRepo.SHIRO)
        val fields = params(URLDecoder.decode(report.quickUrl.substringAfter("return_to="), "UTF-8"))
        assertEquals("CarPlay", fields["projection"])
        assertEquals("Wireless, car hotspot", fields["connection"])
        assertEquals(GitHubIssueReport.digest(input), fields["what_happened"])
        val detail = params(report.url).getValue("what_happened")
        assertTrue(detail.contains("whether the picture froze"))
        assertTrue(detail.contains("session stopped"))
        assertFalse(detail.contains("phase Connected"))
    }

    @Test fun theFailedSessionFillsTheFormEvenWhenAnotherIsNewer() {
        // #78-#80: the form said CarPlay while the failure was wireless Android Auto.
        fun request(engine: Engine, transport: Transport) = com.carlink.core.connection.SessionRequest(engine, transport, null, "Phone")
        val failed = LastSession(com.carlink.core.connection.SessionState.Failed(request(Engine.ANDROID_AUTO, Transport.WIRELESS),
            WirelessPath.WIFI_DIRECT, FailureReason.PHONE_DID_NOT_ANSWER, null), now - 60_000)
        val active = LastSession(com.carlink.core.connection.SessionState.Active(request(Engine.CARPLAY, Transport.USB), null, 1,
            com.carlink.core.connection.SessionState.Phase.Connected), now - 1_000)
        val sessions = IssueReporter.sessions(mapOf(Engine.CARPLAY to active, Engine.ANDROID_AUTO to failed), emptyList())
        assertEquals(listOf(Engine.ANDROID_AUTO, Engine.CARPLAY), sessions.map { it.engine })
        val f = facts(session = null, others = sessions)
        val p = params(GitHubIssueReport.build(f).url)
        assertEquals("Android Auto", p["projection"])
        assertEquals("Wireless, Wi-Fi Direct (Automatic)", p["connection"])
        assertTrue(p.getValue("what_happened"), p.getValue("what_happened").contains("Android Auto · WIRELESS WIFI_DIRECT · failed"))
    }

    @Test fun removesSerialsAndOwnerNames() {
        assertEquals("Bluetooth: S25 Ultra connected, serial=[hidden]",
            GitHubIssueReport.clean("Bluetooth: Ayush's S25 Ultra connected, serial=R5CT12345", emptyList()))
        assertEquals("CarLink's own log", GitHubIssueReport.clean("CarLink's own log", emptyList()))
    }
}

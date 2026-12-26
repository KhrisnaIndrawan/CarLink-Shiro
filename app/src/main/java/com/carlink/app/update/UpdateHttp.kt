package com.carlink.app.update

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** A text answer; [rateLimited] when GitHub refused because of its request limit (403/429). */
data class HttpText(val code: Int, val body: String, val rateLimited: Boolean = false)

/** Release and asset metadata only. A HEAD request never downloads an APK. */
data class HttpHead(val code: Int, val location: String? = null, val size: Long = 0)

/** The download was cancelled by the driver. */
class DownloadCancelledException : IOException("download cancelled")

/** The network side of the updater, behind an interface so the logic is testable without one. */
interface UpdateHttp {
    fun head(url: String, followRedirects: Boolean = true): HttpHead

    /** GET [url] as text. Throws [IOException] when there is no answer at all. */
    fun getText(url: String, accept: String? = null): HttpText

    /**
     * Downloads [url] into [destination], reporting (bytes so far, total or null). Throws
     * [IOException] on failure and [DownloadCancelledException] when [isCancelled] turns true;
     * a partial file is deleted either way.
     */
    fun download(url: String, destination: File, isCancelled: () -> Boolean, onProgress: (Long, Long?) -> Unit)
}

/** [UpdateHttp] on [HttpURLConnection]: timeouts, size limits, no extra dependencies. */
class UrlConnectionHttp(private val userAgent: String) : UpdateHttp {

    override fun head(url: String, followRedirects: Boolean): HttpHead {
        val connection = open(url)
        try {
            connection.requestMethod = "HEAD"
            connection.instanceFollowRedirects = followRedirects
            return HttpHead(connection.responseCode, connection.getHeaderField("Location"), connection.contentLengthLong.coerceAtLeast(0L))
        } finally {
            connection.disconnect()
        }
    }

    override fun getText(url: String, accept: String?): HttpText {
        val connection = open(url)
        try {
            accept?.let { connection.setRequestProperty("Accept", it) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { readLimited(it) }.orEmpty()
            // GitHub's secondary limits and blocked addresses answer 403 without saying so: wait then too.
            val rateLimited = code == 429 || code == 403
            return HttpText(code, body, rateLimited)
        } finally {
            connection.disconnect()
        }
    }

    override fun download(url: String, destination: File, isCancelled: () -> Boolean, onProgress: (Long, Long?) -> Unit) {
        destination.parentFile?.mkdirs()
        val connection = open(url)
        connection.readTimeout = DOWNLOAD_READ_TIMEOUT_MILLIS
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("download failed: HTTP $code")
            val total = connection.contentLengthLong.takeIf { it > 0 }
            if (total != null && total > MAX_APK_BYTES) throw IOException("download too large: $total bytes")
            var written = 0L
            connection.inputStream.use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw DownloadCancelledException()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (written > MAX_APK_BYTES) throw IOException("download too large")
                        onProgress(written, total)
                    }
                    output.fd.sync()
                }
            }
            if (total != null && written != total) throw IOException("incomplete download: $written of $total bytes")
        } catch (failure: Throwable) {
            destination.delete()
            throw failure
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection {
        require(url.startsWith("https://")) { "updates use HTTPS only" }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
            useCaches = false
            // GitHub's release downloads redirect to its asset host (HTTPS to HTTPS).
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", userAgent)
        }
    }

    private fun readLimited(stream: InputStream): String {
        val bytes = stream.readNBytesCompat(MAX_TEXT_BYTES + 1)
        if (bytes.size > MAX_TEXT_BYTES) throw IOException("answer too large")
        return String(bytes, Charsets.UTF_8)
    }

    private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 10_000
        const val READ_TIMEOUT_MILLIS = 15_000
        const val DOWNLOAD_READ_TIMEOUT_MILLIS = 30_000
        const val MAX_TEXT_BYTES = 1024 * 1024
        const val MAX_APK_BYTES = 512L * 1024 * 1024
    }
}

/** What a check found. */
sealed interface CheckOutcome {
    data class Newer(val release: ReleaseInfo) : CheckOutcome
    /** Nothing newer: the latest release is this version or older, unusable, or there is none yet. */
    data object UpToDate : CheckOutcome
    data object RateLimited : CheckOutcome
    data class Failed(val detail: String) : CheckOutcome
}

/** Asks GitHub for the latest release. */
fun interface ReleaseSource {
    /** Blocking; call off the main thread. */
    fun latest(): CheckOutcome
}

/**
 * [ReleaseSource] on GitHub's `releases/latest`, compared against the installed [current] version;
 * with [testVersions] on, the newest of the release list, pre-releases included.
 */
class GitHubReleaseSource(
    private val http: UpdateHttp,
    private val current: AppVersion,
    private val repo: ReleaseRepo,
    /** `Build.SUPPORTED_ABIS`: picks the per-ABI APK ([ReleaseParser]). */
    private val abis: List<String> = emptyList(),
    private val testVersions: () -> Boolean = { false },
) : ReleaseSource {
    override fun latest(): CheckOutcome = try {
        checkReleases()
    } catch (e: IOException) {
        CheckOutcome.Failed(e.message ?: e.javaClass.simpleName)
    }

    private fun checkReleases(): CheckOutcome {
        val beta = testVersions()
        val answer = http.getText(if (beta) repo.listUrl else repo.latestUrl, ReleaseRepo.ACCEPT)
        if (answer.rateLimited) {
            return if (repo == ReleaseRepo.SHIRO && !beta) checkStableRedirect() else CheckOutcome.RateLimited
        }
        // Preserve the original app's "no published release" behavior. Shiro already has a
        // published release, so a missing repository or broken asset pair is a failed check.
        if (answer.code == 404 && repo == ReleaseRepo.UPSTREAM) return CheckOutcome.UpToDate
        if (answer.code !in 200..299) return CheckOutcome.Failed("HTTP ${answer.code}")
        val parsed = if (beta) ReleaseParser.newest(answer.body, abis, repo) else ReleaseParser.parse(answer.body, abis, repo)
        return when (parsed) {
            is ParsedRelease.Unusable ->
                if (repo == ReleaseRepo.SHIRO) CheckOutcome.Failed("Unusable release: ${parsed.reason}") else CheckOutcome.UpToDate
            is ParsedRelease.Usable ->
                if (parsed.release.version > current) CheckOutcome.Newer(parsed.release) else CheckOutcome.UpToDate
        }
    }

    /** Shared mobile IPs can exhaust the anonymous API quota. GitHub's public latest link
     * identifies a stable release only. Never follow an arbitrary redirect or guess a beta. */
    private fun checkStableRedirect(): CheckOutcome {
        val redirect = http.head("${repo.releasesUrl}/latest", followRedirects = false)
        val prefix = "${repo.releasesUrl}/tag/"
        val location = redirect.location
        if (redirect.code != 302 || location == null || !location.startsWith(prefix)) return CheckOutcome.RateLimited
        val tag = location.removePrefix(prefix)
        val version = repo.parseTag(tag) ?: return CheckOutcome.Failed("Invalid release tag")
        if (version <= current) return CheckOutcome.UpToDate

        val apkUrl = "${repo.downloadPrefix}$tag/${repo.apkName(version)}"
        val checksumUrl = "${repo.downloadPrefix}$tag/${repo.checksumName(version)}"
        val apk = http.head(apkUrl)
        if (apk.code != 200 || http.head(checksumUrl).code != 200) return CheckOutcome.Failed("Incomplete release")
        return CheckOutcome.Newer(ReleaseInfo(tag, version, "CarLink Shiro $version", "", apkUrl, apk.size, checksumUrl))
    }
}

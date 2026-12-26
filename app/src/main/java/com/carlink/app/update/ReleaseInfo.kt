package com.carlink.app.update

import com.carlink.app.BuildConfig
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Keep the package, signing certificate and GitHub release format together. */
enum class ReleaseRepo(val packageName: String, val ownerRepo: String, certificate: String) {
    UPSTREAM("com.carlink.app", "F-e-n-y-x/CarLink", ReleaseKey.CERT_SHA256),
    SHIRO("com.carlink.shiro", "KhrisnaIndrawan/CarLink-Shiro", ReleaseKey.SHIRO_CERT_SHA256);

    val signerSha256 = ReleaseKey.normalize(certificate)
    val issuesUrl = "https://github.com/$ownerRepo/issues"
    val latestUrl = "https://api.github.com/repos/$ownerRepo/releases/latest"
    val listUrl = "https://api.github.com/repos/$ownerRepo/releases?per_page=20"
    val releasesUrl = "https://github.com/$ownerRepo/releases"
    val downloadPrefix = "$releasesUrl/download/"

    fun supports(installedPackage: String, signers: Set<String>, debug: Boolean, fieldBuild: Boolean): Boolean =
        !debug && !fieldBuild && installedPackage == packageName && signers == setOf(signerSha256)

    fun parseTag(tag: String): AppVersion? = when (this) {
        UPSTREAM -> AppVersion.parseTag(tag)
        // The suffix identifies the fork. Only X.Y.Z contributes to Android's versionCode.
        SHIRO -> SHIRO_TAG.matchEntire(tag)?.groupValues?.get(1)?.let(AppVersion::parseTag)
    }

    fun apkName(version: AppVersion, abi: String? = null) = when (this) {
        UPSTREAM -> if (abi == null) "CarLink-$version.apk" else "CarLink-$version-$abi.apk"
        SHIRO -> "CarLink-Shiro-$version-release.apk"
    }
    fun checksumName(version: AppVersion, abi: String? = null) = "${apkName(version, abi)}.sha256"

    companion object {
        /** Diagnostics also runs in local HUD builds. The self-updater still checks the exact package and signer. */
        val current: ReleaseRepo get() = forPackage(BuildConfig.APPLICATION_ID)

        fun forPackage(id: String): ReleaseRepo =
            if (id.removeSuffix(".hudtest") == SHIRO.packageName) SHIRO else UPSTREAM

        const val ACCEPT = "application/vnd.github+json"
        private val SHIRO_TAG = Regex("""(v[0-9.]+)-shiro\.[1-9][0-9]*""")
    }
}

/** A published release that carries an installable APK and its checksum. */
data class ReleaseInfo(
    val tag: String,
    val version: AppVersion,
    val title: String,
    /** The release notes (Markdown as written on GitHub). */
    val notes: String,
    val apkUrl: String,
    /** The APK's size in bytes, or 0 when GitHub did not say. */
    val apkSize: Long,
    /** The APK's `.sha256` asset, read only when GitHub gave no [sha256]; null when there is none. */
    val checksumUrl: String?,
    /** The APK's SHA-256 (lowercase hex) as GitHub computed it at the upload, or null when it did not say. */
    val sha256: String? = null,
)

/** The result of reading GitHub's "latest release" answer. */
sealed interface ParsedRelease {
    data class Usable(val release: ReleaseInfo) : ParsedRelease
    data class Unusable(val reason: Reason) : ParsedRelease

    enum class Reason { NOT_JSON, DRAFT, PRERELEASE, MALFORMED_TAG, NO_APK, NO_CHECKSUM }
}

/**
 * Parses `GET /repos/{owner}/{repo}/releases/latest`. That endpoint already skips drafts and
 * pre-releases; they are rejected here as well. The tag, APK name and checksum must match
 * the selected repository, and both assets must come from that exact GitHub release.
 * Upstream can also use the APK digest supplied by GitHub. Shiro requires its checksum file.
 *
 * [abis] is the device's `Build.SUPPORTED_ABIS`, preferred first: when the primary ABI has an
 * APK (`CarLink-X.Y.Z-<abi>.apk`) with a checksum of its own, it is taken instead of the
 * universal one (smaller download); releases up to 1.0.18 have only the universal one.
 */
object ReleaseParser {
    fun parse(json: String, abis: List<String> = emptyList(), repo: ReleaseRepo = ReleaseRepo.UPSTREAM): ParsedRelease {
        val release = try { JSONObject(json) } catch (_: JSONException) {
            return ParsedRelease.Unusable(ParsedRelease.Reason.NOT_JSON)
        }
        return parse(release, allowPrerelease = false, abis, repo)
    }

    /**
     * The Beta channel: the highest usable version in `GET /repos/{owner}/{repo}/releases` (a
     * JSON array), pre-releases included; drafts never. A pre-release uses the same tag format and
     * assets as a release, so it is verified exactly the same way. [ParsedRelease.Unusable] when none is.
     */
    fun newest(json: String, abis: List<String> = emptyList(), repo: ReleaseRepo = ReleaseRepo.UPSTREAM): ParsedRelease {
        val list = try { JSONArray(json) } catch (_: JSONException) {
            return ParsedRelease.Unusable(ParsedRelease.Reason.NOT_JSON)
        }
        val parsed = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.map { parse(it, allowPrerelease = true, abis, repo) }
        return parsed.filterIsInstance<ParsedRelease.Usable>().maxByOrNull { it.release.version }
            ?: parsed.firstOrNull() ?: ParsedRelease.Unusable(ParsedRelease.Reason.NO_APK)
    }

    private fun parse(release: JSONObject, allowPrerelease: Boolean, abis: List<String>, repo: ReleaseRepo): ParsedRelease {
        if (release.optBoolean("draft")) return ParsedRelease.Unusable(ParsedRelease.Reason.DRAFT)
        if (!allowPrerelease && release.optBoolean("prerelease")) return ParsedRelease.Unusable(ParsedRelease.Reason.PRERELEASE)
        val tag = release.optString("tag_name").trim()
        val version = repo.parseTag(tag) ?: return ParsedRelease.Unusable(ParsedRelease.Reason.MALFORMED_TAG)
        val assets = release.optJSONArray("assets")
        val found = HashMap<String, Asset>()
        for (i in 0 until (assets?.length() ?: 0)) {
            val asset = assets!!.optJSONObject(i) ?: continue
            val url = asset.optString("browser_download_url")
            val name = asset.optString("name")
            if (url != "${repo.downloadPrefix}$tag/$name") continue
            val digest = if (repo == ReleaseRepo.UPSTREAM) parseDigest(asset.optString("digest")) else null
            found[name] = Asset(url, asset.optLong("size", 0L), digest)
        }
        // Only the primary ABI: a later one could move an x86_64 unit off translated arm64, or an
        // arm64 unit to 32-bit. Its APK only with its own checksum, never the universal one's.
        val abi = abis.firstOrNull()?.takeIf {
            val own = found[repo.apkName(version, it)]
            own != null && (own.sha256 != null || repo.checksumName(version, it) in found)
        }
        val apk = found[repo.apkName(version, abi)] ?: return ParsedRelease.Unusable(ParsedRelease.Reason.NO_APK)
        val checksumUrl = found[repo.checksumName(version, abi)]?.url
        if (apk.sha256 == null && checksumUrl == null) return ParsedRelease.Unusable(ParsedRelease.Reason.NO_CHECKSUM)
        return ParsedRelease.Usable(ReleaseInfo(
            tag = tag,
            version = version,
            title = release.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: "CarLink $version",
            notes = release.optString("body").takeIf { it != "null" }.orEmpty(),
            apkUrl = apk.url,
            apkSize = apk.size.coerceAtLeast(0L),
            checksumUrl = checksumUrl,
            sha256 = apk.sha256,
        ))
    }

    private class Asset(val url: String, val size: Long, val sha256: String?)

    /** The hex SHA-256 from an asset's `digest` (`sha256:<hex>`); null for none or another algorithm. */
    private fun parseDigest(digest: String): String? =
        digest.trim().lowercase().takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.takeIf { it.matches(HEX_SHA256) }

    /**
     * The hex SHA-256 from a `.sha256` file: the bare digest, or `sha256sum` output
     * (`<digest>  CarLink-X.Y.Z.apk`). Null when the file holds anything else.
     */
    fun parseChecksum(text: String): String? =
        text.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()?.takeIf { it.matches(HEX_SHA256) }

    private val HEX_SHA256 = Regex("[0-9a-f]{64}")
}

/**
 * Release notes as plain text for the update dialog: Markdown marks removed, lists as bullets.
 * Only the part before a line that is exactly [MORE_MARKER] is shown, so the release page can
 * carry install steps, screenshots and checksums below it. A leading "What's new" heading is
 * dropped: the dialog already labels the notes with it.
 */
object ReleaseNotes {
    const val MORE_MARKER = "<!-- more -->"
    private val LEADING_HEADING = Regex("""^\s{0,3}#{1,6}\s+What['’]s new\s*$""", RegexOption.IGNORE_CASE)

    fun plain(markdown: String, maxChars: Int = 4_000): String {
        val all = markdown.replace("\r\n", "\n").lines()
        val cut = all.indexOfFirst { it.trim() == MORE_MARKER }
        val kept = (if (cut < 0) all else all.take(cut)).toMutableList()
        val first = kept.indexOfFirst { it.isNotBlank() }
        if (first >= 0 && LEADING_HEADING.matches(kept[first])) kept.removeAt(first)
        val lines = kept.map { raw ->
            var line = raw.trimEnd()
            line = line.replace(Regex("""^\s{0,3}#{1,6}\s+"""), "")
            line = line.replace(Regex("""^(\s*)[-*+]\s+"""), "$1• ")
            line = line.replace(Regex("""\*\*(.+?)\*\*"""), "$1").replace(Regex("""__(.+?)__"""), "$1")
            line = line.replace(Regex("""`([^`]*)`"""), "$1")
            line = line.replace(Regex("""!?\[([^\]]*)]\([^)]*\)"""), "$1")
            line
        }
        // No more than one blank line in a row, none at the ends.
        val text = lines.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
        return if (text.length <= maxChars) text else text.take(maxChars).trimEnd() + "…"
    }
}

package com.carlink.app.update

import java.io.File
import java.security.MessageDigest

/** Public signing certificate fingerprints. Each [ReleaseRepo] accepts only its own key. */
object ReleaseKey {
    /** SHA-256 of the release certificate (`apksigner verify --print-certs`, scripts/release.sh). */
    const val CERT_SHA256 = "03:74:68:CA:5B:EB:70:EA:5F:68:54:33:29:B0:33:68:24:7D:FB:39:3D:3F:62:6A:6B:47:2D:10:E5:65:7D:21"
    const val SHIRO_CERT_SHA256 = "35:6C:AD:F0:8D:D0:AA:A3:AC:00:5E:F6:EF:B8:4C:D8:40:25:A0:5D:BC:7F:66:F7:13:C3:C8:D9:48:29:7D:AF"

    /** Lower-case hex without separators, so `03:74:…` and `0374…` compare equal. */
    fun normalize(fingerprint: String): String = fingerprint.filter { it.isLetterOrDigit() }.lowercase()
}

/** Hex SHA-256 of a file. */
fun interface Sha256Digest {
    fun sha256Hex(file: File): String
}

object JavaSha256 : Sha256Digest {
    override fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/** What Android reads from an APK file: its package, versionCode and current signers. */
data class ApkFacts(
    val packageName: String,
    val versionCode: Long,
    /** SHA-256 of each current signing certificate, normalized by [ReleaseKey.normalize]. */
    val signerSha256: Set<String>,
)

/** Reads [ApkFacts] from an APK file; null when it is not a readable APK. */
fun interface ApkInspector {
    fun inspect(file: File): ApkFacts?
}

/** Why a downloaded APK was refused. */
enum class VerifyFailure { CHECKSUM_MISMATCH, UNREADABLE, WRONG_PACKAGE, NOT_NEWER, WRONG_SIGNER }

/**
 * The three checks before an update is installed, all of which must pass:
 * (a) the file's SHA-256 equals the one GitHub gives for the asset, else the release's `.sha256` asset;
 * (b) the APK matches [repo]'s package with a versionCode above [installedVersionCode];
 * (c) its only current signer is the pinned release key for [repo].
 */
class UpdateVerifier(
    private val digest: Sha256Digest,
    private val inspector: ApkInspector,
    private val repo: ReleaseRepo,
    private val installedVersionCode: Long,
) {
    /** Null when [file] passed every check. */
    fun verify(file: File, expectedSha256: String): VerifyFailure? {
        if (!file.isFile) return VerifyFailure.UNREADABLE
        val actual = runCatching { digest.sha256Hex(file) }.getOrNull() ?: return VerifyFailure.UNREADABLE
        if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) return VerifyFailure.CHECKSUM_MISMATCH
        val facts = runCatching { inspector.inspect(file) }.getOrNull() ?: return VerifyFailure.UNREADABLE
        if (facts.packageName != repo.packageName) return VerifyFailure.WRONG_PACKAGE
        if (facts.versionCode <= installedVersionCode) return VerifyFailure.NOT_NEWER
        if (facts.signerSha256 != setOf(repo.signerSha256)) return VerifyFailure.WRONG_SIGNER
        return null
    }
}

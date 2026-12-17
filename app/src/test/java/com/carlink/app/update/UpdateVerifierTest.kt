package com.carlink.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateVerifierTest {
    @get:Rule val temp = TemporaryFolder()

    private val pin = ReleaseRepo.UPSTREAM.signerSha256
    private val good = ApkFacts(ReleaseRepo.UPSTREAM.packageName, 10100L, setOf(pin))

    private fun apk(bytes: String = "apk bytes") = temp.newFile().apply { writeText(bytes) }
    private fun verifier(facts: ApkFacts?, installed: Long = 10000L) =
        UpdateVerifier(JavaSha256, { facts }, ReleaseRepo.UPSTREAM, installed)

    @Test fun sha256OfAKnownInput() {
        // printf 'abc' | sha256sum
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            JavaSha256.sha256Hex(temp.newFile().apply { writeText("abc") }))
    }

    @Test fun pinnedFingerprintNormalizes() {
        assertEquals(64, pin.length)
        assertEquals("037468ca5beb70ea5f68543329b03368247dfb393d3f626a6b472d10e5657d21", pin)
        assertEquals(pin, ReleaseKey.normalize("03 74 68 ca 5b eb 70 ea 5f 68 54 33 29 b0 33 68 24 7d fb 39 3d 3f 62 6a 6b 47 2d 10 e5 65 7d 21"))
    }

    @Test fun passesWhenAllThreeChecksPass() {
        val file = apk()
        assertNull(verifier(good).verify(file, JavaSha256.sha256Hex(file).uppercase()))
    }

    @Test fun onlyTheSignedShiroReleaseCanCheckShiroUpdates() {
        val repo = ReleaseRepo.SHIRO
        val shiro = "com.carlink.shiro"
        val signers = setOf("356cadf08dd0aaa3ac005ef6efb84cd84025a05dbc7f66f713c3c8d948297daf")
        assertTrue(repo.supports(shiro, signers, debug = false, fieldBuild = false))
        assertFalse(repo.supports(shiro, signers, debug = true, fieldBuild = false))
        assertFalse(repo.supports(shiro, signers, debug = false, fieldBuild = true))
        assertFalse(repo.supports("$shiro.hudtest", signers, false, false))
        assertFalse(repo.supports("com.carlink.app", signers, false, false))
        assertFalse(repo.supports(shiro, setOf(pin), false, false))
        assertFalse(repo.supports(shiro, signers + pin, false, false))
        assertFalse(ReleaseRepo.UPSTREAM.supports(shiro, signers, false, false))
        assertTrue(ReleaseRepo.UPSTREAM.supports("com.carlink.app", setOf(pin), false, false))
    }

    @Test fun shiroVerifiesItsOwnPackageVersionChecksumAndOnlyItsOwnCertificate() {
        val file = apk()
        val sha = JavaSha256.sha256Hex(file)
        val repo = ReleaseRepo.SHIRO
        val update = ApkFacts("com.carlink.shiro", 10019L, setOf(repo.signerSha256))
        fun verify(facts: ApkFacts, checksum: String = sha) =
            UpdateVerifier(JavaSha256, { facts }, repo, 10018L).verify(file, checksum)
        assertNull(verify(update))
        assertEquals(VerifyFailure.WRONG_PACKAGE, verify(good))
        assertEquals(VerifyFailure.WRONG_SIGNER, verify(update.copy(signerSha256 = setOf(pin))))
        assertEquals(VerifyFailure.WRONG_SIGNER, verify(update.copy(signerSha256 = setOf(repo.signerSha256, pin))))
        assertEquals(VerifyFailure.NOT_NEWER, verify(update.copy(versionCode = 10018L)))
        assertEquals(VerifyFailure.CHECKSUM_MISMATCH, verify(update, "0".repeat(64)))
    }

    @Test fun checksumMismatch() {
        val file = apk()
        assertEquals(VerifyFailure.CHECKSUM_MISMATCH, verifier(good).verify(file, "0".repeat(64)))
    }

    @Test fun unreadableApk() {
        val file = apk()
        assertEquals(VerifyFailure.UNREADABLE, verifier(null).verify(file, JavaSha256.sha256Hex(file)))
        assertEquals(VerifyFailure.UNREADABLE, verifier(good).verify(java.io.File(temp.root, "missing.apk"), "0".repeat(64)))
    }

    @Test fun wrongPackage() {
        val file = apk()
        assertEquals(VerifyFailure.WRONG_PACKAGE,
            verifier(good.copy(packageName = "com.carlink.app.hudtest")).verify(file, JavaSha256.sha256Hex(file)))
    }

    @Test fun notNewer() {
        val file = apk()
        val sha = JavaSha256.sha256Hex(file)
        assertEquals(VerifyFailure.NOT_NEWER, verifier(good.copy(versionCode = 10000L)).verify(file, sha))
        assertEquals(VerifyFailure.NOT_NEWER, verifier(good.copy(versionCode = 9999L)).verify(file, sha))
    }

    @Test fun wrongOrExtraSigner() {
        val file = apk()
        val sha = JavaSha256.sha256Hex(file)
        val other = "f".repeat(64)
        assertEquals(VerifyFailure.WRONG_SIGNER, verifier(good.copy(signerSha256 = setOf(other))).verify(file, sha))
        assertEquals(VerifyFailure.WRONG_SIGNER, verifier(good.copy(signerSha256 = setOf(pin, other))).verify(file, sha))
        assertEquals(VerifyFailure.WRONG_SIGNER, verifier(good.copy(signerSha256 = emptySet())).verify(file, sha))
    }

    @Test fun inspectorThatThrowsIsUnreadable() {
        val file = apk()
        val verifier = UpdateVerifier(JavaSha256, { error("broken zip") }, ReleaseRepo.UPSTREAM, 10000L)
        assertEquals(VerifyFailure.UNREADABLE, verifier.verify(file, JavaSha256.sha256Hex(file)))
    }
}

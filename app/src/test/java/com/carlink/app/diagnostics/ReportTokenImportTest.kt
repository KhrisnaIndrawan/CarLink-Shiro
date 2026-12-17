package com.carlink.app.diagnostics

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class ReportTokenImportTest {
    private val token = "github_pat_" + "c".repeat(80)

    @Test fun onlyOneFineGrainedTokenIsAccepted() {
        val valid = "\uFEFF \t$token\r\n"
        assertEquals(token, ReportTokenImport.read(valid.byteInputStream())?.token)
        assertEquals(token, ReportTokenImport.fromClip(ClipData.newPlainText("", valid))?.token)
        for (value in listOf("", "ghp_" + "x".repeat(35), "ghu_" + "x".repeat(36), "Authorization: $token",
            "$token\n$token", "$token\u0000", "$token\nheader: a", "https://other.invalid/$token", token.padEnd(513))) {
            assertNull(ReportTokenImport.read(value.byteInputStream()))
            assertNull(ReportTokenImport.fromClip(ClipData.newPlainText("", value)))
        }
    }

    @Test fun documentReaderHandlesShortChunksAndStopsAtTheLimit() {
        val small = object : ByteArrayInputStream(token.padEnd(512).toByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(3, len))
        }
        assertEquals(token, ReportTokenImport.read(small)?.token)
        val large = ByteArrayInputStream(ByteArray(1_000_000))
        assertNull(ReportTokenImport.read(large))
        assertEquals(1_000_000 - 513, large.available())
        assertNull(ReportTokenImport.read(object : InputStream() {
            override fun read(): Int = error("Unexpected single byte read")
            override fun read(b: ByteArray, off: Int, len: Int) = 0
        }))
    }

    @Test fun noFileNetworkOrClipboardLinksAndNoMultipleItems() {
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        for (link in listOf("file:///data/system/private.txt", "https://other.invalid/", "content:///no-owner")) {
            assertNull(ReportTokenImport.document(resolver, Uri.parse(link)))
        }
        assertNull(ReportTokenImport.fromClip(null))
        assertNull(ReportTokenImport.fromClip(ClipData.newRawUri("", Uri.parse("content://other/secret"))))
        assertNull(ReportTokenImport.fromClip(ClipData.newIntent("", Intent(Intent.ACTION_VIEW))))
        assertNull(ReportTokenImport.fromClip(ClipData.newPlainText("", token).apply { addItem(ClipData.Item(token)) }))
    }
}

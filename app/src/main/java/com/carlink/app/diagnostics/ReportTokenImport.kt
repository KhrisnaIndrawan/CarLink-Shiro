package com.carlink.app.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.OperationCanceledException
import java.io.IOException
import java.io.InputStream

/** User-initiated fallback for an existing fine-grained token. Never dereference clipboard URIs. */
internal object ReportTokenImport {
    private const val MAX_BYTES = 512

    fun clipboard(context: Context): ReportCredential? = try {
        fromClip(context.getSystemService(ClipboardManager::class.java)?.primaryClip)
    } catch (_: SecurityException) {
        null
    }

    fun fromClip(clip: ClipData?): ReportCredential? {
        if (clip == null || clip.itemCount != 1) return null
        val item = clip.getItemAt(0)
        if (item.uri != null || item.intent != null) return null
        val text = item.text?.takeIf { it.length <= MAX_BYTES } ?: return null
        return parse(text.toString())
    }

    fun document(resolver: ContentResolver, uri: Uri): ReportCredential? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank()) return null
        return try {
            resolver.openInputStream(uri)?.use(::read)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: OperationCanceledException) {
            null
        }
    }

    fun read(input: InputStream): ReportCredential? {
        val bytes = ByteArray(MAX_BYTES + 1)
        try {
            var count = 0
            while (count < bytes.size) {
                val n = input.read(bytes, count, bytes.size - count)
                if (n < 0) return parse(String(bytes, 0, count, Charsets.UTF_8))
                if (n == 0) return null
                count += n
            }
            return null
        } finally {
            bytes.fill(0)
        }
    }

    private fun parse(text: String) =
        ReportCredential.personal(text.removePrefix("\uFEFF").trim(' ', '\t', '\r', '\n'))
}

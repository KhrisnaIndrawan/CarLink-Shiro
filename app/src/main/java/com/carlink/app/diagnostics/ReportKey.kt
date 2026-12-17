package com.carlink.app.diagnostics

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One device-local key. A head unit without a working Keystore can still use reviewed reports. */
internal object ReportKey {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "carlink.shiro.issues.v1"
    private const val CIPHER = "AES/GCM/NoPadding"

    private fun store() = KeyStore.getInstance(STORE).apply { load(null) }

    fun seal(token: String): String? = secure {
        val key = store().getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance("AES", STORE).run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." + Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    fun open(sealed: String): String? = secure {
        val key = store().getKey(ALIAS, null) as? SecretKey ?: return@secure null
        val iv = Base64.decode(sealed.substringBefore('.'), Base64.NO_WRAP)
        val encrypted = Base64.decode(sealed.substringAfter('.'), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    fun forget() = secure { store().deleteEntry(ALIAS) }

    private inline fun <T> secure(action: () -> T): T? = try {
        action()
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: IOException) {
        null
    } catch (_: ProviderException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

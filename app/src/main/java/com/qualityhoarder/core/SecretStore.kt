package com.qualityhoarder.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

enum class SecretKey { BOT_TOKEN, OPENROUTER_KEY, INSTAGRAM_COOKIES }

interface SecretStore {
    fun get(key: SecretKey): String?
    fun put(key: SecretKey, value: String?)
}

class KeystoreSecretStore(context: Context) : SecretStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(ALIAS, Context.MODE_PRIVATE)

    @Synchronized
    override fun get(key: SecretKey): String? {
        val iv = prefs.getString("${key.name}.iv", null) ?: return null
        val data = prefs.getString("${key.name}.ct", null) ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    @Synchronized
    override fun put(key: SecretKey, value: String?) {
        if (value == null) {
            prefs.edit().remove("${key.name}.iv").remove("${key.name}.ct").apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString("${key.name}.iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("${key.name}.ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            .apply()
    }

    private fun secretKey(): javax.crypto.SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? javax.crypto.SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private companion object {
        const val ALIAS = "qh_secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

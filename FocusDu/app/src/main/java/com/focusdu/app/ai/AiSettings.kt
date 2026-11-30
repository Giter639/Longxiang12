package com.focusdu.app.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the DeepSeek API key in app-private preferences, encrypted with an Android Keystore key.
 * The key is never written to source, build artifacts, logs, or visible UI.
 */
class AiSettings(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun snapshot(): AiSettingsSnapshot = AiSettingsSnapshot(
        configured = prefs.contains(KEY_CIPHERTEXT),
        model = prefs.getString(KEY_MODEL, DEFAULT_MODEL).orEmpty().ifBlank { DEFAULT_MODEL },
        endpoint = prefs.getString(KEY_ENDPOINT, AiEndpoint.DEFAULT)
            .orEmpty()
            .ifBlank { AiEndpoint.DEFAULT },
    )

    fun apiKey(): String? {
        val encoded = prefs.getString(KEY_CIPHERTEXT, null) ?: return null
        return runCatching { decrypt(encoded) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** A null apiKey keeps the existing encrypted key; a blank string clears it. */
    fun saveConfig(apiKey: String?, model: String, endpoint: String) {
        val normalizedEndpoint = AiEndpoint.normalize(endpoint)
        val editor = prefs.edit()
            .putString(KEY_MODEL, model.trim().ifBlank { DEFAULT_MODEL })
            .putString(KEY_ENDPOINT, normalizedEndpoint)
        if (apiKey != null) {
            if (apiKey.isBlank()) {
                editor.remove(KEY_CIPHERTEXT)
            } else {
                editor.putString(KEY_CIPHERTEXT, encrypt(apiKey.trim()))
            }
        }
        editor.apply()
    }

    fun clearApiKey() {
        prefs.edit().remove(KEY_CIPHERTEXT).apply()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val payload = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        require(payload.size > GCM_TAG_BITS / 8)
        val iv = payload.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = payload.copyOfRange(GCM_IV_BYTES, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateSecretKey(),
            GCMParameterSpec(GCM_TAG_BITS, iv),
        )
        return cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        const val DEFAULT_MODEL = "deepseek-chat"
        private const val PREFS_NAME = "focusdu_ai"
        private const val KEY_CIPHERTEXT = "deepseek_api_key_v1"
        private const val KEY_MODEL = "deepseek_model"
        private const val KEY_ENDPOINT = "deepseek_endpoint"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "focusdu_deepseek_api_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}

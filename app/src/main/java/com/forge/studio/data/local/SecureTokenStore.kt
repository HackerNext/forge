package com.forge.studio.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.forge.studio.domain.model.AiConfig
import com.forge.studio.domain.model.GitHubConfig
import com.forge.studio.domain.model.LlmProvider
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureTokenStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun loadAiConfig(): AiConfig {
        val raw = decryptString(prefs.getString(KEY_AI_CONFIG, null))
        if (raw.isNullOrBlank()) return AiConfig()
        return runCatching { json.decodeFromString<AiConfig>(raw) }.getOrElse { AiConfig() }
    }

    fun saveAiConfig(config: AiConfig) {
        val encoded = json.encodeToString(config)
        val encrypted = encryptString(encoded)
        prefs.edit().putString(KEY_AI_CONFIG, encrypted).apply()
    }

    fun loadGitHubConfig(): GitHubConfig {
        val raw = decryptString(prefs.getString(KEY_GITHUB_CONFIG, null))
        if (raw.isNullOrBlank()) return GitHubConfig()
        return runCatching { json.decodeFromString<GitHubConfig>(raw) }.getOrElse { GitHubConfig() }
    }

    fun saveGitHubConfig(config: GitHubConfig) {
        val encoded = json.encodeToString(config)
        val encrypted = encryptString(encoded)
        prefs.edit().putString(KEY_GITHUB_CONFIG, encrypted).apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encryptString(plainText: String): String {
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val b64 = Base64.getEncoder()
            "${b64.encodeToString(iv)}:${b64.encodeToString(ciphertext)}"
        }.getOrElse {
            // Fallback encoding if keystore unavailable on unusual devices/emulators
            "PLAIN:${Base64.getEncoder().encodeToString(plainText.toByteArray(Charsets.UTF_8))}"
        }
    }

    private fun decryptString(payload: String?): String? {
        if (payload.isNullOrBlank()) return null
        if (payload.startsWith("PLAIN:")) {
            val raw = payload.removePrefix("PLAIN:")
            return runCatching {
                String(Base64.getDecoder().decode(raw), Charsets.UTF_8)
            }.getOrNull()
        }
        val parts = payload.split(":")
        if (parts.size != 2) return null
        return runCatching {
            val decoder = Base64.getDecoder()
            val iv = decoder.decode(parts[0])
            val ciphertext = decoder.decode(parts[1])
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private const val PREFS_NAME = "forge_secure_prefs"
        private const val KEY_AI_CONFIG = "encrypted_ai_config"
        private const val KEY_GITHUB_CONFIG = "encrypted_github_config"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "forge_studio_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

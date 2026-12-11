package com.forge.studio.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.forge.studio.data.remote.llm.GeminiLlmClient
import com.forge.studio.domain.model.AiConfig
import com.forge.studio.domain.model.CloudEngineSettings
import com.forge.studio.domain.model.LearnedRule
import com.forge.studio.domain.model.LlmProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.forgeDataStore: DataStore<Preferences> by preferencesDataStore(name = "forge_engine_datastore")

class SettingsDataStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val engineSettingsFlow: Flow<CloudEngineSettings> = context.forgeDataStore.data.map { prefs ->
        val decrypted = decryptString(prefs[KEY_ENGINE_SETTINGS])
        if (decrypted.isNullOrBlank()) CloudEngineSettings()
        else runCatching { json.decodeFromString<CloudEngineSettings>(decrypted) }
            .getOrElse { CloudEngineSettings() }
    }

    val aiConfigFlow: Flow<AiConfig> = context.forgeDataStore.data.map { prefs ->
        val decrypted = decryptString(prefs[KEY_AI_CONFIG])
        if (decrypted.isNullOrBlank()) {
            AiConfig()
        } else {
            val loaded = runCatching { json.decodeFromString<AiConfig>(decrypted) }
                .getOrElse { AiConfig() }
            if (loaded.provider == LlmProvider.GEMINI) {
                loaded.copy(model = GeminiLlmClient.normalizeModelId(loaded.model))
            } else {
                loaded
            }
        }
    }

    val learnedRulesFlow: Flow<List<LearnedRule>> = context.forgeDataStore.data.map { prefs ->
        val raw = prefs[KEY_LEARNED_RULES]
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { json.decodeFromString<List<LearnedRule>>(raw) }.getOrDefault(emptyList())
    }

    val hasGeminiApiKeyFlow: Flow<Boolean> = combine(engineSettingsFlow, aiConfigFlow) { engine, ai ->
        engine.geminiApiKey.isNotBlank() || ai.geminiApiKey.isNotBlank()
    }.distinctUntilChanged()

    suspend fun loadEngineSettings(): CloudEngineSettings = engineSettingsFlow.first()

    suspend fun saveEngineSettings(settings: CloudEngineSettings) {
        val encoded = encryptString(json.encodeToString(settings))
        context.forgeDataStore.edit { prefs ->
            prefs[KEY_ENGINE_SETTINGS] = encoded
        }
    }

    suspend fun loadAiConfig(): AiConfig = aiConfigFlow.first()

    suspend fun saveAiConfig(config: AiConfig) {
        val encoded = encryptString(json.encodeToString(config))
        context.forgeDataStore.edit { prefs ->
            prefs[KEY_AI_CONFIG] = encoded
        }
    }

    suspend fun loadLearnedRules(): List<LearnedRule> = learnedRulesFlow.first()

    suspend fun saveLearnedRules(rules: List<LearnedRule>) {
        val encoded = json.encodeToString(rules)
        context.forgeDataStore.edit { prefs ->
            prefs[KEY_LEARNED_RULES] = encoded
        }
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
        private val KEY_ENGINE_SETTINGS = stringPreferencesKey("encrypted_engine_settings")
        private val KEY_AI_CONFIG = stringPreferencesKey("encrypted_ai_config")
        private val KEY_LEARNED_RULES = stringPreferencesKey("learned_rules_json")
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "forge_studio_aes_key_v2"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

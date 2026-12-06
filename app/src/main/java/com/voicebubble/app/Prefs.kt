package com.voicebubble.app

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 앱 설정. API 키는 안드로이드 키스토어로 암호화해서 저장한다. */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Groq API 키 (받아쓰기에 꼭 필요) */
    var apiKey: String
        get() = getSecret(K_API)
        set(value) = putSecret(K_API, value)

    /** Anthropic(Claude) API 키. 다듬기 엔진을 Claude로 골랐을 때만 쓴다. */
    var claudeKey: String
        get() = getSecret(K_CLAUDE)
        set(value) = putSecret(K_CLAUDE, value)

    /** 단어장 원문. 읽을 때는 Glossary.parse(terms). */
    var terms: String
        get() = sp.getString(K_TERMS, "").orEmpty()
        set(value) = sp.edit().putString(K_TERMS, value).apply()

    /** 말하는 언어: LANG_AUTO / LANG_KO / LANG_EN */
    var sttLang: String
        get() = sp.getString(K_LANG, null)?.takeIf { it in LANGS } ?: LANG_KO
        set(value) = sp.edit().putString(K_LANG, value).apply()

    /** AI로 다듬기. 끄면 단어장 바꾸기와 군말 빼기만 한다. */
    var refineOn: Boolean
        get() = sp.getBoolean(K_REFINE, true)
        set(value) = sp.edit().putBoolean(K_REFINE, value).apply()

    /** 다듬기 엔진: ENGINE_GROQ / ENGINE_CLAUDE */
    var engine: String
        get() = if (sp.getString(K_ENGINE, null) == ENGINE_CLAUDE) ENGINE_CLAUDE else ENGINE_GROQ
        set(value) = sp.edit().putString(K_ENGINE, value).apply()

    /** 내 분야. 처음에는 '법률'. 비워 두면 분야 없이 다듬는다. */
    var field: String
        get() = sp.getString(K_FIELD, null) ?: DEFAULT_FIELD
        set(value) = sp.edit().putString(K_FIELD, value.trim()).apply()

    /** 사용자가 적은 다듬기 규칙. 비어 있으면 기본 규칙(Prompts.DEFAULT_RULES). */
    var customRules: String
        get() = sp.getString(K_RULES, "").orEmpty()
        set(value) = sp.edit().putString(K_RULES, value.trim()).apply()

    var sttModel: String
        get() = sp.getString(K_STT, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_STT_MODEL
        set(value) = sp.edit().putString(K_STT, value.trim()).apply()

    var llmModel: String
        get() = sp.getString(K_LLM, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_LLM_MODEL
        set(value) = sp.edit().putString(K_LLM, value.trim()).apply()

    var claudeModel: String
        get() = sp.getString(K_CLAUDE_MODEL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_CLAUDE_MODEL
        set(value) = sp.edit().putString(K_CLAUDE_MODEL, value.trim()).apply()

    /** 버블 크기: SIZE_SMALL / SIZE_NORMAL / SIZE_LARGE */
    var bubbleSize: String
        get() = sp.getString(K_SIZE, null)?.takeIf { it in SIZES } ?: SIZE_NORMAL
        set(value) = sp.edit().putString(K_SIZE, value).apply()

    /** 버블 지름(dp) */
    val bubbleDp: Int
        get() = when (bubbleSize) {
            SIZE_SMALL -> 60
            SIZE_LARGE -> 96
            else -> 76
        }

    var bubbleX: Int
        get() = sp.getInt(K_X, -1)
        set(value) = sp.edit().putInt(K_X, value).apply()

    var bubbleY: Int
        get() = sp.getInt(K_Y, -1)
        set(value) = sp.edit().putInt(K_Y, value).apply()

    /** 사용자가 버블을 켜 둔 상태인지. 폰을 다시 켠 뒤 앱을 열면 자동으로 다시 켜기 위해 쓴다. */
    var bubbleWanted: Boolean
        get() = sp.getBoolean(K_WANTED, false)
        set(value) = sp.edit().putBoolean(K_WANTED, value).apply()

    fun wasAsked(permission: String): Boolean = sp.getBoolean("asked_$permission", false)

    fun markAsked(permission: String) = sp.edit().putBoolean("asked_$permission", true).apply()

    private fun getSecret(key: String): String {
        val stored = sp.getString(key, null) ?: return ""
        return if (stored.startsWith(PLAIN)) stored.removePrefix(PLAIN) else KeyCipher.decrypt(stored).orEmpty()
    }

    private fun putSecret(key: String, value: String) {
        val v = value.trim()
        val editor = sp.edit()
        if (v.isEmpty()) {
            editor.remove(key)
        } else {
            // 키스토어가 고장 난 일부 폰에서는 암호화 없이 앱 전용 저장소에만 둔다
            val sealed = runCatching { KeyCipher.encrypt(v) }.getOrElse { PLAIN + v }
            editor.putString(key, sealed)
        }
        editor.apply()
    }

    companion object {
        const val DEFAULT_STT_MODEL = "whisper-large-v3"
        const val DEFAULT_LLM_MODEL = "openai/gpt-oss-120b"
        const val DEFAULT_CLAUDE_MODEL = "claude-haiku-5-5"
        const val DEFAULT_FIELD = "법률"

        const val LANG_AUTO = "auto"
        const val LANG_KO = "ko"
        const val LANG_EN = "en"
        private val LANGS = setOf(LANG_AUTO, LANG_KO, LANG_EN)

        const val ENGINE_GROQ = "groq"
        const val ENGINE_CLAUDE = "claude"

        const val SIZE_SMALL = "small"
        const val SIZE_NORMAL = "normal"
        const val SIZE_LARGE = "large"
        private val SIZES = setOf(SIZE_SMALL, SIZE_NORMAL, SIZE_LARGE)

        private const val K_API = "api_key_enc"
        private const val K_CLAUDE = "claude_key_enc"
        private const val PLAIN = "plain:"
        private const val K_TERMS = "terms"
        private const val K_LANG = "stt_lang"
        private const val K_REFINE = "refine_on"
        private const val K_ENGINE = "engine"
        private const val K_FIELD = "field"
        private const val K_RULES = "custom_rules"
        private const val K_STT = "stt_model"
        private const val K_LLM = "llm_model"
        private const val K_CLAUDE_MODEL = "claude_model"
        private const val K_SIZE = "bubble_size"
        private const val K_X = "bubble_x"
        private const val K_Y = "bubble_y"
        private const val K_WANTED = "bubble_wanted"
    }
}

/** 키스토어 안에 만든 AES 키로 API 키를 암호화한다. 키 자체는 폰 밖으로 나가지 않는다. */
private object KeyCipher {
    private const val ALIAS = "voicebubble_api_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val sealed = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    fun decrypt(stored: String): String? = try {
        val all = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, all, 0, IV_BYTES))
        String(cipher.doFinal(all, IV_BYTES, all.size - IV_BYTES), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }
}

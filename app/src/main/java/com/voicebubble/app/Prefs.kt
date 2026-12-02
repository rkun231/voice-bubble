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

    var apiKey: String
        get() {
            val stored = sp.getString(K_API, null) ?: return ""
            return if (stored.startsWith(PLAIN)) stored.removePrefix(PLAIN) else KeyCipher.decrypt(stored).orEmpty()
        }
        set(value) {
            val v = value.trim()
            val editor = sp.edit()
            if (v.isEmpty()) {
                editor.remove(K_API)
            } else {
                // 키스토어가 고장 난 일부 폰에서는 암호화 없이 앱 전용 저장소에만 둔다
                val sealed = runCatching { KeyCipher.encrypt(v) }.getOrElse { PLAIN + v }
                editor.putString(K_API, sealed)
            }
            editor.apply()
        }

    var terms: String
        get() = sp.getString(K_TERMS, "").orEmpty()
        set(value) = sp.edit().putString(K_TERMS, value).apply()

    /** 한 줄에 하나씩 적은 용어 (빈 줄·중복 제거, 적은 순서 유지) */
    val termList: List<String>
        get() = terms.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    var sttModel: String
        get() = sp.getString(K_STT, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_STT_MODEL
        set(value) = sp.edit().putString(K_STT, value.trim()).apply()

    var llmModel: String
        get() = sp.getString(K_LLM, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_LLM_MODEL
        set(value) = sp.edit().putString(K_LLM, value.trim()).apply()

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

    companion object {
        const val DEFAULT_STT_MODEL = "whisper-large-v3"
        const val DEFAULT_LLM_MODEL = "openai/gpt-oss-120b"

        private const val K_API = "api_key_enc"
        private const val PLAIN = "plain:"
        private const val K_TERMS = "terms"
        private const val K_STT = "stt_model"
        private const val K_LLM = "llm_model"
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

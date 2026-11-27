package com.example.bridge

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.widget.model.CurrencyUnit
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the Daraei auth token encrypted with an AES-256-GCM key held inside the Android Keystore,
 * alongside display preferences (Toman/Rial and Privacy mode) needed by native widgets.
 */
class SecureTokenStore(
    context: Context,
    private val keyProvider: () -> SecretKey = ::getOrCreateAndroidKeyStoreKey,
) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_FILE,
        Context.MODE_PRIVATE,
    )

    fun saveAuthToken(rawToken: String) {
        val trimmed = rawToken.trim()
        if (trimmed.isEmpty()) {
            clearAuthToken()
            return
        }
        val encrypted = encrypt(trimmed)
        prefs.edit().putString(KEY_ENCRYPTED_TOKEN, encrypted).apply()
    }

    fun getAuthToken(): String? {
        val encoded = prefs.getString(KEY_ENCRYPTED_TOKEN, null) ?: return null
        return runCatching { decrypt(encoded) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun hasAuthToken(): Boolean = !getAuthToken().isNullOrBlank()

    fun clearAuthToken() {
        prefs.edit().remove(KEY_ENCRYPTED_TOKEN).apply()
    }

    fun saveCurrencyUnit(unit: CurrencyUnit) {
        prefs.edit().putString(KEY_CURRENCY_UNIT, unit.name).apply()
    }

    fun getCurrencyUnit(): CurrencyUnit {
        val raw = prefs.getString(KEY_CURRENCY_UNIT, CurrencyUnit.TOMAN.name)
        return runCatching { CurrencyUnit.valueOf(raw ?: CurrencyUnit.TOMAN.name) }
            .getOrDefault(CurrencyUnit.TOMAN)
    }

    fun savePrivacyMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PRIVACY_MODE, enabled).apply()
    }

    fun isPrivacyModeEnabled(): Boolean = prefs.getBoolean(KEY_PRIVACY_MODE, false)

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(1 + iv.size + cipherBytes.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLength = combined[0].toInt() and 0xFF
        require(ivLength in 12..16 && combined.size > 1 + ivLength) { "Invalid encrypted payload" }
        val iv = combined.copyOfRange(1, 1 + ivLength)
        val cipherBytes = combined.copyOfRange(1 + ivLength, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    companion object {
        private const val PREFS_FILE = "daraei_secure_bridge_prefs"
        private const val KEY_ENCRYPTED_TOKEN = "encrypted_auth_token"
        private const val KEY_CURRENCY_UNIT = "currency_unit"
        private const val KEY_PRIVACY_MODE = "privacy_mode"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "daraei_auth_token_aes_gcm_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        private fun getOrCreateAndroidKeyStoreKey(): SecretKey {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEYSTORE,
            )
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            return keyGenerator.generateKey()
        }
    }
}

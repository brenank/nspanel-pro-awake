package dev.nspanel.backlightoff

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.text.Charsets

object PasswordStore {
    private const val TAG = "PasswordStore"
    private const val PREFS_FILE = "fully_sync_prefs"
    private const val KEY_PASSWORD = "rest_password"
    private const val KEY_ALIAS = "fully_sync_password_key"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val AES_MODE = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH = 12

    fun getPassword(context: Context): String? {
        return try {
            val prefs = preferences(context)
            val stored = prefs.getString(KEY_PASSWORD, null) ?: return null
            if (stored.isBlank()) return null
            decrypt(stored)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to read stored password", t)
            null
        }
    }

    fun setPassword(context: Context, password: String?) {
        try {
            val prefs = preferences(context)
            prefs.edit().apply {
                if (password.isNullOrBlank()) {
                    remove(KEY_PASSWORD)
                } else {
                    putString(KEY_PASSWORD, encrypt(password.trim()))
                }
            }.apply()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to persist password", t)
        }
    }

    private fun preferences(context: Context): SharedPreferences {
        val storageContext = storageContext(context)
        return storageContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
    }

    private fun storageContext(context: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.createDeviceProtectedStorageContext()?.let { deviceProtected ->
                deviceProtected.moveSharedPreferencesFrom(context, PREFS_FILE)
                return deviceProtected
            }
        }
        return context
    }

    private fun encrypt(value: String): String {
        return try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(AES_MODE)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val payload = ByteArray(iv.size + encrypted.size)
            System.arraycopy(iv, 0, payload, 0, iv.size)
            System.arraycopy(encrypted, 0, payload, iv.size, encrypted.size)
            Base64.encodeToString(payload, Base64.NO_WRAP)
        } catch (t: Throwable) {
            Log.w(TAG, "Falling back to plain-text password storage", t)
            value
        }
    }

    private fun decrypt(encoded: String): String? {
        return try {
            val key = getOrCreateKey()
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            if (payload.size <= GCM_IV_LENGTH) return null
            val iv = payload.copyOfRange(0, GCM_IV_LENGTH)
            val cipherText = payload.copyOfRange(GCM_IV_LENGTH, payload.size)
            val cipher = Cipher.getInstance(AES_MODE)
            val spec = GCMParameterSpec(128, iv)
            cipher.init(Cipher.DECRYPT_MODE, key, spec)
            val plain = cipher.doFinal(cipherText)
            String(plain, Charsets.UTF_8)
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to decrypt stored password", t)
            null
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256)

        generator.init(builder.build())
        return generator.generateKey()
    }
}

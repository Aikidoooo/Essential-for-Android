package jp.essential.app.feature.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.InvalidKeyException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 認証情報などの機密文字列を保護保存するための抽象ストレージ。
 * パスワード平文は絶対に保存せず、値や復号鍵をログへ出力しないこと。
 */
interface SecureStorage {
    fun putString(key: String, value: String)
    fun getString(key: String): String?
    fun remove(key: String)
    fun clearAll()
}

/**
 * Android Keystore（AES-256/GCM）で値を暗号化し、バックアップ対象外 SharedPreferences へ保存する実装。
 */
class AndroidKeystoreSecureStorage(
    context: Context,
    private val preferencesName: String = PREFS_NAME,
    private val keyAlias: String = KEY_ALIAS,
) : SecureStorage {

    private val preferences = context.applicationContext.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    @Synchronized
    override fun putString(key: String, value: String) {
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        val encoded = "${encodeBase64(iv)}:${encodeBase64(ciphertext)}"
        // 更新直後のプロセス終了でも認証情報を取りこぼさないよう同期コミットする。
        preferences.edit().putString(key, encoded).commit()
    }

    @Synchronized
    override fun getString(key: String): String? {
        val raw = preferences.getString(key, null) ?: return null
        return try {
            val parts = raw.split(':', limit = 2)
            if (parts.size != 2) {
                remove(key)
                return null
            }
            val iv = decodeBase64(parts[0])
            val ciphertext = decodeBase64(parts[1])
            val secretKey = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            // 鍵の永久失効や暗号文破損のみ破棄し、一時的な KeyStore 障害では保存済みデータを消さない。
            when (e) {
                is AEADBadTagException,
                is BadPaddingException,
                is IllegalArgumentException,
                is InvalidKeyException,
                is KeyPermanentlyInvalidatedException,
                -> remove(key)
            }
            null
        }
    }

    @Synchronized
    override fun remove(key: String) {
        preferences.edit().remove(key).commit()
    }

    @Synchronized
    override fun clearAll() {
        preferences.edit().clear().apply()
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(keyAlias)) {
                keyStore.deleteEntry(keyAlias)
            }
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encodeBase64(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun decodeBase64(value: String): ByteArray =
        Base64.decode(value, Base64.NO_WRAP)

    companion object {
        const val PREFS_NAME = "essential_account_secure"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "essential_account_master_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

/** 単体テストおよびプレビュー用のメモリ内 `SecureStorage`。 */
class InMemorySecureStorage : SecureStorage {
    private val store = LinkedHashMap<String, String>()

    override fun putString(key: String, value: String) {
        store[key] = value
    }

    override fun getString(key: String): String? = store[key]

    override fun remove(key: String) {
        store.remove(key)
    }

    override fun clearAll() {
        store.clear()
    }
}

package com.vera.key

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class WrongPasswordException : Exception()

object VaultSession {
    private var keyBytes: ByteArray? = null

    fun set(key: ByteArray) {
        clear()
        keyBytes = key.copyOf()
    }

    fun key(): ByteArray? = keyBytes?.copyOf()
    fun isUnlocked(): Boolean = keyBytes != null

    fun clear() {
        keyBytes?.fill(0)
        keyBytes = null
    }
}

object VaultStorage {
    private const val PREFS = "encrypted_vault"
    private const val FORMAT = 1
    private const val ITERATIONS = 310_000
    private const val KEY_SIZE = 256
    private const val SALT_SIZE = 16
    private const val IV_SIZE = 12
    private const val VAULT_KEY_SIZE = 32
    private val random = SecureRandom()

    private const val K_FORMAT = "format"
    private const val K_ITERATIONS = "iterations"
    private const val K_SALT = "salt"
    private const val K_WRAP_IV = "wrap_iv"
    private const val K_WRAP_DATA = "wrap_data"
    private const val K_DATA_IV = "data_iv"
    private const val K_DATA = "data"

    private data class Encrypted(val iv: ByteArray, val data: ByteArray)

    fun isInitialized(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(K_WRAP_DATA)

    fun initialize(context: Context, password: CharArray): VaultData {
        val salt = randomBytes(SALT_SIZE)
        val vaultKey = randomBytes(VAULT_KEY_SIZE)
        val passwordKey = derive(password, salt, ITERATIONS)
        val wrapped = encrypt(passwordKey, vaultKey, "cangxia-key-v1")
        passwordKey.fill(0)

        val data = VaultData()
        val encryptedData = encrypt(vaultKey, VaultJson.encode(data).toByteArray(StandardCharsets.UTF_8), "cangxia-data-v1")
        val ok = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .clear()
            .putInt(K_FORMAT, FORMAT)
            .putInt(K_ITERATIONS, ITERATIONS)
            .putString(K_SALT, b64(salt))
            .putString(K_WRAP_IV, b64(wrapped.iv))
            .putString(K_WRAP_DATA, b64(wrapped.data))
            .putString(K_DATA_IV, b64(encryptedData.iv))
            .putString(K_DATA, b64(encryptedData.data))
            .commit()
        check(ok) { "无法保存加密数据" }
        VaultSession.set(vaultKey)
        vaultKey.fill(0)
        password.fill('\u0000')
        return data
    }

    @Throws(WrongPasswordException::class)
    fun unlock(context: Context, password: CharArray): VaultData {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = unb64(required(prefs.getString(K_SALT, null)))
        val iterations = prefs.getInt(K_ITERATIONS, ITERATIONS)
        val passwordKey = derive(password, salt, iterations)
        val vaultKey = try {
            decrypt(
                passwordKey,
                unb64(required(prefs.getString(K_WRAP_IV, null))),
                unb64(required(prefs.getString(K_WRAP_DATA, null))),
                "cangxia-key-v1"
            )
        } catch (_: AEADBadTagException) {
            passwordKey.fill(0)
            password.fill('\u0000')
            throw WrongPasswordException()
        } finally {
            passwordKey.fill(0)
        }
        password.fill('\u0000')
        val data = decryptData(prefs.getString(K_DATA_IV, null), prefs.getString(K_DATA, null), vaultKey)
        VaultSession.set(vaultKey)
        vaultKey.fill(0)
        return data
    }

    fun load(context: Context): VaultData {
        val key = VaultSession.key() ?: error("钥匙串尚未解锁")
        return try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            decryptData(prefs.getString(K_DATA_IV, null), prefs.getString(K_DATA, null), key)
        } finally {
            key.fill(0)
        }
    }

    fun save(context: Context, data: VaultData) {
        val key = VaultSession.key() ?: error("钥匙串尚未解锁")
        try {
            val encrypted = encrypt(key, VaultJson.encode(data).toByteArray(StandardCharsets.UTF_8), "cangxia-data-v1")
            val ok = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(K_DATA_IV, b64(encrypted.iv))
                .putString(K_DATA, b64(encrypted.data))
                .commit()
            check(ok) { "保存失败" }
        } finally {
            key.fill(0)
        }
    }

    // Decode and authenticate before publishing an unlocked session. Existing crypto is unchanged.
    internal fun unlockWithKey(context: Context, key: ByteArray): VaultData {
        require(key.size == VAULT_KEY_SIZE)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val data = decryptData(prefs.getString(K_DATA_IV, null), prefs.getString(K_DATA, null), key)
        VaultSession.set(key)
        return data
    }

    fun changePassword(context: Context, newPassword: CharArray) {
        val vaultKey = VaultSession.key() ?: error("钥匙串尚未解锁")
        try {
            val salt = randomBytes(SALT_SIZE)
            val passwordKey = derive(newPassword, salt, ITERATIONS)
            val wrapped = encrypt(passwordKey, vaultKey, "cangxia-key-v1")
            passwordKey.fill(0)
            val ok = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(K_ITERATIONS, ITERATIONS)
                .putString(K_SALT, b64(salt))
                .putString(K_WRAP_IV, b64(wrapped.iv))
                .putString(K_WRAP_DATA, b64(wrapped.data))
                .commit()
            check(ok) { "修改主密码失败" }
        } finally {
            vaultKey.fill(0)
            newPassword.fill('\u0000')
        }
    }

    fun exportEncrypted(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        check(isInitialized(context)) { "还没有可导出的数据" }
        return JSONObject()
            .put("app", "Cangxia")
            .put("format", prefs.getInt(K_FORMAT, FORMAT))
            .put("iterations", prefs.getInt(K_ITERATIONS, ITERATIONS))
            .put("salt", required(prefs.getString(K_SALT, null)))
            .put("wrapIv", required(prefs.getString(K_WRAP_IV, null)))
            .put("wrapData", required(prefs.getString(K_WRAP_DATA, null)))
            .put("dataIv", required(prefs.getString(K_DATA_IV, null)))
            .put("data", required(prefs.getString(K_DATA, null)))
            .toString(2)
    }

    @Throws(WrongPasswordException::class)
    fun importEncrypted(context: Context, text: String, password: CharArray): VaultData {
        val root = JSONObject(text)
        require(root.getString("app") == "Cangxia" && root.getInt("format") == FORMAT) { "不是受支持的钥匙串备份" }
        val iterations = root.getInt("iterations")
        require(iterations in 100_000..2_000_000) { "备份参数异常" }
        val salt = unb64(root.getString("salt"))
        val passwordKey = derive(password, salt, iterations)
        val vaultKey = try {
            decrypt(passwordKey, unb64(root.getString("wrapIv")), unb64(root.getString("wrapData")), "cangxia-key-v1")
        } catch (_: AEADBadTagException) {
            throw WrongPasswordException()
        } finally {
            passwordKey.fill(0)
            password.fill('\u0000')
        }
        val data = decryptData(root.getString("dataIv"), root.getString("data"), vaultKey)
        val ok = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .clear()
            .putInt(K_FORMAT, FORMAT)
            .putInt(K_ITERATIONS, iterations)
            .putString(K_SALT, root.getString("salt"))
            .putString(K_WRAP_IV, root.getString("wrapIv"))
            .putString(K_WRAP_DATA, root.getString("wrapData"))
            .putString(K_DATA_IV, root.getString("dataIv"))
            .putString(K_DATA, root.getString("data"))
            .commit()
        check(ok) { "导入失败" }
        VaultSession.set(vaultKey)
        vaultKey.fill(0)
        return data
    }

    private fun decryptData(iv: String?, cipherText: String?, key: ByteArray): VaultData {
        val clear = decrypt(key, unb64(required(iv)), unb64(required(cipherText)), "cangxia-data-v1")
        return try {
            VaultJson.decode(String(clear, StandardCharsets.UTF_8))
        } finally {
            clear.fill(0)
        }
    }

    private fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY_SIZE)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun encrypt(key: ByteArray, clear: ByteArray, aad: String): Encrypted {
        val iv = randomBytes(IV_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad.toByteArray(StandardCharsets.UTF_8))
        return Encrypted(iv, cipher.doFinal(clear))
    }

    private fun decrypt(key: ByteArray, iv: ByteArray, data: ByteArray, aad: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad.toByteArray(StandardCharsets.UTF_8))
        return cipher.doFinal(data)
    }

    private fun randomBytes(size: Int) = ByteArray(size).also { random.nextBytes(it) }
    private fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun unb64(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)
    private fun required(value: String?): String = value ?: error("加密数据不完整")
}

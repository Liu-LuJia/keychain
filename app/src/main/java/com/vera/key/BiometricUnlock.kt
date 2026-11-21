package com.vera.key

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private class BiometricStateException(val code: String) : Exception()

/** An auth-per-use Keystore key protects the existing random vault key, never the master password. */
object BiometricUnlock {
    private const val ALIAS = "keychain-biometric-v1"
    private const val PREFS = "biometric_unlock"
    private const val AAD = "keychain-biometric-v1:"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    internal fun bindingFor(encryptedVault: String): String {
        val root = JSONObject(encryptedVault)
        val identity = JSONArray().put(root.getInt("format")).put(root.getInt("iterations"))
            .put(root.getString("salt")).put(root.getString("wrapIv")).put(root.getString("wrapData"))
        return MessageDigest.getInstance("SHA-256").digest(identity.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun binding(context: Context): String = bindingFor(VaultStorage.exportEncrypted(context))

    fun isEnabled(context: Context): Boolean = Build.VERSION.SDK_INT >= 28 && runCatching {
        val saved = prefs(context)
        saved.contains("ciphertext") && saved.getString("binding", null) == binding(context) &&
            keyStore().containsAlias(ALIAS)
    }.getOrDefault(false)

    fun unavailableReason(context: Context): String? {
        if (Build.VERSION.SDK_INT < 28) return "此功能需要 Android 9 或更新系统，请使用主密码。"
        if (Build.VERSION.SDK_INT >= 30) {
            return when (context.getSystemService(BiometricManager::class.java)
                ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)) {
                BiometricManager.BIOMETRIC_SUCCESS -> null
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "请先在系统设置中录入指纹或支持的人脸。"
                BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "生物识别暂不可用，请稍后重试或使用主密码。"
                else -> "系统未提供可用于加密解锁的生物识别，请使用主密码。"
            }
        }
        // Android 9–10: the CryptoObject prompt checks strong biometric support.
        return null
    }

    fun disable(context: Context) {
        // Destroy the key first, so ciphertext is unusable even if preference cleanup fails.
        keyStore().deleteEntry(ALIAS)
        check(prefs(context).edit().clear().commit())
    }

    fun enrollmentCipher(context: Context): Cipher {
        check(Build.VERSION.SDK_INT >= 28 && VaultSession.isUnlocked())
        disable(context)
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= 30) spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        else {
            @Suppress("DEPRECATION")
            spec.setUserAuthenticationValidityDurationSeconds(-1)
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(spec.build())
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, generator.generateKey())
            // Do not update AAD/data until BiometricPrompt authorizes this operation.
        }
    }

    fun finishEnrollment(context: Context, cipher: Cipher, expectedBinding: String) {
        if (binding(context) != expectedBinding) throw BiometricStateException("B_BINDING")
        val key = VaultSession.key() ?: throw BiometricStateException("B_SESSION")
        try {
            cipher.updateAAD((AAD + expectedBinding).toByteArray(Charsets.UTF_8))
            val encrypted = cipher.doFinal(key)
            val saved = prefs(context).edit().clear()
                .putString("binding", expectedBinding)
                .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()
            if (!saved) throw BiometricStateException("B_SAVE")
        } finally { key.fill(0) }
    }

    fun unlockCipher(context: Context): Cipher {
        check(isEnabled(context))
        val iv = Base64.decode(checkNotNull(prefs(context).getString("iv", null)), Base64.NO_WRAP)
        require(iv.size == 12)
        val key = keyStore().getKey(ALIAS, null) as SecretKey
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            // AAD is submitted only in the authenticated completion path.
        }
    }

    fun finishUnlock(context: Context, cipher: Cipher, expectedBinding: String): VaultData {
        if (!isEnabled(context) || binding(context) != expectedBinding) throw BiometricStateException("B_BINDING")
        val encrypted = Base64.decode(checkNotNull(prefs(context).getString("ciphertext", null)), Base64.NO_WRAP)
        cipher.updateAAD((AAD + expectedBinding).toByteArray(Charsets.UTF_8))
        val key = cipher.doFinal(encrypted)
        return try {
            require(key.size == 32)
            VaultStorage.unlockWithKey(context, key)
        } finally { key.fill(0) }
    }

    internal fun requiresReset(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.take(8).any {
            it is KeyPermanentlyInvalidatedException || it is AEADBadTagException ||
                (it is BiometricStateException && it.code == "B_BINDING")
        }

    internal fun failureMessage(enroll: Boolean, error: Throwable): String {
        val causes = generateSequence(error) { it.cause }.take(8).toList()
        val code = when {
            causes.any { it is KeyPermanentlyInvalidatedException } -> "B_INVALID_KEY"
            causes.any { it is UserNotAuthenticatedException } -> "B_AUTH"
            causes.any { it is AEADBadTagException } -> "B_CHECK"
            else -> causes.filterIsInstance<BiometricStateException>().firstOrNull()?.code
                ?: causes.filterIsInstance<android.security.KeyStoreException>().firstOrNull()
                    ?.let { "B_KEYSTORE" } ?: "B_CRYPTO"
        }
        return when {
            enroll -> "未能开启生物识别，请重试（$code）"
            requiresReset(error) -> "生物识别信息需重新配置，请使用主密码（$code）"
            else -> "生物识别暂未完成，请重试或使用主密码（$code）"
        }
    }
}

/** Late callbacks cannot unlock after an attempt has been canceled or the app has stopped. */
class BiometricPromptController(private val activity: Activity) {
    private var active: CancellationSignal? = null
    private var enrollment = false
    val isRunning: Boolean get() = active != null

    fun start(enroll: Boolean, onSuccess: (VaultData?) -> Unit, onMessage: (String) -> Unit) {
        if (isRunning) return
        BiometricUnlock.unavailableReason(activity)?.let { onMessage(it); return }
        if (Build.VERSION.SDK_INT < 28) return
        val expected = runCatching { BiometricUnlock.binding(activity) }.getOrElse {
            onMessage("无法读取解锁信息，请使用主密码。"); return
        }
        val cipher = runCatching {
            if (enroll) BiometricUnlock.enrollmentCipher(activity) else BiometricUnlock.unlockCipher(activity)
        }.getOrElse {
            if (enroll || BiometricUnlock.requiresReset(it)) runCatching { BiometricUnlock.disable(activity) }
            onMessage(BiometricUnlock.failureMessage(enroll, it)); return
        }
        val signal = CancellationSignal()
        active = signal
        enrollment = enroll
        val builder = BiometricPrompt.Builder(activity)
            .setTitle(if (enroll) "开启生物识别" else "解锁钥匙串")
            .setNegativeButton(if (enroll) "取消" else "使用主密码", activity.mainExecutor) { _, _ -> cancel() }
        if (Build.VERSION.SDK_INT >= 30) builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (active !== signal || activity.isFinishing || activity.isDestroyed) return
                active = null
                val outcome = runCatching {
                    val authenticated = requireNotNull(result.cryptoObject?.cipher)
                    check(authenticated === cipher)
                    if (enroll) { BiometricUnlock.finishEnrollment(activity, authenticated, expected); null }
                    else BiometricUnlock.finishUnlock(activity, authenticated, expected)
                }
                outcome.onSuccess(onSuccess).onFailure {
                    if (!enroll) VaultRepository.clear()
                    if (enroll || BiometricUnlock.requiresReset(it)) runCatching { BiometricUnlock.disable(activity) }
                    onMessage(BiometricUnlock.failureMessage(enroll, it))
                }
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (active !== signal) return
                active = null
                if (enroll) runCatching { BiometricUnlock.disable(activity) }
                if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED &&
                    errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED)
                    onMessage("生物识别未完成，请重试或使用主密码。")
            }
        }
        runCatching { builder.build().authenticate(BiometricPrompt.CryptoObject(cipher), signal, activity.mainExecutor, callback) }
            .onFailure { cancel(); onMessage("无法启动系统生物识别，请使用主密码。") }
    }

    fun cancel() {
        val previous = active ?: return
        active = null
        previous.cancel()
        if (enrollment) runCatching { BiometricUnlock.disable(activity) }
    }
}

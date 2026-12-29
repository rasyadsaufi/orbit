package com.squid.orbit.feature.money.privacy

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

internal object MoneyBiometrics {
    private const val Alias = "orbit-money-strong-biometric"

    fun available(activity: Activity): Boolean =
        Build.VERSION.SDK_INT >= 30 &&
            activity.getSystemService(BiometricManager::class.java)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS

    fun createKey() {
        if (Build.VERSION.SDK_INT < 30) throw java.security.InvalidKeyException("Strong biometrics unavailable")
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(Alias, KeyProperties.PURPOSE_ENCRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
                .build())
        }.generateKey()
    }

    fun authenticate(
        activity: Activity, signal: CancellationSignal, onResult: (Boolean, String?) -> Unit,
    ) {
        if (!available(activity) || Build.VERSION.SDK_INT < 30) {
            onResult(false, "Strong biometrics are unavailable. Use your PIN.")
            return
        }
        try {
            val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(Alias, null) as? SecretKey
                ?: throw java.security.InvalidKeyException("Missing biometric key")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
            BiometricPrompt.Builder(activity)
                .setTitle("Unlock balances")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton("Use PIN", activity.mainExecutor) { _, _ -> onResult(false, null) }
                .build()
                .authenticate(BiometricPrompt.CryptoObject(cipher), signal, activity.mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            val authenticated = runCatching {
                                result.cryptoObject?.cipher?.doFinal(byteArrayOf(1)) != null
                            }.getOrDefault(false)
                            onResult(authenticated, if (authenticated) null else "Use your PIN.")
                        }
                        override fun onAuthenticationError(code: Int, message: CharSequence) {
                            onResult(false, "Biometric unlock ended. Use your PIN.")
                        }
                    })
        } catch (_: Exception) {
            onResult(false, "Biometric credentials changed or are unavailable. Use your PIN.")
        }
    }
}

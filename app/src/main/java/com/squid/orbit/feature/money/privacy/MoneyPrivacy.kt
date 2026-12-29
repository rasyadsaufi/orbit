package com.squid.orbit.feature.money.privacy

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.compose.runtime.staticCompositionLocalOf
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Properties
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class AutoLock(val label: String, val delayMs: Long) {
    IMMEDIATE("When leaving the app", 0), THIRTY("After 30 seconds", 30_000),
    MINUTE("After 1 minute", 60_000), FIVE("After 5 minutes", 300_000),
}

data class PrivacyState(
    val enabled: Boolean = false,
    val hidden: Boolean = false,
    val autoLock: AutoLock = AutoLock.IMMEDIATE,
    val cooldownUntil: Long = 0,
    val biometric: Boolean = false,
)

internal val LocalMoneyPrivacy = staticCompositionLocalOf<MoneyPrivacy?> { null }

internal fun maskedAmount(currency: String): String =
    "${com.squid.orbit.feature.money.domain.Currencies.symbolOf(currency)} ••••••"

internal data class PinAttemptState(val failures: Int, val cooldownUntil: Long) {
    fun afterFailure(now: Long): PinAttemptState =
        if (failures >= 4) PinAttemptState(0, now + 30_000L)
        else PinAttemptState(failures + 1, 0)
}

internal enum class PrivacyAction { NOTES, REVEAL, ENABLE, CHANGE, DISABLE, TIMEOUT, BIOMETRIC }

internal class MoneyPrivacy(context: Context, hideForRelaunch: Boolean = false) {
    // Android's Auto Backup and Orbit's ZIP snapshots both omit this directory.
    private val file = AtomicFile(File(context.noBackupFilesDir, "money-privacy.properties"))
    private val lock = Mutex()
    private var data = load()
    private val mutableState = MutableStateFlow(snapshot().let { if (hideForRelaunch) it.copy(hidden = true) else it })
    val state = mutableState.asStateFlow()
    private val handler = Handler(Looper.getMainLooper())
    private var backgroundAt: Long? = null
    private var generation = 0
    private val backgroundLock = Runnable { if (backgroundAt != null) lockNow() }

    private fun snapshot(revealed: Boolean = false): PrivacyState {
        val enabled = data.getProperty("enabled") == "true"
        return PrivacyState(
            enabled, if (enabled) !revealed else data.getProperty("hidden") != "false",
            AutoLock.entries.firstOrNull { it.name == data.getProperty("timeout") } ?: AutoLock.IMMEDIATE,
            data.getProperty("cooldown")?.toLongOrNull() ?: 0,
            data.getProperty("biometric") == "true",
        )
    }

    private fun load(): Properties {
        if (!file.baseFile.exists()) return Properties()
        return runCatching {
            file.openRead().use { input ->
                Properties().apply {
                    load(input)
                    check(getProperty("enabled") == "true" || getProperty("hidden") in listOf("true", "false"))
                }
            }
        }.getOrElse { Properties().apply { setProperty("enabled", "true") } }
    }

    private fun commit(next: Properties) {
        val output = file.startWrite()
        try {
            next.store(output, null)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
        data = next
    }

    fun background() {
        backgroundAt = SystemClock.elapsedRealtime()
        generation++
        if (!state.value.enabled) return
        val wait = state.value.autoLock.delayMs
        if (wait == 0L) lockNow() else handler.postDelayed(backgroundLock, wait)
    }

    fun foreground() {
        handler.removeCallbacks(backgroundLock)
        val since = backgroundAt
        backgroundAt = null
        if (since != null && SystemClock.elapsedRealtime() - since >= state.value.autoLock.delayMs) lockNow()
    }

    fun lockNow() {
        generation++
        if (state.value.enabled) mutableState.value = state.value.copy(hidden = true)
    }

    suspend fun hideAfterRestore() = lock.withLock {
        lockNow()
        mutableState.value = state.value.copy(hidden = true)
        if (!state.value.enabled) {
            val next = Properties().apply { putAll(data); setProperty("hidden", "true") }
            withContext(Dispatchers.IO) { commit(next) }
        }
    }

    suspend fun toggle() = lock.withLock {
        if (state.value.enabled) {
            lockNow()
        } else {
            val next = Properties().apply { putAll(data); setProperty("hidden", (!state.value.hidden).toString()) }
            withContext(Dispatchers.IO) { commit(next) }
            mutableState.value = snapshot()
        }
    }

    suspend fun authenticate(
        action: PrivacyAction,
        pin: CharArray,
        replacement: CharArray? = null,
        timeout: AutoLock = AutoLock.IMMEDIATE,
    ): String? = lock.withLock {
        val ticket = generation
        val before = state.value
        val now = System.currentTimeMillis()
        if (before.cooldownUntil > now) return@withLock "Try again after the cooldown."
        if (action == PrivacyAction.ENABLE && before.enabled) return@withLock "Privacy Lock is already enabled."
        if (action != PrivacyAction.ENABLE && !before.enabled) return@withLock "Privacy Lock is off."
        val next = Properties().apply { putAll(data) }
        try {
            val matches = withContext(Dispatchers.IO) {
                if (action == PrivacyAction.ENABLE) true else {
                    val salt = decode(data.getProperty("salt"))
                    MessageDigest.isEqual(decode(data.getProperty("verifier")), derive(pin, salt, create = false))
                }
            }
            if (!matches) {
                val attempts = PinAttemptState(data.getProperty("failures")?.toIntOrNull() ?: 0, before.cooldownUntil)
                    .afterFailure(System.currentTimeMillis())
                next.setProperty("failures", attempts.failures.toString())
                next.setProperty("cooldown", attempts.cooldownUntil.toString())
                withContext(Dispatchers.IO) { commit(next) }
                mutableState.value = snapshot(revealed = !state.value.hidden)
                return@withLock "Incorrect PIN."
            }
            if (ticket != generation || backgroundAt != null) return@withLock "Authentication was interrupted."
            next.remove("failures")
            next.remove("cooldown")
            when (action) {
                PrivacyAction.ENABLE, PrivacyAction.CHANGE -> {
                    val newPin = if (action == PrivacyAction.ENABLE) pin else requireNotNull(replacement)
                    val salt = ByteArray(24).also(SecureRandom()::nextBytes)
                    val verifier = withContext(Dispatchers.IO) {
                        derive(newPin, salt, create = action == PrivacyAction.ENABLE)
                    }
                    next.setProperty("salt", encode(salt))
                    next.setProperty("verifier", encode(verifier))
                    next.setProperty("enabled", "true")
                    next.setProperty("biometric", "false")
                }
                PrivacyAction.DISABLE -> {
                    next.clear()
                    next.setProperty("hidden", "true")
                }
                PrivacyAction.TIMEOUT -> next.setProperty("timeout", timeout.name)
                PrivacyAction.BIOMETRIC -> {
                    val enable = !before.biometric
                    if (enable) withContext(Dispatchers.IO) { MoneyBiometrics.createKey() }
                    next.setProperty("biometric", enable.toString())
                }
                PrivacyAction.REVEAL, PrivacyAction.NOTES -> Unit
            }
            if (ticket != generation || backgroundAt != null) return@withLock "Authentication was interrupted."
            withContext(Dispatchers.IO) { commit(next) }
            val active = ticket == generation && backgroundAt == null
            mutableState.value = snapshot(revealed = active && when (action) {
                PrivacyAction.REVEAL -> true
                PrivacyAction.NOTES, PrivacyAction.TIMEOUT, PrivacyAction.BIOMETRIC -> !before.hidden
                else -> false
            })
            null
        } catch (_: java.security.GeneralSecurityException) {
            "Device security credentials are unavailable. Your balances remain protected."
        } catch (_: IllegalArgumentException) {
            "Privacy credentials are unavailable."
        } catch (_: java.io.IOException) {
            "Privacy settings could not be saved."
        }
    }

    fun biometricTicket(): Int = generation

    suspend fun biometricSuccess(ticket: Int): Boolean = lock.withLock {
        if (ticket != generation || backgroundAt != null || !state.value.enabled || !state.value.biometric ||
            state.value.cooldownUntil > System.currentTimeMillis()
        ) return@withLock false
        val next = Properties().apply { putAll(data); remove("failures"); remove("cooldown") }
        try {
            withContext(Dispatchers.IO) { commit(next) }
        } catch (_: java.io.IOException) {
            return@withLock false
        }
        if (ticket != generation || backgroundAt != null) return@withLock false
        mutableState.value = snapshot(revealed = true)
        true
    }

    private fun derive(pin: CharArray, salt: ByteArray, create: Boolean): ByteArray {
        require(pin.size == 6 && pin.all { it in '0'..'9' })
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = (store.getKey(Alias, null) as? SecretKey) ?: run {
            if (!create) throw java.security.InvalidKeyException("Missing verification key")
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(Alias, KeyProperties.PURPOSE_SIGN).build())
                generateKey()
            }
        }
        val spec = PBEKeySpec(pin, salt, 210_000, 256)
        val derived = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Mac.getInstance("HmacSHA256").run { init(key); doFinal(derived) }
        } finally {
            derived.fill(0)
        }
    }

    private companion object {
        const val Alias = "orbit-money-privacy-verifier"
        fun encode(bytes: ByteArray) = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        fun decode(text: String?): ByteArray =
            android.util.Base64.decode(requireNotNull(text), android.util.Base64.NO_WRAP)
    }
}

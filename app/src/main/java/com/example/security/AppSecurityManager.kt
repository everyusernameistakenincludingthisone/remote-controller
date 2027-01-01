package com.example.security

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.util.Base64
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/**
 * Security utilities for RC:
 * - Salted PBKDF2-HMAC-SHA256 PIN hashing with constant-time verification
 * - Native Android BiometricPrompt (API 28+) with zero extra dependencies
 * - Strict I2P-only isolation URL & host guards (blocks clearnet leaks)
 * - Global Emergency Kill Switch event bus shared across UI, Notification & Quick Settings Tile
 */
object AppSecurityManager {

    private const val PBKDF2_ITERATIONS = 12_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private val secureRandom = SecureRandom()

    /** Emergency kill switch broadcast bus (UI panic button, persistent notification, QS tile). */
    private val _killEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val killEvents: SharedFlow<String> = _killEvents.asSharedFlow()

    private val _lastKillTimestampMs = MutableStateFlow(0L)
    val lastKillTimestampMs: StateFlow<Long> = _lastKillTimestampMs.asStateFlow()

    private val _lastKillReason = MutableStateFlow<String?>(null)
    val lastKillReason: StateFlow<String?> = _lastKillReason.asStateFlow()

    fun triggerKillSwitch(reason: String) {
        _lastKillTimestampMs.value = System.currentTimeMillis()
        _lastKillReason.value = reason
        _killEvents.tryEmit(reason)
    }

    /** Generates a salted PBKDF2-HMAC-SHA256 credential pair: `(hashHex, saltBase64)`. */
    fun hashPin(pin: String): Pair<String, String> {
        val clean = pin.trim()
        require(clean.length in 4..8 && clean.all { it.isDigit() }) {
            "PIN must be 4 to 8 digits"
        }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val hash = pbkdf2(clean, salt)
        return hash.toHex() to Base64.encodeToString(salt, Base64.NO_WRAP)
    }

    /** Verifies a PIN against `(expectedHashHex, saltBase64)` using constant-time byte comparison. */
    fun verifyPin(pin: String, expectedHashHex: String, saltBase64: String): Boolean {
        if (pin.isBlank() || expectedHashHex.length != 64 || saltBase64.isBlank()) return false
        return runCatching {
            val salt = Base64.decode(saltBase64, Base64.NO_WRAP)
            val actualHex = pbkdf2(pin.trim(), salt).toHex()
            MessageDigest.isEqual(
                actualHex.lowercase(Locale.US).toByteArray(Charsets.US_ASCII),
                expectedHashHex.lowercase(Locale.US).toByteArray(Charsets.US_ASCII),
            )
        }.getOrDefault(false)
    }

    private fun pbkdf2(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String = com.example.reticulum.protocol.RnsIdentityCrypto.toHex(this)

    fun canUseBiometrics(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val bm = context.getSystemService(BiometricManager::class.java) ?: return false
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)
        } else {
            @Suppress("DEPRECATION")
            bm.canAuthenticate()
        }
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun showBiometricPrompt(
        activity: Activity,
        title: String = "Unlock RC",
        subtitle: String = "Authenticate to access controllers & media",
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            onError("Biometric prompt requires Android 9+; enter your PIN.")
            return
        }
        if (activity.isFinishing || activity.isDestroyed) {
            onError("Screen unavailable — try unlocking again.")
            return
        }
        runCatching {
            val cancellation = CancellationSignal()
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton("Use PIN", executor) { _, _ ->
                    onError("Use PIN to unlock")
                }
                .build()
            prompt.authenticate(
                cancellation,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED) {
                            onError(errString?.toString() ?: "Biometric auth failed")
                        }
                    }

                    override fun onAuthenticationFailed() {
                        onError("Fingerprint/face not recognized")
                    }
                },
            )
        }.onFailure {
            onError("Biometric prompt unavailable — use your PIN.")
        }
    }

    // ==================== Strict I2P-Only Isolation Helpers ====================

    /** Returns true ONLY if the host ends with `.i2p` (including `.b32.i2p`). */
    fun isI2pHost(host: String): Boolean {
        val h = host.trim().lowercase(Locale.US).trimEnd('.')
        return h.endsWith(".i2p") &&
            h.length > 4 &&
            !h.startsWith('.') &&
            !h.contains("..") &&
            h.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }
    }

    /** Returns true for loopback, mDNS `.local`, or RFC 1918/ULA/link-local LAN addresses. */
    fun isLoopbackOrLanHost(host: String): Boolean {
        val h = host.trim().lowercase(Locale.US).removePrefix("[").removeSuffix("]").substringBefore('%')
        if (h == "localhost" || h == "::1" || h.startsWith("127.")) return true
        if (h.endsWith(".local") && h.length > 6 && !h.startsWith('.') &&
            h.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }
        ) return true
        if (h.contains(':')) {
            val firstHex = h.substringBefore(':').toIntOrNull(16)
            if (firstHex != null && h.all { it in '0'..'9' || it in 'a'..'f' || it == ':' || it == '.' }) {
                if (firstHex in 0xfc00..0xfdff || firstHex in 0xfe80..0xfebf) return true
            }
            return false
        }
        val parts = h.split('.')
        if (parts.size == 4) {
            val nums = parts.map { it.toIntOrNull() ?: return false }
            if (nums.any { it !in 0..255 }) return false
            if (nums[0] == 10) return true
            if (nums[0] == 192 && nums[1] == 168) return true
            if (nums[0] == 172 && nums[1] in 16..31) return true
            if (nums[0] == 169 && nums[1] == 254) return true
        }
        return false
    }

    /** Extracts host cleanly from an HTTP/HTTPS URL, returning null if malformed or unsafe scheme. */
    fun extractSafeHttpHost(rawUrl: String): String? {
        val clean = rawUrl.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            return null
        }
        return runCatching {
            val uri = URI(clean)
            uri.host?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    /**
     * When `i2pOnlyMode` is active, blocks ANY remote URL whose host is not `.i2p`,
     * `.b32.i2p`, loopback, or private LAN.
     */
    fun isRemoteUrlAllowed(rawUrl: String, i2pOnlyMode: Boolean): Boolean {
        val host = extractSafeHttpHost(rawUrl) ?: return false
        if (!i2pOnlyMode) return true
        return isI2pHost(host) || isLoopbackOrLanHost(host)
    }

    /** Strictly requires `.i2p` / `.b32.i2p` host for I2P torrent trackers (even if I2P-Only is off!). */
    fun isI2pTrackerUrl(rawUrl: String): Boolean {
        val host = extractSafeHttpHost(rawUrl) ?: return false
        return isI2pHost(host)
    }

    // ==================== Progressive PIN Lockout ====================

    /** Computes progressive lockout duration in ms after consecutive failed PIN attempts. */
    fun computeLockoutDurationMs(failedAttempts: Int): Long = when {
        failedAttempts < 3 -> 0L
        failedAttempts == 3 -> 5_000L
        failedAttempts == 4 -> 15_000L
        failedAttempts == 5 -> 30_000L
        failedAttempts == 6 -> 60_000L
        failedAttempts == 7 -> 120_000L
        else -> 300_000L
    }

    // ==================== Android Keystore AES-256-GCM Encryption ====================

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEYSTORE_ALIAS = "rc_reticulum_master_key_v1"
    private const val GCM_TAG_BITS = 128
    @Volatile
    private var cachedMasterKey: SecretKey? = null

    private fun getOrCreateMasterKey(): SecretKey? {
        cachedMasterKey?.let { return it }
        return synchronized(this) {
            cachedMasterKey?.let { return@synchronized it }
            val resolved = runCatching {
                val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
                val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
                if (existing != null) return@runCatching existing
                val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
                gen.init(
                    KeyGenParameterSpec.Builder(
                        KEYSTORE_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
                gen.generateKey()
            }.getOrNull()
            cachedMasterKey = resolved
            resolved
        }
    }

    /**
     * Encrypts sensitive key material using Android Keystore AES-256-GCM.
     * Format: `ks1:<ivBase64>:<cipherBase64>`.
     * Falls back cleanly with `raw:` marker only if AndroidKeyStore is unavailable (e.g. JVM unit tests).
     */
    fun encryptSensitiveBytes(plain: ByteArray): String {
        val key = getOrCreateMasterKey()
        if (key != null) {
            runCatching {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = cipher.iv
                val encrypted = cipher.doFinal(plain)
                val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
                val ctB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
                return "ks1:$ivB64:$ctB64"
            }.onFailure {
                cachedMasterKey = null
            }
        }
        return "raw:" + Base64.encodeToString(plain, Base64.NO_WRAP)
    }

    /** Decrypts a payload produced by [encryptSensitiveBytes]. Returns null if decryption fails. */
    fun decryptSensitiveBytes(encoded: String): ByteArray? = runCatching {
        when {
            encoded.startsWith("ks1:") -> {
                val parts = encoded.split(':')
                if (parts.size != 3) return null
                val key = getOrCreateMasterKey() ?: return null
                val iv = Base64.decode(parts[1], Base64.NO_WRAP)
                val ct = Base64.decode(parts[2], Base64.NO_WRAP)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.doFinal(ct)
            }
            encoded.startsWith("raw:") -> Base64.decode(encoded.removePrefix("raw:"), Base64.NO_WRAP)
            else -> null
        }
    }.onFailure {
        cachedMasterKey = null
    }.getOrNull()
}

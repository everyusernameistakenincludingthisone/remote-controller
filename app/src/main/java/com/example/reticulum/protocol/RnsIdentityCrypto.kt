package com.example.reticulum.protocol

import android.util.Base64
import com.example.security.AppSecurityManager
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * Cryptographic identity utilities for local Reticulum multi-identity management.
 * Private keys are always persisted encrypted via Android Keystore AES-256-GCM.
 */
object RnsIdentityCrypto {

    data class GeneratedIdentityKey(
        val destinationAddress: String,
        val publicKeyB64: String,
        val encryptedPrivateKey: String,
        val algorithm: String,
    )

    fun generateKeyPair(): GeneratedIdentityKey {
        // Prefer Ed25519 when available on JVM/API 33+, gracefully fall back to EC P-256 on API 24-32
        val (algo, kp) = runCatching {
            "Ed25519" to KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        }.getOrElse {
            val gen = KeyPairGenerator.getInstance("EC")
            gen.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
            "EC" to gen.generateKeyPair()
        }
        val pubBytes = kp.public.encoded
        val privBytes = kp.private.encoded
        val destHash = truncatedDestinationHash(pubBytes)
        return GeneratedIdentityKey(
            destinationAddress = destHash,
            publicKeyB64 = Base64.encodeToString(pubBytes, Base64.NO_WRAP),
            encryptedPrivateKey = AppSecurityManager.encryptSensitiveBytes(privBytes),
            algorithm = algo,
        )
    }

    private val HEX_CHARS = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')

    fun toHex(bytes: ByteArray, length: Int = bytes.size): String {
        val len = length.coerceIn(0, bytes.size)
        val out = CharArray(len * 2)
        for (i in 0 until len) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    /** Computes a standard 128-bit (32 hex chars) Reticulum-style truncated destination hash. */
    fun truncatedDestinationHash(publicKeyBytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKeyBytes)
        return toHex(digest, 16)
    }

    fun signPayload(
        payload: ByteArray,
        encryptedPrivateKey: String,
        algorithm: String,
    ): ByteArray? = runCatching {
        val privBytes = AppSecurityManager.decryptSensitiveBytes(encryptedPrivateKey) ?: return null
        try {
            val kf = KeyFactory.getInstance(algorithm)
            val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privBytes))
            val sigAlgo = if (algorithm == "Ed25519") "Ed25519" else "SHA256withECDSA"
            Signature.getInstance(sigAlgo).run {
                initSign(priv)
                update(payload)
                sign()
            }
        } finally {
            privBytes.fill(0)
        }
    }.getOrNull()

    fun verifySignature(
        payload: ByteArray,
        signatureBytes: ByteArray,
        publicKeyB64: String,
        algorithm: String,
    ): Boolean = runCatching {
        val pubBytes = Base64.decode(publicKeyB64, Base64.NO_WRAP)
        val kf = KeyFactory.getInstance(algorithm)
        val pub = kf.generatePublic(X509EncodedKeySpec(pubBytes))
        val sigAlgo = if (algorithm == "Ed25519") "Ed25519" else "SHA256withECDSA"
        Signature.getInstance(sigAlgo).run {
            initVerify(pub)
            update(payload)
            verify(signatureBytes)
        }
    }.getOrDefault(false)

    fun shortAddress(addr: String): String {
        val clean = addr.trim()
        return if (clean.length > 14) "${clean.take(6)}…${clean.takeLast(6)}" else clean
    }

    fun sha256Hex(bytes: ByteArray): String =
        toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun sha256Hex(text: String): String =
        sha256Hex(text.toByteArray(Charsets.UTF_8))
}

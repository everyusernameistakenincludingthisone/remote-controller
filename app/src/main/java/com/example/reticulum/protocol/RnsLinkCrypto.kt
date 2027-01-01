package com.example.reticulum.protocol

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin cryptographic primitives matching `markqvist/Reticulum` (`RNS/Cryptography/`)
 * with zero third-party dependencies so it works identically on Android API 24–37 and JVM tests:
 *  - X25519 Diffie-Hellman (RFC 7748)
 *  - Ed25519 signature verification, public-key derivation & signing (RFC 8032)
 *  - HKDF-SHA256 (RFC 5869, `salt = linkId`, `context = null` for links)
 *  - Reticulum Token (modified Fernet): `IV(16) || AES-CBC-PKCS7(CT) || HMAC-SHA256(32)`
 */
object RnsLinkCrypto {

    private val secureRandom = SecureRandom()

    // Field prime p = 2^255 - 19
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val P_MINUS_2: BigInteger = P.subtract(BigInteger.TWO)
    private val A24: BigInteger = BigInteger.valueOf(121665)

    // Ed25519 group order L = 2^252 + 27742317777372353535851937790883648493
    private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val SQRT_M1: BigInteger = BigInteger.TWO
        .modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)
    private val BY: BigInteger = BigInteger.valueOf(4)
        .multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
    private val BX: BigInteger = recoverX(BY, signBit = 0)!!
    private val BASE_POINT: ExtPoint = ExtPoint(BX, BY, BigInteger.ONE, BX.multiply(BY).mod(P))

    private data class ExtPoint(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)
    private val IDENTITY_POINT = ExtPoint(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

    // ==================== X25519 (RFC 7748) ====================

    fun generateX25519KeyPair(): Pair<ByteArray, ByteArray> {
        val priv = ByteArray(32).also { secureRandom.nextBytes(it) }
        clampScalar(priv)
        val base = ByteArray(32).also { it[0] = 9 }
        val pub = x25519(priv, base)
        return priv to pub
    }

    fun x25519PublicFromPrivate(privateKey: ByteArray): ByteArray {
        val clamped = privateKey.copyOf(32)
        clampScalar(clamped)
        val base = ByteArray(32).also { it[0] = 9 }
        return x25519(clamped, base)
    }

    fun x25519(scalarBytes: ByteArray, uBytes: ByteArray): ByteArray {
        require(scalarBytes.size == 32 && uBytes.size == 32) { "X25519 keys must be 32 bytes" }
        val k = scalarBytes.copyOf()
        clampScalar(k)
        val uCopy = uBytes.copyOf()
        // RFC 7748 Section 5: mask the most significant bit of the final byte
        uCopy[31] = (uCopy[31].toInt() and 0x7F).toByte()
        val x1 = bytesLeToBigInt(uCopy).mod(P)

        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0

        for (t in 254 downTo 0) {
            val kt = ((k[t ushr 3].toInt() ushr (t and 7)) and 1)
            swap = swap xor kt
            if (swap != 0) {
                var tmp = x2; x2 = x3; x3 = tmp
                tmp = z2; z2 = z3; z3 = tmp
            }
            swap = kt

            val a = modAdd(x2, z2)
            val aa = modMul(a, a)
            val b = modSub(x2, z2)
            val bb = modMul(b, b)
            val e = modSub(aa, bb)
            val c = modAdd(x3, z3)
            val d = modSub(x3, z3)
            val da = modMul(d, a)
            val cb = modMul(c, b)
            val daPlusCb = modAdd(da, cb)
            val daMinusCb = modSub(da, cb)
            x3 = modMul(daPlusCb, daPlusCb)
            z3 = modMul(x1, modMul(daMinusCb, daMinusCb))
            x2 = modMul(aa, bb)
            z2 = modMul(e, modAdd(aa, modMul(A24, e)))
        }

        if (swap != 0) {
            val tmpX = x2; x2 = x3; x3 = tmpX
            val tmpZ = z2; z2 = z3; z3 = tmpZ
        }
        val res = modMul(x2, z2.modPow(P_MINUS_2, P))
        return bigIntToBytesLe(res, 32)
    }

    private fun clampScalar(bytes: ByteArray) {
        bytes[0] = (bytes[0].toInt() and 248).toByte()
        bytes[31] = (bytes[31].toInt() and 127).toByte()
        bytes[31] = (bytes[31].toInt() or 64).toByte()
    }

    // ==================== Ed25519 (RFC 8032) ====================

    fun generateEd25519Seed(): ByteArray =
        ByteArray(32).also { secureRandom.nextBytes(it) }

    fun ed25519PublicFromSeed(seed32: ByteArray): ByteArray {
        require(seed32.size == 32) { "Ed25519 seed must be 32 bytes" }
        val h = sha512(seed32)
        val aBytes = h.copyOfRange(0, 32)
        clampScalar(aBytes)
        val a = bytesLeToBigInt(aBytes)
        return encodePoint(scalarMul(BASE_POINT, a))
    }

    fun signEd25519(message: ByteArray, seed32: ByteArray): ByteArray {
        require(seed32.size == 32) { "Ed25519 seed must be 32 bytes" }
        val h = sha512(seed32)
        val aBytes = h.copyOfRange(0, 32)
        clampScalar(aBytes)
        val a = bytesLeToBigInt(aBytes)
        val prefix = h.copyOfRange(32, 64)
        val pubBytes = encodePoint(scalarMul(BASE_POINT, a))

        val r = bytesLeToBigInt(sha512(prefix + message)).mod(L)
        val rBytes = encodePoint(scalarMul(BASE_POINT, r))
        val k = bytesLeToBigInt(sha512(rBytes + pubBytes + message)).mod(L)
        val s = r.add(k.multiply(a)).mod(L)
        return rBytes + bigIntToBytesLe(s, 32)
    }

    fun verifyEd25519(message: ByteArray, signature64: ByteArray, publicKey32: ByteArray): Boolean {
        if (signature64.size != 64 || publicKey32.size != 32) return false
        return runCatching {
            val rBytes = signature64.copyOfRange(0, 32)
            val sBytes = signature64.copyOfRange(32, 64)
            val s = bytesLeToBigInt(sBytes)
            if (s >= L) return false
            val aPoint = decodePoint(publicKey32) ?: return false
            val rPoint = decodePoint(rBytes) ?: return false
            val k = bytesLeToBigInt(sha512(rBytes + publicKey32 + message)).mod(L)
            val lhs = scalarMul(BASE_POINT, s)
            val rhs = pointAdd(rPoint, scalarMul(aPoint, k))
            pointEquals(lhs, rhs)
        }.getOrDefault(false)
    }

    private fun pointAdd(p: ExtPoint, q: ExtPoint): ExtPoint {
        val a = modMul(modSub(p.y, p.x), modSub(q.y, q.x))
        val b = modMul(modAdd(p.y, p.x), modAdd(q.y, q.x))
        val c = modMul(modMul(p.t, BigInteger.TWO), modMul(D, q.t))
        val d = modMul(modMul(p.z, BigInteger.TWO), q.z)
        val e = modSub(b, a)
        val f = modSub(d, c)
        val g = modAdd(d, c)
        val h = modAdd(b, a)
        return ExtPoint(modMul(e, f), modMul(g, h), modMul(f, g), modMul(e, h))
    }

    private fun scalarMul(point: ExtPoint, scalar: BigInteger): ExtPoint {
        var res = IDENTITY_POINT
        var addend = point
        var k = scalar
        while (k.signum() > 0) {
            if (k.testBit(0)) res = pointAdd(res, addend)
            addend = pointAdd(addend, addend)
            k = k.shiftRight(1)
        }
        return res
    }

    private fun pointEquals(p: ExtPoint, q: ExtPoint): Boolean =
        modMul(p.x, q.z) == modMul(q.x, p.z) && modMul(p.y, q.z) == modMul(q.y, p.z)

    private fun encodePoint(point: ExtPoint): ByteArray {
        val zInv = point.z.modPow(P_MINUS_2, P)
        val x = modMul(point.x, zInv)
        val y = modMul(point.y, zInv)
        val out = bigIntToBytesLe(y, 32)
        if (x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        }
        return out
    }

    private fun decodePoint(bytes: ByteArray): ExtPoint? {
        if (bytes.size != 32) return null
        val yCopy = bytes.copyOf()
        val xSign = (yCopy[31].toInt() ushr 7) and 1
        yCopy[31] = (yCopy[31].toInt() and 0x7F).toByte()
        val y = bytesLeToBigInt(yCopy)
        if (y >= P) return null
        val x = recoverX(y, xSign) ?: return null
        return ExtPoint(x, y, BigInteger.ONE, modMul(x, y))
    }

    private fun recoverX(y: BigInteger, signBit: Int): BigInteger? {
        val y2 = modMul(y, y)
        val num = modSub(y2, BigInteger.ONE)
        val den = modAdd(modMul(D, y2), BigInteger.ONE)
        val x2 = modMul(num, den.modPow(P_MINUS_2, P))
        if (x2.signum() == 0) return if (signBit == 0) BigInteger.ZERO else null
        var x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P)
        if (modMul(x, x) != x2) {
            x = modMul(x, SQRT_M1)
        }
        if (modMul(x, x) != x2) return null
        if (x.testBit(0) != (signBit == 1)) x = P.subtract(x)
        return x
    }

    // ==================== HKDF-SHA256 (RFC 5869) ====================

    fun hkdfSha256(
        length: Int,
        ikm: ByteArray,
        salt: ByteArray? = null,
        context: ByteArray? = null,
    ): ByteArray {
        require(length in 1..(255 * 32)) { "Invalid HKDF length: $length" }
        val effectiveSalt = if (salt == null || salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val info = context ?: ByteArray(0)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val take = minOf(t.size, length - offset)
            t.copyInto(out, offset, 0, take)
            offset += take
            counter++
        }
        return out
    }

    // ==================== Reticulum Token (AES-CBC + HMAC-SHA256) ====================

    /**
     * Encrypts plaintext into the exact `RNS/Cryptography/Token.py` wire layout:
     * `IV(16B) || AES-CBC-PKCS7(plaintext) || HMAC-SHA256(signingKey, IV || ciphertext)`.
     */
    fun encryptToken(
        plaintext: ByteArray,
        signingKey: ByteArray,
        encryptionKey: ByteArray,
        iv: ByteArray? = null,
    ): ByteArray {
        val ivBytes = iv?.copyOf(16) ?: ByteArray(16).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encryptionKey, "AES"), IvParameterSpec(ivBytes))
        val ciphertext = cipher.doFinal(plaintext)
        val signedPart = ivBytes + ciphertext
        val hmac = hmacSha256(signingKey, signedPart)
        return signedPart + hmac
    }

    /**
     * Authenticates and decrypts a Reticulum Token (`IV(16) || CT || HMAC(32)`).
     * Verifies HMAC-SHA256 in constant time BEFORE attempting AES decryption.
     */
    fun decryptToken(
        token: ByteArray,
        signingKey: ByteArray,
        encryptionKey: ByteArray,
    ): ByteArray? {
        if (token.size < 16 + 16 + 32) return null
        val signedLen = token.size - 32
        val signedPart = token.copyOfRange(0, signedLen)
        val receivedHmac = token.copyOfRange(signedLen, token.size)
        val expectedHmac = hmacSha256(signingKey, signedPart)
        if (!MessageDigest.isEqual(receivedHmac, expectedHmac)) return null
        val ivBytes = signedPart.copyOfRange(0, 16)
        val ciphertext = signedPart.copyOfRange(16, signedLen)
        if (ciphertext.isEmpty() || ciphertext.size % 16 != 0) return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(encryptionKey, "AES"), IvParameterSpec(ivBytes))
            cipher.doFinal(ciphertext)
        }.getOrNull()
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    fun truncatedHash(data: ByteArray): ByteArray =
        sha256(data).copyOfRange(0, RnsPacketCodec.TRUNCATED_HASH_BYTES)

    private fun sha512(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").digest(data)

    private fun modAdd(a: BigInteger, b: BigInteger): BigInteger = a.add(b).mod(P)
    private fun modSub(a: BigInteger, b: BigInteger): BigInteger = a.subtract(b).mod(P)
    private fun modMul(a: BigInteger, b: BigInteger): BigInteger = a.multiply(b).mod(P)

    private fun bytesLeToBigInt(bytes: ByteArray): BigInteger =
        BigInteger(1, bytes.reversedArray())

    private fun bigIntToBytesLe(value: BigInteger, length: Int): ByteArray {
        val be = value.mod(P).toByteArray()
        val out = ByteArray(length)
        val srcStart = if (be.size > 1 && be[0] == 0.toByte()) 1 else 0
        val count = minOf(be.size - srcStart, length)
        for (i in 0 until count) {
            out[i] = be[be.size - 1 - i]
        }
        return out
    }
}

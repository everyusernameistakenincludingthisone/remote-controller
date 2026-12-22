package com.example.transport

import android.content.Context
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * FCast v4 TLS 1.3 in-place socket upgrade engine.
 * - Generates a pure-Java self-signed EC P-256 X.509 v3 certificate (zero external dependencies, fast on ARM v8).
 * - Computes Base64-encoded SHA-256 SubjectPublicKeyInfo (`fp`) fingerprint for mDNS TXT & `fcast://r/` QR pinning.
 * - Strictly pins the peer certificate fingerprint when `expectedFingerprint` is supplied.
 */
object FCastV4Tls {

    data class ReceiverIdentity(
        val sslContext: SSLContext,
        val fingerprintB64: String,
    )

    @Volatile
    private var cachedIdentity: ReceiverIdentity? = null

    fun getOrCreateReceiverIdentity(context: Context): ReceiverIdentity {
        cachedIdentity?.let { return it }
        synchronized(this) {
            cachedIdentity?.let { return it }
            val loaded = runCatching { loadPersistedIdentity(context) }.getOrNull()
            if (loaded != null) {
                cachedIdentity = loaded
                return loaded
            }
            val (privateKey, cert) = generateKeyAndCert()
            runCatching { persistIdentity(context, privateKey, cert) }
            val identity = buildReceiverIdentity(privateKey, cert)
            cachedIdentity = identity
            return identity
        }
    }

    fun getOrCreateReceiverIdentity(): ReceiverIdentity {
        cachedIdentity?.let { return it }
        synchronized(this) {
            cachedIdentity?.let { return it }
            val (privateKey, cert) = generateKeyAndCert()
            val identity = buildReceiverIdentity(privateKey, cert)
            cachedIdentity = identity
            return identity
        }
    }

    private fun identityDir(context: Context): File =
        File(context.noBackupFilesDir, "fcast_v4_identity").apply { mkdirs() }

    private fun loadPersistedIdentity(context: Context): ReceiverIdentity? {
        val dir = File(context.noBackupFilesDir, "fcast_v4_identity")
        val keyFile = File(dir, "receiver_ec.pk8")
        val certFile = File(dir, "receiver_ec.der")
        if (!keyFile.isFile || !certFile.isFile) return null
        val keyBytes = keyFile.readBytes()
        val certBytes = certFile.readBytes()
        val privateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keyBytes))
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
        // Regenerate if expired or close to expiry (< 30 days)
        if (cert.notAfter.time - System.currentTimeMillis() < 30L * 24L * 3600L * 1000L) return null
        return buildReceiverIdentity(privateKey, cert)
    }

    private fun persistIdentity(context: Context, privateKey: PrivateKey, cert: X509Certificate) {
        val dir = identityDir(context)
        val keyFile = File(dir, "receiver_ec.pk8")
        val certFile = File(dir, "receiver_ec.der")
        keyFile.writeBytes(privateKey.encoded)
        certFile.writeBytes(cert.encoded)
        runCatching { keyFile.setReadable(false, false); keyFile.setReadable(true, true) }
        runCatching { certFile.setReadable(false, false); certFile.setReadable(true, true) }
    }

    private fun generateKeyAndCert(): Pair<PrivateKey, X509Certificate> {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        val kp = kpg.generateKeyPair()
        val cert = generateSelfSignedX509(kp.public.encoded, kp.private)
        return kp.private to cert
    }

    private fun buildReceiverIdentity(privateKey: PrivateKey, cert: X509Certificate): ReceiverIdentity {
        val fp = computeSpkiFingerprintB64(cert)
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        val pass = charArrayOf()
        ks.setKeyEntry("fcast_v4_server", privateKey, pass, arrayOf(cert))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, pass)
        }
        val ctx = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, SecureRandom())
        }
        return ReceiverIdentity(ctx, fp)
    }

    fun computeSpkiFingerprintBytes(cert: X509Certificate): ByteArray {
        return MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
    }

    fun computeSpkiFingerprintB64(cert: X509Certificate): String {
        return Base64.encodeToString(computeSpkiFingerprintBytes(cert), Base64.NO_WRAP)
    }

    /**
     * Normalizes an FCast v4 `fp` fingerprint string (standard Base64, Base64URL with/without
     * padding, or 64-char hex) into a canonical 32-byte SHA-256 digest.
     */
    fun normalizeFingerprintBytes(raw: String): ByteArray? {
        val cleaned = raw.trim().replace(":", "").replace(" ", "")
        if (cleaned.isEmpty()) return null
        if (cleaned.length == 64 && cleaned.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return ByteArray(32) { i ->
                cleaned.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }
        val normalized = cleaned.replace('-', '+').replace('_', '/')
        val padded = when (normalized.length % 4) {
            2 -> "$normalized=="
            3 -> "$normalized="
            0 -> normalized
            else -> return null
        }
        val decoded = runCatching {
            try {
                Base64.decode(padded, Base64.NO_WRAP)
            } catch (_: RuntimeException) {
                java.util.Base64.getDecoder().decode(padded)
            }
        }.getOrNull() ?: return null
        return decoded.takeIf { it.size == 32 }
    }

    /**
     * Upgrades an existing plaintext TCP Socket to TLS 1.3 (server role) in place.
     */
    fun upgradeServerSocket(plain: Socket, identity: ReceiverIdentity): SSLSocket {
        val ssl = identity.sslContext.socketFactory.createSocket(
            plain,
            plain.inetAddress?.hostAddress ?: "localhost",
            plain.port,
            true,
        ) as SSLSocket
        ssl.useClientMode = false
        ssl.enabledProtocols = selectStrictTls13Protocol(ssl.supportedProtocols)
        ssl.startHandshake()
        return ssl
    }

    /**
     * Upgrades an existing plaintext TCP Socket to TLS 1.3 (client role) in place.
     * When [expectedFingerprintB64] is supplied (from QR code or mDNS `fp` TXT record),
     * verifies the receiver's SHA-256 SPKI fingerprint strictly and aborts on mismatch.
     */
    fun upgradeClientSocket(
        plain: Socket,
        expectedFingerprintB64: String? = null,
    ): Pair<SSLSocket, String> {
        var peerFp = ""
        val pinRaw = expectedFingerprintB64?.trim()?.takeIf { it.isNotEmpty() }
        val pinBytes = pinRaw?.let {
            normalizeFingerprintBytes(it)
                ?: throw CertificateException("Invalid FCast v4 SPKI fingerprint format")
        }
        val tm = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("Receiver presented empty certificate chain")
                val actualBytes = computeSpkiFingerprintBytes(leaf)
                peerFp = Base64.encodeToString(actualBytes, Base64.NO_WRAP)
                if (pinBytes != null && !MessageDigest.isEqual(actualBytes, pinBytes)) {
                    throw CertificateException("FCast receiver fingerprint mismatch")
                }
            }
        })
        val ctx = SSLContext.getInstance("TLS").apply {
            init(null, tm, SecureRandom())
        }
        val ssl = ctx.socketFactory.createSocket(
            plain,
            plain.inetAddress?.hostAddress ?: "localhost",
            plain.port,
            true,
        ) as SSLSocket
        ssl.useClientMode = true
        ssl.enabledProtocols = selectStrictTls13Protocol(ssl.supportedProtocols)
        ssl.startHandshake()
        return ssl to peerFp
    }

    /** FCast v4 mandates TLS 1.3 exclusively (https://docs.fcast.org). */
    internal fun selectStrictTls13Protocol(supported: Array<String>): Array<String> {
        if (!supported.contains("TLSv1.3")) {
            throw IllegalStateException("FCast v4 requires TLS 1.3, which is unavailable on this TLS stack.")
        }
        return arrayOf("TLSv1.3")
    }

    // ==================== Minimal ASN.1 DER X.509 v3 Self-Signed ECDSA Cert ====================

    private fun generateSelfSignedX509(spkiDer: ByteArray, privateKey: PrivateKey): X509Certificate {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 60_000L)
        val notAfter = Date(now + 10L * 365L * 24L * 60L * 60L * 1000L) // 10 years
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)

        // OID 1.2.840.10045.4.3.2 = ecdsa-with-SHA256
        val sigAlgId = derSeq(derOid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x04, 0x03, 0x02)))
        // CN=RC-FCast-v4
        val name = derSeq(
            derSet(
                derSeq(
                    derOid(byteArrayOf(0x55, 0x04, 0x03)),
                    derUtf8String("RC-FCast-v4"),
                )
            )
        )
        val validity = derSeq(derUtcTime(notBefore), derUtcTime(notAfter))
        val version = derContext(0, derInteger(BigInteger.valueOf(2))) // v3

        val tbs = derSeq(
            version,
            derInteger(serial),
            sigAlgId,
            name,     // issuer
            validity,
            name,     // subject
            spkiDer,  // subjectPublicKeyInfo
        )

        val sigBytes = Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey)
            update(tbs)
            sign()
        }

        val certDer = derSeq(tbs, sigAlgId, derBitString(sigBytes))
        val cf = CertificateFactory.getInstance("X.509")
        return cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 5)
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> {
                out.write(0x81)
                out.write(len)
            }
            len < 65536 -> {
                out.write(0x82)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun derSeq(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        items.forEach { out.write(it) }
        return derTag(0x30, out.toByteArray())
    }

    private fun derSet(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        items.forEach { out.write(it) }
        return derTag(0x31, out.toByteArray())
    }

    private fun derContext(num: Int, inner: ByteArray): ByteArray = derTag(0xA0 or num, inner)
    private fun derOid(encoded: ByteArray): ByteArray = derTag(0x06, encoded)
    private fun derUtf8String(text: String): ByteArray = derTag(0x0C, text.toByteArray(Charsets.UTF_8))
    private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())
    private fun derBitString(bytes: ByteArray): ByteArray = derTag(0x03, byteArrayOf(0x00) + bytes)
    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }
}

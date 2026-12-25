package com.example.transport

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.example.protocol.AtvRemoteProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Real Android TV / Google TV Remote Protocol v2 client using Mutual TLS (AndroidKeyStore RSA-2048)
 * with Protobuf pairing on port 6467 and session control on port 6466.
 */
class AtvRemoteTransport(private val scope: CoroutineScope) {

    sealed interface AtvStatus {
        data object Idle : AtvStatus
        data class Connecting(val host: String) : AtvStatus
        data class AwaitingPin(val host: String, val deviceName: String, val error: String? = null) : AtvStatus
        data class Connected(val host: String, val deviceName: String) : AtvStatus
        data class Error(val message: String) : AtvStatus
    }

    private val _status = MutableStateFlow<AtvStatus>(AtvStatus.Idle)
    val status: StateFlow<AtvStatus> = _status.asStateFlow()

    private var pairingSocket: SSLSocket? = null
    private var pairingIn: InputStream? = null
    private var pairingOut: OutputStream? = null
    private var pairingHost: String = ""
    private var pairingName: String = ""

    private var remoteSocket: SSLSocket? = null
    private var remoteOut: OutputStream? = null
    private val writeLock = Any()
    private var readerJob: Job? = null

    private var clientCert: X509Certificate? = null
    private var sslContext: SSLContext? = null

    val isConnected: Boolean get() = remoteSocket?.isConnected == true && remoteSocket?.isClosed == false

    private fun ensureTlsContext(): SSLContext {
        sslContext?.let { return it }
        val alias = "rc_atv_v2_client"
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keyStore.containsAlias(alias)) {
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_DECRYPT,
            )
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .build()
            kpg.initialize(spec)
            kpg.generateKeyPair()
        }
        clientCert = keyStore.getCertificate(alias) as? X509Certificate

        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(keyStore, null)

        // Android TV devices present self-signed local X.509 certificates; PIN challenge verifies identity.
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })

        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, trustAll, SecureRandom())
            sslContext = this
        }
    }

    suspend fun startPairing(host: String, deviceName: String = host) = withContext(Dispatchers.IO) {
        disconnect()
        pairingHost = host.trim()
        pairingName = deviceName
        _status.value = AtvStatus.Connecting(pairingHost)
        runCatching {
            val ctx = ensureTlsContext()
            val sock = ctx.socketFactory.createSocket() as SSLSocket
            sock.connect(InetSocketAddress(pairingHost, AtvRemoteProtocol.PORT_PAIRING), 6000)
            sock.soTimeout = 10_000
            sock.startHandshake()
            pairingSocket = sock
            pairingIn = sock.inputStream
            pairingOut = sock.outputStream

            pairingOut?.write(AtvRemoteProtocol.encodePairingRequest())
            pairingOut?.flush()
            val reqStatus = AtvRemoteProtocol.readDelimitedMessage(sock.inputStream)
                ?.let { AtvRemoteProtocol.extractStatus(it) }
            require(reqStatus == 200) { "TV rejected pairing request (status=${reqStatus ?: "none"})." }

            pairingOut?.write(AtvRemoteProtocol.encodePairingOption())
            pairingOut?.flush()
            val optStatus = AtvRemoteProtocol.readDelimitedMessage(sock.inputStream)
                ?.let { AtvRemoteProtocol.extractStatus(it) }
            require(optStatus == 200) { "TV rejected pairing options (status=${optStatus ?: "none"})." }

            pairingOut?.write(AtvRemoteProtocol.encodePairingConfiguration())
            pairingOut?.flush()
            val cfgStatus = AtvRemoteProtocol.readDelimitedMessage(sock.inputStream)
                ?.let { AtvRemoteProtocol.extractStatus(it) }
            require(cfgStatus == 200) { "TV rejected pairing config (status=${cfgStatus ?: "none"})." }

            _status.value = AtvStatus.AwaitingPin(pairingHost, pairingName)
        }.onFailure { err ->
            closePairingSocket()
            _status.value = AtvStatus.Error("TV pairing failed: ${err.message ?: "Check IP and TV network."}")
        }
    }

    suspend fun submitPairingPin(pin: String) = withContext(Dispatchers.IO) {
        val sock = pairingSocket ?: run {
            _status.value = AtvStatus.Error("Pairing session expired. Start pairing again.")
            return@withContext
        }
        val out = pairingOut ?: return@withContext
        val input = pairingIn ?: return@withContext
        val localPub = clientCert?.publicKey as? RSAPublicKey
        val serverPub = sock.session.peerCertificates.firstOrNull()?.publicKey as? RSAPublicKey
        if (localPub == null || serverPub == null) {
            _status.value = AtvStatus.Error("Missing TLS RSA keys for pairing handshake.")
            return@withContext
        }
        runCatching {
            val secret = AtvRemoteProtocol.computePairingChallenge(
                clientModulus = localPub.modulus,
                clientExponent = localPub.publicExponent,
                serverModulus = serverPub.modulus,
                serverExponent = serverPub.publicExponent,
                pinHex = pin,
            )
            if (!AtvRemoteProtocol.verifyPinPrefix(secret, pin)) {
                _status.value = AtvStatus.AwaitingPin(
                    host = pairingHost,
                    deviceName = pairingName,
                    error = "PIN mismatch. Double-check the 6-character hex code shown on your TV.",
                )
                return@withContext
            }
            out.write(AtvRemoteProtocol.encodePairingSecret(secret))
            out.flush()
            val ack = AtvRemoteProtocol.readDelimitedMessage(input)
            val status = ack?.let { AtvRemoteProtocol.extractStatus(it) }
            if (status == 200) {
                closePairingSocket()
                connectRemote(pairingHost, pairingName)
            } else {
                _status.value = AtvStatus.AwaitingPin(
                    host = pairingHost,
                    deviceName = pairingName,
                    error = "PIN rejected (status=${status ?: "timeout"}). Check the 6-char code on TV.",
                )
            }
        }.onFailure { err ->
            _status.value = AtvStatus.AwaitingPin(
                host = pairingHost,
                deviceName = pairingName,
                error = err.message ?: "Invalid 6-character hex PIN.",
            )
        }
    }

    suspend fun connectRemote(host: String, deviceName: String = host) = withContext(Dispatchers.IO) {
        closeRemoteSocket()
        val cleanHost = host.trim()
        _status.value = AtvStatus.Connecting(cleanHost)
        runCatching {
            val ctx = ensureTlsContext()
            val sock = ctx.socketFactory.createSocket() as SSLSocket
            sock.connect(InetSocketAddress(cleanHost, AtvRemoteProtocol.PORT_REMOTE), 6000)
            sock.soTimeout = 10_000
            sock.startHandshake()
            remoteSocket = sock
            val out = sock.outputStream
            remoteOut = out
            synchronized(writeLock) {
                out.write(AtvRemoteProtocol.encodeRemoteConfigure())
                out.flush()
            }
            sock.soTimeout = 0
            _status.value = AtvStatus.Connected(cleanHost, deviceName)

            readerJob = scope.launch(Dispatchers.IO) {
                try {
                    val input = sock.inputStream
                    while (isActive && !sock.isClosed) {
                        val frame = AtvRemoteProtocol.readDelimitedMessage(input) ?: break
                        val field = AtvRemoteProtocol.extractFirstFieldNumber(frame)
                        if (field == 8) {
                            // RemotePingRequest -> echo val1 inside RemotePingResponse
                            val pingVal = AtvRemoteProtocol.extractRemotePingVal1(frame)
                            writeRemoteFrame(AtvRemoteProtocol.encodeRemotePingResponse(pingVal))
                        }
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Socket closed or read error ends the reader loop cleanly.
                }
                if (_status.value is AtvStatus.Connected) {
                    _status.value = AtvStatus.Idle
                }
            }
        }.onFailure { err ->
            closeRemoteSocket()
            _status.value = AtvStatus.Error("TV remote connect failed: ${err.message ?: "Pair TV first."}")
        }
    }

    private fun writeRemoteFrame(bytes: ByteArray) {
        val out = remoteOut ?: return
        runCatching {
            synchronized(writeLock) {
                out.write(bytes)
                out.flush()
            }
        }
    }

    fun sendKey(keyCode: Int, direction: Int = AtvRemoteProtocol.DIR_SHORT) {
        if (!isConnected) return
        scope.launch(Dispatchers.IO) {
            writeRemoteFrame(AtvRemoteProtocol.encodeRemoteKeyInject(keyCode, direction))
        }
    }

    fun launchAppLink(uri: String) {
        if (!isConnected) return
        scope.launch(Dispatchers.IO) {
            writeRemoteFrame(AtvRemoteProtocol.encodeRemoteAppLinkLaunch(uri))
        }
    }

    fun disconnect() {
        closePairingSocket()
        closeRemoteSocket()
        _status.value = AtvStatus.Idle
    }

    private fun closePairingSocket() {
        runCatching { pairingSocket?.close() }
        pairingSocket = null
        pairingIn = null
        pairingOut = null
    }

    private fun closeRemoteSocket() {
        readerJob?.cancel()
        readerJob = null
        runCatching { remoteSocket?.close() }
        remoteSocket = null
        remoteOut = null
    }
}

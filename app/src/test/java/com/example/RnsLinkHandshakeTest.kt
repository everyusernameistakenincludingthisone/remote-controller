package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.ReticulumRepository
import com.example.reticulum.data.ReticulumStoreSnapshot
import com.example.reticulum.protocol.MsgPackCodec
import com.example.reticulum.protocol.RnsLinkCrypto
import com.example.reticulum.protocol.RnsLinkSession
import com.example.reticulum.protocol.RnsPacketCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RnsLinkHandshakeTest {

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "")
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    // ==================== RFC 7748 X25519 Test Vector ====================

    @Test
    fun `x25519 matches official RFC 7748 Alice-Bob shared secret vector`() {
        val alicePriv = hexToBytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val bobPriv = hexToBytes("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val expectedAlicePub = "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a"
        val expectedBobPub = "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f"
        val expectedShared = "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742"

        val alicePub = RnsLinkCrypto.x25519PublicFromPrivate(alicePriv)
        val bobPub = RnsLinkCrypto.x25519PublicFromPrivate(bobPriv)
        assertEquals(expectedAlicePub, bytesToHex(alicePub))
        assertEquals(expectedBobPub, bytesToHex(bobPub))

        val aliceShared = RnsLinkCrypto.x25519(alicePriv, bobPub)
        val bobShared = RnsLinkCrypto.x25519(bobPriv, alicePub)
        assertEquals(expectedShared, bytesToHex(aliceShared))
        assertEquals(expectedShared, bytesToHex(bobShared))
    }

    // ==================== RFC 8032 Ed25519 Test Vector ====================

    @Test
    fun `ed25519 matches official RFC 8032 empty-message vector and rejects tampering`() {
        val seed = hexToBytes("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
        val expectedPub = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
        val expectedSig =
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"

        val pub = RnsLinkCrypto.ed25519PublicFromSeed(seed)
        assertEquals(expectedPub, bytesToHex(pub))

        val sig = RnsLinkCrypto.signEd25519(ByteArray(0), seed)
        assertEquals(expectedSig, bytesToHex(sig))
        assertTrue(RnsLinkCrypto.verifyEd25519(ByteArray(0), sig, pub))
        assertFalse(RnsLinkCrypto.verifyEd25519(byteArrayOf(1), sig, pub))
    }

    // ==================== HKDF & Reticulum Token Tests ====================

    @Test
    fun `reticulum token encrypt-then-mac round-trips and rejects modified HMAC or ciphertext`() {
        val derived = RnsLinkCrypto.hkdfSha256(
            length = 64,
            ikm = "shared-secret-material".toByteArray(),
            salt = ByteArray(16) { it.toByte() },
            context = null,
        )
        val signKey = derived.copyOfRange(0, 32)
        val encKey = derived.copyOfRange(32, 64)
        val plain = "> Welcome to a real NomadNet site!".toByteArray(Charsets.UTF_8)

        val token = RnsLinkCrypto.encryptToken(plain, signKey, encKey)
        assertEquals(16 + ((plain.size / 16) + 1) * 16 + 32, token.size)
        assertArrayEquals(plain, RnsLinkCrypto.decryptToken(token, signKey, encKey))

        val tamperedCt = token.copyOf().also { it[20] = (it[20].toInt() xor 0xFF).toByte() }
        assertNull(RnsLinkCrypto.decryptToken(tamperedCt, signKey, encKey))

        val tamperedMac = token.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x01).toByte() }
        assertNull(RnsLinkCrypto.decryptToken(tamperedMac, signKey, encKey))
    }

    // ==================== End-to-End RNS.Link + NomadNet Website Fetch ====================

    @Test
    fun `full RNS Link handshake verifies LRPROOF decrypts CTX_RESPONSE and renders real NomadNet page`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        ReticulumRepository(context).save(ReticulumStoreSnapshot())
        val manager = ReticulumManager(context, scope) {}
        try {
            // Responder long-term identity (X25519 + Ed25519)
            val (respIdXPriv, respIdXPub) = RnsLinkCrypto.generateX25519KeyPair()
            val respIdEdSeed = RnsLinkCrypto.generateEd25519Seed()
            val respIdEdPub = RnsLinkCrypto.ed25519PublicFromSeed(respIdEdSeed)
            val respFullPub64 = respIdXPub + respIdEdPub
            val destHash = RnsLinkCrypto.truncatedHash("nomadnetwork.node".toByteArray() + respFullPub64)
            val nodeHex = RnsPacketCodec.destHashToHex(destHash)

            // 1. Responder announces itself so manager caches its 64-byte public key
            val annPayload = RnsPacketCodec.encodeAnnouncePayload(
                publicKeyBytes = respFullPub64,
                aspectName = "nomadnetwork.node",
                appData = "Live Node".toByteArray(Charsets.UTF_8),
                signer = { msg -> RnsLinkCrypto.signEd25519(msg, respIdEdSeed) },
            )
            manager.handleIncomingRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationHash = destHash,
                    packetType = RnsPacketCodec.PKT_ANNOUNCE,
                    data = annPayload,
                ),
            )

            // 2. User taps the NomadNet announcement -> opens dedicated tab and initiates PKT_LINKREQUEST
            manager.openNomadNode("Live Node", nodeHex)
            val session = manager.activeLinkSessionForNode(nodeHex)
            assertNotNull("Expected pending RnsLinkSession to be created", session)
            assertEquals(RnsLinkSession.State.PENDING, session!!.state)

            // 3. Forged LRPROOF with wrong Ed25519 key MUST be rejected
            val badSeed = RnsLinkCrypto.generateEd25519Seed()
            val (_, respEphXPub) = RnsLinkCrypto.generateX25519KeyPair()
            val forgedProof = RnsPacketCodec.encodeLrProofPayload(
                linkId = session.linkId,
                responderPublicKey = respEphXPub + respIdEdPub,
                mtu = RnsPacketCodec.DEFAULT_MTU,
                mode = RnsPacketCodec.LINK_MODE_AES256_CBC,
                signer = { msg -> RnsLinkCrypto.signEd25519(msg, badSeed) },
            )
            manager.handleIncomingRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationType = RnsPacketCodec.DEST_LINK,
                    packetType = RnsPacketCodec.PKT_PROOF,
                    destinationHash = session.linkId,
                    context = RnsPacketCodec.CTX_LRPROOF,
                    data = forgedProof,
                ),
            )
            assertEquals(RnsLinkSession.State.PENDING, session.state)

            // 4. Genuine responder generates ephemeral X25519 keypair, signs canonical LRPROOF, derives matching keys
            val (respEphXPriv, realRespEphXPub) = RnsLinkCrypto.generateX25519KeyPair()
            val validProof = RnsPacketCodec.encodeLrProofPayload(
                linkId = session.linkId,
                responderPublicKey = realRespEphXPub + respIdEdPub,
                mtu = RnsPacketCodec.DEFAULT_MTU,
                mode = RnsPacketCodec.LINK_MODE_AES256_CBC,
                signer = { msg -> RnsLinkCrypto.signEd25519(msg, respIdEdSeed) },
            )
            manager.handleIncomingRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationType = RnsPacketCodec.DEST_LINK,
                    packetType = RnsPacketCodec.PKT_PROOF,
                    destinationHash = session.linkId,
                    context = RnsPacketCodec.CTX_LRPROOF,
                    data = validProof,
                ),
            )
            assertEquals("Link should now be ACTIVE after valid LRPROOF", RnsLinkSession.State.ACTIVE, session.state)
            assertNotNull(session.rttSeconds)

            // Responder derives the EXACT same session keys independently from initiator's ephemeral X25519 pubkey
            val respShared = RnsLinkCrypto.x25519(respEphXPriv, session.ephX25519Pub)
            val respDerived = RnsLinkCrypto.hkdfSha256(64, respShared, salt = session.linkId, context = null)
            val respSignKey = respDerived.copyOfRange(0, 32)
            val respEncKey = respDerived.copyOfRange(32, 64)

            // Also verify responder's keys encrypt/decrypt symmetrically with initiator's session
            val reqPair = session.buildEncryptedRequest("/page/index.mu")
            assertNotNull(reqPair)
            val decryptedReq = RnsLinkCrypto.decryptToken(reqPair!!.second.data, respSignKey, respEncKey)
            assertNotNull("Responder must decrypt initiator's CTX_REQUEST", decryptedReq)
            val reqList = MsgPackCodec.decode(decryptedReq!!) as List<*>
            assertArrayEquals(
                RnsLinkCrypto.truncatedHash("/page/index.mu".toByteArray(Charsets.UTF_8)),
                reqList[1] as ByteArray,
            )

            // 5. Responder returns encrypted CTX_RESPONSE containing a real Micron webpage
            val livePage = "> Live NomadNet Website!\nLoaded over an encrypted RNS Link."
            val respPlain = MsgPackCodec.encode(listOf(reqPair.first, livePage.toByteArray(Charsets.UTF_8)))
            val respToken = RnsLinkCrypto.encryptToken(respPlain, respSignKey, respEncKey)
            manager.handleIncomingRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationType = RnsPacketCodec.DEST_LINK,
                    packetType = RnsPacketCodec.PKT_DATA,
                    destinationHash = session.linkId,
                    context = RnsPacketCodec.CTX_RESPONSE,
                    data = respToken,
                ),
            )

            // 6. Active NomadNet tab MUST now show the decrypted website!
            val activeTab = manager.nomadTabs.value.first { it.id == manager.activeNomadTabId.value }
            assertEquals(livePage, activeTab.micronSource)

            // Keep unused local key lint-clean
            assertEquals(32, respIdXPriv.size)
        } finally {
            manager.release()
            scope.cancel()
        }
    }

    @Test
    fun `canonical RNS Resource multi-part encrypted NomadNet page assembles and renders into exact tab`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        ReticulumRepository(context).save(ReticulumStoreSnapshot())
        val manager = ReticulumManager(context, scope) {}
        try {
            val (_, respIdXPub) = RnsLinkCrypto.generateX25519KeyPair()
            val respIdEdSeed = RnsLinkCrypto.generateEd25519Seed()
            val respIdEdPub = RnsLinkCrypto.ed25519PublicFromSeed(respIdEdSeed)
            val respFullPub64 = respIdXPub + respIdEdPub
            val destHash = RnsLinkCrypto.truncatedHash("nomadnetwork.node".toByteArray() + respFullPub64)
            val nodeHex = RnsPacketCodec.destHashToHex(destHash)

            val annPayload = RnsPacketCodec.encodeAnnouncePayload(
                publicKeyBytes = respFullPub64,
                aspectName = "nomadnetwork.node",
                appData = "Big Site".toByteArray(Charsets.UTF_8),
                signer = { msg -> RnsLinkCrypto.signEd25519(msg, respIdEdSeed) },
            )
            manager.handleIncomingRnsPacket(
                RnsPacketCodec.RnsPacket(destinationHash = destHash, packetType = RnsPacketCodec.PKT_ANNOUNCE, data = annPayload),
            )

            manager.openNomadNode("Big Site", nodeHex)
            val firstTabId = manager.activeNomadTabId.value
            val session = manager.activeLinkSessionForNode(nodeHex)!!

            // Activate link
            val (respEphXPriv, realRespEphXPub) = RnsLinkCrypto.generateX25519KeyPair()
            val validProof = RnsPacketCodec.encodeLrProofPayload(
                linkId = session.linkId,
                responderPublicKey = realRespEphXPub + respIdEdPub,
                mtu = RnsPacketCodec.DEFAULT_MTU,
                mode = RnsPacketCodec.LINK_MODE_AES256_CBC,
                signer = { msg -> RnsLinkCrypto.signEd25519(msg, respIdEdSeed) },
            )
            manager.handleIncomingRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationType = RnsPacketCodec.DEST_LINK,
                    packetType = RnsPacketCodec.PKT_PROOF,
                    destinationHash = session.linkId,
                    context = RnsPacketCodec.CTX_LRPROOF,
                    data = validProof,
                ),
            )
            assertEquals(RnsLinkSession.State.ACTIVE, session.state)
            assertTrue(manager.nomadLinkStates.value[nodeHex]?.startsWith("Encrypted") == true)

            // Responder derives matching link keys
            val respShared = RnsLinkCrypto.x25519(respEphXPriv, session.ephX25519Pub)
            val respDerived = RnsLinkCrypto.hkdfSha256(64, respShared, salt = session.linkId, context = null)
            val respSignKey = respDerived.copyOfRange(0, 32)
            val respEncKey = respDerived.copyOfRange(32, 64)

            // Build a multi-part (> 431B) encrypted canonical RNS.Resource page
            val largePage = buildString {
                appendLine("> Large Multi-Part NomadNet Page")
                repeat(20) { appendLine("Line $it: Streaming cleanly over encrypted RNS Resource parts!") }
            }.trimEnd()
            val randomHash = byteArrayOf(0x11, 0x22, 0x33, 0x44)
            val plaintextWithRandom = randomHash + largePage.toByteArray(Charsets.UTF_8)
            val encryptedBlob = RnsLinkCrypto.encryptToken(plaintextWithRandom, respSignKey, respEncKey)
            val partSize = com.example.reticulum.protocol.RnsResourceCodec.MAX_PART_SIZE
            val parts = encryptedBlob.toList().chunked(partSize).map { it.toByteArray() }
            assertTrue("Expected multi-part resource", parts.size >= 2)

            val hashmap = java.io.ByteArrayOutputStream()
            parts.forEach { p ->
                hashmap.write(com.example.reticulum.protocol.RnsResourceCodec.computeMapHash(p, randomHash))
            }
            val resourceHash = RnsLinkCrypto.sha256(largePage.toByteArray(Charsets.UTF_8) + randomHash)
            val advPlain = MsgPackCodec.encode(
                linkedMapOf<Any?, Any?>(
                    "t" to encryptedBlob.size,
                    "d" to largePage.toByteArray(Charsets.UTF_8).size,
                    "n" to parts.size,
                    "h" to resourceHash,
                    "r" to randomHash,
                    "o" to resourceHash,
                    "m" to hashmap.toByteArray(),
                    "f" to (com.example.reticulum.protocol.RnsResourceCodec.FLAG_ENCRYPTED or com.example.reticulum.protocol.RnsResourceCodec.FLAG_RESPONSE),
                ),
            )
            val advToken = RnsLinkCrypto.encryptToken(advPlain, respSignKey, respEncKey)

            // Send RESOURCE_ADV
            manager.handleIncomingRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationType = RnsPacketCodec.DEST_LINK,
                    packetType = RnsPacketCodec.PKT_DATA,
                    destinationHash = session.linkId,
                    context = RnsPacketCodec.CTX_RESOURCE_ADV,
                    data = advToken,
                ),
            )

            // Deliver parts OUT OF ORDER to verify map_hash matching
            for (p in parts.asReversed()) {
                manager.handleIncomingRnsPacket(
                    RnsPacketCodec.RnsPacket(
                        destinationType = RnsPacketCodec.DEST_LINK,
                        packetType = RnsPacketCodec.PKT_DATA,
                        destinationHash = session.linkId,
                        context = RnsPacketCodec.CTX_RESOURCE,
                        data = p,
                    ),
                )
            }

            val tab = manager.nomadTabs.value.first { it.id == firstTabId }
            assertEquals(largePage, tab.micronSource)

            // Verify canonical RESOURCE_REQ and RESOURCE_PRF wire format directly
            val parsedAdv = com.example.reticulum.protocol.RnsResourceCodec.parseCanonicalAdv(advPlain)!!
            val receiver = com.example.reticulum.protocol.RnsResourceCodec.CanonicalResourceReceiver(parsedAdv)
            val reqPkt = receiver.buildNextRequestPacket(session.linkId)!!
            assertEquals(RnsPacketCodec.CTX_RESOURCE_REQ, reqPkt.context)
            assertEquals(com.example.reticulum.protocol.RnsResourceCodec.HASHMAP_IS_NOT_EXHAUSTED, reqPkt.data[0])
            assertEquals(1 + 32 + parts.size * 4, reqPkt.data.size)

            val prfPkt = receiver.buildProofPacket(session.linkId, largePage.toByteArray(Charsets.UTF_8))
            assertEquals(RnsPacketCodec.CTX_RESOURCE_PRF, prfPkt.context)
            assertEquals(64, prfPkt.data.size)
        } finally {
            manager.release()
            scope.cancel()
        }
    }

    @Test
    fun `unsent or expired pending link is replaced instead of hanging forever and case-insensitive ops work`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        ReticulumRepository(context).save(ReticulumStoreSnapshot())
        val manager = ReticulumManager(context, scope) {}
        try {
            val nodeHex = "deadbeefcafebabe0123456789abcdef"
            // First open while offline creates an unsent PENDING link
            manager.openNomadNode("Test Node", nodeHex)
            val firstSession = manager.activeLinkSessionForNode(nodeHex)!!
            assertFalse(firstSession.sentOnWire)
            assertEquals(RnsLinkSession.State.PENDING, firstSession.state)

            // Retry MUST replace the unsent link rather than reusing it forever
            manager.openNomadAddress(nodeHex)
            val secondSession = manager.activeLinkSessionForNode(nodeHex)!!
            assertEquals(RnsLinkSession.State.CLOSED, firstSession.state)
            assertEquals(RnsLinkSession.State.PENDING, secondSession.state)
            assertTrue("Expected fresh linkId on retry", !firstSession.linkId.contentEquals(secondSession.linkId))

            // Case-insensitive bookmark, trust pin, and identify cleanup
            manager.bookmarkNomadPage("Site", "nomadnetwork://${nodeHex.uppercase()}:/page/index.mu")
            manager.bookmarkNomadPage("Site Updated", "nomadnetwork://$nodeHex:/page/index.mu")
            assertEquals(1, manager.store.value.bookmarks.size)

            manager.trustPinNomadPage("$nodeHex:/page/index.mu", "> v1")
            manager.deleteNomadTrustPin("${nodeHex.uppercase()}:/page/index.mu")
            assertTrue(manager.store.value.trustPins.isEmpty())

            manager.identifyOnNomadNode(nodeHex)
            assertTrue(manager.identifiedNodes.value.containsKey(nodeHex))
            manager.clearNomadIdentify(nodeHex.uppercase())
            assertFalse(manager.identifiedNodes.value.containsKey(nodeHex))

            // Closing the last tab for the node cleans up its link state
            val tabId = manager.activeNomadTabId.value
            manager.closeNomadTab(tabId)
            assertNull(manager.activeLinkSessionForNode(nodeHex))
            assertFalse(manager.nomadLinkStates.value.containsKey(nodeHex))
        } finally {
            manager.release()
            scope.cancel()
        }
    }
}

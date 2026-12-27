package com.example.reticulum

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.util.Base64
import com.example.model.PowerMode
import com.example.reticulum.audio.LxstAudioEngine
import com.example.reticulum.audio.ReticulumRingtonePlayer
import com.example.reticulum.data.*
import com.example.reticulum.protocol.LxmfCodec
import com.example.reticulum.protocol.MsgPackCodec
import com.example.reticulum.protocol.RnsIdentityCrypto
import com.example.reticulum.protocol.RnsPacketCodec
import com.example.reticulum.protocol.RnsSharedInstanceClient
import com.example.reticulum.protocol.RrcWireProtocol
import com.example.security.AppSecurityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Single decoupled facade for the entire Reticulum Communication Suite.
 * Disabling `reticulumEnabled` disconnects sockets, stops ringtone & audio, and leaves RC Core untouched.
 */
class ReticulumManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onMessage: (String) -> Unit,
) {
    private val repository = ReticulumRepository(context)
    val sharedClient = RnsSharedInstanceClient(scope)
    val ringtone = ReticulumRingtonePlayer(context)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    val audioEngine = LxstAudioEngine(scope, audioManager) { packed ->
        val peer = _activeCall.value?.peerAddress
            ?: _store.value.partyLineRooms.firstOrNull { it.id == _activePartyLineId.value }?.hostAddress
            ?: if (_radioBroadcasting.value && _activeRadioStationId.value != null) activeIdentity.destinationAddress else null
            ?: return@LxstAudioEngine
        sharedClient.sendRnsPacket(
            RnsPacketCodec.RnsPacket(
                destinationHash = RnsPacketCodec.hexToDestHash(peer),
                packetType = RnsPacketCodec.PKT_DATA,
                data = packed,
            ),
        )
    }
    val micLevel: StateFlow<Float> = audioEngine.micLevel

    private val _store = MutableStateFlow(repository.load())
    val store: StateFlow<ReticulumStoreSnapshot> = _store.asStateFlow()

    private val _activeModule = MutableStateFlow(ReticulumModule.CHAT)
    val activeModule: StateFlow<ReticulumModule> = _activeModule.asStateFlow()

    private val _reticulumOpen = MutableStateFlow(false)
    val reticulumOpen: StateFlow<Boolean> = _reticulumOpen.asStateFlow()

    private val _activeCall = MutableStateFlow<ActiveCallState?>(null)
    val activeCall: StateFlow<ActiveCallState?> = _activeCall.asStateFlow()

    private val _incomingCall = MutableStateFlow<IncomingCallOffer?>(null)
    val incomingCall: StateFlow<IncomingCallOffer?> = _incomingCall.asStateFlow()

    private val _callElapsedSec = MutableStateFlow(0)
    val callElapsedSec: StateFlow<Int> = _callElapsedSec.asStateFlow()

    private val _unlockedIdentityIds = MutableStateFlow<Set<String>>(emptySet())
    val unlockedIdentityIds: StateFlow<Set<String>> = _unlockedIdentityIds.asStateFlow()

    // NomadNet tabs & trust warning state
    private val _nomadTabs = MutableStateFlow(
        listOf(
            NomadTab(
                title = "Home",
                address = "local://welcome.mu",
                micronSource = DEFAULT_WELCOME_MU,
                isPrivate = false,
            ),
        ),
    )
    val nomadTabs: StateFlow<List<NomadTab>> = _nomadTabs.asStateFlow()
    private val _activeNomadTabId = MutableStateFlow(_nomadTabs.value.first().id)
    val activeNomadTabId: StateFlow<String> = _activeNomadTabId.asStateFlow()

    private val _nomadKeyWarning = MutableStateFlow<Pair<String, String>?>(null) // address to newFingerprint
    val nomadKeyWarning: StateFlow<Pair<String, String>?> = _nomadKeyWarning.asStateFlow()

    private val _nomadIdentityLogin = MutableStateFlow(false)
    val nomadIdentityLogin: StateFlow<Boolean> = _nomadIdentityLogin.asStateFlow()

    // Per-node Link.identify() state: node address -> identity hash fingerprint that was sent
    private val _identifiedNodes = MutableStateFlow<Map<String, String>>(emptyMap())
    val identifiedNodes: StateFlow<Map<String, String>> = _identifiedNodes.asStateFlow()

    // Incoming remote CTX_LINKIDENTIFY (0xFB) peer fingerprints observed on the wire
    private val _incomingPeerIdentities = MutableStateFlow<Map<String, String>>(emptyMap())
    val incomingPeerIdentities: StateFlow<Map<String, String>> = _incomingPeerIdentities.asStateFlow()

    // PartyLine live audio state
    private val _activePartyLineId = MutableStateFlow<String?>(null)
    val activePartyLineId: StateFlow<String?> = _activePartyLineId.asStateFlow()
    private val _partyMuted = MutableStateFlow(false)
    val partyMuted: StateFlow<Boolean> = _partyMuted.asStateFlow()
    private val _partyDeafened = MutableStateFlow(false)
    val partyDeafened: StateFlow<Boolean> = _partyDeafened.asStateFlow()
    private val _partyPttActive = MutableStateFlow(false)
    val partyPttActive: StateFlow<Boolean> = _partyPttActive.asStateFlow()

    // Radio-LXST playback/broadcast state
    private var radioPlayer: MediaPlayer? = null
    private val _activeRadioStationId = MutableStateFlow<String?>(null)
    val activeRadioStationId: StateFlow<String?> = _activeRadioStationId.asStateFlow()
    private val _radioBroadcasting = MutableStateFlow(false)
    val radioBroadcasting: StateFlow<Boolean> = _radioBroadcasting.asStateFlow()
    private val _radioVolume = MutableStateFlow(0.85f)
    val radioVolume: StateFlow<Float> = _radioVolume.asStateFlow()
    private val _radioOutputRoute = MutableStateFlow(AudioOutputRoute.SPEAKER)
    val radioOutputRoute: StateFlow<AudioOutputRoute> = _radioOutputRoute.asStateFlow()
    private val _radioCurrentTrackIndex = MutableStateFlow(0)
    val radioCurrentTrackIndex: StateFlow<Int> = _radioCurrentTrackIndex.asStateFlow()
    private val _radioCurrentTrackLabel = MutableStateFlow("")
    val radioCurrentTrackLabel: StateFlow<String> = _radioCurrentTrackLabel.asStateFlow()

    // Prefill handoff between modules (Announcement / Network Map / Hub / RRC /msg -> target module)
    private val _prefillPeerAddress = MutableStateFlow<String?>(null)
    val prefillPeerAddress: StateFlow<String?> = _prefillPeerAddress.asStateFlow()
    private val _prefillPeerName = MutableStateFlow<String?>(null)
    val prefillPeerName: StateFlow<String?> = _prefillPeerName.asStateFlow()
    private val _prefillDraftText = MutableStateFlow<String?>(null)
    val prefillDraftText: StateFlow<String?> = _prefillDraftText.asStateFlow()
    private val _prefillStartCall = MutableStateFlow(false)
    val prefillStartCall: StateFlow<Boolean> = _prefillStartCall.asStateFlow()
    private val _prefillChatTab = MutableStateFlow<Int?>(null)
    val prefillChatTab: StateFlow<Int?> = _prefillChatTab.asStateFlow()
    private val _prefillRrcHubId = MutableStateFlow<String?>(null)
    val prefillRrcHubId: StateFlow<String?> = _prefillRrcHubId.asStateFlow()
    private val _prefillPartyLineId = MutableStateFlow<String?>(null)
    val prefillPartyLineId: StateFlow<String?> = _prefillPartyLineId.asStateFlow()
    private val _prefillRadioStationId = MutableStateFlow<String?>(null)
    val prefillRadioStationId: StateFlow<String?> = _prefillRadioStationId.asStateFlow()
    private val _prefillBbsServerId = MutableStateFlow<String?>(null)
    val prefillBbsServerId: StateFlow<String?> = _prefillBbsServerId.asStateFlow()

    // Live mesh telemetry events for Network Map Live View
    private val _meshEvents = MutableStateFlow<List<MeshEvent>>(emptyList())
    val meshEvents: StateFlow<List<MeshEvent>> = _meshEvents.asStateFlow()

    private var callTimerJob: Job? = null
    private var frameCollectorJob: Job? = null
    private var packetCollectorJob: Job? = null
    private var saveJob: Job? = null
    @Volatile private var dirtyForSave = false

    init {
        sharedClient.setSelfDestinationHash(activeIdentity.destinationAddress)
        sharedClient.onConnected = { broadcastSelfAnnounce("lxmf.delivery") }
        frameCollectorJob = scope.launch {
            sharedClient.incomingFrames.collect { frame -> handleIncomingWireFrame(frame) }
        }
        packetCollectorJob = scope.launch {
            sharedClient.incomingPackets.collect { pkt -> handleIncomingRnsPacket(pkt) }
        }
    }

    val activeIdentity: RnsIdentity
        get() = _store.value.let { s ->
            s.identities.firstOrNull { it.id == s.activeIdentityId } ?: s.identities.first()
        }

    fun isActiveIdentityLocked(): Boolean {
        val id = activeIdentity
        return id.lockEnabled && (id.lockPinHash != null || id.lockBiometric) && id.id !in _unlockedIdentityIds.value
    }

    fun unlockActiveIdentity() {
        _unlockedIdentityIds.value = _unlockedIdentityIds.value + activeIdentity.id
    }

    fun verifyActiveIdentityPin(pin: String): Boolean {
        val id = activeIdentity
        val h = id.lockPinHash ?: return false
        val s = id.lockPinSalt ?: return false
        return AppSecurityManager.verifyPin(pin, h, s)
    }

    fun lockAllIdentities() {
        _unlockedIdentityIds.value = emptySet()
    }

    fun lockIdentity(id: String) {
        _unlockedIdentityIds.value = _unlockedIdentityIds.value - id
    }

    fun openModule(module: ReticulumModule) {
        _activeModule.value = module
        _reticulumOpen.value = true
    }

    fun closeSuite() {
        _reticulumOpen.value = false
    }

    fun applyConnectionConfig(enabled: Boolean, host: String, port: Int, powerMode: PowerMode) {
        sharedClient.setPowerMode(powerMode)
        sharedClient.setSelfDestinationHash(activeIdentity.destinationAddress)
        if (!enabled) {
            stopRingtoneAndCut("Reticulum disabled")
        } else {
            sharedClient.connect(host, port)
        }
    }

    fun testRingtone() = ringtone.toggleTestRingtone()
    fun stopRingtone() = ringtone.stop()

    fun stopRingtoneAndCut(reason: String = "Kill switch") {
        ringtone.stop()
        _incomingCall.value = null
        endActiveCall(recordMissed = false)
        leavePartyLine()
        stopRadio()
        audioEngine.stop()
        sharedClient.disconnect()
        _identifiedNodes.value = emptyMap()
        _incomingPeerIdentities.value = emptyMap()
        lockAllIdentities()
        if (reason != "Reticulum disabled") {
            _reticulumOpen.value = false
        }
    }

    // ==================== Incoming & Active LXST Calls ====================

    fun simulateOrReceiveIncomingCall(name: String, address: String, profile: LxstVoiceProfile = LxstVoiceProfile.OPUS_VOICE) {
        if (_activeCall.value != null || _incomingCall.value != null) {
            recordCall(name, address, CallDirection.MISSED, profile, 0)
            return
        }
        _incomingCall.value = IncomingCallOffer(
            callerName = name.ifBlank { RnsIdentityCrypto.shortAddress(address) },
            callerAddress = address,
            voiceProfile = profile,
        )
        ringtone.startRinging(forceAudiblePreview = false)
    }

    fun answerIncomingCall() {
        val offer = _incomingCall.value ?: return
        ringtone.stop()
        _incomingCall.value = null
        _activeCall.value = ActiveCallState(
            peerName = offer.callerName,
            peerAddress = offer.callerAddress,
            incoming = true,
            connected = true,
            voiceProfile = offer.voiceProfile,
        )
        audioEngine.applyOutputRoute(AudioOutputRoute.SPEAKER)
        audioEngine.setMuted(false)
        audioEngine.setDeafened(false)
        audioEngine.start(offer.voiceProfile, enableCapture = true, enablePlayback = true)
        startCallTimer()
        sendLxstControlFrame(offer.callerAddress, "answer", offer.voiceProfile)
    }

    fun declineIncomingCall() {
        val offer = _incomingCall.value ?: return
        ringtone.stop()
        _incomingCall.value = null
        recordCall(offer.callerName, offer.callerAddress, CallDirection.MISSED, offer.voiceProfile, 0)
        sendLxstControlFrame(offer.callerAddress, "decline", offer.voiceProfile)
    }

    fun startOutgoingCall(name: String, address: String, profile: LxstVoiceProfile = LxstVoiceProfile.OPUS_VOICE) {
        ringtone.stop()
        val cleanAddr = address.trim()
        if (cleanAddr.isBlank()) {
            onMessage("Enter a peer address first")
            return
        }
        _activeCall.value = ActiveCallState(
            peerName = name.ifBlank { RnsIdentityCrypto.shortAddress(cleanAddr) },
            peerAddress = cleanAddr,
            incoming = false,
            connected = true,
            voiceProfile = profile,
        )
        audioEngine.applyOutputRoute(AudioOutputRoute.SPEAKER)
        audioEngine.setMuted(false)
        audioEngine.setDeafened(false)
        audioEngine.start(profile, enableCapture = true, enablePlayback = true)
        startCallTimer()
        sendLxstControlFrame(cleanAddr, "invite", profile)
    }

    fun toggleCallMute() {
        val next = _activeCall.value?.let { it.copy(muted = !it.muted) } ?: return
        _activeCall.value = next
        audioEngine.setMuted(next.muted)
    }

    fun toggleCallSpeaker() {
        val next = _activeCall.value?.let { it.copy(speakerOn = !it.speakerOn) } ?: return
        _activeCall.value = next
        audioEngine.applyOutputRoute(if (next.speakerOn) AudioOutputRoute.SPEAKER else AudioOutputRoute.EARPIECE)
    }

    fun setAudioOutputRoute(route: AudioOutputRoute) {
        audioEngine.applyOutputRoute(route)
        _activeCall.value = _activeCall.value?.copy(speakerOn = route == AudioOutputRoute.SPEAKER)
        _radioOutputRoute.value = route
    }

    fun clearCallHistory() {
        mutate { s -> s.copy(callHistory = emptyList()) }
        onMessage("Cleared call history")
    }

    fun endActiveCall(recordMissed: Boolean = false) {
        ringtone.stop()
        audioEngine.stop()
        callTimerJob?.cancel()
        callTimerJob = null
        val active = _activeCall.value
        val dur = _callElapsedSec.value
        _activeCall.value = null
        _callElapsedSec.value = 0
        if (active != null) {
            recordCall(
                name = active.peerName,
                address = active.peerAddress,
                direction = if (recordMissed) CallDirection.MISSED else if (active.incoming) CallDirection.INCOMING else CallDirection.OUTGOING,
                profile = active.voiceProfile,
                durationSec = dur,
            )
            sendLxstControlFrame(active.peerAddress, "hangup", active.voiceProfile)
        }
    }

    private fun startCallTimer() {
        callTimerJob?.cancel()
        _callElapsedSec.value = 0
        callTimerJob = scope.launch {
            while (isActive && _activeCall.value != null) {
                delay(1000L)
                _callElapsedSec.value += 1
            }
        }
    }

    private fun recordCall(name: String, address: String, direction: CallDirection, profile: LxstVoiceProfile, durationSec: Int) {
        mutate { s ->
            val rec = CallRecord(
                ownerIdentityId = activeIdentity.id,
                peerName = name,
                peerAddress = address,
                direction = direction,
                voiceProfile = profile,
                durationSec = durationSec,
            )
            s.copy(callHistory = (listOf(rec) + s.callHistory).take(200))
        }
    }

    private fun sendLxstControlFrame(peerAddress: String, action: String, profile: LxstVoiceProfile) {
        val payload = MsgPackCodec.encode(
            linkedMapOf<Any?, Any?>(
                0 to "lxst.ctrl",
                1 to action,
                2 to activeIdentity.destinationAddress,
                3 to peerAddress,
                4 to profile.name,
                5 to (System.currentTimeMillis() / 1000L),
            ),
        )
        val ok = sharedClient.sendRnsPacket(
            RnsPacketCodec.RnsPacket(
                destinationHash = RnsPacketCodec.hexToDestHash(peerAddress),
                packetType = RnsPacketCodec.PKT_DATA,
                data = payload,
            ),
        )
        recordMeshEvent(if (ok) "TX" else "LOCAL", "lxst.telephony", "Call $action → ${resolvePeerName(peerAddress)}", peerAddress)
    }

    // ==================== Chat (LXMF) & Paper Messages & Propagation Nodes ====================

    fun sendChatMessage(
        peerName: String,
        peerAddress: String,
        body: String,
        method: LxmfDeliveryMethod,
        title: String = "",
        attachments: List<ChatAttachmentMeta> = emptyList(),
        filePayloads: List<LxmfCodec.FileAttachment> = emptyList(),
        imagePayload: LxmfCodec.ImageAttachment? = null,
        audioPayload: LxmfCodec.AudioAttachment? = null,
    ) {
        val text = body.trim()
        val addr = peerAddress.trim()
        if ((text.isEmpty() && attachments.isEmpty()) || addr.isEmpty()) return

        val myId = activeIdentity
        val msgId = UUID.randomUUID().toString()
        val nowMs = System.currentTimeMillis()
        val cleanTitle = title.trim()

        // Insert immediately for snappy UI, then encode/stamp/send off the main thread.
        mutate { s ->
            val existing = s.threads.firstOrNull { it.ownerIdentityId == myId.id && it.peerAddress == addr }
            val threadId = existing?.id ?: UUID.randomUUID().toString()
            val msg = ChatMessage(
                id = msgId,
                threadId = threadId,
                senderAddress = myId.destinationAddress,
                title = cleanTitle,
                body = text,
                outgoing = true,
                deliveryMethod = method,
                status = "Sending…",
                timestampMs = nowMs,
                attachments = attachments,
            )
            val updatedThread = if (existing != null) {
                existing.copy(
                    peerName = peerName.ifBlank { existing.peerName },
                    deliveryMethod = method,
                    updatedAtMs = nowMs,
                    messages = existing.messages + msg,
                )
            } else {
                ChatThread(
                    id = threadId,
                    ownerIdentityId = myId.id,
                    peerName = peerName.ifBlank { RnsIdentityCrypto.shortAddress(addr) },
                    peerAddress = addr,
                    deliveryMethod = method,
                    updatedAtMs = nowMs,
                    messages = listOf(msg),
                )
            }
            s.copy(threads = listOf(updatedThread) + s.threads.filterNot { it.id == threadId })
        }

        scope.launch(Dispatchers.IO) {
            val lxmfMsg = LxmfCodec.LxmfMessage(
                destinationHash = RnsPacketCodec.hexToDestHash(addr),
                sourceHash = RnsPacketCodec.hexToDestHash(myId.destinationAddress),
                timestampSec = nowMs / 1000.0,
                title = cleanTitle,
                content = text,
                fileAttachments = filePayloads,
                image = imagePayload,
                audio = audioPayload,
            )
            val wireBytes = LxmfCodec.encode(lxmfMsg) { signable ->
                RnsIdentityCrypto.signPayload(signable, myId.encryptedPrivateKey, myId.algorithm)
            }
            val (_, statusLabel) = if (method == LxmfDeliveryMethod.PROPAGATED) {
                sendViaPropagationNodes(wireBytes)
            } else {
                val ok = sharedClient.sendRnsPacket(
                    RnsPacketCodec.RnsPacket(
                        destinationHash = lxmfMsg.destinationHash,
                        propagationType = RnsPacketCodec.PROP_BROADCAST,
                        packetType = RnsPacketCodec.PKT_DATA,
                        data = wireBytes,
                    ),
                )
                ok to if (ok) "Sent" else "Queued (Offline)"
            }
            recordMeshEvent(
                direction = if (statusLabel.startsWith("Sent") || statusLabel.startsWith("Failover")) "TX" else "LOCAL",
                aspect = if (method == LxmfDeliveryMethod.PROPAGATED) LxmfCodec.PROP_ANNOUNCE_ASPECT else "lxmf.delivery",
                summary = "$statusLabel → ${resolvePeerName(addr)}",
                peerAddress = addr,
            )
            mutate { s ->
                s.copy(
                    threads = s.threads.map { t ->
                        if (t.ownerIdentityId != myId.id || t.peerAddress != addr) t else t.copy(
                            messages = t.messages.map { m -> if (m.id == msgId) m.copy(status = statusLabel) else m },
                        )
                    },
                )
            }
        }
    }

    fun exportMessageAsPaperUri(peerAddress: String, msg: ChatMessage): String {
        val myId = activeIdentity
        val lxmfMsg = LxmfCodec.LxmfMessage(
            destinationHash = RnsPacketCodec.hexToDestHash(peerAddress),
            sourceHash = RnsPacketCodec.hexToDestHash(if (msg.outgoing) myId.destinationAddress else msg.senderAddress),
            timestampSec = msg.timestampMs / 1000.0,
            title = msg.title,
            content = msg.body,
        )
        return LxmfCodec.encodePaperUri(lxmfMsg) { signable ->
            RnsIdentityCrypto.signPayload(signable, myId.encryptedPrivateKey, myId.algorithm)
        }
    }

    /** Creates a standalone signed or unsigned LXMF Paper Message (`lxm://`) URI. */
    fun createPaperMessageUri(
        recipientAddress: String,
        title: String,
        body: String,
        sign: Boolean = true,
    ): String {
        val myId = activeIdentity
        val destHex = recipientAddress.trim().ifBlank { myId.destinationAddress }
        val lxmfMsg = LxmfCodec.LxmfMessage(
            destinationHash = RnsPacketCodec.hexToDestHash(destHex),
            sourceHash = RnsPacketCodec.hexToDestHash(myId.destinationAddress),
            timestampSec = System.currentTimeMillis() / 1000.0,
            title = title.trim(),
            content = body.trim(),
        )
        val uri = LxmfCodec.encodePaperUri(
            message = lxmfMsg,
            signer = if (sign) { signable -> RnsIdentityCrypto.signPayload(signable, myId.encryptedPrivateKey, myId.algorithm) } else null,
        )
        recordMeshEvent("LOCAL", "lxmf.delivery", "Created paper message (${uri.length} chars)", destHex)
        return uri
    }

    /** Saves a newly created paper message into the recipient's local chat thread for tracking. */
    fun savePaperMessageToThread(
        recipientAddress: String,
        title: String,
        body: String,
    ) {
        val myId = activeIdentity
        val addr = recipientAddress.trim().ifBlank { return }
        val nowMs = System.currentTimeMillis()
        val resolvedName = resolvePeerName(addr)
        mutate { s ->
            val existing = s.threads.firstOrNull { it.ownerIdentityId == myId.id && it.peerAddress == addr }
            val threadId = existing?.id ?: UUID.randomUUID().toString()
            val msg = ChatMessage(
                threadId = threadId,
                senderAddress = myId.destinationAddress,
                title = title.trim(),
                body = body.trim(),
                outgoing = true,
                deliveryMethod = LxmfDeliveryMethod.OPPORTUNISTIC,
                timestampMs = nowMs,
                status = "Paper (lxm://)",
            )
            val thread = existing?.copy(peerName = resolvedName, updatedAtMs = nowMs, messages = existing.messages + msg)
                ?: ChatThread(id = threadId, ownerIdentityId = myId.id, peerName = resolvedName, peerAddress = addr, deliveryMethod = LxmfDeliveryMethod.OPPORTUNISTIC, updatedAtMs = nowMs, messages = listOf(msg))
            s.copy(threads = listOf(thread) + s.threads.filterNot { it.id == threadId })
        }
        onMessage("Saved paper message to thread")
    }

    fun importPaperUri(rawUri: String): Boolean {
        val decoded = LxmfCodec.decodePaperUri(rawUri) ?: run {
            onMessage("Invalid lxm:// paper message URI")
            return false
        }
        val fromHex = RnsPacketCodec.destHashToHex(decoded.sourceHash)
        val myId = activeIdentity
        val atts = buildList {
            decoded.fileAttachments.forEach {
                add(ChatAttachmentMeta(kind = "file", fileName = it.fileName, sizeBytes = it.bytes.size.toLong()))
            }
            decoded.image?.let {
                add(ChatAttachmentMeta(kind = "image", fileName = "image.${it.extension}", sizeBytes = it.bytes.size.toLong()))
            }
            decoded.audio?.let {
                add(ChatAttachmentMeta(kind = "audio", fileName = "audio.bin", sizeBytes = it.bytes.size.toLong()))
            }
        }
        mutate { s ->
            val existing = s.threads.firstOrNull { it.ownerIdentityId == myId.id && it.peerAddress == fromHex }
            val threadId = existing?.id ?: UUID.randomUUID().toString()
            val msg = ChatMessage(
                threadId = threadId,
                senderAddress = fromHex,
                title = decoded.title,
                body = decoded.content.ifBlank { "(Paper Message)" },
                outgoing = false,
                deliveryMethod = LxmfDeliveryMethod.OPPORTUNISTIC,
                timestampMs = (decoded.timestampSec * 1000.0).toLong().takeIf { it > 0 } ?: System.currentTimeMillis(),
                status = "Paper (lxm://)",
                attachments = atts,
            )
            val thread = existing?.copy(updatedAtMs = msg.timestampMs, messages = existing.messages + msg)
                ?: ChatThread(id = threadId, ownerIdentityId = myId.id, peerName = RnsIdentityCrypto.shortAddress(fromHex), peerAddress = fromHex, messages = listOf(msg))
            s.copy(threads = listOf(thread) + s.threads.filterNot { it.id == threadId })
        }
        onMessage("Imported lxm:// paper message")
        return true
    }

    fun retryChatMessage(peerAddress: String, msg: ChatMessage) {
        val myId = activeIdentity
        val lxmfMsg = LxmfCodec.LxmfMessage(
            destinationHash = RnsPacketCodec.hexToDestHash(peerAddress),
            sourceHash = RnsPacketCodec.hexToDestHash(myId.destinationAddress),
            title = msg.title,
            content = msg.body,
        )
        val wire = LxmfCodec.encode(lxmfMsg) { signable ->
            RnsIdentityCrypto.signPayload(signable, myId.encryptedPrivateKey, myId.algorithm)
        }
        val ok = sharedClient.sendRnsPacket(
            RnsPacketCodec.RnsPacket(destinationHash = lxmfMsg.destinationHash, packetType = RnsPacketCodec.PKT_DATA, data = wire),
        )
        mutate { s ->
            s.copy(
                threads = s.threads.map { t ->
                    if (t.id != msg.threadId) t else t.copy(
                        messages = t.messages.map { m ->
                            if (m.id != msg.id) m else m.copy(status = if (ok) "Sent" else "Queued (Retry)")
                        },
                    )
                },
            )
        }
        onMessage(if (ok) "Message sent" else "Still offline — kept queued")
    }

    fun editChatMessage(threadId: String, messageId: String, newBody: String) {
        val clean = newBody.trim()
        if (clean.isEmpty()) return
        mutate { s ->
            s.copy(
                threads = s.threads.map { t ->
                    if (t.id != threadId) t else t.copy(
                        messages = t.messages.map { m ->
                            if (m.id != messageId) m else m.copy(body = clean, editedAtMs = System.currentTimeMillis())
                        },
                    )
                },
            )
        }
    }

    fun deleteChatMessage(threadId: String, messageId: String) {
        mutate { s ->
            s.copy(
                threads = s.threads.map { t ->
                    if (t.id != threadId) t else t.copy(messages = t.messages.filterNot { it.id == messageId })
                },
            )
        }
    }

    fun deleteChatThread(threadId: String) {
        mutate { s -> s.copy(threads = s.threads.filterNot { it.id == threadId }) }
    }

    fun upsertContact(name: String, address: String, notes: String = "") {
        val addr = address.trim()
        if (addr.isBlank()) return
        mutate { s ->
            val existing = s.contacts.firstOrNull { it.address.equals(addr, ignoreCase = true) }
            val clean = if (existing != null) {
                existing.copy(
                    name = name.trim().ifBlank { existing.name },
                    address = addr,
                    notes = notes.trim(),
                )
            } else {
                RnsContact(
                    name = name.trim().ifBlank { RnsIdentityCrypto.shortAddress(addr) },
                    address = addr,
                    notes = notes.trim(),
                )
            }
            val rest = s.contacts.filterNot { it.address.equals(addr, ignoreCase = true) }
            s.copy(contacts = listOf(clean) + rest)
        }
        onMessage("Saved contact")
    }

    fun updateContact(id: String, name: String, address: String, notes: String) {
        val addr = address.trim()
        if (addr.isBlank()) return
        mutate { s ->
            s.copy(contacts = s.contacts.map { c ->
                if (c.id != id) c else c.copy(
                    name = name.trim().ifBlank { RnsIdentityCrypto.shortAddress(addr) },
                    address = addr,
                    notes = notes.trim(),
                )
            })
        }
        onMessage("Updated contact")
    }

    fun toggleContactPinned(id: String) {
        mutate { s ->
            s.copy(contacts = s.contacts.map { c -> if (c.id == id) c.copy(pinned = !c.pinned) else c })
        }
    }

    fun deleteContact(id: String) {
        mutate { s -> s.copy(contacts = s.contacts.filterNot { it.id == id }) }
    }

    private fun sendViaPropagationNodes(wireBytes: ByteArray): Pair<Boolean, String> {
        val snap = _store.value
        val ordered = snap.propagationNodes
            .filter { it.enabled }
            .sortedWith(compareByDescending<PropagationNode> { it.active }.thenBy { it.priority })
        if (ordered.isEmpty()) return false to "Queued (No Node)"

        val candidates = if (snap.autoFailoverPropagation) ordered else ordered.take(1)
        val sizeKb = (wireBytes.size + 1023) / 1024
        var stampTimedOut = false
        for ((idx, node) in candidates.withIndex()) {
            if (sizeKb > node.perTransferLimitKb) continue
            val payload = if (node.stampCost > 0) {
                val nonce = LxmfCodec.generateStampNonce(wireBytes, node.stampCost, maxIterations = 25_000)
                if (nonce == null) {
                    stampTimedOut = true
                    continue
                }
                wireBytes + nonce
            } else wireBytes
            val ok = sharedClient.sendRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationHash = RnsPacketCodec.hexToDestHash(node.address),
                    propagationType = RnsPacketCodec.PROP_TRANSPORT,
                    packetType = RnsPacketCodec.PKT_DATA,
                    context = RnsPacketCodec.CTX_NONE,
                    data = payload,
                ),
            )
            if (ok) {
                val label = if (idx == 0) "Sent via ${node.name}" else "Failover → ${node.name}"
                return true to label
            }
        }
        return if (stampTimedOut) false to "Queued (Stamp timeout)"
        else false to "Queued (${candidates.size} Node${if (candidates.size == 1) "" else "s"})"
    }

    fun upsertPropagationNode(
        id: String?,
        name: String,
        address: String,
        makeActive: Boolean = true,
        stampCost: Int = 0,
        perTransferLimitKb: Int = 256,
        enabled: Boolean = true,
    ) {
        val addr = address.trim()
        if (addr.isBlank()) return
        mutate { s ->
            val targetId = id ?: UUID.randomUUID().toString()
            val prev = s.propagationNodes.firstOrNull { it.id == targetId }
            val priority = prev?.priority ?: s.propagationNodes.size
            val entry = PropagationNode(
                id = targetId,
                name = name.trim().ifBlank { "Propagation Node" },
                address = addr,
                active = makeActive,
                priority = priority,
                enabled = enabled,
                stampCost = stampCost.coerceIn(0, LxmfCodec.STAMP_COST_CAP_MOBILE),
                perTransferLimitKb = perTransferLimitKb.coerceAtLeast(1),
                perSyncLimitKb = prev?.perSyncLimitKb ?: 1024,
                nodeState = prev?.nodeState ?: true,
                lastSyncMs = prev?.lastSyncMs,
            )
            val others = s.propagationNodes.filterNot { it.id == targetId }.map {
                if (makeActive) it.copy(active = false) else it
            }
            val combined = (listOf(entry) + others)
                .sortedBy { it.priority }
                .mapIndexed { idx, n -> n.copy(priority = idx) }
            s.copy(propagationNodes = combined)
        }
        recordLocalAnnounce(name.trim().ifBlank { resolvePeerName(addr, "Propagation Node") }, addr, LxmfCodec.PROP_ANNOUNCE_ASPECT)
    }

    fun deletePropagationNode(id: String) {
        mutate { s ->
            val remaining = s.propagationNodes.filterNot { it.id == id }
            val normalized = if (remaining.isNotEmpty() && remaining.none { it.active }) {
                remaining.mapIndexed { i, n -> n.copy(active = i == 0, priority = i) }
            } else remaining.mapIndexed { i, n -> n.copy(priority = i) }
            s.copy(propagationNodes = normalized)
        }
    }

    fun switchPropagationNode(id: String) {
        mutate { s -> s.copy(propagationNodes = s.propagationNodes.map { it.copy(active = it.id == id) }) }
    }

    fun togglePropagationNodeEnabled(id: String) {
        mutate { s -> s.copy(propagationNodes = s.propagationNodes.map { if (it.id == id) it.copy(enabled = !it.enabled) else it }) }
    }

    fun movePropagationNodePriority(id: String, delta: Int) {
        mutate { s ->
            val list = s.propagationNodes.sortedBy { it.priority }.toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return@mutate s
            val target = (idx + delta).coerceIn(0, list.lastIndex)
            if (target == idx) return@mutate s
            val item = list.removeAt(idx)
            list.add(target, item)
            s.copy(propagationNodes = list.mapIndexed { i, n -> n.copy(priority = i) })
        }
    }

    fun toggleAutoFailoverPropagation() {
        mutate { s -> s.copy(autoFailoverPropagation = !s.autoFailoverPropagation) }
    }

    fun syncActivePropagationNode() {
        val activeNode = _store.value.propagationNodes.firstOrNull { it.active } ?: run {
            onMessage("No active propagation node selected")
            return
        }
        val ok = sendPropagationSync(activeNode)
        if (ok) markNodeSynced(activeNode.id)
        onMessage(if (ok) "Sync requested from ${activeNode.name}" else "Offline — connect Shared Instance to sync")
    }

    fun syncAllPropagationNodes() {
        val enabled = _store.value.propagationNodes.filter { it.enabled }.sortedBy { it.priority }
        if (enabled.isEmpty()) {
            onMessage("No enabled propagation nodes")
            return
        }
        var sentCount = 0
        val syncedIds = mutableSetOf<String>()
        enabled.forEach { n ->
            if (sendPropagationSync(n)) {
                sentCount++
                syncedIds += n.id
            }
        }
        if (syncedIds.isNotEmpty()) {
            val now = System.currentTimeMillis()
            mutate { s ->
                s.copy(propagationNodes = s.propagationNodes.map { if (it.id in syncedIds) it.copy(lastSyncMs = now) else it })
            }
        }
        onMessage(if (sentCount > 0) "Sync requested from $sentCount/${enabled.size} node(s)" else "Offline — connect Shared Instance to sync")
    }

    private fun sendPropagationSync(node: PropagationNode): Boolean =
        sharedClient.sendRnsPacket(
            RnsPacketCodec.RnsPacket(
                destinationHash = RnsPacketCodec.hexToDestHash(node.address),
                propagationType = RnsPacketCodec.PROP_TRANSPORT,
                packetType = RnsPacketCodec.PKT_DATA,
                context = RnsPacketCodec.CTX_COMMAND,
                data = MsgPackCodec.encode(linkedMapOf(0 to "lxmf.prop.sync", 1 to activeIdentity.destinationAddress)),
            ),
        )

    private fun markNodeSynced(id: String) {
        val now = System.currentTimeMillis()
        mutate { s -> s.copy(propagationNodes = s.propagationNodes.map { if (it.id == id) it.copy(lastSyncMs = now) else it }) }
    }

    fun exportPropagationNodesJson(): String = JSONArray().apply {
        _store.value.propagationNodes.sortedBy { it.priority }.forEach { n ->
            put(
                JSONObject()
                    .put("name", n.name).put("address", n.address).put("active", n.active)
                    .put("priority", n.priority).put("enabled", n.enabled)
                    .put("stampCost", n.stampCost).put("perTransferLimitKb", n.perTransferLimitKb)
                    .put("perSyncLimitKb", n.perSyncLimitKb),
            )
        }
    }.toString(2)

    fun importPropagationNodesJson(raw: String) {
        runCatching {
            val arr = JSONArray(raw)
            val incoming = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val addr = o.optString("address").trim()
                if (addr.isEmpty()) null else PropagationNode(
                    name = o.optString("name", "Propagation Node"),
                    address = addr,
                    active = false,
                    priority = o.optInt("priority", i),
                    enabled = o.optBoolean("enabled", true),
                    stampCost = o.optInt("stampCost", 0),
                    perTransferLimitKb = o.optInt("perTransferLimitKb", 256),
                    perSyncLimitKb = o.optInt("perSyncLimitKb", 1024),
                )
            }
            mutate { s ->
                val merged = (s.propagationNodes + incoming).distinctBy { it.address }
                    .sortedBy { it.priority }
                    .mapIndexed { idx, n -> n.copy(priority = idx) }
                s.copy(propagationNodes = merged)
            }
            onMessage("Imported ${incoming.size} propagation node(s)")
        }.onFailure { onMessage("Invalid propagation node JSON") }
    }

    fun prefillPeerAndOpenChat(name: String, address: String, startCall: Boolean = false, initialDraft: String = "") {
        _prefillPeerName.value = name.ifBlank { resolvePeerName(address) }
        _prefillPeerAddress.value = address
        _prefillStartCall.value = startCall
        _prefillDraftText.value = initialDraft.trim().takeIf { it.isNotEmpty() }
        openModule(ReticulumModule.CHAT)
    }

    fun consumePrefillPeer() {
        _prefillPeerName.value = null
        _prefillPeerAddress.value = null
    }

    fun consumePrefillDraftText(): String? {
        val text = _prefillDraftText.value
        _prefillDraftText.value = null
        return text
    }

    fun consumePrefillStartCall(): Boolean {
        val flag = _prefillStartCall.value
        _prefillStartCall.value = false
        return flag
    }

    fun openChatOnTab(tabIndex: Int) {
        _prefillChatTab.value = tabIndex
        openModule(ReticulumModule.CHAT)
    }

    fun consumePrefillChatTab() {
        _prefillChatTab.value = null
    }

    fun addPropagationNodeAndOpen(name: String, address: String) {
        val cleanAddr = address.trim()
        if (cleanAddr.isBlank()) return
        val existing = _store.value.propagationNodes.firstOrNull { it.address == cleanAddr }
        val resolvedName = name.trim().ifBlank { resolvePeerName(cleanAddr, "Propagation Node") }
        upsertPropagationNode(
            id = existing?.id,
            name = resolvedName,
            address = cleanAddr,
            makeActive = true,
            stampCost = existing?.stampCost ?: 0,
            perTransferLimitKb = existing?.perTransferLimitKb ?: 256,
            enabled = true,
        )
        openChatOnTab(3) // ChatTab.NODES
        onMessage("Added & activated $resolvedName")
    }

    fun openRrcPeer(name: String, address: String) {
        val cleanAddr = address.trim()
        val existing = _store.value.rrcHubs.firstOrNull { it.address.equals(cleanAddr, ignoreCase = true) }
        val hubId = if (existing != null) {
            existing.id
        } else {
            val created = RrcHub(
                name = name.trim().ifBlank { resolvePeerName(cleanAddr, "RRC Hub") },
                address = cleanAddr.ifBlank { activeIdentity.destinationAddress },
                hostedLocally = cleanAddr == activeIdentity.destinationAddress,
                rooms = listOf(RrcRoom(name = normalizeRoomName("general"), topic = "Joined via Announce", participants = listOf(activeIdentity.displayName))),
            )
            mutate { s -> s.copy(rrcHubs = listOf(created) + s.rrcHubs) }
            sendRrcCbor(created.address, RrcWireProtocol.T_HELLO, body = mapOf("client" to "RC"))
            created.id
        }
        _prefillRrcHubId.value = hubId
        openModule(ReticulumModule.RRC)
    }

    fun consumePrefillRrcHub() { _prefillRrcHubId.value = null }

    fun openPartyLinePeer(name: String, address: String) {
        val cleanAddr = address.trim()
        val existing = _store.value.partyLineRooms.firstOrNull { it.hostAddress.equals(cleanAddr, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
        val roomId = if (existing != null) {
            existing.id
        } else {
            val created = PartyLineRoom(
                name = name.trim().ifBlank { resolvePeerName(cleanAddr, "PartyLine Room") },
                description = "Discovered room",
                hostAddress = cleanAddr.ifBlank { activeIdentity.destinationAddress },
                hostedLocally = cleanAddr == activeIdentity.destinationAddress,
                participants = listOf(activeIdentity.displayName),
            )
            mutate { s -> s.copy(partyLineRooms = listOf(created) + s.partyLineRooms) }
            created.id
        }
        _prefillPartyLineId.value = roomId
        openModule(ReticulumModule.PARTYLINE)
    }

    fun consumePrefillPartyLine() { _prefillPartyLineId.value = null }

    fun openRadioPeer(name: String, address: String) {
        val cleanAddr = address.trim()
        val existing = _store.value.radioStations.firstOrNull {
            it.sourceUriOrUrl.contains(cleanAddr, ignoreCase = true) || it.name.equals(name, ignoreCase = true)
        }
        val stationId = if (existing != null) {
            existing.id
        } else {
            val created = RadioStation(
                name = name.trim().ifBlank { resolvePeerName(cleanAddr, "Radio Station") },
                description = "Discovered Radio-LXST peer ${RnsIdentityCrypto.shortAddress(cleanAddr)}",
                sourceType = RadioSourceType.STREAM_URL,
                sourceUriOrUrl = cleanAddr,
                hostedLocally = cleanAddr == activeIdentity.destinationAddress,
            )
            mutate { s -> s.copy(radioStations = listOf(created) + s.radioStations) }
            created.id
        }
        _prefillRadioStationId.value = stationId
        openModule(ReticulumModule.RADIO)
    }

    fun consumePrefillRadioStation() { _prefillRadioStationId.value = null }

    fun openBbsPeer(name: String, address: String) {
        val cleanAddr = address.trim()
        val existing = _store.value.bbsServers.firstOrNull { it.address.equals(cleanAddr, ignoreCase = true) }
        val serverId = if (existing != null) {
            existing.id
        } else {
            val created = BbsServer(
                name = name.trim().ifBlank { resolvePeerName(cleanAddr, "RetiBBS Node") },
                address = cleanAddr.ifBlank { activeIdentity.destinationAddress },
                hostedLocally = cleanAddr == activeIdentity.destinationAddress,
                displayName = activeIdentity.displayName,
                boards = listOf(BbsBoard(name = "General", description = "Discovered board")),
            )
            mutate { s -> s.copy(bbsServers = listOf(created) + s.bbsServers) }
            created.id
        }
        _prefillBbsServerId.value = serverId
        openModule(ReticulumModule.RETIBBS)
    }

    fun consumePrefillBbsServer() { _prefillBbsServerId.value = null }

    /** Routes a peer or announce entry straight to the matching Reticulum module with prefill. */
    fun openPeerByAspect(name: String, address: String, aspect: String) {
        when (aspect.trim().lowercase()) {
            "lxmf.propagation", "propagation.node" -> addPropagationNodeAndOpen(name, address)
            "lxst.telephony" -> prefillPeerAndOpenChat(name, address, startCall = false)
            "nomadnetwork.node" -> { openNomadAddress(address); openModule(ReticulumModule.NOMADNET) }
            "rrc.hub" -> openRrcPeer(name, address)
            "partyline" -> openPartyLinePeer(name, address)
            "radio.lxst" -> openRadioPeer(name, address)
            "retibbs" -> openBbsPeer(name, address)
            else -> prefillPeerAndOpenChat(name, address, startCall = false)
        }
    }

    /** Resolves the best human-readable name for any Reticulum destination hash across local stores. */
    fun resolvePeerName(address: String, fallback: String = ""): String {
        val clean = address.trim()
        if (clean.isEmpty()) return fallback.ifBlank { "Unknown" }
        val s = _store.value
        if (clean.equals(activeIdentity.destinationAddress, ignoreCase = true)) return activeIdentity.displayName
        s.contacts.firstOrNull { it.address.equals(clean, ignoreCase = true) && it.name.isNotBlank() }?.let { return it.name }
        s.propagationNodes.firstOrNull { it.address.equals(clean, ignoreCase = true) && it.name.isNotBlank() && !it.name.startsWith("PN ") }?.let { return it.name }
        s.rrcHubs.firstOrNull { it.address.equals(clean, ignoreCase = true) && it.name.isNotBlank() }?.let { return it.name }
        s.partyLineRooms.firstOrNull { it.hostAddress.equals(clean, ignoreCase = true) && it.name.isNotBlank() }?.let { return it.name }
        s.bbsServers.firstOrNull { it.address.equals(clean, ignoreCase = true) && it.name.isNotBlank() }?.let { return it.name }
        s.announces.firstOrNull { it.address.equals(clean, ignoreCase = true) && it.name.isNotBlank() && !it.name.startsWith("PN ") }?.let { return it.name }
        return fallback.ifBlank { RnsIdentityCrypto.shortAddress(clean) }
    }

    // ==================== Identities (Profile) ====================

    fun createIdentity(name: String): RnsIdentity {
        val key = RnsIdentityCrypto.generateKeyPair()
        val id = RnsIdentity(
            displayName = name.trim().ifBlank { "Identity ${_store.value.identities.size + 1}" },
            destinationAddress = key.destinationAddress,
            publicKeyB64 = key.publicKeyB64,
            encryptedPrivateKey = key.encryptedPrivateKey,
            algorithm = key.algorithm,
        )
        mutate { s -> s.copy(identities = s.identities + id, activeIdentityId = id.id) }
        onMessage("Created identity ${id.displayName}")
        return id
    }

    fun renameIdentity(id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        mutate { s -> s.copy(identities = s.identities.map { if (it.id == id) it.copy(displayName = clean) else it }) }
    }

    fun switchIdentity(id: String) {
        if (_store.value.identities.none { it.id == id }) return
        endActiveCall()
        leavePartyLine()
        _identifiedNodes.value = emptyMap()
        mutate { it.copy(activeIdentityId = id) }
        sharedClient.setSelfDestinationHash(activeIdentity.destinationAddress)
        onMessage("Switched to ${activeIdentity.displayName}")
    }

    fun deleteIdentity(id: String): Boolean {
        val current = _store.value.identities
        if (current.size <= 1) {
            onMessage("At least one identity is required")
            return false
        }
        val wasActive = _store.value.activeIdentityId == id
        val remaining = current.filterNot { it.id == id }
        val nextActive = if (wasActive) remaining.first().id else _store.value.activeIdentityId
        _unlockedIdentityIds.value = _unlockedIdentityIds.value - id
        mutate { it.copy(identities = remaining, activeIdentityId = nextActive) }
        if (wasActive) {
            _identifiedNodes.value = emptyMap()
            _incomingPeerIdentities.value = emptyMap()
            sharedClient.setSelfDestinationHash(activeIdentity.destinationAddress)
        }
        onMessage("Identity deleted")
        return true
    }

    fun setIdentityLock(id: String, enabled: Boolean, biometric: Boolean, newPin: String?, clearPin: Boolean = false) {
        val pinPair = newPin?.takeIf { it.length in 4..8 && it.all(Char::isDigit) }?.let { AppSecurityManager.hashPin(it) }
        mutate { s ->
            s.copy(
                identities = s.identities.map {
                    if (it.id != id) it else it.copy(
                        lockEnabled = enabled,
                        lockBiometric = biometric,
                        lockPinHash = when {
                            clearPin -> null
                            pinPair != null -> pinPair.first
                            else -> it.lockPinHash
                        },
                        lockPinSalt = when {
                            clearPin -> null
                            pinPair != null -> pinPair.second
                            else -> it.lockPinSalt
                        },
                    )
                },
            )
        }
        if (enabled) _unlockedIdentityIds.value = _unlockedIdentityIds.value - id
    }

    // ==================== NomadNet (Native Micron .mu) ====================

    fun toggleNomadIdentityLogin() {
        _nomadIdentityLogin.value = !_nomadIdentityLogin.value
    }

    /**
     * Canonical Reticulum `link.identify(identity)` action:
     * Sends a signed `CTX_LINKIDENTIFY (0xFB)` proof carrying this identity's public key
     * and signature over `linkId + publicKey` so the visited NomadNet node knows who you are.
     */
    fun identifyOnNomadNode(address: String) {
        val nodeKey = address.trim().substringBefore('/')
        if (nodeKey.isEmpty() || nodeKey.startsWith("local:")) {
            onMessage("Open a remote NomadNet node to identify")
            return
        }
        val id = activeIdentity
        val destHash = RnsPacketCodec.hexToDestHash(nodeKey)
        val pubBytes = runCatching { Base64.decode(id.publicKeyB64, Base64.NO_WRAP) }.getOrDefault(ByteArray(0))
        val identifyPayload = RnsPacketCodec.encodeLinkIdentifyPayload(
            linkId = destHash,
            publicKeyBytes = pubBytes,
            signer = { signable -> RnsIdentityCrypto.signPayload(signable, id.encryptedPrivateKey, id.algorithm) },
        )
        val ok = sharedClient.sendRnsPacket(
            RnsPacketCodec.RnsPacket(
                destinationType = RnsPacketCodec.DEST_LINK,
                packetType = RnsPacketCodec.PKT_DATA,
                destinationHash = destHash,
                context = RnsPacketCodec.CTX_LINKIDENTIFY,
                data = identifyPayload,
            ),
        )
        val fp = RnsIdentityCrypto.shortAddress(id.destinationAddress)
        _identifiedNodes.value = _identifiedNodes.value + (nodeKey to fp)
        recordMeshEvent(if (ok) "TX" else "LOCAL", "nomadnetwork.node", "Identified ($fp) on ${resolvePeerName(nodeKey)}", nodeKey)
        onMessage(if (ok) "Sent identity hash ($fp) to node" else "Marked identified ($fp) — offline")
    }

    fun clearNomadIdentify(address: String) {
        val nodeKey = address.trim().substringBefore('/')
        _identifiedNodes.value = _identifiedNodes.value - nodeKey
        onMessage("Returned to anonymous browsing for this node")
    }

    fun newNomadTab(isPrivate: Boolean) {
        val tab = NomadTab(
            title = if (isPrivate) "Private Tab" else "Home",
            address = "local://welcome.mu",
            micronSource = DEFAULT_WELCOME_MU,
            isPrivate = isPrivate,
        )
        _nomadTabs.value = _nomadTabs.value + tab
        _activeNomadTabId.value = tab.id
    }

    fun selectNomadTab(id: String) { _activeNomadTabId.value = id }

    fun closeNomadTab(id: String) {
        val next = _nomadTabs.value.filterNot { it.id == id }
        if (next.isEmpty()) newNomadTab(false) else {
            _nomadTabs.value = next
            if (_activeNomadTabId.value == id) _activeNomadTabId.value = next.last().id
        }
    }

    fun openNomadAddress(address: String, micronContent: String? = null, submittedFields: Map<String, String> = emptyMap()) {
        val clean = address.trim()
        if (clean.isEmpty()) return
        val tab = _nomadTabs.value.firstOrNull { it.id == _activeNomadTabId.value } ?: return

        // Send node page request over RNS when targeting a remote node address
        if (!clean.startsWith("local://") && micronContent == null) {
            val req = linkedMapOf<Any?, Any?>(
                0 to "nomadnet.request",
                1 to clean,
                2 to submittedFields,
            )
            if (_nomadIdentityLogin.value) {
                req[3] = activeIdentity.destinationAddress
                req[4] = activeIdentity.displayName
            }
            val ok = sharedClient.sendRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationHash = RnsPacketCodec.hexToDestHash(clean.substringBefore('/')),
                    packetType = RnsPacketCodec.PKT_DATA,
                    data = MsgPackCodec.encode(req),
                ),
            )
            val nodeKey = clean.substringBefore('/')
            recordMeshEvent(if (ok) "TX" else "LOCAL", "nomadnetwork.node", "Fetch ${clean.substringAfterLast('/').ifBlank { "page" }}", nodeKey)
        }

        val content = micronContent
            ?: if (clean == "local://welcome.mu") DEFAULT_WELCOME_MU else null
            ?: _store.value.savedPages.firstOrNull { it.address == clean }?.micronSource
            ?: buildPlaceholderNodePage(clean, submittedFields)

        val updated = tab.copy(
            title = clean.substringAfterLast('/').ifBlank { RnsIdentityCrypto.shortAddress(clean) },
            address = clean,
            micronSource = content,
            historyBack = if (tab.address != clean) tab.historyBack + tab.address else tab.historyBack,
            historyForward = emptyList(),
        )
        _nomadTabs.value = _nomadTabs.value.map { if (it.id == tab.id) updated else it }
        if (!tab.isPrivate) {
            mutate { s -> s.copy(nomadHistory = (listOf(clean) + s.nomadHistory).distinct().take(100)) }
        }
        val fp = RnsIdentityCrypto.sha256Hex(content).take(16)
        val existingPin = _store.value.trustPins.firstOrNull { it.nodeAddress == clean }
        if (existingPin != null && existingPin.publicKeyFingerprint != fp) {
            _nomadKeyWarning.value = clean to fp
        } else {
            _nomadKeyWarning.value = null
        }
    }

    fun navigateNomadBack() {
        val tab = _nomadTabs.value.firstOrNull { it.id == _activeNomadTabId.value } ?: return
        val prev = tab.historyBack.lastOrNull() ?: return
        val content = if (prev == "local://welcome.mu") DEFAULT_WELCOME_MU
        else _store.value.savedPages.firstOrNull { it.address == prev }?.micronSource ?: buildPlaceholderNodePage(prev, emptyMap())
        val updated = tab.copy(
            title = prev.substringAfterLast('/').ifBlank { RnsIdentityCrypto.shortAddress(prev) },
            address = prev,
            micronSource = content,
            historyBack = tab.historyBack.dropLast(1),
            historyForward = listOf(tab.address) + tab.historyForward,
        )
        _nomadTabs.value = _nomadTabs.value.map { if (it.id == tab.id) updated else it }
    }

    fun navigateNomadForward() {
        val tab = _nomadTabs.value.firstOrNull { it.id == _activeNomadTabId.value } ?: return
        val next = tab.historyForward.firstOrNull() ?: return
        val content = if (next == "local://welcome.mu") DEFAULT_WELCOME_MU
        else _store.value.savedPages.firstOrNull { it.address == next }?.micronSource ?: buildPlaceholderNodePage(next, emptyMap())
        val updated = tab.copy(
            title = next.substringAfterLast('/').ifBlank { RnsIdentityCrypto.shortAddress(next) },
            address = next,
            micronSource = content,
            historyBack = tab.historyBack + tab.address,
            historyForward = tab.historyForward.drop(1),
        )
        _nomadTabs.value = _nomadTabs.value.map { if (it.id == tab.id) updated else it }
    }

    fun reloadNomadPage() {
        val tab = _nomadTabs.value.firstOrNull { it.id == _activeNomadTabId.value } ?: return
        openNomadAddress(tab.address, if (tab.address == "local://welcome.mu") DEFAULT_WELCOME_MU else null)
    }

    fun acceptNomadKeyChange(address: String, newFp: String) {
        mutate { s ->
            s.copy(trustPins = listOf(NomadTrustPin(address, newFp)) + s.trustPins.filterNot { it.nodeAddress == address })
        }
        _nomadKeyWarning.value = null
        onMessage("Updated trust pin")
    }

    fun dismissNomadKeyWarning() { _nomadKeyWarning.value = null }
    fun deleteNomadTrustPin(address: String) {
        mutate { s -> s.copy(trustPins = s.trustPins.filterNot { it.nodeAddress == address }) }
    }

    fun toggleNomadSourceView() {
        val id = _activeNomadTabId.value
        _nomadTabs.value = _nomadTabs.value.map { if (it.id == id) it.copy(viewSource = !it.viewSource) else it }
    }

    fun bookmarkNomadPage(title: String, address: String) {
        mutate { s ->
            val rest = s.bookmarks.filterNot { it.address == address }
            s.copy(bookmarks = listOf(NomadBookmark(title = title.ifBlank { address }, address = address)) + rest)
        }
        onMessage("Bookmarked page")
    }

    fun deleteNomadBookmark(id: String) {
        mutate { s -> s.copy(bookmarks = s.bookmarks.filterNot { it.id == id }) }
    }

    fun deleteNomadHistoryEntry(address: String) {
        mutate { s -> s.copy(nomadHistory = s.nomadHistory.filterNot { it == address }) }
    }

    fun clearNomadHistory() {
        mutate { s -> s.copy(nomadHistory = emptyList()) }
    }

    fun saveNomadPageOffline(title: String, address: String, source: String) {
        mutate { s ->
            val entry = NomadSavedPage(title = title, address = address, micronSource = source)
            s.copy(
                savedPages = listOf(entry) + s.savedPages.filterNot { it.address == address },
                nomadDownloads = listOf(entry) + s.nomadDownloads.filterNot { it.address == address },
            )
        }
        onMessage("Saved page offline")
    }

    fun deleteNomadSavedPage(id: String) {
        mutate { s ->
            s.copy(
                savedPages = s.savedPages.filterNot { it.id == id },
                nomadDownloads = s.nomadDownloads.filterNot { it.id == id },
            )
        }
    }

    fun trustPinNomadPage(address: String, source: String) {
        val fp = RnsIdentityCrypto.sha256Hex(source).take(16)
        mutate { s ->
            s.copy(trustPins = listOf(NomadTrustPin(address, fp)) + s.trustPins.filterNot { it.nodeAddress == address })
        }
        onMessage("Pinned trust key for node")
    }

    /** Creates or updates a local Micron (`.mu`) page, opens it, and optionally announces the node. */
    fun publishNomadLocalPage(title: String, rawPath: String, micronSource: String, announce: Boolean) {
        val cleanTitle = title.trim().ifBlank { "My Node Page" }
        val slug = cleanTitle.lowercase().replace(Regex("""[^a-z0-9_\-]"""), "-").trim('-').ifBlank { "page" }
        val cleanAddr = rawPath.trim().ifBlank { "local://$slug.mu" }.let {
            if (it.contains("://")) it else "local://${it.removePrefix("/")}"
        }
        saveNomadPageOffline(cleanTitle, cleanAddr, micronSource)
        openNomadAddress(cleanAddr, micronSource)
        if (announce) {
            broadcastSelfAnnounce("nomadnetwork.node", cleanTitle)
        }
        recordMeshEvent("LOCAL", "nomadnetwork.node", "Published .mu page: $cleanTitle", activeIdentity.destinationAddress)
    }

    // ==================== RRC (CBOR Hubs & Normalized Rooms + Slash Commands) ====================

    private fun sendRrcCbor(hubAddress: String, type: Int, room: String? = null, body: Any? = null, nick: String? = activeIdentity.displayName) {
        val env = RrcWireProtocol.RrcEnvelope(
            type = type,
            sourceHash = RnsPacketCodec.hexToDestHash(activeIdentity.destinationAddress),
            room = room,
            body = body,
            nick = nick,
        )
        val ok = sharedClient.sendRnsPacket(
            RnsPacketCodec.RnsPacket(
                destinationHash = RnsPacketCodec.hexToDestHash(hubAddress),
                packetType = RnsPacketCodec.PKT_DATA,
                data = RrcWireProtocol.encode(env),
            ),
        )
        val typeLabel = when (type) {
            RrcWireProtocol.T_HELLO -> "HELLO"
            RrcWireProtocol.T_JOIN -> "JOIN"
            RrcWireProtocol.T_PART -> "PART"
            RrcWireProtocol.T_ACTION -> "ACTION"
            else -> "MSG"
        }
        recordMeshEvent(if (ok) "TX" else "LOCAL", "rrc.hub", "RRC $typeLabel ${room.orEmpty()}".trim(), hubAddress)
    }

    fun addOrHostRrcHub(name: String, address: String, hostedLocally: Boolean) {
        val addr = address.trim().ifBlank { activeIdentity.destinationAddress }
        val hubName = name.trim().ifBlank { "RRC Hub" }
        val hub = RrcHub(
            name = hubName,
            address = addr,
            hostedLocally = hostedLocally,
            rooms = listOf(RrcRoom(name = normalizeRoomName("general"), topic = "Welcome to RRC", participants = listOf(activeIdentity.displayName))),
        )
        mutate { s -> s.copy(rrcHubs = listOf(hub) + s.rrcHubs) }
        sendRrcCbor(addr, RrcWireProtocol.T_HELLO, body = mapOf("client" to "RC"))
        recordLocalAnnounce(hubName, addr, "rrc.hub")
    }

    fun announceRrcHub(hubId: String) {
        val hub = _store.value.rrcHubs.firstOrNull { it.id == hubId } ?: return
        val ok = sendAspectAnnounce("rrc.hub", hub.name, RnsPacketCodec.encodeDisplayNameAppData("${hub.name} [rrc.hub]"))
        recordLocalAnnounce(hub.name, hub.address, "rrc.hub")
        onMessage(if (ok) "Announced RRC hub ${hub.name}" else "Saved RRC hub announce (offline)")
    }

    fun editRrcHub(hubId: String, name: String, address: String, hostedLocally: Boolean) {
        mutate { s ->
            s.copy(rrcHubs = s.rrcHubs.map {
                if (it.id != hubId) it else it.copy(name = name.trim().ifBlank { it.name }, address = address.trim().ifBlank { it.address }, hostedLocally = hostedLocally)
            })
        }
    }

    fun deleteRrcHub(hubId: String) {
        mutate { s -> s.copy(rrcHubs = s.rrcHubs.filterNot { it.id == hubId }) }
    }

    fun addOrJoinRrcRoom(hubId: String, rawRoomName: String, topic: String = "") {
        val normalized = normalizeRoomName(rawRoomName)
        val hub = _store.value.rrcHubs.firstOrNull { it.id == hubId }
        mutate { s ->
            s.copy(
                rrcHubs = s.rrcHubs.map { h ->
                    if (h.id != hubId) h else {
                        val existing = h.rooms.firstOrNull { normalizeRoomName(it.name) == normalized }
                        if (existing != null) {
                            h.copy(rooms = h.rooms.map { if (it.id == existing.id) it.copy(joined = true) else it })
                        } else {
                            h.copy(rooms = h.rooms + RrcRoom(name = normalized, topic = topic.trim(), participants = listOf(activeIdentity.displayName)))
                        }
                    }
                },
            )
        }
        if (hub != null) sendRrcCbor(hub.address, RrcWireProtocol.T_JOIN, room = normalized)
    }

    fun togglePartRrcRoom(hubId: String, roomId: String) {
        val hub = _store.value.rrcHubs.firstOrNull { it.id == hubId } ?: return
        val room = hub.rooms.firstOrNull { it.id == roomId } ?: return
        val nextJoined = !room.joined
        mutate { s ->
            s.copy(rrcHubs = s.rrcHubs.map { h ->
                if (h.id != hubId) h else h.copy(rooms = h.rooms.map { if (it.id == roomId) it.copy(joined = nextJoined) else it })
            })
        }
        sendRrcCbor(hub.address, if (nextJoined) RrcWireProtocol.T_JOIN else RrcWireProtocol.T_PART, room = room.name)
    }

    fun renameRrcRoom(hubId: String, roomId: String, newName: String, newTopic: String) {
        val normalized = normalizeRoomName(newName)
        mutate { s ->
            s.copy(rrcHubs = s.rrcHubs.map { h ->
                if (h.id != hubId) h else h.copy(rooms = h.rooms.map { r -> if (r.id == roomId) r.copy(name = normalized, topic = newTopic.trim()) else r })
            })
        }
    }

    fun deleteRrcRoom(hubId: String, roomId: String) {
        mutate { s -> s.copy(rrcHubs = s.rrcHubs.map { h -> if (h.id != hubId) h else h.copy(rooms = h.rooms.filterNot { it.id == roomId }) }) }
    }

    fun kickRrcParticipant(hubId: String, roomId: String, participant: String) {
        mutate { s ->
            s.copy(rrcHubs = s.rrcHubs.map { h ->
                if (h.id != hubId) h else h.copy(rooms = h.rooms.map { r ->
                    if (r.id != roomId) r else r.copy(participants = r.participants.filterNot { it == participant })
                })
            })
        }
        onMessage("Removed $participant")
    }

    fun sendRrcMessage(hubId: String, roomId: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val hub = _store.value.rrcHubs.firstOrNull { it.id == hubId } ?: return
        val room = hub.rooms.firstOrNull { it.id == roomId } ?: return

        when (val cmd = RrcWireProtocol.parseSlashCommand(clean)) {
            is RrcWireProtocol.SlashCommand.Join -> addOrJoinRrcRoom(hubId, cmd.room)
            is RrcWireProtocol.SlashCommand.Part -> togglePartRrcRoom(hubId, roomId)
            is RrcWireProtocol.SlashCommand.Nick -> {
                renameIdentity(activeIdentity.id, cmd.newNick)
                appendRrcMessage(hubId, roomId, RrcMessage(author = "system", text = "Nick changed to ${cmd.newNick}", isAction = true))
            }
            is RrcWireProtocol.SlashCommand.Topic -> {
                renameRrcRoom(hubId, roomId, room.name, cmd.topic)
                appendRrcMessage(hubId, roomId, RrcMessage(author = "system", text = "Topic set to: ${cmd.topic}", isAction = true))
            }
            is RrcWireProtocol.SlashCommand.Action -> {
                sendRrcCbor(hub.address, RrcWireProtocol.T_ACTION, room = room.name, body = cmd.text)
                appendRrcMessage(hubId, roomId, RrcMessage(author = activeIdentity.displayName, text = cmd.text, isAction = true))
            }
            is RrcWireProtocol.SlashCommand.DirectMsg -> prefillPeerAndOpenChat(cmd.peer, cmd.peer, initialDraft = cmd.text)
            RrcWireProtocol.SlashCommand.Clear -> clearRrcRoomMessages(hubId, roomId)
            RrcWireProtocol.SlashCommand.Help -> appendRrcMessage(hubId, roomId, RrcMessage(author = "system", text = RrcWireProtocol.SLASH_HELP_TEXT, isAction = true))
            is RrcWireProtocol.SlashCommand.Unknown -> appendRrcMessage(hubId, roomId, RrcMessage(author = "system", text = "Unknown command ${cmd.cmd}. Try /help", isAction = true))
            null -> {
                sendRrcCbor(hub.address, RrcWireProtocol.T_MSG, room = room.name, body = clean)
                appendRrcMessage(hubId, roomId, RrcMessage(author = activeIdentity.displayName, text = clean))
            }
        }
    }

    private fun appendRrcMessage(hubId: String, roomId: String, msg: RrcMessage) {
        mutate { s ->
            s.copy(rrcHubs = s.rrcHubs.map { h ->
                if (h.id != hubId) h else h.copy(rooms = h.rooms.map { r -> if (r.id == roomId) r.copy(messages = r.messages + msg) else r })
            })
        }
    }

    fun editRrcMessage(hubId: String, roomId: String, messageId: String, newText: String) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        mutate { s ->
            s.copy(rrcHubs = s.rrcHubs.map { h ->
                if (h.id != hubId) h else h.copy(rooms = h.rooms.map { r ->
                    if (r.id != roomId) r else r.copy(messages = r.messages.map { m ->
                        if (m.id != messageId) m else m.copy(text = clean, editedAtMs = System.currentTimeMillis())
                    })
                })
            })
        }
    }

    fun deleteRrcMessage(hubId: String, roomId: String, messageId: String) {
        mutate { s ->
            s.copy(rrcHubs = s.rrcHubs.map { h ->
                if (h.id != hubId) h else h.copy(rooms = h.rooms.map { r -> if (r.id == roomId) r.copy(messages = r.messages.filterNot { it.id == messageId }) else r })
            })
        }
    }

    fun clearRrcRoomMessages(hubId: String, roomId: String) {
        mutate { s ->
            s.copy(rrcHubs = s.rrcHubs.map { h ->
                if (h.id != hubId) h else h.copy(rooms = h.rooms.map { r -> if (r.id == roomId) r.copy(messages = emptyList()) else r })
            })
        }
    }

    fun exportRrcHubsJson(): String = JSONArray().apply {
        _store.value.rrcHubs.forEach { h ->
            put(JSONObject().apply {
                put("name", h.name); put("address", h.address); put("hosted", h.hostedLocally)
                put("rooms", JSONArray().apply { h.rooms.forEach { put(JSONObject().put("name", it.name).put("topic", it.topic)) } })
            })
        }
    }.toString(2)

    fun importRrcHubsJson(raw: String) {
        runCatching {
            val arr = JSONArray(raw)
            val hubs = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val rooms = o.optJSONArray("rooms").let { ra ->
                    if (ra == null) listOf(RrcRoom(name = "#general"))
                    else (0 until ra.length()).mapNotNull { j ->
                        val ro = ra.optJSONObject(j) ?: return@mapNotNull null
                        RrcRoom(name = normalizeRoomName(ro.optString("name")), topic = ro.optString("topic"))
                    }.ifEmpty { listOf(RrcRoom(name = "#general")) }
                }
                RrcHub(name = o.optString("name", "RRC Hub"), address = o.optString("address"), hostedLocally = o.optBoolean("hosted"), rooms = rooms)
            }
            mutate { s -> s.copy(rrcHubs = (hubs + s.rrcHubs).distinctBy { it.address + ":" + it.name }) }
            onMessage("Imported ${hubs.size} RRC hub(s)")
        }.onFailure { onMessage("Invalid RRC hub JSON") }
    }

    // ==================== PartyLine ====================

    fun upsertPartyLineRoom(
        id: String?,
        name: String,
        description: String,
        hosted: Boolean,
        profile: LxstVoiceProfile,
        allowListOnly: Boolean = false,
        allowedAddresses: List<String> = emptyList(),
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        mutate { s ->
            val targetId = id ?: UUID.randomUUID().toString()
            val prev = s.partyLineRooms.firstOrNull { it.id == targetId }
            val room = PartyLineRoom(
                id = targetId,
                name = cleanName,
                description = description.trim(),
                hostAddress = prev?.hostAddress?.ifBlank { activeIdentity.destinationAddress } ?: activeIdentity.destinationAddress,
                hostedLocally = hosted,
                profile = profile,
                participants = prev?.participants?.ifEmpty { listOf(activeIdentity.displayName) } ?: listOf(activeIdentity.displayName),
                lastAnnouncedAtMs = prev?.lastAnnouncedAtMs,
                allowListOnly = allowListOnly,
                allowedAddresses = allowedAddresses.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            )
            s.copy(partyLineRooms = listOf(room) + s.partyLineRooms.filterNot { it.id == targetId })
        }
        if (hosted) {
            recordLocalAnnounce(cleanName, activeIdentity.destinationAddress, "partyline")
        }
    }

    fun announcePartyLineRoom(roomId: String) {
        val room = _store.value.partyLineRooms.firstOrNull { it.id == roomId } ?: return
        val ok = sendAspectAnnounce(
            "partyline",
            room.name,
            RnsPacketCodec.encodeDisplayNameAppData("${room.name} [partyline:${room.profile.name}]"),
        )
        mutate { s ->
            s.copy(partyLineRooms = s.partyLineRooms.map { if (it.id == roomId) it.copy(lastAnnouncedAtMs = System.currentTimeMillis()) else it })
        }
        recordLocalAnnounce(room.name, room.hostAddress.ifBlank { activeIdentity.destinationAddress }, "partyline")
        onMessage(if (ok) "Announced ${room.name}" else "Saved ${room.name} announce (offline)")
    }

    fun exportPartyLineRoomsJson(): String = JSONArray().apply {
        _store.value.partyLineRooms.forEach { r ->
            put(
                JSONObject()
                    .put("name", r.name)
                    .put("description", r.description)
                    .put("hostAddress", r.hostAddress)
                    .put("hosted", r.hostedLocally)
                    .put("profile", r.profile.name)
                    .put("allowListOnly", r.allowListOnly)
                    .put("allowedAddresses", JSONArray().apply { r.allowedAddresses.forEach { put(it) } }),
            )
        }
    }.toString(2)

    fun importPartyLineRoomsJson(raw: String) {
        runCatching {
            val arr = JSONArray(raw)
            val incoming = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name").trim()
                if (name.isEmpty()) return@mapNotNull null
                val allowed = o.optJSONArray("allowedAddresses").let { aa ->
                    if (aa == null) emptyList() else (0 until aa.length()).map { aa.optString(it).trim() }.filter { it.isNotEmpty() }
                }
                PartyLineRoom(
                    name = name,
                    description = o.optString("description"),
                    hostAddress = o.optString("hostAddress").trim().ifBlank { activeIdentity.destinationAddress },
                    hostedLocally = o.optBoolean("hosted", false),
                    profile = runCatching { LxstVoiceProfile.valueOf(o.optString("profile")) }.getOrDefault(LxstVoiceProfile.OPUS_VOICE),
                    allowListOnly = o.optBoolean("allowListOnly", false),
                    allowedAddresses = allowed,
                )
            }
            mutate { s -> s.copy(partyLineRooms = (incoming + s.partyLineRooms).distinctBy { "${it.hostAddress}:${it.name.lowercase()}" }) }
            onMessage("Imported ${incoming.size} PartyLine room(s)")
        }.onFailure { onMessage("Invalid PartyLine JSON") }
    }

    fun deletePartyLineRoom(roomId: String) {
        if (_activePartyLineId.value == roomId) leavePartyLine()
        mutate { s -> s.copy(partyLineRooms = s.partyLineRooms.filterNot { it.id == roomId }) }
    }

    fun joinPartyLine(roomId: String) {
        val room = _store.value.partyLineRooms.firstOrNull { it.id == roomId } ?: return
        if (room.allowListOnly && !room.hostedLocally && activeIdentity.destinationAddress !in room.allowedAddresses) {
            onMessage("Blocked: your identity is not on this room's allow-list")
            return
        }
        _activePartyLineId.value = roomId
        _partyMuted.value = false
        _partyDeafened.value = false
        _partyPttActive.value = false
        audioEngine.setMuted(false)
        audioEngine.setDeafened(false)
        audioEngine.start(room.profile, enableCapture = true, enablePlayback = true)
        recordMeshEvent("LOCAL", "partyline", "Joined voice room ${room.name}", room.hostAddress)
    }

    fun leavePartyLine() {
        if (_activePartyLineId.value != null) audioEngine.stop()
        _activePartyLineId.value = null
        _partyPttActive.value = false
    }

    fun togglePartyMute() {
        val next = !_partyMuted.value
        _partyMuted.value = next
        audioEngine.setMuted(next)
    }

    fun togglePartyDeafen() {
        val next = !_partyDeafened.value
        _partyDeafened.value = next
        audioEngine.setDeafened(next)
    }

    fun setPartyPtt(active: Boolean) {
        _partyPttActive.value = active
        audioEngine.setMuted(!active && _partyMuted.value)
    }

    // ==================== Radio-LXST (fr33n0w/radio-lxst spec) ====================

    fun upsertRadioStation(station: RadioStation) {
        mutate { s -> s.copy(radioStations = listOf(station) + s.radioStations.filterNot { it.id == station.id }) }
        if (station.hostedLocally) {
            recordLocalAnnounce(station.name, activeIdentity.destinationAddress, "radio.lxst")
        }
    }

    fun toggleRadioFavorite(id: String) {
        mutate { s -> s.copy(radioStations = s.radioStations.map { if (it.id == id) it.copy(favorite = !it.favorite) else it }) }
    }

    fun deleteRadioStation(id: String) {
        if (_activeRadioStationId.value == id) stopRadio()
        mutate { s -> s.copy(radioStations = s.radioStations.filterNot { it.id == id }) }
    }

    fun announceRadioStation(station: RadioStation) {
        val ok = sendAspectAnnounce(
            "radio.lxst",
            station.name,
            RnsPacketCodec.encodeDisplayNameAppData("${station.name} [radio:${station.bitrateKbps}k slots:${station.activeListeners}/${station.maxListeners}]"),
        )
        recordLocalAnnounce(station.name, activeIdentity.destinationAddress, "radio.lxst")
        onMessage(if (ok) "Announced station ${station.name}" else "Station announce saved (offline)")
    }

    fun playRadioStation(station: RadioStation) {
        stopRadio()
        if (!station.hostedLocally && station.activeListeners >= station.maxListeners && station.maxListeners > 0) {
            onMessage("Station busy: ${station.activeListeners}/${station.maxListeners} listener slots full")
            return
        }
        _activeRadioStationId.value = station.id
        _radioCurrentTrackIndex.value = 0

        when (station.sourceType) {
            RadioSourceType.STREAM_URL -> {
                if (station.sourceUriOrUrl.startsWith("http")) {
                    playMediaSource(station.sourceUriOrUrl, station.name)
                } else {
                    onMessage("Add a valid http(s) stream URL")
                }
            }
            RadioSourceType.LOCAL_FOLDER -> {
                val queue = station.queueUris
                if (queue.isNotEmpty()) {
                    playQueueTrack(station, 0)
                } else {
                    onMessage("Pick a local music folder for ${station.name}")
                }
                _radioBroadcasting.value = station.hostedLocally
            }
            RadioSourceType.LIVE_MIC -> {
                _radioBroadcasting.value = true
                _radioCurrentTrackLabel.value = "Live Mic (${station.bitrateKbps} kbps)"
                audioEngine.setMuted(false)
                audioEngine.setDeafened(true)
                audioEngine.start(LxstVoiceProfile.OPUS_MUSIC, enableCapture = true, enablePlayback = false)
                onMessage("Broadcasting live mic (${station.bitrateKbps} kbps)")
            }
        }
        recordMeshEvent("LOCAL", "radio.lxst", "Playing ${station.name} (${station.sourceType.label})", activeIdentity.destinationAddress)
    }

    fun exportRadioStationsJson(): String = JSONArray().apply {
        _store.value.radioStations.forEach { st ->
            put(
                JSONObject()
                    .put("name", st.name)
                    .put("description", st.description)
                    .put("sourceType", st.sourceType.name)
                    .put("sourceUriOrUrl", st.sourceUriOrUrl)
                    .put("bitrateKbps", st.bitrateKbps)
                    .put("bufferMs", st.bufferMs)
                    .put("favorite", st.favorite)
                    .put("hosted", st.hostedLocally)
                    .put("maxListeners", st.maxListeners)
                    .put("shuffle", st.shuffle)
                    .put("queueUris", JSONArray().apply { st.queueUris.forEach { put(it) } }),
            )
        }
    }.toString(2)

    fun importRadioStationsJson(raw: String) {
        runCatching {
            val arr = JSONArray(raw)
            val incoming = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name").trim()
                if (name.isEmpty()) return@mapNotNull null
                val queue = o.optJSONArray("queueUris").let { qa ->
                    if (qa == null) emptyList() else (0 until qa.length()).map { qa.optString(it) }.filter { it.isNotBlank() }
                }
                RadioStation(
                    name = name,
                    description = o.optString("description"),
                    sourceType = runCatching { RadioSourceType.valueOf(o.optString("sourceType")) }.getOrDefault(RadioSourceType.STREAM_URL),
                    sourceUriOrUrl = o.optString("sourceUriOrUrl"),
                    bitrateKbps = o.optInt("bitrateKbps", 28).coerceIn(8, 128),
                    bufferMs = o.optInt("bufferMs", 3000).coerceIn(500, 6000),
                    favorite = o.optBoolean("favorite", false),
                    hostedLocally = o.optBoolean("hosted", false),
                    maxListeners = o.optInt("maxListeners", 5).coerceIn(1, 20),
                    shuffle = o.optBoolean("shuffle", false),
                    queueUris = queue,
                )
            }
            mutate { s -> s.copy(radioStations = (incoming + s.radioStations).distinctBy { "${it.name.lowercase()}:${it.sourceUriOrUrl}" }) }
            onMessage("Imported ${incoming.size} radio station(s)")
        }.onFailure { onMessage("Invalid Radio JSON") }
    }

    fun radioSkipTrack(delta: Int) {
        val st = _store.value.radioStations.firstOrNull { it.id == _activeRadioStationId.value } ?: return
        if (st.queueUris.isEmpty()) return
        val nextIdx = if (st.shuffle && st.queueUris.size > 1) {
            (st.queueUris.indices - _radioCurrentTrackIndex.value).random()
        } else {
            ((_radioCurrentTrackIndex.value + delta) % st.queueUris.size + st.queueUris.size) % st.queueUris.size
        }
        playQueueTrack(st, nextIdx)
    }

    private fun playQueueTrack(station: RadioStation, index: Int) {
        val uriStr = station.queueUris.getOrNull(index) ?: return
        _radioCurrentTrackIndex.value = index
        val label = Uri.decode(uriStr.substringAfterLast('/')).ifBlank { "Track ${index + 1}" }
        playMediaSource(uriStr, label)
    }

    private fun releaseRadioPlayer() {
        runCatching {
            radioPlayer?.reset()
            radioPlayer?.release()
        }
        radioPlayer = null
    }

    private fun playMediaSource(uriOrUrl: String, label: String) {
        releaseRadioPlayer()
        _radioCurrentTrackLabel.value = label
        runCatching {
            val mp = MediaPlayer().apply {
                if (uriOrUrl.startsWith("content://")) {
                    setDataSource(context, Uri.parse(uriOrUrl))
                } else {
                    setDataSource(uriOrUrl)
                }
                setVolume(_radioVolume.value, _radioVolume.value)
                setOnPreparedListener { start() }
                setOnCompletionListener { radioSkipTrack(1) }
                setOnErrorListener { _, _, _ ->
                    onMessage("Source unavailable right now")
                    true
                }
                prepareAsync()
            }
            radioPlayer = mp
        }.onFailure {
            onMessage("Could not play $label")
        }
    }

    /** Handles LXMF remote admin commands for Radio-LXST (`/radio next|stop|status`). */
    private fun handleRadioAdminCommand(commandText: String) {
        val cmd = commandText.trim().lowercase()
        when {
            cmd == "/radio next" -> radioSkipTrack(1)
            cmd == "/radio prev" -> radioSkipTrack(-1)
            cmd == "/radio stop" -> stopRadio()
            cmd == "/radio status" -> {
                val active = _store.value.radioStations.firstOrNull { it.id == _activeRadioStationId.value }
                onMessage(if (active != null) "Radio playing: ${active.name}" else "Radio idle")
            }
        }
    }

    fun stopRadio() {
        releaseRadioPlayer()
        if (_radioBroadcasting.value) audioEngine.stop()
        _activeRadioStationId.value = null
        _radioBroadcasting.value = false
        _radioCurrentTrackLabel.value = ""
    }

    fun setRadioVolume(v: Float) {
        val safe = v.coerceIn(0f, 1f)
        _radioVolume.value = safe
        runCatching { radioPlayer?.setVolume(safe, safe) }
    }

    fun setRadioOutputRoute(route: AudioOutputRoute) {
        _radioOutputRoute.value = route
        audioEngine.applyOutputRoute(route)
    }

    // ==================== RetiBBS ====================

    fun addOrHostBbsServer(name: String, address: String, hosted: Boolean, displayName: String = "", adminEnabled: Boolean = false) {
        val addr = address.trim().ifBlank { activeIdentity.destinationAddress }
        val srvName = name.trim().ifBlank { "RetiBBS Node" }
        val srv = BbsServer(
            name = srvName,
            address = addr,
            hostedLocally = hosted,
            displayName = displayName.trim().ifBlank { activeIdentity.displayName },
            adminEnabled = adminEnabled || hosted,
            boards = listOf(BbsBoard(name = "General", description = "Community board")),
        )
        mutate { s -> s.copy(bbsServers = listOf(srv) + s.bbsServers) }
        recordLocalAnnounce(srvName, addr, "retibbs")
    }

    fun announceBbsServer(serverId: String) {
        val srv = _store.value.bbsServers.firstOrNull { it.id == serverId } ?: return
        val ok = sendAspectAnnounce("retibbs", srv.name, RnsPacketCodec.encodeDisplayNameAppData("${srv.name} [retibbs]"))
        recordLocalAnnounce(srv.name, srv.address, "retibbs")
        onMessage(if (ok) "Announced BBS ${srv.name}" else "Saved BBS announce (offline)")
    }

    fun editBbsServer(serverId: String, name: String, address: String, displayName: String, adminEnabled: Boolean) {
        mutate { s ->
            s.copy(bbsServers = s.bbsServers.map {
                if (it.id != serverId) it else it.copy(
                    name = name.trim().ifBlank { it.name },
                    address = address.trim().ifBlank { it.address },
                    displayName = displayName.trim(),
                    adminEnabled = adminEnabled,
                )
            })
        }
    }

    fun deleteBbsServer(serverId: String) {
        mutate { s -> s.copy(bbsServers = s.bbsServers.filterNot { it.id == serverId }) }
    }

    fun addBbsBoard(serverId: String, name: String, description: String) {
        val board = BbsBoard(name = name.trim().ifBlank { "Board" }, description = description.trim())
        mutate { s -> s.copy(bbsServers = s.bbsServers.map { if (it.id == serverId) it.copy(boards = it.boards + board) else it }) }
    }

    fun editBbsBoard(serverId: String, boardId: String, name: String, description: String) {
        mutate { s ->
            s.copy(bbsServers = s.bbsServers.map { srv ->
                if (srv.id != serverId) srv else srv.copy(boards = srv.boards.map { b ->
                    if (b.id != boardId) b else b.copy(name = name.trim().ifBlank { b.name }, description = description.trim())
                })
            })
        }
    }

    fun deleteBbsBoard(serverId: String, boardId: String) {
        mutate { s -> s.copy(bbsServers = s.bbsServers.map { if (it.id == serverId) it.copy(boards = it.boards.filterNot { b -> b.id == boardId }) else it }) }
    }

    fun upsertBbsPost(serverId: String, boardId: String, postId: String?, title: String, body: String, pinned: Boolean = false) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        mutate { s ->
            s.copy(bbsServers = s.bbsServers.map { srv ->
                if (srv.id != serverId) srv else srv.copy(boards = srv.boards.map { b ->
                    if (b.id != boardId) b else {
                        val existing = b.posts.firstOrNull { it.id == postId }
                        val authorName = srv.displayName.ifBlank { activeIdentity.displayName }
                        val post = existing?.copy(title = cleanTitle, body = body.trim(), pinned = pinned, editedAtMs = System.currentTimeMillis())
                            ?: BbsPost(boardId = boardId, title = cleanTitle, author = authorName, body = body.trim(), pinned = pinned)
                        val rest = b.posts.filterNot { it.id == post.id }
                        b.copy(posts = (listOf(post) + rest).sortedByDescending { it.pinned })
                    }
                })
            })
        }
    }

    fun toggleBbsPostPinned(serverId: String, boardId: String, postId: String) {
        mutate { s ->
            s.copy(bbsServers = s.bbsServers.map { srv ->
                if (srv.id != serverId) srv else srv.copy(boards = srv.boards.map { b ->
                    if (b.id != boardId) b else b.copy(
                        posts = b.posts.map { if (it.id == postId) it.copy(pinned = !it.pinned) else it }.sortedByDescending { it.pinned },
                    )
                })
            })
        }
    }

    fun addBbsReply(serverId: String, boardId: String, postId: String, body: String) {
        val clean = body.trim()
        if (clean.isEmpty()) return
        mutate { s ->
            s.copy(bbsServers = s.bbsServers.map { srv ->
                if (srv.id != serverId) srv else srv.copy(boards = srv.boards.map { b ->
                    if (b.id != boardId) b else b.copy(posts = b.posts.map { p ->
                        val author = srv.displayName.ifBlank { activeIdentity.displayName }
                        if (p.id != postId) p else p.copy(replies = p.replies + BbsReply(author = author, body = clean))
                    })
                })
            })
        }
    }

    fun editBbsReply(serverId: String, boardId: String, postId: String, replyId: String, newBody: String) {
        val clean = newBody.trim()
        if (clean.isEmpty()) return
        mutate { s ->
            s.copy(bbsServers = s.bbsServers.map { srv ->
                if (srv.id != serverId) srv else srv.copy(boards = srv.boards.map { b ->
                    if (b.id != boardId) b else b.copy(posts = b.posts.map { p ->
                        if (p.id != postId) p else p.copy(replies = p.replies.map { r ->
                            if (r.id != replyId) r else r.copy(body = clean, editedAtMs = System.currentTimeMillis())
                        })
                    })
                })
            })
        }
    }

    fun deleteBbsReply(serverId: String, boardId: String, postId: String, replyId: String) {
        mutate { s ->
            s.copy(bbsServers = s.bbsServers.map { srv ->
                if (srv.id != serverId) srv else srv.copy(boards = srv.boards.map { b ->
                    if (b.id != boardId) b else b.copy(posts = b.posts.map { p ->
                        if (p.id != postId) p else p.copy(replies = p.replies.filterNot { it.id == replyId })
                    })
                })
            })
        }
    }

    fun deleteBbsPost(serverId: String, boardId: String, postId: String) {
        mutate { s ->
            s.copy(bbsServers = s.bbsServers.map { srv ->
                if (srv.id != serverId) srv else srv.copy(boards = srv.boards.map { b ->
                    if (b.id == boardId) b.copy(posts = b.posts.filterNot { it.id == postId }) else b
                })
            })
        }
    }

    fun exportBbsToMicron(server: BbsServer): String = buildString {
        appendLine("> ${server.name}")
        appendLine("Address: ${server.address}")
        appendLine("-")
        server.boards.forEach { b ->
            appendLine(">> ${b.name}")
            if (b.description.isNotBlank()) appendLine(b.description)
            b.posts.forEach { p ->
                appendLine(">>> ${if (p.pinned) "[PIN] " else ""}${p.title}")
                appendLine("By ${p.author}")
                appendLine(p.body)
                p.replies.forEach { r -> appendLine("  > ${r.author}: ${r.body}") }
            }
            appendLine("-")
        }
    }

    fun exportBbsJson(): String = JSONArray().apply {
        _store.value.bbsServers.forEach { srv ->
            put(JSONObject().apply {
                put("name", srv.name); put("address", srv.address); put("hosted", srv.hostedLocally)
                put("displayName", srv.displayName); put("adminEnabled", srv.adminEnabled)
                put("boards", JSONArray().apply {
                    srv.boards.forEach { b ->
                        put(JSONObject().apply {
                            put("name", b.name); put("description", b.description)
                            put("posts", JSONArray().apply {
                                b.posts.forEach { p ->
                                    put(JSONObject().put("title", p.title).put("author", p.author).put("body", p.body).put("pinned", p.pinned))
                                }
                            })
                        })
                    }
                })
            })
        }
    }.toString(2)

    fun importBbsJson(raw: String) {
        runCatching {
            val arr = JSONArray(raw)
            val servers = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val boards = o.optJSONArray("boards").let { ba ->
                    if (ba == null) listOf(BbsBoard(name = "General"))
                    else (0 until ba.length()).mapNotNull { j ->
                        val bo = ba.optJSONObject(j) ?: return@mapNotNull null
                        val bId = UUID.randomUUID().toString()
                        val posts = bo.optJSONArray("posts").let { pa ->
                            if (pa == null) emptyList() else (0 until pa.length()).mapNotNull { k ->
                                val po = pa.optJSONObject(k) ?: return@mapNotNull null
                                BbsPost(boardId = bId, title = po.optString("title"), author = po.optString("author", "peer"), body = po.optString("body"), pinned = po.optBoolean("pinned"))
                            }
                        }
                        BbsBoard(id = bId, name = bo.optString("name", "General"), description = bo.optString("description"), posts = posts)
                    }
                }
                BbsServer(name = o.optString("name", "RetiBBS"), address = o.optString("address"), hostedLocally = o.optBoolean("hosted"), displayName = o.optString("displayName"), adminEnabled = o.optBoolean("adminEnabled"), boards = boards)
            }
            mutate { s -> s.copy(bbsServers = (servers + s.bbsServers).distinctBy { it.address + ":" + it.name }) }
            onMessage("Imported ${servers.size} BBS server(s)")
        }.onFailure { onMessage("Invalid RetiBBS JSON") }
    }

    // ==================== Announces & Network Map ====================

    private fun sendAspectAnnounce(aspect: String, label: String, appData: ByteArray): Boolean {
        val id = activeIdentity
        val pubBytes = runCatching { Base64.decode(id.publicKeyB64, Base64.NO_WRAP) }.getOrDefault(ByteArray(0))
        val announcePayload = RnsPacketCodec.encodeAnnouncePayload(
            publicKeyBytes = pubBytes,
            aspectName = aspect,
            appData = appData,
            signer = { signable -> RnsIdentityCrypto.signPayload(signable, id.encryptedPrivateKey, id.algorithm) },
        )
        val ok = sharedClient.sendRnsPacket(
            RnsPacketCodec.RnsPacket(
                destinationHash = RnsPacketCodec.hexToDestHash(id.destinationAddress),
                packetType = RnsPacketCodec.PKT_ANNOUNCE,
                data = announcePayload,
            ),
        )
        recordMeshEvent(if (ok) "TX" else "LOCAL", aspect, "Announced $label", id.destinationAddress)
        return ok
    }

    private fun recordLocalAnnounce(name: String, address: String, aspect: String) {
        val addr = address.trim().ifBlank { activeIdentity.destinationAddress }
        val hops = if (addr.equals(activeIdentity.destinationAddress, ignoreCase = true)) 0 else 1
        mutate { s ->
            val entry = AnnounceEntry(
                name = name.trim().ifBlank { RnsIdentityCrypto.shortAddress(addr) },
                address = addr,
                aspect = aspect,
                hops = hops,
                lastSeenMs = System.currentTimeMillis(),
            )
            s.copy(announces = (listOf(entry) + s.announces.filterNot { it.address.equals(addr, ignoreCase = true) && it.aspect == aspect }).take(200))
        }
        recordMeshEvent("LOCAL", aspect, "Registered $name", addr)
    }

    private fun recordMeshEvent(direction: String, aspect: String, summary: String, peerAddress: String = "") {
        val evt = MeshEvent(direction = direction, aspect = aspect, summary = summary, peerAddress = peerAddress)
        _meshEvents.updateAndGet { prev -> (listOf(evt) + prev).take(100) }
    }

    fun clearAnnounces() {
        mutate { s -> s.copy(announces = emptyList()) }
        onMessage("Cleared announce cache")
    }

    fun clearMeshEvents() {
        _meshEvents.value = emptyList()
        onMessage("Cleared live events")
    }

    fun broadcastSelfAnnounce(aspect: String = "lxmf.delivery", customName: String = "") {
        val id = activeIdentity
        val label = customName.trim().ifBlank { id.displayName }
        val pubBytes = runCatching { Base64.decode(id.publicKeyB64, Base64.NO_WRAP) }.getOrDefault(ByteArray(0))
        val appData = RnsPacketCodec.encodeDisplayNameAppData(label)
        val ok = sendAspectAnnounce(aspect, label, appData)
        mutate { s ->
            val entry = AnnounceEntry(
                name = label,
                address = id.destinationAddress,
                aspect = aspect,
                hops = 0,
                publicKeyFingerprint = RnsIdentityCrypto.sha256Hex(pubBytes).take(12),
            )
            s.copy(announces = (listOf(entry) + s.announces.filterNot { it.address == id.destinationAddress && it.aspect == aspect }).take(200))
        }
        onMessage(if (ok) "Announced $label ($aspect)" else "Saved self-announce (offline)")
    }

    /** Broadcasts the active identity plus every locally hosted hub, room, station, BBS, and page. */
    fun broadcastAllHostedServices() {
        val s = _store.value
        val id = activeIdentity
        var count = 0
        broadcastSelfAnnounce("lxmf.delivery", id.displayName); count++
        broadcastSelfAnnounce("lxst.telephony", id.displayName); count++
        if (s.savedPages.isNotEmpty()) {
            broadcastSelfAnnounce("nomadnetwork.node", id.displayName); count++
        }
        s.rrcHubs.filter { it.hostedLocally }.forEach { announceRrcHub(it.id); count++ }
        s.partyLineRooms.filter { it.hostedLocally }.forEach { announcePartyLineRoom(it.id); count++ }
        s.radioStations.filter { it.hostedLocally }.forEach { announceRadioStation(it); count++ }
        s.bbsServers.filter { it.hostedLocally }.forEach { announceBbsServer(it.id); count++ }
        s.propagationNodes.filter { it.enabled }.take(3).forEach {
            recordLocalAnnounce(it.name, it.address, LxmfCodec.PROP_ANNOUNCE_ASPECT); count++
        }
        onMessage("Announced $count service(s) across mesh")
    }

    fun buildMeshGraph(): Pair<List<MeshNode>, List<MeshLink>> {
        val self = activeIdentity
        val activePropAddr = _store.value.propagationNodes.firstOrNull { it.active && it.enabled }?.address
            ?: _store.value.propagationNodes.firstOrNull { it.enabled }?.address
        val nodes = mutableListOf(MeshNode(self.destinationAddress, self.displayName, "self", 0, isSelf = true))
        val links = mutableListOf<MeshLink>()
        _store.value.propagationNodes.filter { it.enabled }.forEach { pn ->
            if (nodes.none { it.address == pn.address }) {
                nodes += MeshNode(pn.address, pn.name, "lxmf.propagation", 1)
                links += MeshLink(self.destinationAddress, pn.address, 1)
            }
        }
        _store.value.announces.filterNot { it.address == self.destinationAddress }.distinctBy { it.address }.take(40).forEach { a ->
            val aspect = if (a.address == activePropAddr) "lxmf.propagation" else a.aspect
            val label = resolvePeerName(a.address, a.name)
            val safeHops = a.hops.coerceAtLeast(1)
            if (nodes.none { it.address == a.address }) {
                nodes += MeshNode(a.address, label, aspect, safeHops)
            }
            val relayFrom = if (safeHops >= 2 && activePropAddr != null && a.address != activePropAddr) activePropAddr else self.destinationAddress
            links += MeshLink(relayFrom, a.address, safeHops)
        }
        return nodes to links
    }

    fun exportBackupJson(includePrivateKeys: Boolean = false): String =
        repository.exportBackupJson(_store.value, includePrivateKeys)

    fun importBackupJson(raw: String) {
        repository.importBackupJson(raw, _store.value)
            .onSuccess { merged ->
                _store.value = merged
                sharedClient.setSelfDestinationHash(activeIdentity.destinationAddress)
                scheduleSave()
                onMessage("Reticulum backup imported")
            }
            .onFailure { onMessage("Import failed: ${it.message}") }
    }

    // ==================== Wire Packet / Frame Handling ====================

    private fun handleIncomingRnsPacket(packet: RnsPacketCodec.RnsPacket) {
        val destHex = RnsPacketCodec.destHashToHex(packet.destinationHash)
        when (packet.packetType) {
            RnsPacketCodec.PKT_ANNOUNCE -> {
                val ann = RnsPacketCodec.decodeAnnouncePayload(packet.data)
                val hashAspect = ann?.let { RnsPacketCodec.resolveAspectFromNameHash(it.nameHash, RETICULUM_ASPECTS) }
                val propMeta = ann?.let { LxmfCodec.decodePropagationAnnounce(it.appData) }
                val rawDisplay = ann?.let { RnsPacketCodec.decodeDisplayNameAppData(it.appData) }?.trim().orEmpty()
                val rawUtf8 = runCatching { String(packet.data, Charsets.UTF_8) }.getOrDefault("")
                val aspect = when {
                    hashAspect != null -> hashAspect
                    propMeta != null -> LxmfCodec.PROP_ANNOUNCE_ASPECT
                    rawDisplay.contains("[radio:", ignoreCase = true) || rawUtf8.contains("radio.lxst", ignoreCase = true) -> "radio.lxst"
                    rawDisplay.contains("[partyline:", ignoreCase = true) || rawUtf8.contains("partyline.announce", ignoreCase = true) -> "partyline"
                    rawDisplay.contains("[rrc.hub]", ignoreCase = true) || rawUtf8.contains("rrc.hub", ignoreCase = true) -> "rrc.hub"
                    rawDisplay.contains("[retibbs]", ignoreCase = true) || rawUtf8.contains("retibbs", ignoreCase = true) -> "retibbs"
                    rawUtf8.contains("nomadnetwork.node", ignoreCase = true) -> "nomadnetwork.node"
                    rawUtf8.contains("lxst.telephony", ignoreCase = true) -> "lxst.telephony"
                    else -> "lxmf.delivery"
                }
                val cleanDisplay = rawDisplay
                    .replace(Regex("""\s*\[(radio:[^\]]*|partyline:[^\]]*|rrc\.hub|retibbs)\]""", RegexOption.IGNORE_CASE), "")
                    .trim()
                val name = when {
                    propMeta != null -> LxmfCodec.extractPropagationNodeName(propMeta)
                        ?: resolvePeerName(destHex).takeUnless { it == RnsIdentityCrypto.shortAddress(destHex) }
                        ?: "PN ${RnsIdentityCrypto.shortAddress(destHex)}"
                    cleanDisplay.isNotEmpty() -> cleanDisplay
                    else -> resolvePeerName(destHex)
                }
                val fp = ann?.let { RnsIdentityCrypto.sha256Hex(it.publicKey).take(12) }.orEmpty()
                val entry = AnnounceEntry(name = name, address = destHex, aspect = aspect, hops = packet.hops.coerceAtLeast(1), publicKeyFingerprint = fp)
                mutate { s ->
                    val nextAnnounces = (listOf(entry) + s.announces.filterNot { it.address == destHex && it.aspect == aspect }).take(200)
                    val nextPropNodes = if (propMeta != null) {
                        val existing = s.propagationNodes.firstOrNull { it.address == destHex }
                        val resolvedPnName = LxmfCodec.extractPropagationNodeName(propMeta)
                            ?: existing?.name?.takeUnless { it.startsWith("PN ") }
                            ?: name
                        val updated = existing?.copy(
                            name = resolvedPnName,
                            stampCost = propMeta.stampCost,
                            perTransferLimitKb = propMeta.perTransferLimitKb,
                            perSyncLimitKb = propMeta.perSyncLimitKb,
                            nodeState = propMeta.nodeState,
                        ) ?: PropagationNode(
                            name = resolvedPnName,
                            address = destHex,
                            active = s.propagationNodes.isEmpty(),
                            priority = s.propagationNodes.size,
                            enabled = propMeta.nodeState,
                            stampCost = propMeta.stampCost,
                            perTransferLimitKb = propMeta.perTransferLimitKb,
                            perSyncLimitKb = propMeta.perSyncLimitKb,
                            nodeState = propMeta.nodeState,
                        )
                        (listOf(updated) + s.propagationNodes.filterNot { it.address == destHex })
                            .sortedBy { it.priority }
                            .mapIndexed { idx, n -> n.copy(priority = idx) }
                    } else s.propagationNodes
                    s.copy(announces = nextAnnounces, propagationNodes = nextPropNodes)
                }
                recordMeshEvent("RX", aspect, "Announce: $name (${packet.hops.coerceAtLeast(1)}h)", destHex)
            }
            RnsPacketCodec.PKT_DATA -> {
                if (packet.context == RnsPacketCodec.CTX_KEEPALIVE) return
                if (packet.context == RnsPacketCodec.CTX_LINKIDENTIFY) {
                    RnsPacketCodec.decodeLinkIdentifyPayload(packet.data)?.let { idPayload ->
                        val fp = RnsIdentityCrypto.sha256Hex(idPayload.publicKey).take(12)
                        _incomingPeerIdentities.value = _incomingPeerIdentities.value + (destHex to fp)
                        recordMeshEvent("RX", "nomadnetwork.node", "Peer identified ($fp)", destHex)
                    }
                    return
                }
                // Route structured MsgPack frames (lxst.ctrl / nomadnet.response) before falling through to raw audio.
                if (handleIncomingWireFrame(packet.data)) return
                // Try LXMF wire message
                LxmfCodec.decode(packet.data)?.let { lxmf ->
                    val fromHex = RnsPacketCodec.destHashToHex(lxmf.sourceHash)
                    if (lxmf.content.startsWith("/radio ")) {
                        handleRadioAdminCommand(lxmf.content)
                        recordMeshEvent("RX", "radio.lxst", "Remote cmd: ${lxmf.content.take(32)}", fromHex)
                    }
                    ingestIncomingLxmf(fromHex, lxmf)
                    return
                }
                // Try RRC CBOR envelope
                RrcWireProtocol.decode(packet.data)?.let { env ->
                    handleIncomingRrcEnvelope(env)
                    return
                }
                // Try LXST audio frame when in call or PartyLine
                if (_activeCall.value != null || _activePartyLineId.value != null) {
                    audioEngine.playIncomingFrame(packet.data)
                }
            }
        }
    }

    private fun ingestIncomingLxmf(fromHex: String, lxmf: LxmfCodec.LxmfMessage) {
        val myId = activeIdentity
        val resolvedName = resolvePeerName(fromHex)
        val atts = buildList {
            lxmf.fileAttachments.forEach { add(ChatAttachmentMeta(kind = "file", fileName = it.fileName, sizeBytes = it.bytes.size.toLong())) }
            lxmf.image?.let { add(ChatAttachmentMeta(kind = "image", fileName = "image.${it.extension}", sizeBytes = it.bytes.size.toLong())) }
            lxmf.audio?.let { add(ChatAttachmentMeta(kind = "audio", fileName = "audio.bin", sizeBytes = it.bytes.size.toLong())) }
        }
        mutate { s ->
            val existing = s.threads.firstOrNull { it.ownerIdentityId == myId.id && it.peerAddress == fromHex }
            val tId = existing?.id ?: UUID.randomUUID().toString()
            val msg = ChatMessage(
                threadId = tId,
                senderAddress = fromHex,
                title = lxmf.title,
                body = lxmf.content,
                outgoing = false,
                timestampMs = (lxmf.timestampSec * 1000.0).toLong().takeIf { it > 0 } ?: System.currentTimeMillis(),
                status = "Received",
                attachments = atts,
            )
            val thread = existing?.copy(
                peerName = if (existing.peerName == RnsIdentityCrypto.shortAddress(fromHex)) resolvedName else existing.peerName,
                updatedAtMs = msg.timestampMs,
                messages = existing.messages + msg,
            ) ?: ChatThread(id = tId, ownerIdentityId = myId.id, peerName = resolvedName, peerAddress = fromHex, messages = listOf(msg))
            s.copy(threads = listOf(thread) + s.threads.filterNot { it.id == tId })
        }
        recordMeshEvent("RX", "lxmf.delivery", "Message from $resolvedName", fromHex)
    }

    private fun handleIncomingRrcEnvelope(env: RrcWireProtocol.RrcEnvelope) {
        val roomName = env.room ?: return
        val text = when (val b = env.body) {
            is String -> b
            is ByteArray -> String(b, Charsets.UTF_8)
            else -> return
        }
        val fromHex = env.sourceHash?.let { RnsPacketCodec.destHashToHex(it) }.orEmpty()
        val author = env.nick ?: fromHex.takeIf { it.isNotBlank() }?.let { resolvePeerName(it) } ?: "peer"
        val isAction = env.type == RrcWireProtocol.T_ACTION || env.type == RrcWireProtocol.T_NOTICE
        mutate { s ->
            s.copy(rrcHubs = s.rrcHubs.map { h ->
                h.copy(rooms = h.rooms.map { r ->
                    if (normalizeRoomName(r.name) != roomName) r else r.copy(
                        participants = (r.participants + author).distinct(),
                        messages = r.messages + RrcMessage(author = author, text = text, isAction = isAction, timestampMs = env.timestampSec * 1000L),
                    )
                })
            })
        }
        recordMeshEvent("RX", "rrc.hub", "$author in $roomName", fromHex)
    }

    private fun handleIncomingWireFrame(raw: ByteArray): Boolean {
        if (raw.isEmpty()) return false
        val first = raw[0].toInt() and 0xFF
        val isMsgPackMap = (first in 0x80..0x8F) || first == 0xDE || first == 0xDF
        if (!isMsgPackMap) return false
        val decoded = runCatching { MsgPackCodec.decode(raw) }.getOrNull() as? Map<*, *> ?: return false
        val kind = decoded[0] as? String ?: return false
        return when (kind) {
            "lxst.ctrl" -> {
                val action = decoded[1] as? String ?: return false
                val from = decoded[2] as? String ?: return false
                val profile = (decoded[4] as? String)?.let { p -> runCatching { LxstVoiceProfile.valueOf(p) }.getOrNull() } ?: LxstVoiceProfile.OPUS_VOICE
                recordMeshEvent("RX", "lxst.telephony", "Call $action from ${resolvePeerName(from)}", from)
                when (action) {
                    "invite" -> simulateOrReceiveIncomingCall(resolvePeerName(from), from, profile)
                    "answer" -> {
                        val cur = _activeCall.value
                        if (cur != null && cur.peerAddress == from && !cur.connected) {
                            _activeCall.value = cur.copy(connected = true)
                        }
                    }
                    "hangup", "decline" -> {
                        if (_incomingCall.value?.callerAddress == from) {
                            ringtone.stop()
                            _incomingCall.value = null
                        }
                        if (_activeCall.value?.peerAddress == from) endActiveCall()
                    }
                }
                true
            }
            "nomadnet.response" -> {
                val addr = (decoded[1] as? String)?.trim().orEmpty()
                val micron = decoded[2] as? String ?: (decoded[2] as? ByteArray)?.toString(Charsets.UTF_8) ?: return false
                if (addr.isNotEmpty()) {
                    _nomadTabs.value = _nomadTabs.value.map { tab ->
                        if (tab.address == addr) tab.copy(micronSource = micron) else tab
                    }
                    recordMeshEvent("RX", "nomadnetwork.node", "Page received (${micron.length}B)", addr.substringBefore('/'))
                }
                true
            }
            else -> false
        }
    }

    private fun mutate(transform: (ReticulumStoreSnapshot) -> ReticulumStoreSnapshot) {
        _store.updateAndGet(transform)
        scheduleSave()
    }

    private fun scheduleSave() {
        dirtyForSave = true
        if (saveJob?.isActive == true) return
        saveJob = scope.launch(Dispatchers.IO) {
            delay(150L)
            while (dirtyForSave) {
                dirtyForSave = false
                repository.save(_store.value)
            }
        }
    }

    fun release() {
        frameCollectorJob?.cancel()
        packetCollectorJob?.cancel()
        saveJob?.cancel()
        if (dirtyForSave) {
            dirtyForSave = false
            repository.save(_store.value)
        }
        stopRingtoneAndCut("Exit")
    }

    companion object {
        val DEFAULT_WELCOME_MU = """
            > NomadNet (Native Micron)
            Pure `.mu` markup renderer — zero HTML, zero JavaScript, zero WebView.
            -
            >> Formatting Demo
            `!Bold text`!, `*Italic text`*, `_Underlined text`_, and `F0cfCyan accent`f.
            `=
            Literal preformatted block — `markup` is untouched here.
            `=
            -
            >> Interactive Form
            <24|handle`guest>
            <?|remember|*>Remember handle
            [Submit Form`local://submitted.mu`handle|remember]
            -
            >> Quick Tips
            * Enter a peer node address above or import a local `.mu` file.
            * Use Private Tabs for browsing without saving history.
            * Pin node trust keys to detect unexpected key changes.
            -
            [Open Local Welcome`local://welcome.mu]
        """.trimIndent()

        private fun buildPlaceholderNodePage(address: String, submittedFields: Map<String, String>): String = buildString {
            appendLine("> Node: ${RnsIdentityCrypto.shortAddress(address)}")
            appendLine("Address: $address")
            appendLine("-")
            if (submittedFields.isNotEmpty()) {
                appendLine(">> Submitted Form Fields")
                submittedFields.forEach { (k, v) -> appendLine("* `!$k`!: $v") }
                appendLine("-")
            }
            appendLine("Connect an external Reticulum Shared Instance in Settings to fetch live pages from this node.")
            appendLine("Save `.mu` files offline or import them directly from your device.")
            appendLine("-")
            appendLine("[Back Home`local://welcome.mu]")
        }
    }
}

package com.example.reticulum

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import com.example.util.Base64Codec
import com.example.model.PowerMode
import com.example.reticulum.audio.LxstAudioEngine
import com.example.reticulum.audio.ReticulumRingtonePlayer
import com.example.reticulum.data.*
import com.example.reticulum.protocol.AnnounceGuardSnapshot
import com.example.reticulum.protocol.AnnouncePolicy
import com.example.reticulum.protocol.AnnounceRateGuard
import com.example.reticulum.protocol.LxmfCodec
import com.example.reticulum.protocol.LxmfStamper
import com.example.reticulum.protocol.LxmfTelemetryCodec
import com.example.reticulum.protocol.MicronParser
import com.example.reticulum.protocol.MsgPackCodec
import com.example.reticulum.protocol.RetiBbsGuard
import com.example.reticulum.protocol.ReticulumOutboxManager
import com.example.reticulum.protocol.RnsBufferCodec
import com.example.reticulum.protocol.RnsChannelCodec
import com.example.reticulum.protocol.RnsIdentityCrypto
import com.example.reticulum.protocol.RnsLinkSession
import com.example.reticulum.protocol.RnsPacketCodec
import com.example.reticulum.protocol.RnsRatchetStore
import com.example.reticulum.protocol.RnsResourceCodec
import com.example.reticulum.protocol.RnsSharedInstanceClient
import com.example.reticulum.protocol.RrcWireProtocol
import java.util.concurrent.ConcurrentHashMap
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

    // Live NomadNet /file/ Resource & Channel/Buffer transfer state
    private val _nomadTransfers = MutableStateFlow<List<NomadFileTransfer>>(emptyList())
    val nomadTransfers: StateFlow<List<NomadFileTransfer>> = _nomadTransfers.asStateFlow()
    private val activeResourceReassemblers = ConcurrentHashMap<String, RnsResourceCodec.ResourceReassembler>()
    private val activeCanonicalResources = ConcurrentHashMap<String, RnsResourceCodec.CanonicalResourceReceiver>()
    private val activeStreamReassemblers = ConcurrentHashMap<String, RnsBufferCodec.StreamReassembler>()

    // Reticulum identity ratchet store (30-day peer expiry, 30-min outbound rotation)
    val ratchetStore = RnsRatchetStore()
    private val _peerRatchetCount = MutableStateFlow(0)
    val peerRatchetCount: StateFlow<Int> = _peerRatchetCount.asStateFlow()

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

    // Live mesh telemetry events & community etiquette guard
    private val _meshEvents = MutableStateFlow<List<MeshEvent>>(emptyList())
    val meshEvents: StateFlow<List<MeshEvent>> = _meshEvents.asStateFlow()

    val announceGuard = AnnounceRateGuard()

    // Real RNS.Link sessions for encrypted NomadNet page/file requests
    private data class PendingNomadRequest(
        val tabId: String,
        val uri: String,
        val relPath: String,
        val submittedFields: Map<String, String>,
        val isFile: Boolean,
    )
    private data class InFlightNomadRequest(
        val tabId: String,
        val nodeHex: String,
        val uri: String,
        val relPath: String,
        val isFile: Boolean,
    )
    private val _nomadLinkStates = MutableStateFlow<Map<String, String>>(emptyMap())
    val nomadLinkStates: StateFlow<Map<String, String>> = _nomadLinkStates.asStateFlow()
    private val peerPublicKeysByDestHex = ConcurrentHashMap<String, ByteArray>()
    private val activeLinksByNode = ConcurrentHashMap<String, RnsLinkSession>()
    private val linksByIdHex = ConcurrentHashMap<String, RnsLinkSession>()
    private val pendingNomadRequests = ConcurrentHashMap<String, MutableList<PendingNomadRequest>>()
    private val inFlightRequests = ConcurrentHashMap<String, InFlightNomadRequest>()
    private val _announceStats = MutableStateFlow(AnnounceGuardSnapshot())
    val announceStats: StateFlow<AnnounceGuardSnapshot> = _announceStats.asStateFlow()

    val outbox = ReticulumOutboxManager()
    val outboxItems = outbox.items
    val syncState = outbox.syncState

    val bbsGuard = RetiBbsGuard()
    private val peerTickets = ConcurrentHashMap<String, Pair<Long, ByteArray>>()
    private val _cachedTicketCount = MutableStateFlow(0)
    val cachedTicketCount: StateFlow<Int> = _cachedTicketCount.asStateFlow()

    private val _vadEnabled = MutableStateFlow(true)
    val vadEnabled: StateFlow<Boolean> = _vadEnabled.asStateFlow()
    private val _agcEnabled = MutableStateFlow(true)
    val agcEnabled: StateFlow<Boolean> = _agcEnabled.asStateFlow()

    private var callTimerJob: Job? = null
    private var frameCollectorJob: Job? = null
    private var packetCollectorJob: Job? = null
    private var burstAnnounceJob: Job? = null
    private var saveJob: Job? = null
    @Volatile private var dirtyForSave = false
    @Volatile private var currentPowerMode: PowerMode = PowerMode.BALANCED

    init {
        sharedClient.setSelfDestinationHash(activeIdentity.destinationAddress)
        refreshAnnounceStats()
        sharedClient.onConnected = {
            // Drop dead links from any prior socket session so NomadNet cleanly renegotiates on reconnect
            activeLinksByNode.values.forEach { it.close() }
            activeLinksByNode.clear()
            linksByIdHex.clear()
            inFlightRequests.clear()
            activeCanonicalResources.clear()
            _nomadLinkStates.value = emptyMap()
            if (_store.value.autoAnnounceOnConnect && currentPowerMode != PowerMode.BATTERY_SAVER) {
                broadcastSelfAnnounce("lxmf.delivery", isAuto = true)
            } else {
                recordMeshEvent("LOCAL", "lxmf.delivery", "Connected (auto-announce skipped)")
            }
        }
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
        currentPowerMode = powerMode
        sharedClient.setPowerMode(powerMode)
        sharedClient.setSelfDestinationHash(activeIdentity.destinationAddress)
        refreshAnnounceStats()
        if (!enabled) {
            stopRingtoneAndCut("Reticulum disabled")
        } else {
            sharedClient.connect(host, port)
        }
    }

    fun testRingtone() = ringtone.toggleTestRingtone()
    fun stopRingtone() = ringtone.stop()

    fun stopRingtoneAndCut(reason: String = "Kill switch") {
        burstAnnounceJob?.cancel()
        burstAnnounceJob = null
        ringtone.stop()
        _incomingCall.value = null
        endActiveCall(recordMissed = false)
        leavePartyLine()
        stopRadio()
        audioEngine.stop()
        sharedClient.disconnect()
        outbox.resetIfStuckOrForRequest()
        _identifiedNodes.value = emptyMap()
        _incomingPeerIdentities.value = emptyMap()
        peerTickets.clear()
        _cachedTicketCount.value = 0
        ratchetStore.clear()
        _peerRatchetCount.value = 0
        activeResourceReassemblers.clear()
        activeCanonicalResources.clear()
        activeStreamReassemblers.clear()
        inFlightRequests.clear()
        pendingNomadRequests.clear()
        activeLinksByNode.values.forEach { it.close() }
        activeLinksByNode.clear()
        linksByIdHex.clear()
        _nomadLinkStates.value = emptyMap()
        _nomadTransfers.value = _nomadTransfers.value.map { t ->
            if (t.status == NomadTransferStatus.REQUESTED || t.status == NomadTransferStatus.RECEIVING) {
                t.copy(status = NomadTransferStatus.CANCELLED, updatedAtMs = System.currentTimeMillis())
            } else t
        }
        bbsGuard.clear()
        lockAllIdentities()
        refreshAnnounceStats()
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

    fun endActiveCall(recordMissed: Boolean = false, sendLinkClose: Boolean = true) {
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
            if (sendLinkClose) {
                sendLxstControlFrame(active.peerAddress, "hangup", active.voiceProfile)
                sharedClient.sendRnsPacket(
                    RnsPacketCodec.buildLinkClosePacket(RnsPacketCodec.hexToDestHash(active.peerAddress)),
                )
            }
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
            val cachedTicket = getValidTicketFor(addr)
            val lxmfMsg = LxmfCodec.LxmfMessage(
                destinationHash = RnsPacketCodec.hexToDestHash(addr),
                sourceHash = RnsPacketCodec.hexToDestHash(myId.destinationAddress),
                timestampSec = nowMs / 1000.0,
                title = cleanTitle,
                content = text,
                fileAttachments = filePayloads,
                image = imagePayload,
                audio = audioPayload,
                ticketExpiresAtSec = cachedTicket?.first,
                ticketBytes = cachedTicket?.second,
            )
            val wireBytes = LxmfCodec.encode(lxmfMsg) { signable ->
                RnsIdentityCrypto.signPayload(signable, myId.encryptedPrivateKey, myId.algorithm)
            }
            val wireHashHex = LxmfCodec.computeMessageIdFromWire(wireBytes)
                ?.let { RnsIdentityCrypto.toHex(it) }
                .orEmpty()
            val (sentOk, statusLabel) = if (method == LxmfDeliveryMethod.PROPAGATED) {
                sendViaPropagationNodes(wireBytes, skipStampWithTicket = cachedTicket != null)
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
            if (!sentOk) {
                outbox.enqueue(addr, peerName, cleanTitle, text, reason = statusLabel)
            }
            val mduNote = if (LxmfCodec.exceedsSinglePacketMdu(wireBytes)) {
                " • ${wireBytes.size}B (>MDU, ~${RnsPacketCodec.estimateAirtimeMs(wireBytes.size) / 1000.0}s LoRa)"
            } else ""
            recordMeshEvent(
                direction = if (sentOk) "TX" else "LOCAL",
                aspect = if (method == LxmfDeliveryMethod.PROPAGATED) LxmfCodec.PROP_ANNOUNCE_ASPECT else "lxmf.delivery",
                summary = "$statusLabel → ${resolvePeerName(addr)}$mduNote",
                peerAddress = addr,
            )
            mutate { s ->
                s.copy(
                    threads = s.threads.map { t ->
                        if (t.ownerIdentityId != myId.id || t.peerAddress != addr) t else t.copy(
                            messages = t.messages.map { m ->
                                if (m.id == msgId) m.copy(status = statusLabel, wireHashHex = wireHashHex) else m
                            },
                        )
                    },
                )
            }
        }
    }

    /** Sends an interactive LXMF `FIELD_REACTION` (`0x40`) targeting a message bubble. */
    fun sendLxmfReaction(peerAddress: String, targetMsg: ChatMessage, emoji: String) {
        val cleanEmoji = emoji.trim().take(8)
        val addr = peerAddress.trim()
        if (cleanEmoji.isEmpty() || addr.isEmpty()) return
        val myId = activeIdentity
        val targetHashHex = targetMsg.wireHashHex
            .trim()
            .lowercase()
            .takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
            ?: RnsIdentityCrypto.sha256Hex("${targetMsg.threadId}|${targetMsg.id}|${targetMsg.timestampMs}")
        val targetHash32 = ByteArray(32) { i ->
            targetHashHex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        mutate { s ->
            s.copy(
                threads = s.threads.map { t ->
                    if (t.id != targetMsg.threadId) t else t.copy(
                        messages = t.messages.map { m ->
                            if (m.id != targetMsg.id) m else {
                                val next = m.reactions.toMutableMap()
                                next[cleanEmoji] = (next[cleanEmoji] ?: 0) + 1
                                m.copy(reactions = next)
                            }
                        },
                    )
                },
            )
        }
        scope.launch(Dispatchers.IO) {
            val rxMsg = LxmfCodec.LxmfMessage(
                destinationHash = RnsPacketCodec.hexToDestHash(addr),
                sourceHash = RnsPacketCodec.hexToDestHash(myId.destinationAddress),
                reaction = LxmfCodec.LxmfReaction(targetHash32, cleanEmoji),
            )
            val wire = LxmfCodec.encode(rxMsg) { signable ->
                RnsIdentityCrypto.signPayload(signable, myId.encryptedPrivateKey, myId.algorithm)
            }
            val ok = sharedClient.sendRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationHash = rxMsg.destinationHash,
                    packetType = RnsPacketCodec.PKT_DATA,
                    data = wire,
                ),
            )
            recordMeshEvent(if (ok) "TX" else "LOCAL", "lxmf.delivery", "Reaction $cleanEmoji → ${resolvePeerName(addr)}", addr)
        }
    }

    /** Sends a canonical Sideband `FIELD_COMMANDS` (`0x09`) telemetry request (`0x01`). */
    fun sendTelemetryRequestCommand(
        peerName: String,
        peerAddress: String,
        timebaseSec: Long = 0L,
        isCollectorRequest: Boolean = true,
    ) {
        val addr = peerAddress.trim()
        if (addr.isEmpty()) return
        val myId = activeIdentity
        val nowMs = System.currentTimeMillis()
        val msgId = UUID.randomUUID().toString()
        val summary = "Requested telemetry (cmd 0x01${if (isCollectorRequest) ", collector" else ""})"
        mutate { s ->
            val existing = s.threads.firstOrNull { it.ownerIdentityId == myId.id && it.peerAddress == addr }
            val threadId = existing?.id ?: UUID.randomUUID().toString()
            val msg = ChatMessage(
                id = msgId,
                threadId = threadId,
                senderAddress = myId.destinationAddress,
                title = "Command: Telemetry",
                body = summary,
                outgoing = true,
                status = "Sending…",
                timestampMs = nowMs,
            )
            val updated = existing?.copy(
                peerName = peerName.ifBlank { existing.peerName },
                updatedAtMs = nowMs,
                messages = existing.messages + msg,
            ) ?: ChatThread(
                id = threadId,
                ownerIdentityId = myId.id,
                peerName = peerName.ifBlank { RnsIdentityCrypto.shortAddress(addr) },
                peerAddress = addr,
                updatedAtMs = nowMs,
                messages = listOf(msg),
            )
            s.copy(threads = listOf(updated) + s.threads.filterNot { it.id == threadId })
        }
        scope.launch(Dispatchers.IO) {
            val lxmf = LxmfCodec.LxmfMessage(
                destinationHash = RnsPacketCodec.hexToDestHash(addr),
                sourceHash = RnsPacketCodec.hexToDestHash(myId.destinationAddress),
                timestampSec = nowMs / 1000.0,
                structuredCommands = listOf(LxmfCodec.buildTelemetryRequestCommand(timebaseSec, isCollectorRequest)),
            )
            val wire = LxmfCodec.encode(lxmf) { signable ->
                RnsIdentityCrypto.signPayload(signable, myId.encryptedPrivateKey, myId.algorithm)
            }
            val wireHashHex = LxmfCodec.computeMessageIdFromWire(wire)
                ?.let { RnsIdentityCrypto.toHex(it) }
                .orEmpty()
            val ok = sharedClient.sendRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationHash = lxmf.destinationHash,
                    packetType = RnsPacketCodec.PKT_DATA,
                    data = wire,
                ),
            )
            val statusLabel = if (ok) "Sent (cmd 0x01)" else "Queued (Offline)"
            mutate { s ->
                s.copy(
                    threads = s.threads.map { t ->
                        if (t.ownerIdentityId != myId.id || t.peerAddress != addr) t else t.copy(
                            messages = t.messages.map { m ->
                                if (m.id == msgId) m.copy(status = statusLabel, wireHashHex = wireHashHex) else m
                            },
                        )
                    },
                )
            }
            recordMeshEvent(if (ok) "TX" else "LOCAL", "lxmf.delivery", "CMD 0x01 telemetry → ${resolvePeerName(addr)}", addr)
        }
    }

    fun setVadEnabled(enabled: Boolean) {
        _vadEnabled.value = enabled
        audioEngine.setVadEnabled(enabled)
    }

    fun setAgcEnabled(enabled: Boolean) {
        _agcEnabled.value = enabled
        audioEngine.setAgcEnabled(enabled)
    }

    fun retryOutboxNow() {
        val pending = outbox.items.value.filter {
            it.status != ReticulumOutboxManager.OutboxStatus.SENT &&
                it.status != ReticulumOutboxManager.OutboxStatus.FAILED
        }
        if (pending.isEmpty()) {
            onMessage("Outbox is empty")
            return
        }
        scope.launch(Dispatchers.IO) {
            var delivered = 0
            pending.forEach { item ->
                val myId = activeIdentity
                val lxmf = LxmfCodec.LxmfMessage(
                    destinationHash = RnsPacketCodec.hexToDestHash(item.peerAddress),
                    sourceHash = RnsPacketCodec.hexToDestHash(myId.destinationAddress),
                    title = item.title,
                    content = item.body,
                )
                val wire = LxmfCodec.encode(lxmf) { signable ->
                    RnsIdentityCrypto.signPayload(signable, myId.encryptedPrivateKey, myId.algorithm)
                }
                val (ok, label) = sendViaPropagationNodes(wire)
                if (ok) {
                    outbox.markSent(item.id)
                    delivered++
                } else {
                    outbox.markRetryOrFail(item.id, label)
                }
            }
            onMessage(if (delivered > 0) "Delivered $delivered/${pending.size} queued message(s)" else "Still offline — backoff scheduled")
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
        val atts = buildLxmfAttachments(decoded)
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

    fun hasValidTicketFor(address: String): Boolean = getValidTicketFor(address) != null

    fun cachedTicketCountSnapshot(): Int {
        val nowSec = System.currentTimeMillis() / 1000L
        peerTickets.entries.removeIf { (_, pair) -> !LxmfStamper.isTicketValid(pair.first, pair.second, nowSec) }
        val count = peerTickets.size
        _cachedTicketCount.value = count
        return count
    }

    private fun getValidTicketFor(address: String): Pair<Long, ByteArray>? {
        val key = address.trim().lowercase()
        val entry = peerTickets[key] ?: return null
        val nowSec = System.currentTimeMillis() / 1000L
        return if (LxmfStamper.isTicketValid(entry.first, entry.second, nowSec)) {
            entry
        } else {
            peerTickets.remove(key)
            _cachedTicketCount.value = peerTickets.size
            null
        }
    }

    private fun sendViaPropagationNodes(wireBytes: ByteArray, skipStampWithTicket: Boolean = false): Pair<Boolean, String> {
        val snap = _store.value
        val enabled = snap.propagationNodes
            .filter { it.enabled }
            .sortedWith(compareByDescending<PropagationNode> { it.active }.thenBy { it.priority })
        if (enabled.isEmpty()) return false to "Queued (No Node)"
        val activeOrdered = enabled.filter { it.nodeState }
        if (activeOrdered.isEmpty()) return false to "Queued (Nodes paused)"

        val candidates = if (snap.autoFailoverPropagation) activeOrdered else activeOrdered.take(1)
        val sizeKb = (wireBytes.size + 1023) / 1024
        var stampTimedOut = false
        var stampTooHigh = false
        for ((idx, node) in candidates.withIndex()) {
            if (sizeKb > node.perTransferLimitKb) continue
            if (!skipStampWithTicket && node.stampCost > LxmfCodec.STAMP_COST_CAP_MOBILE) {
                stampTooHigh = true
                continue
            }
            val payload = if (!skipStampWithTicket && node.stampCost > 0) {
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
                val ticketTag = if (skipStampWithTicket) " (Ticket)" else ""
                val label = if (idx == 0) "Sent via ${node.name}$ticketTag" else "Failover → ${node.name}$ticketTag"
                return true to label
            }
        }
        return when {
            stampTooHigh && !stampTimedOut -> false to "Queued (Stamp >${LxmfCodec.STAMP_COST_CAP_MOBILE}b)"
            stampTimedOut -> false to "Queued (Stamp timeout)"
            else -> false to "Queued (${candidates.size} Node${if (candidates.size == 1) "" else "s"})"
        }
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
                stampCost = stampCost.coerceIn(0, LxmfCodec.STAMP_COST_DISPLAY_MAX),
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
        val reqId = outbox.beginSync(activeNode.id, activeNode.name)
        val ok = sendPropagationSync(activeNode)
        if (ok) {
            markNodeSynced(activeNode.id)
            outbox.completeSync(activeNode.id, activeNode.name)
        } else {
            outbox.resetIfStuckOrForRequest(reqId)
        }
        onMessage(if (ok) "Sync requested from ${activeNode.name}" else "Offline — connect Shared Instance to sync")
    }

    fun syncAllPropagationNodes() {
        val eligible = _store.value.propagationNodes
            .filter { it.enabled && it.nodeState }
            .sortedBy { it.priority }
        if (eligible.isEmpty()) {
            onMessage("No active propagation nodes ready to sync")
            return
        }
        val spacingMs = when (currentPowerMode) {
            PowerMode.FAST -> 600L
            PowerMode.BALANCED -> 1_200L
            PowerMode.BATTERY_SAVER -> 2_500L
        }
        scope.launch {
            var sentCount = 0
            val syncedIds = mutableSetOf<String>()
            eligible.forEachIndexed { idx, n ->
                if (!isActive) return@launch
                if (sendPropagationSync(n)) {
                    sentCount++
                    syncedIds += n.id
                }
                if (idx < eligible.lastIndex) delay(spacingMs)
            }
            if (syncedIds.isNotEmpty()) {
                val now = System.currentTimeMillis()
                mutate { s ->
                    s.copy(propagationNodes = s.propagationNodes.map { if (it.id in syncedIds) it.copy(lastSyncMs = now) else it })
                }
            }
            onMessage(if (sentCount > 0) "Sync requested from $sentCount/${eligible.size} node(s)" else "Offline — connect Shared Instance to sync")
        }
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
            "nomadnetwork.node" -> openNomadNode(name, address)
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
        val nodeKey = (MicronParser.extractNodeHashFromUri(address) ?: address.trim().substringBefore('/').substringBefore(':')).lowercase()
        if (nodeKey.isEmpty() || address.trim().startsWith("local:", ignoreCase = true)) {
            onMessage("Open a remote NomadNet site to share your identity")
            return
        }
        val id = activeIdentity
        val pubBytes = runCatching { Base64Codec.decode(id.publicKeyB64) }.getOrDefault(ByteArray(0))
        val activeLink = activeLinksByNode[nodeKey]?.takeIf { it.state == RnsLinkSession.State.ACTIVE }
        val ok = if (activeLink != null) {
            val encIdentify = activeLink.buildEncryptedIdentify(
                identityPubKey64 = pubBytes,
                signer = { signable -> RnsIdentityCrypto.signPayload(signable, id.encryptedPrivateKey, id.algorithm) },
            )
            encIdentify != null && sharedClient.sendRnsPacket(encIdentify)
        } else {
            val destHash = RnsPacketCodec.hexToDestHash(nodeKey)
            val identifyPayload = RnsPacketCodec.encodeLinkIdentifyPayload(
                linkId = destHash,
                publicKeyBytes = pubBytes,
                signer = { signable -> RnsIdentityCrypto.signPayload(signable, id.encryptedPrivateKey, id.algorithm) },
            )
            sharedClient.sendRnsPacket(
                RnsPacketCodec.RnsPacket(
                    destinationType = RnsPacketCodec.DEST_LINK,
                    packetType = RnsPacketCodec.PKT_DATA,
                    destinationHash = destHash,
                    context = RnsPacketCodec.CTX_LINKIDENTIFY,
                    data = identifyPayload,
                ),
            )
        }
        val fp = RnsIdentityCrypto.shortAddress(id.destinationAddress)
        _identifiedNodes.value = _identifiedNodes.value + (nodeKey to fp)
        recordMeshEvent(if (ok) "TX" else "LOCAL", "nomadnetwork.node", "Identified ($fp) on ${resolvePeerName(nodeKey)}", nodeKey)
        onMessage(if (ok) "Shared your identity on this site" else "Identity queued (connect Shared Instance to send)")
    }

    internal fun activeLinkSessionForNode(nodeHex: String): RnsLinkSession? =
        activeLinksByNode[nodeHex.trim().lowercase()]

    fun clearNomadIdentify(address: String) {
        val nodeKey = (MicronParser.extractNodeHashFromUri(address) ?: address.trim().substringBefore('/').substringBefore(':')).lowercase()
        _identifiedNodes.value = _identifiedNodes.value - nodeKey
        onMessage("Returned to anonymous browsing for this site")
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
        val closedTab = _nomadTabs.value.firstOrNull { it.id == id }
        val next = _nomadTabs.value.filterNot { it.id == id }
        if (next.isEmpty()) newNomadTab(false) else {
            _nomadTabs.value = next
            if (_activeNomadTabId.value == id) _activeNomadTabId.value = next.last().id
        }
        val closedNode = closedTab?.let { MicronParser.extractNodeHashFromUri(it.address)?.lowercase() }
        if (closedNode != null && next.none { MicronParser.extractNodeHashFromUri(it.address)?.equals(closedNode, ignoreCase = true) == true }) {
            closeNomadLinkForNode(closedNode)
        }
    }

    private fun closeNomadLinkForNode(nodeKey: String) {
        val lower = nodeKey.lowercase()
        val session = activeLinksByNode.remove(lower)
        if (session != null) {
            linksByIdHex.remove(session.linkIdHex.lowercase(), session)
            if (session.state == RnsLinkSession.State.ACTIVE) {
                session.buildClosePacket()?.let { sharedClient.sendRnsPacket(it) }
            }
            session.close()
        }
        pendingNomadRequests.remove(lower)
        activeCanonicalResources.remove(lower)
        activeResourceReassemblers.remove(lower)
        inFlightRequests.entries.removeIf { it.value.nodeHex.equals(lower, ignoreCase = true) }
        _nomadLinkStates.value = _nomadLinkStates.value - lower
    }

    private fun formatNomadRequestFields(raw: Map<String, String>): Map<String, String>? {
        if (raw.isEmpty()) return null
        val formatted = linkedMapOf<String, String>()
        raw.forEach { (k, v) ->
            val key = k.trim()
            if (key.isEmpty()) return@forEach
            val wireKey = if (key.startsWith("field_") || key.startsWith("var_")) key else "field_$key"
            formatted[wireKey] = v
        }
        return formatted.takeIf { it.isNotEmpty() }
    }

    /** Opens a NomadNet node's default `/page/index.mu` in an existing tab for that node or a new dedicated tab. */
    fun openNomadNode(name: String, address: String) {
        val raw = address.trim()
        if (raw.isEmpty()) return
        val normalized = normalizeNomadTarget(raw)
        val nodeKey = MicronParser.extractNodeHashFromUri(normalized) ?: raw.substringBefore('/')
        val existingTab = _nomadTabs.value.firstOrNull { tab ->
            val tabNode = MicronParser.extractNodeHashFromUri(tab.address) ?: tab.address.substringBefore('/')
            nodeKey.isNotEmpty() && tabNode.equals(nodeKey, ignoreCase = true)
        }
        val cleanTitle = name.trim().ifBlank { resolvePeerName(nodeKey) }.take(24)
        if (existingTab != null) {
            _activeNomadTabId.value = existingTab.id
        } else {
            val newTab = NomadTab(
                title = cleanTitle,
                address = normalized,
                micronSource = buildPlaceholderNodePage(normalized, emptyMap(), isConnected = isSharedInstanceConnected()),
                isPrivate = false,
            )
            val kept = _nomadTabs.value.takeLast(11)
            _nomadTabs.value = kept + newTab
            _activeNomadTabId.value = newTab.id
        }
        openNomadAddress(normalized, displayTitle = cleanTitle)
        openModule(ReticulumModule.NOMADNET)
    }

    private fun normalizeNomadTarget(address: String): String =
        MicronParser.normalizeUri(address)

    /** Resolves relative NomadNet links against the current tab's node hash before opening. */
    fun openNomadLink(
        baseAddress: String,
        targetUrl: String,
        submittedFields: Map<String, String> = emptyMap(),
    ) {
        val resolved = MicronParser.resolveUri(baseAddress, targetUrl)
        openNomadAddress(resolved, submittedFields = submittedFields)
    }

    private fun isSharedInstanceConnected(): Boolean =
        sharedClient.status.value is RnsSharedInstanceClient.Status.Connected

    fun openNomadAddress(
        address: String,
        micronContent: String? = null,
        submittedFields: Map<String, String> = emptyMap(),
        displayTitle: String? = null,
    ) {
        val clean = normalizeNomadTarget(address)
        if (clean.isEmpty()) return
        val tab = _nomadTabs.value.firstOrNull { it.id == _activeNomadTabId.value } ?: return

        // Open an encrypted RNS.Link and send canonical CTX_REQUEST when targeting a remote NomadNet node
        if (!clean.startsWith("local://") && micronContent == null) {
            val nodeKey = (MicronParser.extractNodeHashFromUri(clean) ?: clean.substringBefore('/').substringBefore(':')).lowercase()
            val relPath = MicronParser.extractRelativePath(clean).ifBlank { "/page/index.mu" }
            val isFile = MicronParser.isFileDownloadUri(clean)
            val destHash = RnsPacketCodec.hexToDestHash(nodeKey)

            val nowMs = System.currentTimeMillis()
            val formattedFields = formatNomadRequestFields(submittedFields)
            val existingLink = activeLinksByNode[nodeKey]?.takeIf { it.state != RnsLinkSession.State.CLOSED }
            val reusablePending = existingLink != null &&
                existingLink.state == RnsLinkSession.State.PENDING &&
                existingLink.sentOnWire &&
                !existingLink.isExpired(nowMs)
            val ok: Boolean
            if (existingLink != null && existingLink.state == RnsLinkSession.State.ACTIVE) {
                val reqPair = existingLink.buildEncryptedRequest(
                    path = relPath,
                    data = formattedFields,
                )
                val sent = reqPair != null && sharedClient.sendRnsPacket(reqPair.second)
                if (sent && reqPair != null) {
                    inFlightRequests[RnsPacketCodec.destHashToHex(reqPair.first).lowercase()] =
                        InFlightNomadRequest(tab.id, nodeKey, clean, relPath, isFile)
                    val rttMs = ((existingLink.rttSeconds ?: 0.0) * 1000.0).toInt()
                    _nomadLinkStates.value = _nomadLinkStates.value + (nodeKey to "Encrypted • ${rttMs}ms")
                } else {
                    _nomadLinkStates.value = _nomadLinkStates.value + (nodeKey to "Offline — reconnect to load")
                }
                ok = sent
            } else {
                // Queue the page/file request so it fires immediately once LRPROOF completes the Link
                val queue = pendingNomadRequests.getOrPut(nodeKey) { mutableListOf() }
                synchronized(queue) {
                    queue.removeAll { it.tabId == tab.id && it.uri.equals(clean, ignoreCase = true) }
                    queue.add(PendingNomadRequest(tab.id, clean, relPath, submittedFields, isFile))
                    if (queue.size > 10) queue.removeAt(0)
                }
                val sentLr = if (!reusablePending) {
                    // Replace stale/expired/unsent pending link with a fresh LINKREQUEST
                    if (existingLink != null) {
                        activeLinksByNode.remove(nodeKey, existingLink)
                        linksByIdHex.remove(existingLink.linkIdHex.lowercase(), existingLink)
                        existingLink.close()
                    }
                    // Proactively request the path from rnsd if this node's announce key isn't cached yet
                    if (!peerPublicKeysByDestHex.containsKey(nodeKey) &&
                        isSharedInstanceConnected() &&
                        announceGuard.canSendPathRequest(nodeKey) is AnnounceRateGuard.Decision.Allowed
                    ) {
                        val pathPkt = RnsPacketCodec.buildPathRequestPacket(destHash)
                        if (sharedClient.sendRnsPacket(pathPkt)) {
                            announceGuard.recordPathRequest(nodeKey)
                            recordMeshEvent("TX", RnsPacketCodec.PATH_REQUEST_ASPECT, "Path req for ${RnsIdentityCrypto.shortAddress(nodeKey)}", nodeKey)
                        }
                    }
                    val (session, lrPacket) = RnsLinkSession.initiate(destHash, nowMs = nowMs)
                    val sent = sharedClient.sendRnsPacket(lrPacket)
                    session.sentOnWire = sent
                    activeLinksByNode[nodeKey] = session
                    linksByIdHex[session.linkIdHex.lowercase()] = session
                    _nomadLinkStates.value = _nomadLinkStates.value + (
                        nodeKey to if (sent) "Connecting securely…" else "Offline — waiting for Shared Instance"
                    )
                    recordMeshEvent(if (sent) "TX" else "LOCAL", "nomadnetwork.node", "Link request → ${RnsIdentityCrypto.shortAddress(nodeKey)}", nodeKey)
                    sent
                } else {
                    isSharedInstanceConnected()
                }
                ok = sentLr
            }
            val itemLabel = clean.substringAfterLast('/').ifBlank { if (isFile) "file" else "page" }
            recordMeshEvent(if (ok) "TX" else "LOCAL", "nomadnetwork.node", if (isFile) "File req $itemLabel" else "Fetch $relPath", nodeKey)
            if (isFile) {
                val xfer = NomadFileTransfer(
                    nodeAddress = nodeKey,
                    uri = clean,
                    fileName = LxmfCodec.sanitizeFileName(itemLabel),
                    status = if (ok) NomadTransferStatus.REQUESTED else NomadTransferStatus.FAILED,
                )
                _nomadTransfers.value = (listOf(xfer) + _nomadTransfers.value.filterNot { it.uri == clean }).take(20)
                onMessage(if (ok) "Requested file: $itemLabel" else "Offline — cannot download $itemLabel")
                return
            }
        }

        val content = micronContent
            ?: if (clean == "local://welcome.mu") DEFAULT_WELCOME_MU else null
            ?: _store.value.savedPages.firstOrNull { it.address.equals(clean, ignoreCase = true) }?.micronSource
            ?: buildPlaceholderNodePage(clean, submittedFields, isConnected = isSharedInstanceConnected())

        val resolvedTitle = displayTitle?.takeIf { it.isNotBlank() }
            ?: run {
                val nodeKey = MicronParser.extractNodeHashFromUri(clean)
                if (nodeKey != null && clean.endsWith("/page/index.mu", ignoreCase = true)) {
                    resolvePeerName(nodeKey)
                } else {
                    clean.substringAfterLast('/').ifBlank { RnsIdentityCrypto.shortAddress(clean) }
                }
            }

        val updated = tab.copy(
            title = resolvedTitle.take(24),
            address = clean,
            micronSource = content,
            historyBack = if (tab.address != clean) (tab.historyBack + tab.address).takeLast(50) else tab.historyBack,
            historyForward = emptyList(),
        )
        _nomadTabs.value = _nomadTabs.value.map { if (it.id == tab.id) updated else it }
        if (!tab.isPrivate) {
            mutate { s -> s.copy(nomadHistory = (listOf(clean) + s.nomadHistory).distinct().take(100)) }
        }
        val fp = RnsIdentityCrypto.sha256Hex(content).take(16)
        val existingPin = _store.value.trustPins.firstOrNull { it.nodeAddress.equals(clean, ignoreCase = true) }
        if (existingPin != null && existingPin.publicKeyFingerprint != fp) {
            _nomadKeyWarning.value = clean to fp
        } else {
            _nomadKeyWarning.value = null
        }
    }

    fun cancelNomadTransfer(id: String) {
        val xfer = _nomadTransfers.value.firstOrNull { it.id == id } ?: return
        activeResourceReassemblers.remove(xfer.nodeAddress.lowercase())
        _nomadTransfers.value = _nomadTransfers.value.map {
            if (it.id == id) it.copy(status = NomadTransferStatus.CANCELLED, updatedAtMs = System.currentTimeMillis()) else it
        }
        sharedClient.sendRnsPacket(
            RnsPacketCodec.RnsPacket(
                destinationType = RnsPacketCodec.DEST_LINK,
                packetType = RnsPacketCodec.PKT_DATA,
                destinationHash = RnsPacketCodec.hexToDestHash(xfer.nodeAddress),
                context = RnsPacketCodec.CTX_RESOURCE_ICL,
                data = RnsPacketCodec.hexToDestHash(xfer.nodeAddress),
            ),
        )
        recordMeshEvent("TX", "nomadnetwork.node", "Cancelled transfer: ${xfer.fileName}", xfer.nodeAddress)
    }

    fun retryNomadTransfer(id: String) {
        val xfer = _nomadTransfers.value.firstOrNull { it.id == id } ?: return
        openNomadAddress(xfer.uri)
    }

    fun clearFinishedNomadTransfers() {
        _nomadTransfers.value = _nomadTransfers.value.filter {
            it.status == NomadTransferStatus.REQUESTED || it.status == NomadTransferStatus.RECEIVING
        }
    }

    fun navigateNomadBack() {
        val tab = _nomadTabs.value.firstOrNull { it.id == _activeNomadTabId.value } ?: return
        val prev = tab.historyBack.lastOrNull() ?: return
        val saved = _store.value.savedPages.firstOrNull { it.address.equals(prev, ignoreCase = true) }?.micronSource
        val content = if (prev == "local://welcome.mu") DEFAULT_WELCOME_MU
        else saved ?: buildPlaceholderNodePage(prev, emptyMap(), isConnected = isSharedInstanceConnected())
        val nodeKey = MicronParser.extractNodeHashFromUri(prev)
        val title = if (nodeKey != null && prev.endsWith("/page/index.mu", ignoreCase = true)) {
            resolvePeerName(nodeKey)
        } else {
            prev.substringAfterLast('/').ifBlank { RnsIdentityCrypto.shortAddress(prev) }
        }
        val updated = tab.copy(
            title = title.take(24),
            address = prev,
            micronSource = content,
            historyBack = tab.historyBack.dropLast(1),
            historyForward = listOf(tab.address) + tab.historyForward,
        )
        _nomadTabs.value = _nomadTabs.value.map { if (it.id == tab.id) updated else it }
        if (!prev.startsWith("local://", ignoreCase = true) && saved == null && isSharedInstanceConnected()) {
            openNomadAddress(prev, displayTitle = title)
        }
    }

    fun navigateNomadForward() {
        val tab = _nomadTabs.value.firstOrNull { it.id == _activeNomadTabId.value } ?: return
        val next = tab.historyForward.firstOrNull() ?: return
        val saved = _store.value.savedPages.firstOrNull { it.address.equals(next, ignoreCase = true) }?.micronSource
        val content = if (next == "local://welcome.mu") DEFAULT_WELCOME_MU
        else saved ?: buildPlaceholderNodePage(next, emptyMap(), isConnected = isSharedInstanceConnected())
        val nodeKey = MicronParser.extractNodeHashFromUri(next)
        val title = if (nodeKey != null && next.endsWith("/page/index.mu", ignoreCase = true)) {
            resolvePeerName(nodeKey)
        } else {
            next.substringAfterLast('/').ifBlank { RnsIdentityCrypto.shortAddress(next) }
        }
        val updated = tab.copy(
            title = title.take(24),
            address = next,
            micronSource = content,
            historyBack = tab.historyBack + tab.address,
            historyForward = tab.historyForward.drop(1),
        )
        _nomadTabs.value = _nomadTabs.value.map { if (it.id == tab.id) updated else it }
        if (!next.startsWith("local://", ignoreCase = true) && saved == null && isSharedInstanceConnected()) {
            openNomadAddress(next, displayTitle = title)
        }
    }

    fun reloadNomadPage() {
        val tab = _nomadTabs.value.firstOrNull { it.id == _activeNomadTabId.value } ?: return
        openNomadAddress(tab.address, if (tab.address == "local://welcome.mu") DEFAULT_WELCOME_MU else null)
    }

    fun acceptNomadKeyChange(address: String, newFp: String) {
        mutate { s ->
            s.copy(trustPins = listOf(NomadTrustPin(address, newFp)) + s.trustPins.filterNot { it.nodeAddress.equals(address, ignoreCase = true) })
        }
        _nomadKeyWarning.value = null
        onMessage("Updated trust pin")
    }

    fun dismissNomadKeyWarning() { _nomadKeyWarning.value = null }
    fun deleteNomadTrustPin(address: String) {
        mutate { s -> s.copy(trustPins = s.trustPins.filterNot { it.nodeAddress.equals(address, ignoreCase = true) }) }
    }

    fun toggleNomadSourceView() {
        val id = _activeNomadTabId.value
        _nomadTabs.value = _nomadTabs.value.map { if (it.id == id) it.copy(viewSource = !it.viewSource) else it }
    }

    fun bookmarkNomadPage(title: String, address: String) {
        mutate { s ->
            val rest = s.bookmarks.filterNot { it.address.equals(address, ignoreCase = true) }
            s.copy(bookmarks = listOf(NomadBookmark(title = title.ifBlank { address }, address = address)) + rest)
        }
        onMessage("Bookmarked page")
    }

    fun deleteNomadBookmark(id: String) {
        mutate { s -> s.copy(bookmarks = s.bookmarks.filterNot { it.id == id }) }
    }

    fun deleteNomadHistoryEntry(address: String) {
        mutate { s -> s.copy(nomadHistory = s.nomadHistory.filterNot { it.equals(address, ignoreCase = true) }) }
    }

    fun clearNomadHistory() {
        mutate { s -> s.copy(nomadHistory = emptyList()) }
    }

    fun saveNomadPageOffline(title: String, address: String, source: String) {
        mutate { s ->
            val entry = NomadSavedPage(title = title, address = address, micronSource = source)
            s.copy(
                savedPages = listOf(entry) + s.savedPages.filterNot { it.address.equals(address, ignoreCase = true) },
                nomadDownloads = listOf(entry) + s.nomadDownloads.filterNot { it.address.equals(address, ignoreCase = true) },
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
            s.copy(trustPins = listOf(NomadTrustPin(address, fp)) + s.trustPins.filterNot { it.nodeAddress.equals(address, ignoreCase = true) })
        }
        onMessage("Pinned trust key for node")
    }

    /** Creates or updates a local Micron (`.mu`) page, opens it, and optionally announces the node. */
    fun publishNomadLocalPage(title: String, rawPath: String, micronSource: String, announce: Boolean) {
        val cleanTitle = title.trim().ifBlank { "My Node Page" }
        val slug = cleanTitle.lowercase().replace(PAGE_SLUG_REGEX, "-").trim('-').ifBlank { "page" }
        val cleanAddr = rawPath.trim().ifBlank { "local://$slug.mu" }.let {
            if (it.contains("://")) it else "local://${it.removePrefix("/")}"
        }
        saveNomadPageOffline(cleanTitle, cleanAddr, micronSource)
        openNomadAddress(cleanAddr, micronSource)
        if (announce) {
            broadcastSelfAnnounce("nomadnetwork.node", cleanTitle, isAuto = true)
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

    fun announceRrcHub(hubId: String, silentIfBlocked: Boolean = false): AnnounceOutcome {
        val hub = _store.value.rrcHubs.firstOrNull { it.id == hubId } ?: return AnnounceOutcome.Offline
        val safeName = AnnounceRateGuard.sanitizeDisplayName(hub.name).ifBlank { "RRC Hub" }
        val outcome = sendAspectAnnounce("rrc.hub", safeName, RnsPacketCodec.encodeDisplayNameAppData("$safeName [rrc.hub]"))
        recordLocalAnnounce(safeName, hub.address, "rrc.hub")
        if (!silentIfBlocked) onMessage(formatAnnounceOutcome(outcome, "RRC hub $safeName"))
        return outcome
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
            is RrcWireProtocol.SlashCommand.Notice -> {
                sendRrcCbor(hub.address, RrcWireProtocol.T_NOTICE, room = room.name, body = cmd.text)
                appendRrcMessage(hubId, roomId, RrcMessage(author = "notice", text = cmd.text, isAction = true))
            }
            is RrcWireProtocol.SlashCommand.DirectMsg -> prefillPeerAndOpenChat(cmd.peer, cmd.peer, initialDraft = cmd.text)
            RrcWireProtocol.SlashCommand.Who -> {
                val roster = room.participants.ifEmpty { listOf(activeIdentity.displayName) }.joinToString(", ")
                appendRrcMessage(hubId, roomId, RrcMessage(author = "system", text = "In ${room.name} (${room.participants.size.coerceAtLeast(1)}): $roster", isAction = true))
            }
            RrcWireProtocol.SlashCommand.ListRooms -> {
                val roomsText = hub.rooms.joinToString(", ") { "${it.name}${if (it.joined) "*" else ""} (${it.messages.size})" }
                appendRrcMessage(hubId, roomId, RrcMessage(author = "system", text = "Rooms on ${hub.name}: $roomsText", isAction = true))
            }
            RrcWireProtocol.SlashCommand.Stats -> {
                val totalMsgs = hub.rooms.sumOf { it.messages.size }
                val joinedCount = hub.rooms.count { it.joined }
                appendRrcMessage(hubId, roomId, RrcMessage(author = "system", text = "Hub stats: ${hub.rooms.size} rooms ($joinedCount joined), $totalMsgs cached msgs", isAction = true))
            }
            RrcWireProtocol.SlashCommand.Ping -> {
                sendRrcCbor(hub.address, RrcWireProtocol.T_PING, room = room.name, body = System.currentTimeMillis())
                appendRrcMessage(hubId, roomId, RrcMessage(author = "system", text = "PING sent to ${hub.name}", isAction = true))
            }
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

    fun announcePartyLineRoom(roomId: String, silentIfBlocked: Boolean = false): AnnounceOutcome {
        val room = _store.value.partyLineRooms.firstOrNull { it.id == roomId } ?: return AnnounceOutcome.Offline
        val safeName = AnnounceRateGuard.sanitizeDisplayName(room.name).ifBlank { "PartyLine" }
        val outcome = sendAspectAnnounce(
            "partyline",
            safeName,
            RnsPacketCodec.encodeDisplayNameAppData("$safeName [partyline:${room.profile.name}]"),
        )
        mutate { s ->
            s.copy(partyLineRooms = s.partyLineRooms.map { if (it.id == roomId) it.copy(lastAnnouncedAtMs = System.currentTimeMillis()) else it })
        }
        recordLocalAnnounce(safeName, room.hostAddress.ifBlank { activeIdentity.destinationAddress }, "partyline")
        if (!silentIfBlocked) onMessage(formatAnnounceOutcome(outcome, safeName))
        return outcome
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

    fun announceRadioStation(station: RadioStation, silentIfBlocked: Boolean = false): AnnounceOutcome {
        val safeName = AnnounceRateGuard.sanitizeDisplayName(station.name).ifBlank { "Radio" }
        val outcome = sendAspectAnnounce(
            "radio.lxst",
            safeName,
            RnsPacketCodec.encodeDisplayNameAppData("$safeName [radio:${station.bitrateKbps}k slots:${station.activeListeners}/${station.maxListeners}]"),
        )
        recordLocalAnnounce(safeName, activeIdentity.destinationAddress, "radio.lxst")
        if (!silentIfBlocked) onMessage(formatAnnounceOutcome(outcome, "station $safeName"))
        return outcome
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
        var created: MediaPlayer? = null
        runCatching {
            val mp = MediaPlayer()
            created = mp
            if (uriOrUrl.startsWith("content://")) {
                mp.setDataSource(context, Uri.parse(uriOrUrl))
            } else {
                mp.setDataSource(uriOrUrl)
            }
            mp.setVolume(_radioVolume.value, _radioVolume.value)
            mp.setOnPreparedListener { it.start() }
            mp.setOnCompletionListener { radioSkipTrack(1) }
            mp.setOnErrorListener { _, _, _ ->
                onMessage("Source unavailable right now")
                true
            }
            mp.prepareAsync()
            radioPlayer = mp
        }.onFailure {
            runCatching { created?.reset() }
            runCatching { created?.release() }
            if (radioPlayer === created) radioPlayer = null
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

    fun announceBbsServer(serverId: String, silentIfBlocked: Boolean = false): AnnounceOutcome {
        val srv = _store.value.bbsServers.firstOrNull { it.id == serverId } ?: return AnnounceOutcome.Offline
        val safeName = AnnounceRateGuard.sanitizeDisplayName(srv.name).ifBlank { "RetiBBS" }
        val outcome = sendAspectAnnounce("retibbs", safeName, RnsPacketCodec.encodeDisplayNameAppData("$safeName [retibbs]"))
        recordLocalAnnounce(safeName, srv.address, "retibbs")
        if (!silentIfBlocked) onMessage(formatAnnounceOutcome(outcome, "BBS $safeName"))
        return outcome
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
        val cleanBody = body.trim()
        if (postId == null) {
            val guardRes = bbsGuard.checkAndRecord(activeIdentity.destinationAddress, "$cleanTitle\n$cleanBody", isReply = false)
            if (guardRes is RetiBbsGuard.CheckResult.Rejected) {
                onMessage(guardRes.reason)
                return
            }
        }
        mutate { s ->
            s.copy(bbsServers = s.bbsServers.map { srv ->
                if (srv.id != serverId) srv else srv.copy(boards = srv.boards.map { b ->
                    if (b.id != boardId) b else {
                        val existing = b.posts.firstOrNull { it.id == postId }
                        val authorName = AnnounceRateGuard.sanitizeDisplayName(srv.displayName.ifBlank { activeIdentity.displayName })
                        val post = existing?.copy(title = cleanTitle, body = cleanBody, pinned = pinned, editedAtMs = System.currentTimeMillis())
                            ?: BbsPost(boardId = boardId, title = cleanTitle, author = authorName, body = cleanBody, pinned = pinned)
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
        val guardRes = bbsGuard.checkAndRecord(activeIdentity.destinationAddress, clean, isReply = true)
        if (guardRes is RetiBbsGuard.CheckResult.Rejected) {
            onMessage(guardRes.reason)
            return
        }
        mutate { s ->
            s.copy(bbsServers = s.bbsServers.map { srv ->
                if (srv.id != serverId) srv else srv.copy(boards = srv.boards.map { b ->
                    if (b.id != boardId) b else b.copy(posts = b.posts.map { p ->
                        val author = AnnounceRateGuard.sanitizeDisplayName(srv.displayName.ifBlank { activeIdentity.displayName })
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

    sealed class AnnounceOutcome {
        data object Sent : AnnounceOutcome()
        data object Offline : AnnounceOutcome()
        data class RateLimited(val reason: String) : AnnounceOutcome()
    }

    private fun formatAnnounceOutcome(outcome: AnnounceOutcome, label: String): String = when (outcome) {
        AnnounceOutcome.Sent -> "Announced $label"
        AnnounceOutcome.Offline -> "Saved $label announce (offline)"
        is AnnounceOutcome.RateLimited -> outcome.reason
    }

    private fun refreshAnnounceStats() {
        val s = _store.value
        _announceStats.value = announceGuard.snapshot(
            policy = s.announcePolicy,
            autoOnConnect = s.autoAnnounceOnConnect,
            pacingActive = burstAnnounceJob?.isActive == true,
        )
    }

    fun setAnnouncePolicy(policy: AnnouncePolicy) {
        mutate { s -> s.copy(announcePolicy = policy) }
        refreshAnnounceStats()
        onMessage("Announce policy: ${policy.label} (${policy.maxPerHour}/hr)")
    }

    fun setAutoAnnounceOnConnect(enabled: Boolean) {
        mutate { s -> s.copy(autoAnnounceOnConnect = enabled) }
        refreshAnnounceStats()
        onMessage(if (enabled) "Auto-announce on connect enabled (cooldown active)" else "Auto-announce on connect disabled")
    }

    fun toggleBlockedAddress(address: String) {
        val clean = address.trim().lowercase()
        if (clean.isEmpty()) return
        var blockedNow = false
        mutate { s ->
            val current = s.blockedAddresses.map { it.lowercase() }
            if (clean in current) {
                blockedNow = false
                s.copy(blockedAddresses = current.filterNot { it == clean })
            } else {
                blockedNow = true
                s.copy(
                    blockedAddresses = (current + clean).distinct(),
                    announces = s.announces.filterNot { it.address.equals(clean, ignoreCase = true) },
                )
            }
        }
        recordMeshEvent("LOCAL", "self", if (blockedNow) "Muted ${RnsIdentityCrypto.shortAddress(clean)}" else "Unmuted ${RnsIdentityCrypto.shortAddress(clean)}", clean)
        onMessage(if (blockedNow) "Muted node ${RnsIdentityCrypto.shortAddress(clean)}" else "Unmuted node ${RnsIdentityCrypto.shortAddress(clean)}")
    }

    fun isAddressBlocked(address: String): Boolean {
        val clean = address.trim().lowercase()
        return clean.isNotEmpty() && _store.value.blockedAddresses.any { it.equals(clean, ignoreCase = true) }
    }

    /** Sends a canonical `rnstransport.path.request` (`DEST_PLAIN`, 32-byte payload) with per-target cooldown. */
    fun requestPathTo(address: String) {
        val clean = address.trim().lowercase()
        if (clean.isEmpty()) {
            onMessage("Enter a valid destination hash")
            return
        }
        when (val decision = announceGuard.canSendPathRequest(clean)) {
            is AnnounceRateGuard.Decision.Blocked -> {
                onMessage(decision.reason)
                return
            }
            AnnounceRateGuard.Decision.Allowed -> Unit
        }
        val pkt = RnsPacketCodec.buildPathRequestPacket(RnsPacketCodec.hexToDestHash(clean))
        val ok = sharedClient.sendRnsPacket(pkt)
        if (ok) {
            announceGuard.recordPathRequest(clean)
            recordMeshEvent("TX", RnsPacketCodec.PATH_REQUEST_ASPECT, "Path request for ${RnsIdentityCrypto.shortAddress(clean)}", clean)
            onMessage("Requested path to ${RnsIdentityCrypto.shortAddress(clean)}")
        } else {
            recordMeshEvent("LOCAL", RnsPacketCodec.PATH_REQUEST_ASPECT, "Path request queued (offline)", clean)
            onMessage("Cannot request path while offline")
        }
    }

    private fun sendAspectAnnounce(
        aspect: String,
        label: String,
        appData: ByteArray,
        isAuto: Boolean = false,
        ratchetPublicKey: ByteArray? = null,
    ): AnnounceOutcome {
        val decision = announceGuard.canSendOutbound(
            aspect = aspect,
            policy = _store.value.announcePolicy,
            isAuto = isAuto,
            batterySaver = currentPowerMode == PowerMode.BATTERY_SAVER,
        )
        if (decision is AnnounceRateGuard.Decision.Blocked) {
            recordMeshEvent("LOCAL", aspect, "Skipped announce: ${decision.reason}", activeIdentity.destinationAddress)
            refreshAnnounceStats()
            return AnnounceOutcome.RateLimited(decision.reason)
        }
        val id = activeIdentity
        val cappedAppData = AnnounceRateGuard.capAppData(appData)
        val pubBytes = runCatching { Base64Codec.decode(id.publicKeyB64) }.getOrDefault(ByteArray(0))
        val validRatchet = ratchetPublicKey?.takeIf { it.size == RnsPacketCodec.RATCHET_BYTES }
        val announcePayload = RnsPacketCodec.encodeAnnouncePayload(
            publicKeyBytes = pubBytes,
            aspectName = aspect,
            appData = cappedAppData,
            signer = { signable -> RnsIdentityCrypto.signPayload(signable, id.encryptedPrivateKey, id.algorithm) },
            ratchet = validRatchet,
        )
        val ok = sharedClient.sendRnsPacket(
            RnsPacketCodec.RnsPacket(
                contextFlag = validRatchet != null,
                destinationHash = RnsPacketCodec.hexToDestHash(id.destinationAddress),
                packetType = RnsPacketCodec.PKT_ANNOUNCE,
                data = announcePayload,
            ),
        )
        if (ok) {
            announceGuard.recordOutbound(aspect)
            recordMeshEvent("TX", aspect, "Announced $label", id.destinationAddress)
            refreshAnnounceStats()
            return AnnounceOutcome.Sent
        }
        recordMeshEvent("LOCAL", aspect, "Saved announce (offline): $label", id.destinationAddress)
        refreshAnnounceStats()
        return AnnounceOutcome.Offline
    }

    private fun recordLocalAnnounce(name: String, address: String, aspect: String) {
        val addr = address.trim().ifBlank { activeIdentity.destinationAddress }
        val hops = if (addr.equals(activeIdentity.destinationAddress, ignoreCase = true)) 0 else 1
        val safeName = AnnounceRateGuard.sanitizeDisplayName(name).ifBlank { RnsIdentityCrypto.shortAddress(addr) }
        mutate { s ->
            val entry = AnnounceEntry(
                name = safeName,
                address = addr,
                aspect = aspect,
                hops = hops,
                lastSeenMs = System.currentTimeMillis(),
            )
            s.copy(announces = (listOf(entry) + s.announces.filterNot { it.address.equals(addr, ignoreCase = true) && it.aspect == aspect }).take(200))
        }
        recordMeshEvent("LOCAL", aspect, "Registered $safeName", addr)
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

    fun broadcastSelfAnnounce(aspect: String = "lxmf.delivery", customName: String = "", isAuto: Boolean = false, silentIfBlocked: Boolean = false): AnnounceOutcome {
        val id = activeIdentity
        val label = AnnounceRateGuard.sanitizeDisplayName(customName.ifBlank { id.displayName }).ifBlank { "RC Node" }
        val pubBytes = runCatching { Base64Codec.decode(id.publicKeyB64) }.getOrDefault(ByteArray(0))
        val appData = RnsPacketCodec.encodeDisplayNameAppData(label)
        val outcome = sendAspectAnnounce(aspect, label, appData, isAuto = isAuto)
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
        if (!silentIfBlocked) onMessage(formatAnnounceOutcome(outcome, "$label ($aspect)"))
        return outcome
    }

    /**
     * Paces announcements for locally hosted services asynchronously across the mesh,
     * honoring cooldowns, hourly budget, and Battery Saver spacing to avoid burst floods.
     */
    fun broadcastAllHostedServices() {
        burstAnnounceJob?.cancel()
        val s = _store.value
        val id = activeIdentity
        val tasks = mutableListOf<() -> AnnounceOutcome>()
        tasks += { broadcastSelfAnnounce("lxmf.delivery", id.displayName, silentIfBlocked = true) }
        tasks += { broadcastSelfAnnounce("lxst.telephony", id.displayName, silentIfBlocked = true) }
        if (s.savedPages.isNotEmpty()) {
            tasks += { broadcastSelfAnnounce("nomadnetwork.node", id.displayName, silentIfBlocked = true) }
        }
        s.rrcHubs.filter { it.hostedLocally }.forEach { hub -> tasks += { announceRrcHub(hub.id, silentIfBlocked = true) } }
        s.partyLineRooms.filter { it.hostedLocally }.forEach { rm -> tasks += { announcePartyLineRoom(rm.id, silentIfBlocked = true) } }
        s.radioStations.filter { it.hostedLocally }.forEach { st -> tasks += { announceRadioStation(st, silentIfBlocked = true) } }
        s.bbsServers.filter { it.hostedLocally }.forEach { srv -> tasks += { announceBbsServer(srv.id, silentIfBlocked = true) } }

        val spacingMs = when (currentPowerMode) {
            PowerMode.FAST -> 1_500L
            PowerMode.BALANCED -> 2_500L
            PowerMode.BATTERY_SAVER -> 5_000L
        }
        s.propagationNodes.filter { it.enabled }.take(3).forEach {
            recordLocalAnnounce(it.name, it.address, LxmfCodec.PROP_ANNOUNCE_ASPECT)
        }
        burstAnnounceJob = scope.launch {
            refreshAnnounceStats()
            var sent = 0
            var offline = 0
            var skipped = 0
            tasks.forEachIndexed { idx, task ->
                if (!isActive) return@launch
                when (task()) {
                    AnnounceOutcome.Sent -> sent++
                    AnnounceOutcome.Offline -> offline++
                    is AnnounceOutcome.RateLimited -> skipped++
                }
                if (idx < tasks.lastIndex) delay(spacingMs)
            }
            val summary = buildString {
                if (sent > 0) append("Announced $sent")
                if (offline > 0) append((if (isNotEmpty()) " • " else "") + "Saved $offline offline")
                if (skipped > 0) append((if (isNotEmpty()) " • " else "") + "Rate-limited $skipped")
                if (isEmpty()) append("Nothing queued to announce")
            }
            onMessage(summary)
        }.also { job ->
            job.invokeOnCompletion { refreshAnnounceStats() }
        }
        refreshAnnounceStats()
        onMessage("Queued ${tasks.size} paced announce(s) (${spacingMs / 1000.0}s spacing)")
    }

    fun buildMeshGraph(): Pair<List<MeshNode>, List<MeshLink>> {
        val self = activeIdentity
        val selfAddr = self.destinationAddress
        val activePropAddr = _store.value.propagationNodes.firstOrNull { it.active && it.enabled }?.address
            ?: _store.value.propagationNodes.firstOrNull { it.enabled }?.address

        data class RawNode(
            val address: String,
            val label: String,
            val aspect: String,
            val hops: Int,
            val fingerprint: String,
            val transportId: String,
            val isSelf: Boolean = false,
        )

        val rawMap = linkedMapOf<String, RawNode>()
        rawMap[selfAddr] = RawNode(
            address = selfAddr,
            label = self.displayName,
            aspect = "self",
            hops = 0,
            fingerprint = "",
            transportId = "",
            isSelf = true,
        )

        val announcesByAddr = _store.value.announces
            .filterNot { it.address.equals(selfAddr, ignoreCase = true) }
            .distinctBy { it.address.lowercase() }
            .take(50)

        // Add enabled propagation nodes first so they can serve as relay hubs
        _store.value.propagationNodes.filter { it.enabled }.forEach { pn ->
            if (pn.address.isNotBlank() && !pn.address.equals(selfAddr, ignoreCase = true) && !rawMap.containsKey(pn.address)) {
                val matchingAnn = announcesByAddr.firstOrNull { it.address.equals(pn.address, ignoreCase = true) }
                rawMap[pn.address] = RawNode(
                    address = pn.address,
                    label = pn.name,
                    aspect = "lxmf.propagation",
                    hops = (matchingAnn?.hops ?: 1).coerceAtLeast(1),
                    fingerprint = matchingAnn?.publicKeyFingerprint.orEmpty(),
                    transportId = matchingAnn?.transportId.orEmpty(),
                )
            }
        }

        // Add announced nodes
        announcesByAddr.forEach { a ->
            if (a.address.isBlank() || rawMap.containsKey(a.address)) return@forEach
            val aspect = if (activePropAddr != null && a.address.equals(activePropAddr, ignoreCase = true)) {
                "lxmf.propagation"
            } else {
                a.aspect
            }
            val label = resolvePeerName(a.address, a.name)
            rawMap[a.address] = RawNode(
                address = a.address,
                label = label,
                aspect = aspect,
                hops = a.hops.coerceAtLeast(1),
                fingerprint = a.publicKeyFingerprint,
                transportId = a.transportId,
            )
        }

        // Materialize real HEADER_2 transport relay hubs that weren't directly announced
        val stubRelays = mutableListOf<RawNode>()
        rawMap.values.forEach { n ->
            val via = n.transportId
            if (via.isNotBlank() &&
                !via.equals(selfAddr, ignoreCase = true) &&
                !via.equals(n.address, ignoreCase = true) &&
                rawMap.keys.none { it.equals(via, ignoreCase = true) } &&
                stubRelays.none { it.address.equals(via, ignoreCase = true) }
            ) {
                stubRelays += RawNode(
                    address = via,
                    label = resolvePeerName(via, "Relay ${RnsIdentityCrypto.shortAddress(via)}"),
                    aspect = "lxmf.propagation",
                    hops = 1,
                    fingerprint = "",
                    transportId = "",
                )
            }
        }
        stubRelays.forEach { rawMap[it.address] = it }

        val addrLookup = rawMap.keys.associateBy { it.lowercase() }

        // Group multiple service hashes belonging to the same physical identity fingerprint
        val fpPrimary = rawMap.values
            .filter { !it.isSelf && it.fingerprint.isNotBlank() }
            .groupBy { it.fingerprint.lowercase() }
            .mapValues { (_, group) ->
                if (group.size > 1) {
                    group.minWithOrNull(compareBy({ it.hops }, { meshAspectPriority(it.aspect) }, { it.address.lowercase() }))?.address
                } else {
                    null
                }
            }

        // Assign each remote node's parent hub (real transportId > same-identity primary > active PN for 2+ hops > self)
        val rawParents = mutableMapOf<String, String>()
        rawMap.values.forEach { n ->
            if (n.isSelf) return@forEach
            val viaKey = n.transportId.takeIf { it.isNotBlank() }?.let { addrLookup[it.lowercase()] }
            val identityPrimary = n.fingerprint.takeIf { it.isNotBlank() }?.let { fpPrimary[it.lowercase()] }
            val propKey = activePropAddr?.let { addrLookup[it.lowercase()] }

            val chosen = when {
                viaKey != null && !viaKey.equals(n.address, ignoreCase = true) -> viaKey
                identityPrimary != null && !identityPrimary.equals(n.address, ignoreCase = true) -> identityPrimary
                n.hops >= 2 && propKey != null && !propKey.equals(n.address, ignoreCase = true) -> propKey
                else -> selfAddr
            }
            rawParents[n.address] = chosen
        }

        // Break any accidental cycles so every node resolves cleanly back to self
        fun safeParent(addr: String): String {
            var candidate = rawParents[addr] ?: return selfAddr
            val visited = mutableSetOf(addr.lowercase())
            var cur = candidate
            while (!cur.equals(selfAddr, ignoreCase = true)) {
                if (!visited.add(cur.lowercase())) {
                    candidate = selfAddr
                    break
                }
                cur = rawParents[cur] ?: break
            }
            return candidate
        }
        val resolvedParents = rawMap.keys
            .filterNot { it == selfAddr }
            .associateWith { safeParent(it) }

        val childCounts = resolvedParents.values.groupingBy { it }.eachCount()

        val finalNodes = rawMap.values.map { n ->
            val count = childCounts[n.address] ?: 0
            MeshNode(
                address = n.address,
                label = n.label,
                aspect = n.aspect,
                hops = n.hops,
                isSelf = n.isSelf,
                isHub = n.isSelf || count > 0 || n.aspect == "lxmf.propagation" || n.aspect == "propagation.node",
                parentAddress = if (n.isSelf) null else resolvedParents[n.address],
                clusterSize = count,
            )
        }

        val sortedNodes = listOfNotNull(finalNodes.firstOrNull { it.isSelf }) +
            finalNodes.filterNot { it.isSelf }.sortedBy { it.address.lowercase() }

        val links = resolvedParents.entries.mapNotNull { (childAddr, parentAddr) ->
            val child = rawMap[childAddr] ?: return@mapNotNull null
            MeshLink(parentAddr, childAddr, child.hops)
        }.distinctBy { it.fromAddress.lowercase() to it.toAddress.lowercase() }

        return sortedNodes to links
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

    internal fun handleIncomingRnsPacket(packet: RnsPacketCodec.RnsPacket) {
        val destHex = RnsPacketCodec.destHashToHex(packet.destinationHash)
        when (packet.packetType) {
            RnsPacketCodec.PKT_PROOF -> {
                if (packet.context == RnsPacketCodec.CTX_LRPROOF) {
                    val session = linksByIdHex[destHex.lowercase()] ?: return
                    val peerPub = peerPublicKeysByDestHex[session.destHex.lowercase()]
                    val lrrttPacket = session.handleLrProof(packet.data, peerIdentityPub64 = peerPub) ?: run {
                        recordMeshEvent("RX", "nomadnetwork.node", "Link proof rejected", session.destHex)
                        return
                    }
                    sharedClient.sendRnsPacket(lrrttPacket)
                    val rttMs = ((session.rttSeconds ?: 0.0) * 1000.0).toInt()
                    _nomadLinkStates.value = _nomadLinkStates.value + (session.destHex.lowercase() to "Encrypted • ${rttMs}ms")
                    recordMeshEvent("RX", "nomadnetwork.node", "Encrypted link active (${rttMs}ms)", session.destHex)

                    // Optional auto-identify over the freshly established encrypted link
                    if (_nomadIdentityLogin.value) {
                        val id = activeIdentity
                        val pubBytes = runCatching { Base64Codec.decode(id.publicKeyB64) }.getOrDefault(ByteArray(0))
                        session.buildEncryptedIdentify(
                            identityPubKey64 = pubBytes,
                            signer = { signable -> RnsIdentityCrypto.signPayload(signable, id.encryptedPrivateKey, id.algorithm) },
                        )?.let { sharedClient.sendRnsPacket(it) }
                    }

                    // Flush queued NomadNet page/file requests over the encrypted link ID
                    val queued = pendingNomadRequests.remove(session.destHex.lowercase())
                    if (queued != null) {
                        val snapshot = synchronized(queued) { queued.toList() }
                        snapshot.forEach { pending ->
                            session.buildEncryptedRequest(
                                path = pending.relPath,
                                data = formatNomadRequestFields(pending.submittedFields),
                            )?.let { (reqId, reqPacket) ->
                                val reqHex = RnsPacketCodec.destHashToHex(reqId).lowercase()
                                inFlightRequests[reqHex] = InFlightNomadRequest(
                                    tabId = pending.tabId,
                                    nodeHex = session.destHex.lowercase(),
                                    uri = pending.uri,
                                    relPath = pending.relPath,
                                    isFile = pending.isFile,
                                )
                                sharedClient.sendRnsPacket(reqPacket)
                                recordMeshEvent("TX", "nomadnetwork.node", "Encrypted GET ${pending.relPath}", session.destHex)
                            }
                        }
                    }
                }
            }
            RnsPacketCodec.PKT_ANNOUNCE -> {
                if (isAddressBlocked(destHex)) return
                val ann = RnsPacketCodec.decodeAnnouncePayload(packet.data, hasRatchet = packet.contextFlag)
                ann?.publicKey?.let { pk ->
                    if (pk.size == RnsPacketCodec.PUBLIC_KEY_BYTES) {
                        peerPublicKeysByDestHex[destHex.lowercase()] = pk.copyOf()
                    }
                }
                ann?.ratchet?.let { rKey ->
                    if (ratchetStore.remember(destHex, rKey)) {
                        _peerRatchetCount.value = ratchetStore.peerRatchetCount()
                    }
                }
                val hashAspect = ann?.let { RnsPacketCodec.resolveAspectFromNameHash(it.nameHash, RETICULUM_ASPECTS) }
                val propMeta = ann?.let { LxmfCodec.decodePropagationAnnounce(it.appData) }
                val (rawDisplayParsed, deliveryStampCost) = ann?.let { RnsPacketCodec.decodeLxmfDeliveryAppData(it.appData) } ?: (null to null)
                val rawDisplay = rawDisplayParsed?.trim().orEmpty()
                val appDataUtf8 = ann?.appData?.let { runCatching { String(it, Charsets.UTF_8) }.getOrDefault("") }.orEmpty()
                val aspect = when {
                    hashAspect != null -> hashAspect
                    propMeta != null -> LxmfCodec.PROP_ANNOUNCE_ASPECT
                    rawDisplay.contains("[radio:", ignoreCase = true) || appDataUtf8.contains("radio.lxst", ignoreCase = true) -> "radio.lxst"
                    rawDisplay.contains("[partyline:", ignoreCase = true) || appDataUtf8.contains("partyline.announce", ignoreCase = true) -> "partyline"
                    rawDisplay.contains("[rrc.hub]", ignoreCase = true) || appDataUtf8.contains("rrc.hub", ignoreCase = true) -> "rrc.hub"
                    rawDisplay.contains("[retibbs]", ignoreCase = true) || appDataUtf8.contains("retibbs", ignoreCase = true) -> "retibbs"
                    appDataUtf8.contains("nomadnetwork.node", ignoreCase = true) -> "nomadnetwork.node"
                    appDataUtf8.contains("lxst.telephony", ignoreCase = true) -> "lxst.telephony"
                    else -> "lxmf.delivery"
                }
                if (!announceGuard.shouldAcceptInbound(destHex, aspect)) {
                    refreshAnnounceStats()
                    return
                }
                val cleanDisplay = AnnounceRateGuard.sanitizeDisplayName(
                    rawDisplay.replace(ANNOUNCE_TAG_REGEX, ""),
                )
                val name = AnnounceRateGuard.sanitizeDisplayName(
                    when {
                        propMeta != null -> LxmfCodec.extractPropagationNodeName(propMeta)
                            ?: resolvePeerName(destHex).takeUnless { it == RnsIdentityCrypto.shortAddress(destHex) }
                            ?: "PN ${RnsIdentityCrypto.shortAddress(destHex)}"
                        cleanDisplay.isNotEmpty() -> cleanDisplay
                        else -> resolvePeerName(destHex)
                    },
                ).ifBlank { RnsIdentityCrypto.shortAddress(destHex) }
                val fp = ann?.let { RnsIdentityCrypto.sha256Hex(it.publicKey).take(12) }.orEmpty()
                val viaHex = if (packet.headerType == RnsPacketCodec.HEADER_2 && packet.transportId != null) {
                    RnsPacketCodec.destHashToHex(packet.transportId)
                } else {
                    ""
                }
                val entry = AnnounceEntry(
                    name = name,
                    address = destHex,
                    aspect = aspect,
                    hops = packet.hops.coerceAtLeast(1),
                    publicKeyFingerprint = fp,
                    hasRatchet = packet.contextFlag,
                    stampCost = deliveryStampCost ?: propMeta?.stampCost,
                    transportId = viaHex,
                )
                mutate { s ->
                    val nextAnnounces = (listOf(entry) + s.announces.filterNot { it.address == destHex && it.aspect == aspect }).take(200)
                    val nextPropNodes = if (propMeta != null) {
                        val pnInfo = LxmfCodec.extractPropagationNodeMeta(propMeta)
                        val existing = s.propagationNodes.firstOrNull { it.address == destHex }
                        val resolvedPnName = pnInfo.name
                            ?: existing?.name?.takeUnless { it.startsWith("PN ") }
                            ?: name
                        val updated = existing?.copy(
                            name = resolvedPnName,
                            stampCost = propMeta.stampCost,
                            perTransferLimitKb = propMeta.perTransferLimitKb,
                            perSyncLimitKb = propMeta.perSyncLimitKb,
                            nodeState = propMeta.nodeState,
                            version = pnInfo.version ?: existing.version,
                            syncStratum = pnInfo.syncStratum ?: existing.syncStratum,
                            utilPressure = pnInfo.utilPressure ?: existing.utilPressure,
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
                            version = pnInfo.version,
                            syncStratum = pnInfo.syncStratum,
                            utilPressure = pnInfo.utilPressure,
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
                if (packet.context == RnsPacketCodec.CTX_KEEPALIVE) {
                    if (packet.data.size == 1 && packet.data[0] == RnsPacketCodec.KEEPALIVE_REQUEST) {
                        sharedClient.sendRnsPacket(RnsPacketCodec.buildKeepaliveResponsePacket(packet.destinationHash))
                    }
                    return
                }
                if (packet.context == RnsPacketCodec.CTX_RESPONSE) {
                    val activeLink = linksByIdHex[destHex.lowercase()]
                    if (activeLink != null && activeLink.state == RnsLinkSession.State.ACTIVE) {
                        val decrypted = activeLink.decryptResponse(packet.data)
                        val reqIdHex = decrypted?.first?.let { RnsPacketCodec.destHashToHex(it).lowercase() }
                        val inFlight = reqIdHex?.let { inFlightRequests.remove(it) }
                        val body = decrypted?.second
                        if (!body.isNullOrBlank()) {
                            applyNomadPageResponse(
                                nodeKey = activeLink.destHex,
                                exactAddr = inFlight?.uri.orEmpty(),
                                micron = body,
                                targetTabId = inFlight?.tabId,
                            )
                            return
                        }
                    }
                    if (packet.data.size == 1) {
                        val errDesc = LxmfCodec.describePropagationError(packet.data[0].toInt() and 0xFF)
                        if (errDesc != null) {
                            recordMeshEvent("RX", "lxmf.propagation", "PN error: $errDesc", destHex)
                            onMessage("Propagation node: $errDesc")
                            return
                        }
                    } else if (packet.data.size > 1 && !isAddressBlocked(destHex)) {
                        val text = decodeNomadResponseText(packet.data)
                        val matchingTab = _nomadTabs.value.any { tab ->
                            val tabNode = MicronParser.extractNodeHashFromUri(tab.address) ?: tab.address.substringBefore('/')
                            tabNode.equals(destHex, ignoreCase = true)
                        }
                        if (matchingTab && !text.isNullOrBlank()) {
                            applyNomadPageResponse(destHex, "", text)
                            return
                        }
                    }
                }
                if (packet.context == RnsPacketCodec.CTX_RESOURCE_ADV) {
                    val activeLink = linksByIdHex[destHex.lowercase()]
                    val targetNode = activeLink?.destHex ?: destHex
                    val payload = activeLink?.takeIf { it.state == RnsLinkSession.State.ACTIVE }?.decrypt(packet.data) ?: packet.data
                    handleIncomingResourceAdv(targetNode, payload, activeLink)
                    return
                }
                if (packet.context == RnsPacketCodec.CTX_RESOURCE) {
                    val activeLink = linksByIdHex[destHex.lowercase()]
                    val targetNode = activeLink?.destHex ?: destHex
                    handleIncomingResourcePart(targetNode, packet.data, activeLink)
                    return
                }
                if (packet.context == RnsPacketCodec.CTX_RESOURCE_ICL ||
                    packet.context == RnsPacketCodec.CTX_RESOURCE_RCL
                ) {
                    val targetNode = linksByIdHex[destHex.lowercase()]?.destHex ?: destHex
                    activeResourceReassemblers.remove(targetNode.lowercase())
                    activeCanonicalResources.remove(targetNode.lowercase())
                    _nomadTransfers.value = _nomadTransfers.value.map { t ->
                        if (t.nodeAddress.equals(targetNode, ignoreCase = true) &&
                            (t.status == NomadTransferStatus.REQUESTED || t.status == NomadTransferStatus.RECEIVING)
                        ) t.copy(status = NomadTransferStatus.CANCELLED, updatedAtMs = System.currentTimeMillis()) else t
                    }
                    return
                }
                if (packet.context == RnsPacketCodec.CTX_RESOURCE_HMU) {
                    val activeLink = linksByIdHex[destHex.lowercase()]
                    val targetNode = activeLink?.destHex ?: destHex
                    val receiver = activeCanonicalResources[targetNode.lowercase()]
                    if (receiver != null && activeLink != null && activeLink.state == RnsLinkSession.State.ACTIVE) {
                        val plain = activeLink.decrypt(packet.data) ?: packet.data
                        if (receiver.applyHashmapUpdate(plain)) {
                            receiver.buildNextRequestPacket(activeLink.linkId)?.let { sharedClient.sendRnsPacket(it) }
                        }
                    }
                    return
                }
                if (packet.context == RnsPacketCodec.CTX_RESOURCE_PRF) {
                    return
                }
                if (packet.context == RnsPacketCodec.CTX_CHANNEL) {
                    handleIncomingChannelEnvelope(destHex, packet.data)
                    return
                }
                if (packet.context == RnsPacketCodec.CTX_LINKCLOSE) {
                    val closedLink = linksByIdHex.remove(destHex.lowercase())
                    val targetNode = closedLink?.destHex ?: destHex
                    val lowerNode = targetNode.lowercase()
                    if (closedLink != null) {
                        activeLinksByNode.remove(lowerNode, closedLink)
                        closedLink.close()
                    }
                    activeCanonicalResources.remove(lowerNode)
                    inFlightRequests.entries.removeIf { it.value.nodeHex.equals(lowerNode, ignoreCase = true) }
                    _nomadLinkStates.value = _nomadLinkStates.value - lowerNode
                    _incomingPeerIdentities.value = _incomingPeerIdentities.value - targetNode
                    _identifiedNodes.value = _identifiedNodes.value - targetNode
                    if (_activeCall.value?.peerAddress.equals(targetNode, ignoreCase = true)) {
                        endActiveCall(recordMissed = false, sendLinkClose = false)
                    }
                    recordMeshEvent("RX", "rns.link", "Link closed", targetNode)
                    return
                }
                if (packet.context == RnsPacketCodec.CTX_LINKIDENTIFY) {
                    val activeLink = linksByIdHex[destHex.lowercase()]?.takeIf { it.state == RnsLinkSession.State.ACTIVE }
                    val plainIdentify = activeLink?.decrypt(packet.data) ?: packet.data
                    val targetNode = activeLink?.destHex ?: destHex
                    RnsPacketCodec.decodeLinkIdentifyPayload(plainIdentify)?.let { idPayload ->
                        val verified = if (activeLink != null && idPayload.publicKey.size == 64) {
                            val signed = activeLink.linkId + idPayload.publicKey
                            com.example.reticulum.protocol.RnsLinkCrypto.verifyEd25519(
                                message = signed,
                                signature64 = idPayload.signature,
                                publicKey32 = idPayload.publicKey.copyOfRange(32, 64),
                            )
                        } else {
                            true
                        }
                        if (verified) {
                            val fp = RnsIdentityCrypto.sha256Hex(idPayload.publicKey).take(12)
                            _incomingPeerIdentities.value = _incomingPeerIdentities.value + (targetNode to fp)
                            recordMeshEvent("RX", "nomadnetwork.node", "Peer identified ($fp)", targetNode)
                        }
                    }
                    return
                }
                // Route structured MsgPack frames (lxst.ctrl / nomadnet.response) before falling through to raw audio.
                if (handleIncomingWireFrame(packet.data)) return
                // Try LXMF wire message
                LxmfCodec.decode(packet.data)?.let { lxmf ->
                    val fromHex = RnsPacketCodec.destHashToHex(lxmf.sourceHash)
                    if (isAddressBlocked(fromHex)) return
                    if (lxmf.content.startsWith("/radio ")) {
                        handleRadioAdminCommand(lxmf.content)
                        recordMeshEvent("RX", "radio.lxst", "Remote cmd: ${lxmf.content.take(32)}", fromHex)
                    }
                    val wireHashHex = LxmfCodec.computeMessageIdFromWire(packet.data)
                        ?.let { RnsIdentityCrypto.toHex(it) }
                        .orEmpty()
                    ingestIncomingLxmf(fromHex, lxmf, wireHashHex)
                    return
                }
                // Try RRC CBOR envelope
                RrcWireProtocol.decode(packet.data)?.let { env ->
                    handleIncomingRrcEnvelope(env, fallbackFromHex = destHex)
                    return
                }
                // Try LXST audio frame when in call or PartyLine
                if (_activeCall.value != null || _activePartyLineId.value != null) {
                    audioEngine.playIncomingFrame(packet.data)
                }
            }
        }
    }

    private fun buildLxmfAttachments(lxmf: LxmfCodec.LxmfMessage): List<ChatAttachmentMeta> = buildList {
        lxmf.fileAttachments.forEach { add(ChatAttachmentMeta(kind = "file", fileName = it.fileName, sizeBytes = it.bytes.size.toLong())) }
        lxmf.image?.let { add(ChatAttachmentMeta(kind = "image", fileName = "image.${it.extension}", sizeBytes = it.bytes.size.toLong())) }
        lxmf.audio?.let { aud ->
            val (codecLabel, ext) = LxmfCodec.audioModeInfo(aud.mode)
            add(ChatAttachmentMeta(kind = "audio", fileName = "$codecLabel.$ext", sizeBytes = aud.bytes.size.toLong()))
        }
        lxmf.telemetryBytes?.let { bytes ->
            val summary = LxmfTelemetryCodec.decode(bytes)?.let { LxmfTelemetryCodec.formatSummary(it) } ?: "Telemetry"
            add(ChatAttachmentMeta(kind = "telemetry", fileName = summary, sizeBytes = bytes.size.toLong()))
        }
        if (lxmf.telemetryStreamCount > 0) {
            val decodedStream = LxmfTelemetryCodec.decodeStream(lxmf.telemetryStreamEntries)
            val label = if (decodedStream.isNotEmpty()) {
                LxmfTelemetryCodec.formatStreamSummary(decodedStream)
            } else {
                "Stream: ${lxmf.telemetryStreamCount} entry(s)"
            }
            add(ChatAttachmentMeta(kind = "telemetry", fileName = label, sizeBytes = 0L))
        }
        if (lxmf.embeddedCount > 0) {
            add(ChatAttachmentMeta(kind = "embedded", fileName = "${lxmf.embeddedCount} embedded message(s)", sizeBytes = 0L))
        }
        if (lxmf.results.isNotEmpty()) {
            lxmf.results.forEach { res ->
                add(ChatAttachmentMeta(kind = "result", fileName = res, sizeBytes = 0L))
            }
        } else if (lxmf.resultsCount > 0) {
            add(ChatAttachmentMeta(kind = "result", fileName = "${lxmf.resultsCount} command result(s)", sizeBytes = 0L))
        }
    }

    private fun handleIncomingResourceAdv(nodeHex: String, data: ByteArray, activeLink: RnsLinkSession? = null) {
        val lowerNode = nodeHex.lowercase()
        // 1. Canonical real RNS/Resource.py advertisement (t, d, n, h, r, o, m, f, q)
        val canonical = RnsResourceCodec.parseCanonicalAdv(data)
        if (canonical != null && activeLink != null && activeLink.state == RnsLinkSession.State.ACTIVE) {
            val receiver = RnsResourceCodec.CanonicalResourceReceiver(canonical)
            activeCanonicalResources[lowerNode] = receiver
            activeResourceReassemblers.remove(lowerNode)
            val now = System.currentTimeMillis()
            val shaHex = RnsIdentityCrypto.toHex(canonical.resourceHash)
            val idHex = canonical.idHex
            val current = _nomadTransfers.value
            val updated = if (current.any { it.nodeAddress.equals(nodeHex, ignoreCase = true) && it.status != NomadTransferStatus.COMPLETED }) {
                current.map { t ->
                    if (t.nodeAddress.equals(nodeHex, ignoreCase = true) && t.status != NomadTransferStatus.COMPLETED) {
                        t.copy(totalBytes = canonical.transferSize, totalParts = canonical.partCount, sha256Hex = shaHex, status = NomadTransferStatus.RECEIVING, updatedAtMs = now)
                    } else t
                }
            } else if (!canonical.isResponse) {
                listOf(
                    NomadFileTransfer(
                        nodeAddress = nodeHex,
                        uri = "$nodeHex:/file/$idHex",
                        fileName = "resource_${idHex.take(8)}",
                        totalBytes = canonical.transferSize,
                        totalParts = canonical.partCount,
                        sha256Hex = shaHex,
                        status = NomadTransferStatus.RECEIVING,
                        updatedAtMs = now,
                    ),
                ) + current
            } else current
            _nomadTransfers.value = updated.take(20)
            // Send canonical CTX_RESOURCE_REQ immediately so real NomadNet nodes start transmitting parts
            receiver.buildNextRequestPacket(activeLink.linkId)?.let { reqPkt ->
                sharedClient.sendRnsPacket(reqPkt)
                recordMeshEvent("TX", "nomadnetwork.node", "Resource req (${canonical.partCount} parts)", nodeHex)
            }
            recordMeshEvent("RX", "nomadnetwork.node", "Resource adv ${canonical.transferSize}B (${canonical.partCount} parts)", nodeHex)
            return
        }

        // 2. Fallback simple/legacy resource advertisement
        val decoded = runCatching { MsgPackCodec.decode(data) }.getOrNull() as? Map<*, *> ?: return
        val totalSize = ((decoded["t"] ?: decoded["size"]) as? Number)?.toInt() ?: return
        if (totalSize < 0 || totalSize > 16 * 1024 * 1024) return
        val rawPartCount = ((decoded["n"] ?: decoded["parts"]) as? Number)?.toInt()
            ?: ((totalSize + RnsResourceCodec.MAX_PART_SIZE - 1) / RnsResourceCodec.MAX_PART_SIZE).coerceAtLeast(1)
        if (rawPartCount !in 1..40_000) return
        val shaHex = (decoded["h"] as? ByteArray)?.let { RnsIdentityCrypto.toHex(it) }
            ?: (decoded["h"] as? String).orEmpty()
        val idHex = shaHex.take(32).ifBlank { RnsIdentityCrypto.shortAddress(nodeHex) }
        val ad = RnsResourceCodec.ResourceAdvertisement(
            idHex = idHex,
            totalSizeBytes = totalSize,
            partSize = RnsResourceCodec.MAX_PART_SIZE,
            partCount = rawPartCount,
            sha256Hex = shaHex,
            recommendedWindow = RnsResourceCodec.WINDOW_DEFAULT,
        )
        activeResourceReassemblers[lowerNode] = RnsResourceCodec.ResourceReassembler(ad)
        val now = System.currentTimeMillis()
        val current = _nomadTransfers.value
        val updated = if (current.any { it.nodeAddress.equals(nodeHex, ignoreCase = true) && it.status != NomadTransferStatus.COMPLETED }) {
            current.map { t ->
                if (t.nodeAddress.equals(nodeHex, ignoreCase = true) && t.status != NomadTransferStatus.COMPLETED) {
                    t.copy(totalBytes = ad.totalSizeBytes, totalParts = ad.partCount, sha256Hex = ad.sha256Hex, status = NomadTransferStatus.RECEIVING, updatedAtMs = now)
                } else t
            }
        } else {
            listOf(
                NomadFileTransfer(
                    nodeAddress = nodeHex,
                    uri = "$nodeHex:/file/$idHex",
                    fileName = "resource_${idHex.take(8)}",
                    totalBytes = ad.totalSizeBytes,
                    totalParts = ad.partCount,
                    sha256Hex = ad.sha256Hex,
                    status = NomadTransferStatus.RECEIVING,
                    updatedAtMs = now,
                ),
            ) + current
        }
        _nomadTransfers.value = updated.take(20)
        recordMeshEvent("RX", "nomadnetwork.node", "Resource adv ${ad.totalSizeBytes}B (${ad.partCount} parts)", nodeHex)
    }

    private fun handleIncomingResourcePart(nodeHex: String, data: ByteArray, activeLink: RnsLinkSession? = null) {
        val lowerNode = nodeHex.lowercase()
        // 1. Canonical RNS/Resource.py raw part matched by 4-byte map_hash
        val canonicalRx = activeCanonicalResources[lowerNode]
        if (canonicalRx != null) {
            if (!canonicalRx.addRawPart(data)) return
            val receivedCount = canonicalRx.receivedPartCount()
            val complete = canonicalRx.isComplete()
            val now = System.currentTimeMillis()
            if (!complete) {
                _nomadTransfers.value = _nomadTransfers.value.map { t ->
                    if (t.nodeAddress.equals(nodeHex, ignoreCase = true) &&
                        (t.status == NomadTransferStatus.REQUESTED || t.status == NomadTransferStatus.RECEIVING)
                    ) {
                        t.copy(receivedBytes = canonicalRx.receivedByteCount(), receivedParts = receivedCount, totalParts = canonicalRx.adv.partCount, status = NomadTransferStatus.RECEIVING, updatedAtMs = now)
                    } else t
                }
                if (activeLink != null && activeLink.state == RnsLinkSession.State.ACTIVE && receivedCount % RnsResourceCodec.WINDOW_DEFAULT == 0) {
                    canonicalRx.buildNextRequestPacket(activeLink.linkId)?.let { sharedClient.sendRnsPacket(it) }
                }
                return
            }
            activeCanonicalResources.remove(lowerNode)
            val assembled = canonicalRx.assembleIfComplete()
            val decryptedRaw = if (assembled != null && canonicalRx.adv.isEncrypted && activeLink != null && activeLink.state == RnsLinkSession.State.ACTIVE) {
                activeLink.decrypt(assembled)
            } else {
                assembled
            }
            val payload = if (decryptedRaw != null && canonicalRx.adv.isEncrypted && decryptedRaw.size >= RnsResourceCodec.RANDOM_HASH_SIZE) {
                decryptedRaw.copyOfRange(RnsResourceCodec.RANDOM_HASH_SIZE, decryptedRaw.size)
            } else {
                decryptedRaw
            }
            val verified = payload != null && !canonicalRx.adv.isCompressed
            if (payload != null && activeLink != null && activeLink.state == RnsLinkSession.State.ACTIVE) {
                sharedClient.sendRnsPacket(canonicalRx.buildProofPacket(activeLink.linkId, payload))
            }
            _nomadTransfers.value = _nomadTransfers.value.map { t ->
                if (t.nodeAddress.equals(nodeHex, ignoreCase = true) &&
                    (t.status == NomadTransferStatus.REQUESTED || t.status == NomadTransferStatus.RECEIVING)
                ) {
                    t.copy(
                        receivedBytes = canonicalRx.receivedByteCount(),
                        receivedParts = receivedCount,
                        totalParts = canonicalRx.adv.partCount,
                        status = if (verified) NomadTransferStatus.COMPLETED else NomadTransferStatus.FAILED,
                        updatedAtMs = now,
                    )
                } else t
            }
            val reqIdHex = canonicalRx.adv.requestId?.let { RnsPacketCodec.destHashToHex(it).lowercase() }
            val inFlight = reqIdHex?.let { inFlightRequests.remove(it) }
            if (payload != null) {
                val text = if (canonicalRx.adv.isCompressed) {
                    "> Compressed Page\nThis node sent a bzip2-compressed page (${payload.size}B). Try reloading or ask the node to disable compression."
                } else {
                    decodeNomadResponseText(payload)
                }
                val hasOpenTab = inFlight != null || _nomadTabs.value.any { tab ->
                    val tabNode = MicronParser.extractNodeHashFromUri(tab.address) ?: tab.address.substringBefore('/')
                    tabNode.equals(nodeHex, ignoreCase = true)
                }
                if (hasOpenTab && !text.isNullOrBlank()) {
                    applyNomadPageResponse(nodeHex, inFlight?.uri.orEmpty(), text, targetTabId = inFlight?.tabId)
                }
            }
            recordMeshEvent(
                "RX",
                "nomadnetwork.node",
                if (verified) "Resource verified (${canonicalRx.adv.transferSize}B)" else if (canonicalRx.adv.isCompressed) "Resource bz2 compressed" else "Resource decrypt failed",
                nodeHex,
            )
            return
        }

        // 2. Legacy 2-byte-index-prefixed resource reassembler
        val reassembler = activeResourceReassemblers[lowerNode] ?: return
        if (data.size < 3) return
        val index = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
        val chunk = data.copyOfRange(2, data.size)
        if (!reassembler.addPart(index, chunk)) return
        val receivedCount = reassembler.advertisement.partCount - reassembler.missingPartIndices().size
        val complete = reassembler.isComplete()
        val assembled = if (complete) reassembler.assembleAndVerify() else null
        val verified = assembled != null
        if (complete) activeResourceReassemblers.remove(lowerNode)
        val nextStatus = when {
            complete && verified -> NomadTransferStatus.COMPLETED
            complete -> NomadTransferStatus.FAILED
            else -> NomadTransferStatus.RECEIVING
        }
        val now = System.currentTimeMillis()
        _nomadTransfers.value = _nomadTransfers.value.map { t ->
            if (t.nodeAddress.equals(nodeHex, ignoreCase = true) &&
                (t.status == NomadTransferStatus.REQUESTED || t.status == NomadTransferStatus.RECEIVING)
            ) {
                t.copy(
                    receivedBytes = reassembler.receivedByteCount(),
                    receivedParts = receivedCount,
                    totalParts = reassembler.advertisement.partCount,
                    status = nextStatus,
                    updatedAtMs = now,
                )
            } else t
        }
        if (complete && assembled != null) {
            // If this Resource is an encrypted NomadNet page response delivered over an active link, render it
            val maybeDecrypted = activeLink?.takeIf { it.state == RnsLinkSession.State.ACTIVE }?.decrypt(assembled) ?: assembled
            val text = decodeNomadResponseText(maybeDecrypted)
            val hasOpenTab = _nomadTabs.value.any { tab ->
                val tabNode = MicronParser.extractNodeHashFromUri(tab.address) ?: tab.address.substringBefore('/')
                tabNode.equals(nodeHex, ignoreCase = true)
            }
            if (hasOpenTab && !text.isNullOrBlank()) {
                applyNomadPageResponse(nodeHex, "", text)
            }
        }
        if (complete) {
            recordMeshEvent(
                "RX",
                "nomadnetwork.node",
                if (verified) "Resource verified (${reassembler.advertisement.totalSizeBytes}B)" else "Resource SHA-256 mismatch",
                nodeHex,
            )
        }
    }

    private fun handleIncomingChannelEnvelope(nodeHex: String, data: ByteArray) {
        val env = RnsChannelCodec.decode(data) ?: return
        val streamMsg = RnsBufferCodec.decodeChannelEnvelope(env) ?: return
        val key = "${nodeHex.lowercase()}:${streamMsg.streamId}"
        if (!activeStreamReassemblers.containsKey(key) && activeStreamReassemblers.size >= 16) {
            activeStreamReassemblers.keys.firstOrNull()?.let { activeStreamReassemblers.remove(it) }
        }
        val reassembler = activeStreamReassemblers.getOrPut(key) {
            RnsBufferCodec.StreamReassembler(streamMsg.streamId)
        }
        if (!reassembler.accept(env)) {
            if (reassembler.unsupportedCompression) {
                activeStreamReassemblers.remove(key)
                recordMeshEvent("RX", "rns.buffer", "Stream #${streamMsg.streamId} rejected (bz2 unsupported)", nodeHex)
            } else if (reassembler.overflowed) {
                activeStreamReassemblers.remove(key)
                recordMeshEvent("RX", "rns.buffer", "Stream #${streamMsg.streamId} overflowed", nodeHex)
            }
            return
        }
        if (reassembler.eofReceived) {
            activeStreamReassemblers.remove(key)
            val assembled = reassembler.assembledOrNull()
            recordMeshEvent(
                "RX",
                "rns.buffer",
                if (assembled != null) "Stream #${streamMsg.streamId} complete (${assembled.size}B)" else "Stream #${streamMsg.streamId} discarded",
                nodeHex,
            )
        }
    }

    private fun ingestIncomingLxmf(fromHex: String, lxmf: LxmfCodec.LxmfMessage, wireHashHex: String = "") {
        val exp = lxmf.ticketExpiresAtSec
        val tBytes = lxmf.ticketBytes
        if (fromHex.isNotBlank() && exp != null && tBytes != null && LxmfStamper.isTicketValid(exp, tBytes)) {
            peerTickets[fromHex.trim().lowercase()] = exp to tBytes.copyOf()
            _cachedTicketCount.value = peerTickets.size
        }
        val myId = activeIdentity
        val resolvedName = AnnounceRateGuard.sanitizeDisplayName(resolvePeerName(fromHex)).ifBlank { RnsIdentityCrypto.shortAddress(fromHex) }
        // Aggregate incoming FIELD_REACTION (`0x40`) directly onto matching bubble when present
        lxmf.reaction?.let { rx ->
            val targetHex = RnsIdentityCrypto.toHex(rx.targetMessageHash)
            var matched = false
            mutate { s ->
                s.copy(
                    threads = s.threads.map { t ->
                        if (t.ownerIdentityId != myId.id || !t.peerAddress.equals(fromHex, ignoreCase = true)) t else t.copy(
                            messages = t.messages.map { m ->
                                if (!m.wireHashHex.equals(targetHex, ignoreCase = true)) m else {
                                    matched = true
                                    val next = m.reactions.toMutableMap()
                                    next[rx.content] = (next[rx.content] ?: 0) + 1
                                    m.copy(reactions = next)
                                }
                            },
                        )
                    },
                )
            }
            if (matched) {
                recordMeshEvent("RX", "lxmf.delivery", "Reaction ${rx.content} from $resolvedName", fromHex)
                return
            }
        }
        val atts = buildLxmfAttachments(lxmf)
        val displayBody = when {
            lxmf.reaction != null && lxmf.content.isBlank() -> {
                val shortTarget = RnsPacketCodec.destHashToHex(lxmf.reaction.targetMessageHash).take(8)
                "Reaction ${lxmf.reaction.content} on #$shortTarget"
            }
            else -> lxmf.content
        }
        val rendererTag = LxmfCodec.rendererLabel(lxmf.renderer)
        val msgStatus = if (rendererTag != null) "Received • $rendererTag" else "Received"
        val msgTs = (lxmf.timestampSec * 1000.0).toLong().takeIf { it > 0 } ?: System.currentTimeMillis()
        var duplicate = false
        mutate { s ->
            val existing = s.threads.firstOrNull { it.ownerIdentityId == myId.id && it.peerAddress.equals(fromHex, ignoreCase = true) }
            if (existing != null && existing.messages.any { !it.outgoing && it.timestampMs == msgTs && it.title == lxmf.title && it.body == displayBody }) {
                duplicate = true
                return@mutate s
            }
            val tId = existing?.id ?: UUID.randomUUID().toString()
            val msg = ChatMessage(
                threadId = tId,
                senderAddress = fromHex,
                title = lxmf.title,
                body = displayBody,
                outgoing = false,
                timestampMs = msgTs,
                status = msgStatus,
                attachments = atts,
                wireHashHex = wireHashHex,
            )
            val thread = existing?.copy(
                peerName = if (existing.peerName == RnsIdentityCrypto.shortAddress(fromHex)) resolvedName else existing.peerName,
                updatedAtMs = msg.timestampMs,
                messages = (existing.messages + msg).takeLast(500),
            ) ?: ChatThread(id = tId, ownerIdentityId = myId.id, peerName = resolvedName, peerAddress = fromHex, messages = listOf(msg))
            s.copy(threads = listOf(thread) + s.threads.filterNot { it.id == tId })
        }
        if (!duplicate) {
            recordMeshEvent("RX", "lxmf.delivery", "Message from $resolvedName", fromHex)
        }
    }

    private fun handleIncomingRrcEnvelope(env: RrcWireProtocol.RrcEnvelope, fallbackFromHex: String = "") {
        val fromHex = env.sourceHash?.let { RnsPacketCodec.destHashToHex(it) }.orEmpty().ifBlank { fallbackFromHex }
        if (fromHex.isNotBlank() && isAddressBlocked(fromHex)) return

        if (env.type == RrcWireProtocol.T_PING) {
            if (fromHex.isNotBlank()) {
                sendRrcCbor(fromHex, RrcWireProtocol.T_PONG, room = env.room, body = env.body)
            }
            return
        }
        if (env.type == RrcWireProtocol.T_PONG) {
            val sentMs = (env.body as? Number)?.toLong()
            val rtt = sentMs?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) }
            if (rtt != null && fromHex.isNotBlank()) {
                mutate { s ->
                    s.copy(rrcHubs = s.rrcHubs.map { h ->
                        if (h.address.equals(fromHex, ignoreCase = true)) h.copy(lastRttMs = rtt) else h
                    })
                }
            }
            val label = if (rtt != null) "PONG (${rtt}ms)" else "PONG received"
            recordMeshEvent("RX", "rrc.hub", label, fromHex)
            return
        }
        if (env.type == RrcWireProtocol.T_WELCOME || env.type == RrcWireProtocol.T_ERROR) {
            val bodyText = when (val b = env.body) {
                is String -> b
                is ByteArray -> String(b, Charsets.UTF_8)
                else -> if (env.type == RrcWireProtocol.T_WELCOME) "Hub welcome" else "Hub error"
            }
            val tag = if (env.type == RrcWireProtocol.T_ERROR) "Error: $bodyText" else bodyText
            recordMeshEvent("RX", "rrc.hub", tag.take(80), fromHex)
            if (env.room == null) return
        }

        val roomName = env.room ?: return
        val text = when (val b = env.body) {
            is String -> b
            is ByteArray -> String(b, Charsets.UTF_8)
            else -> return
        }
        val rawAuthor = env.nick ?: fromHex.takeIf { it.isNotBlank() }?.let { resolvePeerName(it) } ?: "peer"
        val author = AnnounceRateGuard.sanitizeDisplayName(rawAuthor).ifBlank { "peer" }
        val isAction = env.type == RrcWireProtocol.T_ACTION || env.type == RrcWireProtocol.T_NOTICE || env.type == RrcWireProtocol.T_ERROR
        mutate { s ->
            s.copy(rrcHubs = s.rrcHubs.map { h ->
                h.copy(rooms = h.rooms.map { r ->
                    if (normalizeRoomName(r.name) != roomName) r else r.copy(
                        participants = (r.participants + author).distinct().takeLast(200),
                        messages = (r.messages + RrcMessage(author = author, text = text, isAction = isAction, timestampMs = env.timestampSec * 1000L)).takeLast(500),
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
                val from = (decoded[2] as? String)?.trim().orEmpty()
                if (from.isEmpty() || isAddressBlocked(from)) return false
                val profile = (decoded[4] as? String)?.let { p -> runCatching { LxstVoiceProfile.valueOf(p) }.getOrNull() } ?: LxstVoiceProfile.OPUS_VOICE
                recordMeshEvent("RX", "lxst.telephony", "Call $action from ${resolvePeerName(from)}", from)
                when (action) {
                    "invite" -> simulateOrReceiveIncomingCall(resolvePeerName(from), from, profile)
                    "answer" -> {
                        val cur = _activeCall.value
                        if (cur != null && cur.peerAddress.equals(from, ignoreCase = true) && !cur.connected) {
                            _activeCall.value = cur.copy(connected = true)
                        }
                    }
                    "hangup", "decline" -> {
                        if (_incomingCall.value?.callerAddress.equals(from, ignoreCase = true)) {
                            ringtone.stop()
                            _incomingCall.value = null
                        }
                        if (_activeCall.value?.peerAddress.equals(from, ignoreCase = true)) {
                            endActiveCall(recordMissed = false, sendLinkClose = false)
                        }
                    }
                }
                true
            }
            "nomadnet.response" -> {
                val addr = (decoded[1] as? String)?.trim().orEmpty()
                val nodeKey = MicronParser.extractNodeHashFromUri(addr) ?: addr.substringBefore('/')
                if (nodeKey.isNotEmpty() && isAddressBlocked(nodeKey)) return false
                val micron = decoded[2] as? String ?: (decoded[2] as? ByteArray)?.toString(Charsets.UTF_8) ?: return false
                if (addr.isNotEmpty() || nodeKey.isNotEmpty()) {
                    applyNomadPageResponse(nodeKey, addr, micron)
                }
                true
            }
            else -> false
        }
    }

    private fun applyNomadPageResponse(
        nodeKey: String,
        exactAddr: String,
        micron: String,
        targetTabId: String? = null,
    ) {
        val normExact = exactAddr.takeIf { it.isNotBlank() }?.let { normalizeNomadTarget(it) }.orEmpty()
        _nomadTabs.value = _nomadTabs.value.map { tab ->
            val tabNorm = normalizeNomadTarget(tab.address)
            val tabNode = MicronParser.extractNodeHashFromUri(tabNorm) ?: tabNorm.substringBefore('/')
            val matches = when {
                targetTabId != null && normExact.isNotEmpty() ->
                    tab.id == targetTabId && tabNorm.equals(normExact, ignoreCase = true)
                targetTabId != null ->
                    tab.id == targetTabId && tabNode.equals(nodeKey, ignoreCase = true)
                normExact.isNotEmpty() -> tabNorm.equals(normExact, ignoreCase = true)
                else -> nodeKey.isNotEmpty() && tabNode.equals(nodeKey, ignoreCase = true)
            }
            if (matches) tab.copy(micronSource = micron) else tab
        }
        recordMeshEvent("RX", "nomadnetwork.node", "Page received (${micron.length}B)", nodeKey)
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
        activeLinksByNode.values.forEach { it.close() }
        activeLinksByNode.clear()
        linksByIdHex.clear()
        pendingNomadRequests.clear()
        inFlightRequests.clear()
        activeCanonicalResources.clear()
        _nomadLinkStates.value = emptyMap()
        stopRingtoneAndCut("Exit")
    }

    companion object {
        private val PAGE_SLUG_REGEX = Regex("""[^a-z0-9_\-]""")
        private val ANNOUNCE_TAG_REGEX = Regex("""\s*\[(radio:[^\]]*|partyline:[^\]]*|rrc\.hub|retibbs)\]""", RegexOption.IGNORE_CASE)

        internal fun meshAspectPriority(aspect: String): Int = when (aspect) {
            "lxmf.propagation", "propagation.node" -> 0
            "nomadnetwork.node" -> 1
            "rrc.hub" -> 2
            "lxmf.delivery" -> 3
            "lxst.telephony" -> 4
            "partyline" -> 5
            "radio.lxst" -> 6
            "retibbs" -> 7
            else -> 8
        }

        internal fun decodeNomadResponseText(raw: ByteArray): String? {
            if (raw.isEmpty()) return null
            val decoded = runCatching { MsgPackCodec.decode(raw) }.getOrNull()
            val candidate = when (decoded) {
                is List<*> -> when (val body = decoded.getOrNull(1)) {
                    is ByteArray -> String(body, Charsets.UTF_8)
                    is String -> body
                    else -> null
                }
                is Map<*, *> -> when (val body = decoded["page"] ?: decoded["body"] ?: decoded[2] ?: decoded[0]) {
                    is ByteArray -> String(body, Charsets.UTF_8)
                    is String -> body
                    else -> null
                }
                is ByteArray -> String(decoded, Charsets.UTF_8)
                is String -> decoded
                else -> if (raw.any { it == 0.toByte() }) null else String(raw, Charsets.UTF_8)
            }
            return candidate?.takeIf { it.isNotBlank() && '\u0000' !in it }
        }

        val DEFAULT_WELCOME_MU = """
            > Welcome to NomadNet
            Browse lightweight off-grid websites shared by people on the mesh.
            -
            >> How to get started
            * Tap `!Discover`! in the menu, find a website node, and tap `!Open Website`!.
            * Or paste a site address into the bar above and press Go.
            * Use the `!⋮`! menu for bookmarks, history, offline pages, and creating your own page.
            -
            >> Live Style Preview
            `!Bold`!, `*Italic`*, `_Underlined`_, and `F0cfColored text`f.
            `=
            Code and ASCII art stay neatly aligned inside blocks like this.
            `=
            -
            >> Try a Sample Form
            <24|name`guest>
            <?|remember|*>Remember my name
            [Send Sample Form`local://submitted.mu`name|remember]
            -
            [Reload Welcome`local://welcome.mu]
        """.trimIndent()

        private fun buildPlaceholderNodePage(
            address: String,
            submittedFields: Map<String, String>,
            isConnected: Boolean = false,
        ): String = buildString {
            val nodeKey = MicronParser.extractNodeHashFromUri(address) ?: address.substringBefore('/')
            val relPath = MicronParser.extractRelativePath(address).ifBlank { "/page/index.mu" }
            appendLine("> Site: ${RnsIdentityCrypto.shortAddress(nodeKey)}")
            appendLine("Page: $relPath")
            appendLine("-")
            if (submittedFields.isNotEmpty()) {
                appendLine(">> Form Values Sent")
                submittedFields.forEach { (k, v) -> appendLine("* `!$k`!: $v") }
                appendLine("-")
            }
            if (isConnected) {
                appendLine("Request sent. Waiting for this site to reply with `$relPath`...")
                appendLine("Mesh sites over LoRa or multiple hops can take a few seconds to respond.")
            } else {
                appendLine("You are currently offline.")
                appendLine("Open Settings to connect your Reticulum Shared Instance, then tap Try Again.")
            }
            appendLine("-")
            appendLine("[Try Again`$address]   [Back Home`local://welcome.mu]")
        }
    }
}

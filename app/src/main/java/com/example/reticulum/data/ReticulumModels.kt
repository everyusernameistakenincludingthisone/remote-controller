package com.example.reticulum.data

import java.util.UUID

enum class ReticulumModule(val label: String, val subtitle: String) {
    CHAT("Messages & Calls", "LXMF chat and voice calls"),
    NOMADNET("NomadNet", "Browse off-grid websites"),
    RRC("RRC", "Group chat rooms & hubs"),
    PARTYLINE("Voice Rooms", "PartyLine group audio"),
    RADIO("Radio", "Listen or stream audio"),
    RETIBBS("Boards", "RetiBBS public forums"),
    ANNOUNCEMENT("Discover", "Live network announcements"),
    NETWORK_MAP("Network Map", "Hubs & connected peers"),
    PROFILE("My Profile", "Name, address & lock"),
    SETTINGS("Settings", "Connection & app options"),
}

enum class LxmfDeliveryMethod(val label: String) {
    DIRECT("Direct"),
    PROPAGATED("Propagation Node"),
    OPPORTUNISTIC("Opportunistic"),
}

enum class LxstVoiceProfile(val label: String, val bitrateKbps: Double) {
    CODEC2_ULTRA("Codec2 0.7k", 0.7),
    CODEC2_LOW("Codec2 1.2k", 1.2),
    CODEC2_MED("Codec2 3.2k", 3.2),
    OPUS_VOICE("Opus 16k", 16.0),
    OPUS_MUSIC("Opus 32k", 32.0),
    RAW_PCM("Raw PCM", 128.0),
}

enum class CallDirection { OUTGOING, INCOMING, MISSED }

enum class AudioOutputRoute(val label: String) {
    SPEAKER("Speaker"),
    EARPIECE("Earpiece"),
    BLUETOOTH("Bluetooth"),
}

enum class RadioSourceType(val label: String) {
    STREAM_URL("Stream URL"),
    LOCAL_FOLDER("Local Folder"),
    LIVE_MIC("Live Mic"),
}

data class RnsIdentity(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val destinationAddress: String,
    val publicKeyB64: String,
    val encryptedPrivateKey: String,
    val algorithm: String = "Ed25519",
    val lockEnabled: Boolean = false,
    val lockBiometric: Boolean = true,
    val lockPinHash: String? = null,
    val lockPinSalt: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class RnsContact(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    val notes: String = "",
    val publicKeyB64: String = "",
    val pinned: Boolean = false,
)

data class PropagationNode(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    val active: Boolean = false,
    val priority: Int = 0,
    val enabled: Boolean = true,
    val stampCost: Int = 0,
    val perTransferLimitKb: Int = 256,
    val perSyncLimitKb: Int = 1024,
    val nodeState: Boolean = true,
    val lastSyncMs: Long? = null,
    val version: String? = null,
    val syncStratum: Int? = null,
    val utilPressure: Float? = null,
)

data class ChatAttachmentMeta(
    val id: String = UUID.randomUUID().toString(),
    val kind: String, // "file", "image", "audio"
    val fileName: String,
    val sizeBytes: Long = 0L,
    val uriString: String = "",
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val threadId: String,
    val senderAddress: String,
    val title: String = "",
    val body: String,
    val outgoing: Boolean,
    val deliveryMethod: LxmfDeliveryMethod = LxmfDeliveryMethod.DIRECT,
    val timestampMs: Long = System.currentTimeMillis(),
    val editedAtMs: Long? = null,
    val status: String = "Sent",
    val attachments: List<ChatAttachmentMeta> = emptyList(),
    val wireHashHex: String = "",
    val reactions: Map<String, Int> = emptyMap(),
)

data class ChatThread(
    val id: String = UUID.randomUUID().toString(),
    val ownerIdentityId: String,
    val peerName: String,
    val peerAddress: String,
    val deliveryMethod: LxmfDeliveryMethod = LxmfDeliveryMethod.DIRECT,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val messages: List<ChatMessage> = emptyList(),
)

data class CallRecord(
    val id: String = UUID.randomUUID().toString(),
    val ownerIdentityId: String,
    val peerName: String,
    val peerAddress: String,
    val direction: CallDirection,
    val voiceProfile: LxstVoiceProfile = LxstVoiceProfile.OPUS_VOICE,
    val durationSec: Int = 0,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class ActiveCallState(
    val peerName: String,
    val peerAddress: String,
    val incoming: Boolean,
    val connected: Boolean,
    val voiceProfile: LxstVoiceProfile = LxstVoiceProfile.OPUS_VOICE,
    val muted: Boolean = false,
    val speakerOn: Boolean = true,
    val startedAtMs: Long = System.currentTimeMillis(),
)

data class IncomingCallOffer(
    val id: String = UUID.randomUUID().toString(),
    val callerName: String,
    val callerAddress: String,
    val voiceProfile: LxstVoiceProfile = LxstVoiceProfile.OPUS_VOICE,
    val receivedAtMs: Long = System.currentTimeMillis(),
)

// ==================== NomadNet (Pure Micron .mu) ====================

data class NomadTab(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val address: String,
    val micronSource: String,
    val isPrivate: Boolean = false,
    val viewSource: Boolean = false,
    val historyBack: List<String> = emptyList(),
    val historyForward: List<String> = emptyList(),
)

data class NomadBookmark(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val address: String,
)

data class NomadSavedPage(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val address: String,
    val micronSource: String,
    val savedAtMs: Long = System.currentTimeMillis(),
)

data class NomadTrustPin(
    val nodeAddress: String,
    val publicKeyFingerprint: String,
    val pinnedAtMs: Long = System.currentTimeMillis(),
)

enum class NomadTransferStatus(val label: String) {
    REQUESTED("Requested"),
    RECEIVING("Receiving"),
    COMPLETED("Complete"),
    FAILED("Failed"),
    CANCELLED("Cancelled"),
}

data class NomadFileTransfer(
    val id: String = UUID.randomUUID().toString(),
    val nodeAddress: String,
    val uri: String,
    val fileName: String,
    val totalBytes: Int = 0,
    val receivedBytes: Int = 0,
    val receivedParts: Int = 0,
    val totalParts: Int = 0,
    val sha256Hex: String = "",
    val status: NomadTransferStatus = NomadTransferStatus.REQUESTED,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val progress: Float
        get() = when {
            status == NomadTransferStatus.COMPLETED -> 1f
            totalParts > 0 -> (receivedParts.toFloat() / totalParts.toFloat()).coerceIn(0f, 1f)
            totalBytes > 0 -> (receivedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

// ==================== RRC (Hubs & Rooms) ====================

data class RrcMessage(
    val id: String = UUID.randomUUID().toString(),
    val author: String,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val isAction: Boolean = false,
    val editedAtMs: Long? = null,
)

data class RrcRoom(
    val id: String = UUID.randomUUID().toString(),
    val name: String, // Always normalized via normalizeRoomName()
    val topic: String = "",
    val joined: Boolean = true,
    val participants: List<String> = emptyList(),
    val messages: List<RrcMessage> = emptyList(),
)

data class RrcHub(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    val hostedLocally: Boolean = false,
    val rooms: List<RrcRoom> = emptyList(),
    val lastRttMs: Long? = null,
)

// ==================== PartyLine ====================

data class PartyLineRoom(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val hostAddress: String = "",
    val hostedLocally: Boolean = false,
    val profile: LxstVoiceProfile = LxstVoiceProfile.OPUS_VOICE,
    val participants: List<String> = emptyList(),
    val lastAnnouncedAtMs: Long? = null,
    val allowListOnly: Boolean = false,
    val allowedAddresses: List<String> = emptyList(),
)

// ==================== Radio-LXST ====================

data class RadioStation(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val sourceType: RadioSourceType = RadioSourceType.STREAM_URL,
    val sourceUriOrUrl: String = "",
    val bitrateKbps: Int = 28,
    val bufferMs: Int = 3000, // Official radio-lxst ~3s jitter buffer default
    val favorite: Boolean = false,
    val hostedLocally: Boolean = false,
    val maxListeners: Int = 5,
    val activeListeners: Int = 0,
    val shuffle: Boolean = false,
    val queueUris: List<String> = emptyList(),
) {
    /** Estimated worst-case uplink bandwidth per official radio-lxst (~bitrate × maxListeners). */
    val estimatedBandwidthKbps: Int get() = (bitrateKbps.coerceAtLeast(1) * maxListeners.coerceAtLeast(0))
}

// ==================== RetiBBS ====================

data class BbsReply(
    val id: String = UUID.randomUUID().toString(),
    val author: String,
    val body: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val editedAtMs: Long? = null,
)

data class BbsPost(
    val id: String = UUID.randomUUID().toString(),
    val boardId: String,
    val title: String,
    val author: String,
    val body: String,
    val pinned: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis(),
    val editedAtMs: Long? = null,
    val replies: List<BbsReply> = emptyList(),
)

data class BbsBoard(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val posts: List<BbsPost> = emptyList(),
)

data class BbsServer(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    val hostedLocally: Boolean = false,
    val displayName: String = "",
    val adminEnabled: Boolean = false,
    val boards: List<BbsBoard> = emptyList(),
)

// ==================== Announces & Network Map ====================

data class AnnounceEntry(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    val aspect: String, // lxmf.delivery, lxst.telephony, nomadnetwork.node, rrc.hub, partyline, radio.lxst, retibbs
    val hops: Int = 1,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val publicKeyFingerprint: String = "",
    val hasRatchet: Boolean = false,
    val stampCost: Int? = null,
    val transportId: String = "",
)

data class MeshNode(
    val address: String,
    val label: String,
    val aspect: String,
    val hops: Int,
    val isSelf: Boolean = false,
    val isHub: Boolean = false,
    val parentAddress: String? = null,
    val clusterSize: Int = 0,
)

data class MeshLink(
    val fromAddress: String,
    val toAddress: String,
    val hops: Int,
)

data class ReticulumStoreSnapshot(
    val identities: List<RnsIdentity> = emptyList(),
    val activeIdentityId: String = "",
    val contacts: List<RnsContact> = emptyList(),
    val propagationNodes: List<PropagationNode> = emptyList(),
    val threads: List<ChatThread> = emptyList(),
    val callHistory: List<CallRecord> = emptyList(),
    val bookmarks: List<NomadBookmark> = emptyList(),
    val savedPages: List<NomadSavedPage> = emptyList(),
    val trustPins: List<NomadTrustPin> = emptyList(),
    val nomadHistory: List<String> = emptyList(),
    val nomadDownloads: List<NomadSavedPage> = emptyList(),
    val rrcHubs: List<RrcHub> = emptyList(),
    val partyLineRooms: List<PartyLineRoom> = emptyList(),
    val radioStations: List<RadioStation> = emptyList(),
    val bbsServers: List<BbsServer> = emptyList(),
    val announces: List<AnnounceEntry> = emptyList(),
    val autoFailoverPropagation: Boolean = true,
    val announcePolicy: com.example.reticulum.protocol.AnnouncePolicy = com.example.reticulum.protocol.AnnouncePolicy.CONSERVATIVE_1H,
    val autoAnnounceOnConnect: Boolean = false,
    val blockedAddresses: List<String> = emptyList(),
)

data class MeshEvent(
    val id: String = UUID.randomUUID().toString(),
    val direction: String, // "RX", "TX", "LOCAL"
    val aspect: String,
    val summary: String,
    val peerAddress: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
)

/** Canonical ordered list of Reticulum aspects exposed across Announce, Hub, and Live Map. */
val RETICULUM_ASPECTS: List<String> = listOf(
    "lxmf.delivery",
    "lxmf.propagation",
    "lxst.telephony",
    "nomadnetwork.node",
    "rrc.hub",
    "partyline",
    "radio.lxst",
    "retibbs",
)

/** Distinct human-readable badge/chip label for every Reticulum aspect (avoids duplicate "lxmf" chips). */
fun aspectDisplayLabel(aspect: String): String = when (aspect.trim().lowercase()) {
    "all" -> "All"
    "self" -> "Self"
    "lxmf.delivery" -> "LXMF"
    "lxmf.propagation", "propagation.node" -> "Propagation"
    "lxst.telephony" -> "LXST"
    "nomadnetwork.node" -> "NomadNet"
    "rrc.hub" -> "RRC"
    "partyline" -> "PartyLine"
    "radio.lxst" -> "Radio"
    "retibbs" -> "RetiBBS"
    else -> aspect.substringAfterLast('.').replaceFirstChar { it.uppercase() }.ifBlank { "Peer" }
}

private val ROOM_INVALID_CHARS_REGEX = Regex("""[^a-z0-9_\-]""")
private val ROOM_MULTI_DASH_REGEX = Regex("""-+""")

/** Consistent room-name normalization shared across RRC create/join/edit/search/display. */
fun normalizeRoomName(raw: String): String {
    val stripped = raw.trim().lowercase().removePrefix("#")
    val cleaned = stripped.replace(ROOM_INVALID_CHARS_REGEX, "-").replace(ROOM_MULTI_DASH_REGEX, "-").trim('-')
    return if (cleaned.isEmpty()) "#general" else "#$cleaned"
}

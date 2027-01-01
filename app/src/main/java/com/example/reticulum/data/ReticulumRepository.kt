package com.example.reticulum.data

import android.content.Context
import com.example.reticulum.protocol.AnnouncePolicy
import com.example.reticulum.protocol.RnsIdentityCrypto
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Atomic JSON persistence for the decoupled Reticulum suite.
 * Private identity keys remain encrypted via Android Keystore AES-256-GCM at rest.
 */
class ReticulumRepository(context: Context) {

    private val storeFile = File(context.filesDir, "reticulum_suite_v1.json")
    private val tmpFile = File(context.filesDir, "reticulum_suite_v1.json.tmp")

    @Synchronized
    fun load(): ReticulumStoreSnapshot {
        val loaded = runCatching {
            if (!storeFile.exists()) return@runCatching null
            decodeSnapshot(storeFile.readText(Charsets.UTF_8))
        }.getOrNull()

        if (loaded != null && loaded.identities.isNotEmpty()) {
            val activeId = loaded.activeIdentityId.takeIf { id -> loaded.identities.any { it.id == id } }
                ?: loaded.identities.first().id
            return loaded.copy(activeIdentityId = activeId)
        }

        // First launch: create a single default local identity (user can create more, rename, lock, export, or delete down to 1).
        val key = RnsIdentityCrypto.generateKeyPair()
        val defaultIdentity = RnsIdentity(
            displayName = "Primary",
            destinationAddress = key.destinationAddress,
            publicKeyB64 = key.publicKeyB64,
            encryptedPrivateKey = key.encryptedPrivateKey,
            algorithm = key.algorithm,
        )
        val initial = ReticulumStoreSnapshot(
            identities = listOf(defaultIdentity),
            activeIdentityId = defaultIdentity.id,
        )
        save(initial)
        return initial
    }

    @Synchronized
    fun save(snapshot: ReticulumStoreSnapshot) {
        runCatching {
            val json = encodeSnapshot(snapshot, includePrivateKeys = true)
            tmpFile.writeText(json, Charsets.UTF_8)
            if (!tmpFile.renameTo(storeFile)) {
                storeFile.writeText(json, Charsets.UTF_8)
                tmpFile.delete()
            }
        }
    }

    fun exportBackupJson(snapshot: ReticulumStoreSnapshot, includePrivateKeys: Boolean = false): String =
        encodeSnapshot(snapshot, includePrivateKeys = includePrivateKeys)

    fun importBackupJson(raw: String, current: ReticulumStoreSnapshot): Result<ReticulumStoreSnapshot> = runCatching {
        val parsed = decodeSnapshot(raw)
        val mergedIdentities = (current.identities + parsed.identities).distinctBy { it.destinationAddress }
        val safeIdentities = mergedIdentities.ifEmpty { current.identities }
        ReticulumStoreSnapshot(
            identities = safeIdentities,
            activeIdentityId = current.activeIdentityId.takeIf { id -> safeIdentities.any { it.id == id } }
                ?: safeIdentities.firstOrNull()?.id.orEmpty(),
            contacts = (current.contacts + parsed.contacts).distinctBy { it.address },
            propagationNodes = (current.propagationNodes + parsed.propagationNodes)
                .distinctBy { it.address }
                .sortedBy { it.priority }
                .mapIndexed { idx, n -> n.copy(priority = idx) },
            autoFailoverPropagation = current.autoFailoverPropagation,
            threads = (current.threads + parsed.threads).distinctBy { it.id },
            callHistory = (current.callHistory + parsed.callHistory).distinctBy { it.id }.sortedByDescending { it.timestampMs },
            bookmarks = (current.bookmarks + parsed.bookmarks).distinctBy { it.address },
            savedPages = (current.savedPages + parsed.savedPages).distinctBy { it.id },
            trustPins = (current.trustPins + parsed.trustPins).distinctBy { it.nodeAddress },
            nomadHistory = (parsed.nomadHistory + current.nomadHistory).distinct().take(100),
            nomadDownloads = (current.nomadDownloads + parsed.nomadDownloads).distinctBy { it.id },
            rrcHubs = (current.rrcHubs + parsed.rrcHubs).distinctBy { it.id },
            partyLineRooms = (current.partyLineRooms + parsed.partyLineRooms).distinctBy { it.id },
            radioStations = (current.radioStations + parsed.radioStations).distinctBy { it.id },
            bbsServers = (current.bbsServers + parsed.bbsServers).distinctBy { it.id },
            announces = (parsed.announces + current.announces).distinctBy { "${it.address}:${it.aspect}" }.take(200),
            announcePolicy = current.announcePolicy,
            autoAnnounceOnConnect = current.autoAnnounceOnConnect,
            blockedAddresses = (current.blockedAddresses + parsed.blockedAddresses).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct(),
        )
    }

    private fun encodeSnapshot(s: ReticulumStoreSnapshot, includePrivateKeys: Boolean): String {
        val root = JSONObject()
        root.put("format", "rc.reticulum.v1")
        root.put("activeIdentityId", s.activeIdentityId)

        root.put("identities", JSONArray().apply {
            s.identities.forEach { id ->
                put(JSONObject().apply {
                    put("id", id.id)
                    put("displayName", id.displayName)
                    put("destinationAddress", id.destinationAddress)
                    put("publicKeyB64", id.publicKeyB64)
                    if (includePrivateKeys) put("encryptedPrivateKey", id.encryptedPrivateKey)
                    put("algorithm", id.algorithm)
                    put("lockEnabled", id.lockEnabled)
                    put("lockBiometric", id.lockBiometric)
                    id.lockPinHash?.let { put("lockPinHash", it) }
                    id.lockPinSalt?.let { put("lockPinSalt", it) }
                    put("createdAtMs", id.createdAtMs)
                })
            }
        })

        root.put("contacts", JSONArray().apply {
            s.contacts.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id); put("name", c.name); put("address", c.address)
                    put("notes", c.notes); put("publicKeyB64", c.publicKeyB64); put("pinned", c.pinned)
                })
            }
        })

        root.put("autoFailoverPropagation", s.autoFailoverPropagation)
        root.put("propagationNodes", JSONArray().apply {
            s.propagationNodes.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id); put("name", p.name); put("address", p.address); put("active", p.active)
                    put("priority", p.priority); put("enabled", p.enabled); put("stampCost", p.stampCost)
                    put("perTransferLimitKb", p.perTransferLimitKb); put("perSyncLimitKb", p.perSyncLimitKb)
                    put("nodeState", p.nodeState)
                    p.lastSyncMs?.let { put("lastSyncMs", it) }
                    p.version?.let { put("version", it) }
                    p.syncStratum?.let { put("syncStratum", it) }
                    p.utilPressure?.let { put("utilPressure", it.toDouble()) }
                })
            }
        })

        root.put("threads", JSONArray().apply {
            s.threads.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id)
                    put("ownerIdentityId", t.ownerIdentityId)
                    put("peerName", t.peerName)
                    put("peerAddress", t.peerAddress)
                    put("deliveryMethod", t.deliveryMethod.name)
                    put("updatedAtMs", t.updatedAtMs)
                    put("messages", JSONArray().apply {
                        t.messages.forEach { m ->
                            put(JSONObject().apply {
                                put("id", m.id); put("threadId", m.threadId)
                                put("senderAddress", m.senderAddress); put("title", m.title); put("body", m.body)
                                put("outgoing", m.outgoing); put("deliveryMethod", m.deliveryMethod.name)
                                put("timestampMs", m.timestampMs)
                                m.editedAtMs?.let { put("editedAtMs", it) }
                                put("status", m.status)
                                if (m.wireHashHex.isNotEmpty()) put("wireHashHex", m.wireHashHex)
                                if (m.reactions.isNotEmpty()) {
                                    put("reactions", JSONObject().apply {
                                        m.reactions.forEach { (emoji, count) -> put(emoji, count) }
                                    })
                                }
                                put("attachments", JSONArray().apply {
                                    m.attachments.forEach { a ->
                                        put(JSONObject().apply {
                                            put("id", a.id); put("kind", a.kind); put("name", a.fileName)
                                            put("size", a.sizeBytes); put("uri", a.uriString)
                                        })
                                    }
                                })
                            })
                        }
                    })
                })
            }
        })

        root.put("callHistory", JSONArray().apply {
            s.callHistory.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id); put("ownerIdentityId", c.ownerIdentityId)
                    put("peerName", c.peerName); put("peerAddress", c.peerAddress)
                    put("direction", c.direction.name); put("voiceProfile", c.voiceProfile.name)
                    put("durationSec", c.durationSec); put("timestampMs", c.timestampMs)
                })
            }
        })

        root.put("bookmarks", JSONArray().apply {
            s.bookmarks.forEach { b ->
                put(JSONObject().put("id", b.id).put("title", b.title).put("address", b.address))
            }
        })
        root.put("savedPages", encodeSavedPages(s.savedPages))
        root.put("nomadDownloads", encodeSavedPages(s.nomadDownloads))
        root.put("trustPins", JSONArray().apply {
            s.trustPins.forEach { p ->
                put(JSONObject().put("nodeAddress", p.nodeAddress).put("fp", p.publicKeyFingerprint).put("ts", p.pinnedAtMs))
            }
        })
        root.put("nomadHistory", JSONArray().apply { s.nomadHistory.forEach { put(it) } })

        root.put("rrcHubs", JSONArray().apply {
            s.rrcHubs.forEach { h ->
                put(JSONObject().apply {
                    put("id", h.id); put("name", h.name); put("address", h.address); put("hosted", h.hostedLocally)
                    put("rooms", JSONArray().apply {
                        h.rooms.forEach { r ->
                            put(JSONObject().apply {
                                put("id", r.id); put("name", normalizeRoomName(r.name)); put("topic", r.topic); put("joined", r.joined)
                                put("participants", JSONArray().apply { r.participants.forEach { put(it) } })
                                put("messages", JSONArray().apply {
                                    r.messages.forEach { m ->
                                        put(JSONObject().apply {
                                            put("id", m.id); put("author", m.author); put("text", m.text)
                                            put("ts", m.timestampMs); put("isAction", m.isAction)
                                            m.editedAtMs?.let { put("editedAtMs", it) }
                                        })
                                    }
                                })
                            })
                        }
                    })
                })
            }
        })

        root.put("partyLineRooms", JSONArray().apply {
            s.partyLineRooms.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("name", r.name); put("description", r.description)
                    put("hostAddress", r.hostAddress); put("hosted", r.hostedLocally)
                    put("profile", r.profile.name)
                    r.lastAnnouncedAtMs?.let { put("lastAnnouncedAtMs", it) }
                    put("allowListOnly", r.allowListOnly)
                    put("allowedAddresses", JSONArray().apply { r.allowedAddresses.forEach { put(it) } })
                    put("participants", JSONArray().apply { r.participants.forEach { put(it) } })
                })
            }
        })

        root.put("radioStations", JSONArray().apply {
            s.radioStations.forEach { st ->
                put(JSONObject().apply {
                    put("id", st.id); put("name", st.name); put("description", st.description)
                    put("sourceType", st.sourceType.name); put("sourceUriOrUrl", st.sourceUriOrUrl)
                    put("bitrateKbps", st.bitrateKbps); put("bufferMs", st.bufferMs)
                    put("favorite", st.favorite); put("hosted", st.hostedLocally)
                    put("maxListeners", st.maxListeners); put("activeListeners", st.activeListeners)
                    put("shuffle", st.shuffle)
                    put("queueUris", JSONArray().apply { st.queueUris.forEach { put(it) } })
                })
            }
        })

        root.put("bbsServers", JSONArray().apply {
            s.bbsServers.forEach { srv ->
                put(JSONObject().apply {
                    put("id", srv.id); put("name", srv.name); put("address", srv.address)
                    put("hosted", srv.hostedLocally); put("displayName", srv.displayName)
                    put("adminEnabled", srv.adminEnabled)
                    put("boards", JSONArray().apply {
                        srv.boards.forEach { b ->
                            put(JSONObject().apply {
                                put("id", b.id); put("name", b.name); put("description", b.description)
                                put("posts", JSONArray().apply {
                                    b.posts.forEach { p ->
                                        put(JSONObject().apply {
                                            put("id", p.id); put("boardId", p.boardId); put("title", p.title)
                                            put("author", p.author); put("body", p.body); put("pinned", p.pinned)
                                            put("ts", p.timestampMs)
                                            p.editedAtMs?.let { put("editedAtMs", it) }
                                            put("replies", JSONArray().apply {
                                                p.replies.forEach { rp ->
                                                    put(JSONObject().apply {
                                                        put("id", rp.id); put("author", rp.author); put("body", rp.body)
                                                        put("ts", rp.timestampMs)
                                                        rp.editedAtMs?.let { put("editedAtMs", it) }
                                                    })
                                                }
                                            })
                                        })
                                    }
                                })
                            })
                        }
                    })
                })
            }
        })

        root.put("announces", JSONArray().apply {
            s.announces.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id); put("name", a.name); put("address", a.address)
                    put("aspect", a.aspect); put("hops", a.hops); put("ts", a.lastSeenMs)
                    put("fp", a.publicKeyFingerprint)
                    put("ratchet", a.hasRatchet)
                    a.stampCost?.let { put("stampCost", it) }
                    if (a.transportId.isNotBlank()) put("via", a.transportId)
                })
            }
        })
        root.put("announcePolicy", s.announcePolicy.name)
        root.put("autoAnnounceOnConnect", s.autoAnnounceOnConnect)
        root.put("blockedAddresses", JSONArray().apply {
            s.blockedAddresses.forEach { put(it) }
        })
        return root.toString()
    }

    private fun encodeSavedPages(pages: List<NomadSavedPage>): JSONArray = JSONArray().apply {
        pages.forEach { p ->
            put(JSONObject().put("id", p.id).put("title", p.title).put("address", p.address).put("mu", p.micronSource).put("ts", p.savedAtMs))
        }
    }

    private fun nonBlankId(raw: String): String = raw.trim().ifBlank { UUID.randomUUID().toString() }

    private fun decodeSavedPages(arr: JSONArray?): List<NomadSavedPage> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            NomadSavedPage(
                id = nonBlankId(o.optString("id")),
                title = o.optString("title"),
                address = o.optString("address"),
                micronSource = o.optString("mu"),
                savedAtMs = o.optLong("ts"),
            )
        }
    }

    private fun decodeSnapshot(raw: String): ReticulumStoreSnapshot {
        val root = JSONObject(raw)
        val identities = root.optJSONArray("identities").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val dest = o.optString("destinationAddress")
                if (dest.isBlank()) return@mapNotNull null
                RnsIdentity(
                    id = nonBlankId(o.optString("id")),
                    displayName = o.optString("displayName", "Identity"),
                    destinationAddress = dest,
                    publicKeyB64 = o.optString("publicKeyB64"),
                    encryptedPrivateKey = o.optString("encryptedPrivateKey"),
                    algorithm = o.optString("algorithm", "EC"),
                    lockEnabled = o.optBoolean("lockEnabled", false),
                    lockBiometric = o.optBoolean("lockBiometric", true),
                    lockPinHash = o.optString("lockPinHash").takeIf { it.isNotBlank() },
                    lockPinSalt = o.optString("lockPinSalt").takeIf { it.isNotBlank() },
                    createdAtMs = o.optLong("createdAtMs"),
                )
            }
        }
        val contacts = root.optJSONArray("contacts").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val addr = o.optString("address").trim()
                if (addr.isBlank()) return@mapNotNull null
                RnsContact(
                    id = nonBlankId(o.optString("id")),
                    name = o.optString("name"),
                    address = addr,
                    notes = o.optString("notes"),
                    publicKeyB64 = o.optString("publicKeyB64"),
                    pinned = o.optBoolean("pinned", false),
                )
            }
        }
        val propNodes = root.optJSONArray("propagationNodes").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val addr = o.optString("address").trim()
                if (addr.isBlank()) return@mapNotNull null
                PropagationNode(
                    id = nonBlankId(o.optString("id")),
                    name = o.optString("name"),
                    address = addr,
                    active = o.optBoolean("active"),
                    priority = o.optInt("priority", i),
                    enabled = o.optBoolean("enabled", true),
                    stampCost = o.optInt("stampCost", 0),
                    perTransferLimitKb = o.optInt("perTransferLimitKb", 256),
                    perSyncLimitKb = o.optInt("perSyncLimitKb", 1024),
                    nodeState = o.optBoolean("nodeState", true),
                    lastSyncMs = if (o.has("lastSyncMs")) o.optLong("lastSyncMs") else null,
                    version = o.optString("version").takeIf { it.isNotBlank() },
                    syncStratum = if (o.has("syncStratum")) o.optInt("syncStratum") else null,
                    utilPressure = if (o.has("utilPressure")) o.optDouble("utilPressure").toFloat() else null,
                )
            }
        }
        val threads = root.optJSONArray("threads").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val threadId = nonBlankId(o.optString("id"))
                val msgs = o.optJSONArray("messages").let { ma ->
                    if (ma == null) emptyList() else (0 until ma.length()).mapNotNull { j ->
                        val m = ma.optJSONObject(j) ?: return@mapNotNull null
                        val atts = m.optJSONArray("attachments").let { aa ->
                            if (aa == null) emptyList() else (0 until aa.length()).mapNotNull { aIdx ->
                                val ao = aa.optJSONObject(aIdx) ?: return@mapNotNull null
                                ChatAttachmentMeta(
                                    id = nonBlankId(ao.optString("id")),
                                    kind = ao.optString("kind", "file"),
                                    fileName = ao.optString("name", "attachment.bin"),
                                    sizeBytes = ao.optLong("size", 0L),
                                    uriString = ao.optString("uri", ""),
                                )
                            }
                        }
                        val reactionsMap = m.optJSONObject("reactions")?.let { ro ->
                            val out = linkedMapOf<String, Int>()
                            val keys = ro.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                val v = ro.optInt(k, 0)
                                if (k.isNotBlank() && v > 0) out[k] = v
                            }
                            out
                        }.orEmpty()
                        ChatMessage(
                            id = nonBlankId(m.optString("id")),
                            threadId = m.optString("threadId").ifBlank { threadId },
                            senderAddress = m.optString("senderAddress"),
                            title = m.optString("title", ""),
                            body = m.optString("body"),
                            outgoing = m.optBoolean("outgoing"),
                            deliveryMethod = runCatching { LxmfDeliveryMethod.valueOf(m.optString("deliveryMethod")) }.getOrDefault(LxmfDeliveryMethod.DIRECT),
                            timestampMs = m.optLong("timestampMs"),
                            editedAtMs = if (m.has("editedAtMs")) m.optLong("editedAtMs") else null,
                            status = m.optString("status", "Sent"),
                            attachments = atts,
                            wireHashHex = m.optString("wireHashHex", ""),
                            reactions = reactionsMap,
                        )
                    }
                }
                ChatThread(
                    id = threadId,
                    ownerIdentityId = o.optString("ownerIdentityId"),
                    peerName = o.optString("peerName"),
                    peerAddress = o.optString("peerAddress"),
                    deliveryMethod = runCatching { LxmfDeliveryMethod.valueOf(o.optString("deliveryMethod")) }.getOrDefault(LxmfDeliveryMethod.DIRECT),
                    updatedAtMs = o.optLong("updatedAtMs"),
                    messages = msgs,
                )
            }
        }
        val calls = root.optJSONArray("callHistory").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                CallRecord(
                    id = nonBlankId(o.optString("id")),
                    ownerIdentityId = o.optString("ownerIdentityId"),
                    peerName = o.optString("peerName"),
                    peerAddress = o.optString("peerAddress"),
                    direction = runCatching { CallDirection.valueOf(o.optString("direction")) }.getOrDefault(CallDirection.OUTGOING),
                    voiceProfile = runCatching { LxstVoiceProfile.valueOf(o.optString("voiceProfile")) }.getOrDefault(LxstVoiceProfile.OPUS_VOICE),
                    durationSec = o.optInt("durationSec"),
                    timestampMs = o.optLong("timestampMs"),
                )
            }
        }
        val bookmarks = root.optJSONArray("bookmarks").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                NomadBookmark(nonBlankId(o.optString("id")), o.optString("title"), o.optString("address"))
            }
        }
        val trustPins = root.optJSONArray("trustPins").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                NomadTrustPin(o.optString("nodeAddress"), o.optString("fp"), o.optLong("ts"))
            }
        }
        val history = root.optJSONArray("nomadHistory").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        }
        val rrcHubs = root.optJSONArray("rrcHubs").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val h = arr.optJSONObject(i) ?: return@mapNotNull null
                val rooms = h.optJSONArray("rooms").let { ra ->
                    if (ra == null) emptyList() else (0 until ra.length()).mapNotNull { j ->
                        val r = ra.optJSONObject(j) ?: return@mapNotNull null
                        val parts = r.optJSONArray("participants").let { pa ->
                            if (pa == null) emptyList() else (0 until pa.length()).map { pa.optString(it) }
                        }
                        val msgs = r.optJSONArray("messages").let { ma ->
                            if (ma == null) emptyList() else (0 until ma.length()).mapNotNull { k ->
                                val m = ma.optJSONObject(k) ?: return@mapNotNull null
                                RrcMessage(
                                    id = nonBlankId(m.optString("id")),
                                    author = m.optString("author"),
                                    text = m.optString("text"),
                                    timestampMs = m.optLong("ts"),
                                    isAction = m.optBoolean("isAction", false),
                                    editedAtMs = if (m.has("editedAtMs")) m.optLong("editedAtMs") else null,
                                )
                            }
                        }
                        RrcRoom(nonBlankId(r.optString("id")), normalizeRoomName(r.optString("name")), r.optString("topic"), r.optBoolean("joined", true), parts, msgs)
                    }
                }
                RrcHub(nonBlankId(h.optString("id")), h.optString("name"), h.optString("address"), h.optBoolean("hosted"), rooms)
            }
        }
        val partyLines = root.optJSONArray("partyLineRooms").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val parts = o.optJSONArray("participants").let { pa ->
                    if (pa == null) emptyList() else (0 until pa.length()).map { pa.optString(it) }
                }
                val allowed = o.optJSONArray("allowedAddresses").let { aa ->
                    if (aa == null) emptyList() else (0 until aa.length()).map { aa.optString(it) }
                }
                PartyLineRoom(
                    id = nonBlankId(o.optString("id")),
                    name = o.optString("name"),
                    description = o.optString("description"),
                    hostAddress = o.optString("hostAddress"),
                    hostedLocally = o.optBoolean("hosted"),
                    profile = runCatching { LxstVoiceProfile.valueOf(o.optString("profile")) }.getOrDefault(LxstVoiceProfile.OPUS_VOICE),
                    participants = parts,
                    lastAnnouncedAtMs = if (o.has("lastAnnouncedAtMs")) o.optLong("lastAnnouncedAtMs") else null,
                    allowListOnly = o.optBoolean("allowListOnly", false),
                    allowedAddresses = allowed,
                )
            }
        }
        val stations = root.optJSONArray("radioStations").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val queue = o.optJSONArray("queueUris").let { qa ->
                    if (qa == null) emptyList() else (0 until qa.length()).map { qa.optString(it) }
                }
                RadioStation(
                    id = nonBlankId(o.optString("id")),
                    name = o.optString("name"),
                    description = o.optString("description"),
                    sourceType = runCatching { RadioSourceType.valueOf(o.optString("sourceType")) }.getOrDefault(RadioSourceType.STREAM_URL),
                    sourceUriOrUrl = o.optString("sourceUriOrUrl"),
                    bitrateKbps = o.optInt("bitrateKbps", 28),
                    bufferMs = o.optInt("bufferMs", 3000),
                    favorite = o.optBoolean("favorite"),
                    hostedLocally = o.optBoolean("hosted"),
                    maxListeners = o.optInt("maxListeners", 5),
                    activeListeners = o.optInt("activeListeners", 0),
                    shuffle = o.optBoolean("shuffle", false),
                    queueUris = queue,
                )
            }
        }
        val bbs = root.optJSONArray("bbsServers").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val srv = arr.optJSONObject(i) ?: return@mapNotNull null
                val boards = srv.optJSONArray("boards").let { ba ->
                    if (ba == null) emptyList() else (0 until ba.length()).mapNotNull { j ->
                        val b = ba.optJSONObject(j) ?: return@mapNotNull null
                        val boardId = nonBlankId(b.optString("id"))
                        val posts = b.optJSONArray("posts").let { pa ->
                            if (pa == null) emptyList() else (0 until pa.length()).mapNotNull { k ->
                                val p = pa.optJSONObject(k) ?: return@mapNotNull null
                                val replies = p.optJSONArray("replies").let { ra ->
                                    if (ra == null) emptyList() else (0 until ra.length()).mapNotNull { rIdx ->
                                        val rp = ra.optJSONObject(rIdx) ?: return@mapNotNull null
                                        BbsReply(
                                            id = nonBlankId(rp.optString("id")),
                                            author = rp.optString("author"),
                                            body = rp.optString("body"),
                                            timestampMs = rp.optLong("ts"),
                                            editedAtMs = if (rp.has("editedAtMs")) rp.optLong("editedAtMs") else null,
                                        )
                                    }
                                }
                                BbsPost(
                                    id = nonBlankId(p.optString("id")),
                                    boardId = p.optString("boardId").ifBlank { boardId },
                                    title = p.optString("title"),
                                    author = p.optString("author"),
                                    body = p.optString("body"),
                                    pinned = p.optBoolean("pinned"),
                                    timestampMs = p.optLong("ts"),
                                    editedAtMs = if (p.has("editedAtMs")) p.optLong("editedAtMs") else null,
                                    replies = replies,
                                )
                            }
                        }
                        BbsBoard(boardId, b.optString("name"), b.optString("description"), posts)
                    }
                }
                BbsServer(
                    id = nonBlankId(srv.optString("id")),
                    name = srv.optString("name"),
                    address = srv.optString("address"),
                    hostedLocally = srv.optBoolean("hosted"),
                    displayName = srv.optString("displayName", ""),
                    adminEnabled = srv.optBoolean("adminEnabled", false),
                    boards = boards,
                )
            }
        }
        val announces = root.optJSONArray("announces").let { arr ->
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                AnnounceEntry(
                    id = nonBlankId(o.optString("id")),
                    name = o.optString("name"),
                    address = o.optString("address"),
                    aspect = o.optString("aspect"),
                    hops = o.optInt("hops", 1),
                    lastSeenMs = o.optLong("ts"),
                    publicKeyFingerprint = o.optString("fp"),
                    hasRatchet = o.optBoolean("ratchet", false),
                    stampCost = if (o.has("stampCost")) o.optInt("stampCost") else null,
                    transportId = o.optString("via"),
                )
            }
        }

        return ReticulumStoreSnapshot(
            identities = identities,
            activeIdentityId = root.optString("activeIdentityId"),
            contacts = contacts,
            propagationNodes = propNodes,
            threads = threads,
            callHistory = calls,
            bookmarks = bookmarks,
            savedPages = decodeSavedPages(root.optJSONArray("savedPages")),
            trustPins = trustPins,
            nomadHistory = history,
            nomadDownloads = decodeSavedPages(root.optJSONArray("nomadDownloads")),
            rrcHubs = rrcHubs,
            partyLineRooms = partyLines,
            radioStations = stations,
            bbsServers = bbs,
            announces = announces,
            autoFailoverPropagation = root.optBoolean("autoFailoverPropagation", true),
            announcePolicy = root.optString("announcePolicy").let { rawPolicy ->
                AnnouncePolicy.entries.firstOrNull { it.name == rawPolicy } ?: AnnouncePolicy.CONSERVATIVE_1H
            },
            autoAnnounceOnConnect = root.optBoolean("autoAnnounceOnConnect", false),
            blockedAddresses = root.optJSONArray("blockedAddresses")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> arr.optString(i).trim().lowercase().takeIf { it.isNotEmpty() } }.distinct()
            } ?: emptyList(),
        )
    }
}

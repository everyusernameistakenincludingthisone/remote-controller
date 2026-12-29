package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.reticulum.data.ReticulumRepository
import com.example.reticulum.data.ReticulumStoreSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `backup import generates non blank unique ids and skips blank addresses`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = ReticulumRepository(context)
    val backupJson = """
      {
        "contacts": [
          {"name": "Alice", "address": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"},
          {"name": "Bob", "address": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"},
          {"name": "Invalid", "address": "   "}
        ],
        "propagationNodes": [
          {"name": "Node1", "address": "11111111111111111111111111111111"},
          {"name": "Empty", "address": ""}
        ],
        "rrcHubs": [
          {"name": "HubA", "address": "cccccccccccccccccccccccccccccccc", "rooms": [{"name": "general"}]}
        ],
        "radioStations": [
          {"name": "StationA"},
          {"name": "StationB"}
        ]
      }
    """.trimIndent()
    val result = repo.importBackupJson(backupJson, ReticulumStoreSnapshot())
    assertTrue("Expected import success", result.isSuccess)
    val snap = result.getOrThrow()
    assertEquals(2, snap.contacts.size)
    assertTrue(snap.contacts.all { it.id.isNotBlank() })
    assertEquals(2, snap.contacts.map { it.id }.toSet().size)
    assertEquals(1, snap.propagationNodes.size)
    assertTrue(snap.propagationNodes.first().id.isNotBlank())
    assertEquals(1, snap.rrcHubs.size)
    assertTrue(snap.rrcHubs.first().id.isNotBlank())
    assertTrue(snap.rrcHubs.first().rooms.first().id.isNotBlank())
    assertEquals(2, snap.radioStations.size)
    assertEquals(2, snap.radioStations.map { it.id }.toSet().size)
  }

  @Test
  fun `app security manager hashPin and verifyPin work with fast hex`() {
    val (hashHex, saltB64) = com.example.security.AppSecurityManager.hashPin("482910")
    assertEquals(64, hashHex.length)
    assertTrue(hashHex.all { it in '0'..'9' || it in 'a'..'f' })
    assertTrue(com.example.security.AppSecurityManager.verifyPin("482910", hashHex, saltB64))
    assertTrue(!com.example.security.AppSecurityManager.verifyPin("000000", hashHex, saltB64))
  }

  @Test
  fun `reticulum repository persists and merges etiquette settings and blocked addresses`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = ReticulumRepository(context)
    val base = repo.load().copy(
      announcePolicy = com.example.reticulum.protocol.AnnouncePolicy.MANUAL_ONLY,
      autoAnnounceOnConnect = true,
      blockedAddresses = listOf("deadbeef000000000000000000000001"),
    )
    repo.save(base)
    val reloaded = repo.load()
    assertEquals(com.example.reticulum.protocol.AnnouncePolicy.MANUAL_ONLY, reloaded.announcePolicy)
    assertTrue(reloaded.autoAnnounceOnConnect)
    assertEquals(listOf("deadbeef000000000000000000000001"), reloaded.blockedAddresses)

    val incomingJson = """
      {
        "announcePolicy": "BALANCED_15M",
        "autoAnnounceOnConnect": false,
        "blockedAddresses": ["DEADBEEF000000000000000000000001", "cafebabe000000000000000000000002", "   "]
      }
    """.trimIndent()
    val merged = repo.importBackupJson(incomingJson, reloaded).getOrThrow()
    // Keep current user's policy/auto-connect preferences, merge normalized block-lists
    assertEquals(com.example.reticulum.protocol.AnnouncePolicy.MANUAL_ONLY, merged.announcePolicy)
    assertTrue(merged.autoAnnounceOnConnect)
    assertEquals(
      listOf("deadbeef000000000000000000000001", "cafebabe000000000000000000000002"),
      merged.blockedAddresses,
    )
  }
}


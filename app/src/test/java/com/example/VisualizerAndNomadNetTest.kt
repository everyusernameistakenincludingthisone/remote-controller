package com.example

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.AnnounceEntry
import com.example.reticulum.data.PropagationNode
import com.example.reticulum.data.ReticulumModule
import com.example.reticulum.data.ReticulumRepository
import com.example.reticulum.protocol.MicronParser
import com.example.reticulum.protocol.MsgPackCodec
import com.example.reticulum.protocol.RnsSharedInstanceClient
import com.example.reticulum.ui.NetworkMapScreen
import com.example.reticulum.ui.NomadNetScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VisualizerAndNomadNetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var scope: CoroutineScope
    private lateinit var manager: ReticulumManager
    private val messages = mutableListOf<String>()

    private val nodeA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val nodeB = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    private val nodeC = "cccccccccccccccccccccccccccccccc"
    private val relay1 = "11111111111111111111111111111111"
    private val relay2 = "22222222222222222222222222222222"
    private val propHash = "99999999999999999999999999999999"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        messages.clear()
        // Start each test with a clean persisted repository snapshot
        ReticulumRepository(context).save(com.example.reticulum.data.ReticulumStoreSnapshot())
        manager = ReticulumManager(context, scope) { messages += it }
    }

    @After
    fun tearDown() {
        manager.release()
        scope.cancel()
    }

    // ==================== MicronParser URI & Link Resolution ====================

    @Test
    fun `normalizeUri handles bare hex uppercase scheme slash and local`() {
        assertEquals("$nodeA:/page/index.mu", MicronParser.normalizeUri(nodeA))
        assertEquals("$nodeA:/page/index.mu", MicronParser.normalizeUri(nodeA.uppercase()))
        assertEquals("$nodeA:/page/index.mu", MicronParser.normalizeUri("nomadnetwork://$nodeA"))
        assertEquals("$nodeA:/page/index.mu", MicronParser.normalizeUri("$nodeA:/"))
        assertEquals("$nodeA:/page/index.mu", MicronParser.normalizeUri("$nodeA:"))
        assertEquals("$nodeA:/page/about.mu", MicronParser.normalizeUri("$nodeA/page/about.mu"))
        assertEquals("$nodeA:/page/about.mu", MicronParser.normalizeUri("nomadnetwork://${nodeA.uppercase()}:/page/about.mu"))
        assertEquals("local://welcome.mu", MicronParser.normalizeUri("local://welcome.mu"))
        assertEquals("", MicronParser.normalizeUri("   "))
    }

    @Test
    fun `resolveUri resolves relative NomadNet links against active node hash`() {
        val base = "$nodeA:/page/index.mu"
        assertEquals("$nodeA:/page/about.mu", MicronParser.resolveUri(base, ":/page/about.mu"))
        assertEquals("$nodeA:/page/docs.mu", MicronParser.resolveUri(base, "/page/docs.mu"))
        assertEquals("$nodeA:/page/faq.mu", MicronParser.resolveUri(base, "faq.mu"))
        assertEquals("$nodeA:/page/sub.mu", MicronParser.resolveUri(base, "./sub.mu"))
        assertEquals("$nodeA:/file/manual.pdf", MicronParser.resolveUri(base, ":/file/manual.pdf"))
        assertEquals("$nodeB:/page/index.mu", MicronParser.resolveUri(base, nodeB))
        assertEquals("local://welcome.mu", MicronParser.resolveUri(base, "local://welcome.mu"))
    }

    @Test
    fun `extractRelativePath returns default index for bare node hash`() {
        assertEquals("/page/index.mu", MicronParser.extractRelativePath(nodeA))
        assertEquals("/page/index.mu", MicronParser.extractRelativePath("$nodeA:"))
        assertEquals("/page/index.mu", MicronParser.extractRelativePath("$nodeA:/"))
        assertEquals("/file/guide.pdf", MicronParser.extractRelativePath("$nodeA:/file/guide.pdf"))
        assertTrue(MicronParser.isFileDownloadUri("$nodeA:/file/guide.pdf"))
        assertFalse(MicronParser.isFileDownloadUri(nodeA))
    }

    // ==================== NomadNet Response Decoder & Manager ====================

    @Test
    fun `decodeNomadResponseText supports MsgPack list map string and rejects binary NUL`() {
        val listPayload = MsgPackCodec.encode(listOf(0, "> Hello Mesh".toByteArray(Charsets.UTF_8)))
        assertEquals("> Hello Mesh", ReticulumManager.decodeNomadResponseText(listPayload))

        val mapPayload = MsgPackCodec.encode(mapOf("page" to ">> Welcome"))
        assertEquals(">> Welcome", ReticulumManager.decodeNomadResponseText(mapPayload))

        val plainBytes = "> Plain Micron Page".toByteArray(Charsets.UTF_8)
        assertEquals("> Plain Micron Page", ReticulumManager.decodeNomadResponseText(plainBytes))

        val binaryGarbage = byteArrayOf(0xFF.toByte(), 0x00, 0x12, 0x00, 0x7F)
        assertNull(ReticulumManager.decodeNomadResponseText(binaryGarbage))
        assertNull(ReticulumManager.decodeNomadResponseText(ByteArray(0)))
    }

    @Test
    fun `openNomadNode creates dedicated tab normalizes bare hash reuses existing tab and caps at 12`() {
        manager.openNomadNode("Weather Node", nodeA)
        assertEquals(ReticulumModule.NOMADNET, manager.activeModule.value)
        val firstTab = manager.nomadTabs.value.firstOrNull { it.id == manager.activeNomadTabId.value }
        assertNotNull(firstTab)
        assertEquals("$nodeA:/page/index.mu", firstTab!!.address)
        assertEquals("Weather Node", firstTab.title)
        assertEquals(2, manager.nomadTabs.value.size)

        // Opening the same node again switches instead of duplicating
        manager.openNomadNode("Weather Node", nodeA.uppercase())
        assertEquals(2, manager.nomadTabs.value.size)
        assertEquals(firstTab.id, manager.activeNomadTabId.value)

        // Relative link resolves against the open tab's hash
        manager.openNomadLink(firstTab.address, ":/page/forecast.mu")
        val updated = manager.nomadTabs.value.first { it.id == firstTab.id }
        assertEquals("$nodeA:/page/forecast.mu", updated.address)

        // Opening many distinct nodes enforces the 12-tab cap
        for (i in 1..15) {
            val h = i.toString(16).padStart(32, '0')
            manager.openNomadNode("Node $i", h)
        }
        assertEquals(12, manager.nomadTabs.value.size)
    }

    @Test
    fun `openNomadAddress caps historyBack at 50 and detects case-insensitive trust pin mismatch`() {
        val pageAddr = "$nodeA:/page/index.mu"
        manager.openNomadAddress(pageAddr, micronContent = "> Original")
        manager.trustPinNomadPage(pageAddr, "> Original")
        // Re-opening same address with modified content using uppercase hex triggers warning
        manager.openNomadAddress("${nodeA.uppercase()}:/page/index.mu", micronContent = "> Tampered")
        assertNotNull(manager.nomadKeyWarning.value)

        // Navigate 60 distinct local pages to confirm historyBack stays bounded
        for (i in 1..60) {
            manager.openNomadAddress("local://page_$i.mu", micronContent = "> Page $i")
        }
        val activeTab = manager.nomadTabs.value.first { it.id == manager.activeNomadTabId.value }
        assertEquals(50, activeTab.historyBack.size)
    }

    // ==================== Network Visualizer Graph Clustering ====================

    @Test
    fun `buildMeshGraph clusters HEADER_2 relays same-identity services and propagation fallback`() {
        val repo = ReticulumRepository(context)
        val snap = repo.load().copy(
            propagationNodes = listOf(
                PropagationNode(name = "MainPN", address = propHash, active = true, enabled = true),
            ),
            announces = listOf(
                // Forwarded by relay1 (not itself announced -> materialized stub hub)
                AnnounceEntry(name = "Alice Chat", address = nodeA, aspect = "lxmf.delivery", hops = 2, transportId = relay1),
                // Same identity fingerprint as Alice Chat -> groups under Alice Chat
                AnnounceEntry(name = "Alice Site", address = nodeB, aspect = "nomadnetwork.node", hops = 2, publicKeyFingerprint = "fp1234567890"),
                AnnounceEntry(name = "Alice Call", address = nodeC, aspect = "lxst.telephony", hops = 3, publicKeyFingerprint = "fp1234567890"),
                // 2-hop node without transportId or shared fp -> falls back to active propagation node
                AnnounceEntry(name = "Far Peer", address = "dddddddddddddddddddddddddddddddd", aspect = "lxmf.delivery", hops = 3),
            ),
        )
        repo.save(snap)
        val m = ReticulumManager(context, scope) {}
        try {
            val (nodes, links) = m.buildMeshGraph()
            assertTrue(nodes.first().isSelf)
            val relayNode = nodes.firstOrNull { it.address == relay1 }
            assertNotNull("Expected HEADER_2 relay stub hub to be materialized", relayNode)
            assertTrue(relayNode!!.isHub)
            assertEquals(1, relayNode.clusterSize)
            assertEquals(relay1, nodes.first { it.address == nodeA }.parentAddress)

            // Same fingerprint: nomadnetwork.node (nodeB, hops 2) beats lxst.telephony (nodeC, hops 3)
            assertEquals(nodeB, nodes.first { it.address == nodeC }.parentAddress)
            assertEquals(1, nodes.first { it.address == nodeB }.clusterSize)

            // 2+ hop fallback to active propagation node
            assertEquals(propHash, nodes.first { it.address == "dddddddddddddddddddddddddddddddd" }.parentAddress)

            // No duplicate links
            assertEquals(links.size, links.map { it.fromAddress.lowercase() to it.toAddress.lowercase() }.toSet().size)
        } finally {
            m.release()
        }
    }

    @Test
    fun `buildMeshGraph breaks circular transportId chains safely back to self`() {
        val repo = ReticulumRepository(context)
        val snap = repo.load().copy(
            announces = listOf(
                AnnounceEntry(name = "Loop1", address = relay1, aspect = "lxmf.propagation", hops = 1, transportId = relay2),
                AnnounceEntry(name = "Loop2", address = relay2, aspect = "lxmf.propagation", hops = 1, transportId = relay1),
            ),
        )
        repo.save(snap)
        val m = ReticulumManager(context, scope) {}
        try {
            val (nodes, links) = m.buildMeshGraph()
            val selfAddr = m.activeIdentity.destinationAddress
            assertEquals(selfAddr, nodes.first { it.address == relay1 }.parentAddress)
            assertEquals(selfAddr, nodes.first { it.address == relay2 }.parentAddress)
            assertEquals(2, links.size)
        } finally {
            m.release()
        }
    }

    @Test
    fun `repository persists and restores announce transportId`() {
        val repo = ReticulumRepository(context)
        val snap = repo.load().copy(
            announces = listOf(
                AnnounceEntry(name = "Relayed Node", address = nodeA, aspect = "nomadnetwork.node", hops = 2, transportId = relay1),
            ),
        )
        repo.save(snap)
        val reloaded = repo.load()
        assertEquals(relay1, reloaded.announces.first().transportId)
    }

    // ==================== Compose UI Smoke & Interaction Tests ====================

    @Test
    fun `NetworkMapScreen renders clusters toggle legend and tabs`() {
        composeRule.setContent {
            MaterialTheme {
                NetworkMapScreen(
                    manager = manager,
                    connStatus = RnsSharedInstanceClient.Status.Disconnected,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("map_layout_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("map_legend_bar").assertIsDisplayed()

        // Toggle Clusters -> Hop Rings
        composeRule.onNodeWithTag("map_layout_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Hop Rings").assertIsDisplayed()

        // Toggle Legend off and back on
        composeRule.onNodeWithTag("map_legend_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("map_legend_bar").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("map_legend_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("map_legend_bar").assertIsDisplayed()

        // Switch to Links & Paths and Live Events tabs
        composeRule.onNodeWithText("Links & Paths").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Live Events").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `NomadNetScreen renders welcome page opens More menu find bar and navigates bare hash`() {
        composeRule.setContent {
            MaterialTheme {
                NomadNetScreen(
                    manager = manager,
                    onMessage = { messages += it },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Welcome to NomadNet").assertIsDisplayed()

        // Open More menu and confirm friendly labeled items are shown
        composeRule.onNodeWithTag("nomad_more_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Saved Offline Pages").assertIsDisplayed()
        composeRule.onNodeWithText("Saved Site Keys").assertIsDisplayed()
        composeRule.onNodeWithText("Create / Edit Page").assertIsDisplayed()
        composeRule.onNodeWithText("History").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Browsing History").assertIsDisplayed()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitForIdle()

        // Open and close Find bar
        composeRule.onNodeWithTag("nomad_find_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nomad_find_input").assertIsDisplayed()
        composeRule.onNodeWithTag("nomad_find_close_button").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("nomad_find_input").fetchSemanticsNodes().isEmpty())

        // Enter a bare 32-hex address and press Go -> normalizes to <hash>:/page/index.mu
        composeRule.onNodeWithTag("nomad_address_input").performTextClearance()
        composeRule.onNodeWithTag("nomad_address_input").performTextInput(nodeA)
        composeRule.onNodeWithTag("nomad_go_button").performClick()
        composeRule.waitForIdle()
        val activeTab = manager.nomadTabs.value.first { it.id == manager.activeNomadTabId.value }
        assertEquals("$nodeA:/page/index.mu", activeTab.address)
    }
}

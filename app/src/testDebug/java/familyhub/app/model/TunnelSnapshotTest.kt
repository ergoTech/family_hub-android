package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.FakeTunnelSample
import familyhub.hubkit.models.TunnelScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hub's snapshot on disk after an upload: neither the profile nor anything else of the tunnel is in it. */
class TunnelSnapshotTest {
    private val rig = SnapshotRig()

    @After
    fun tearDown() = rig.close()

    @Test
    fun theSnapshotHoldsNothingOfTheTunnel() {
        val fake = FakeHub(stepUpFresh = true).apply { offerTunnel(FakeTunnelSample.Empty) }
        val (model, hub) = rig.firstLaunch(fake)
        val card = TunnelModel.of(hub, TunnelScope.Family)
        runBlocking { card.load() }
        card.upload(FakeHub.GOOD_TUNNEL_CONF)
        assertEquals("vpn.example.net", card.state?.profile?.endpointHost)
        // Something else changed, which writes the snapshot anew, after the upload.
        hub.keep { it.withAccount(it.account!!.copy(name = "Renamed")) }
        runBlocking { model.snapshotSettled() }

        val written = rig.plaintext("per_alice")
        assertTrue("written after the upload", written.contains("Renamed"))
        val conf = FakeHub.GOOD_TUNNEL_CONF.lines().filter { '=' in it }.map { it.substringAfter('=').trim() }
        for (part in conf + listOf("PrivateKey", "vpn.example.net", "xTIBA5rb", "10.66.0.2", "tunnel")) {
            assertFalse(part, written.contains(part))
        }
    }
}

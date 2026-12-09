package com.syncnada.app

import com.syncnada.app.protocol.VolumeConsentMode
import com.syncnada.app.relay.RelayTopologyManager
import com.syncnada.app.session.RemoteVolumeDecision
import com.syncnada.app.session.VolumeConsentManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeConsentAndRelayTest {

    @Test
    fun volumeConsentEnforcesModesRevocationAndHostChangeReset() {
        val mgr = VolumeConsentManager()

        // Default is NONE -> rejected
        val r0 = mgr.evaluateRemoteVolumeCommand("s1", "host1", 0.5f, 0.8f)
        assertTrue(r0 is RemoteVolumeDecision.Rejected)

        // Lower-only allows lower, rejects raise
        mgr.setConsent("s1", "host1", VolumeConsentMode.LOWER_ONLY, 1.0f)
        val r1 = mgr.evaluateRemoteVolumeCommand("s1", "host1", 0.4f, 0.8f)
        assertTrue(r1 is RemoteVolumeDecision.Apply)
        assertEquals(0.4f, (r1 as RemoteVolumeDecision.Apply).clampedVolume, 0.001f)
        assertTrue(mgr.remoteControlActiveIndicator)

        val r2 = mgr.evaluateRemoteVolumeCommand("s1", "host1", 0.9f, 0.4f)
        assertTrue(r2 is RemoteVolumeDecision.Rejected)

        // Lower-and-raise clamps to participant's maxPermittedVolume
        mgr.setConsent("s1", "host1", VolumeConsentMode.LOWER_AND_RAISE, 0.65f)
        val r3 = mgr.evaluateRemoteVolumeCommand("s1", "host1", 0.95f, 0.4f)
        assertTrue(r3 is RemoteVolumeDecision.Apply)
        assertEquals(0.65f, (r3 as RemoteVolumeDecision.Apply).clampedVolume, 0.001f)

        // Host handoff clears previous host's consent
        mgr.onHostChanged("host2")
        val r4 = mgr.evaluateRemoteVolumeCommand("s1", "host2", 0.5f, 0.5f)
        assertTrue(r4 is RemoteVolumeDecision.Rejected)
        assertFalse(mgr.remoteControlActiveIndicator)
    }

    @Test
    fun relayTopologyEnforcesDepthChildLimitsAndReassignsOnDisconnect() {
        val topo = RelayTopologyManager(maxChildrenPerRelay = 2, maxRelayDepth = 2)
        topo.registerRoot("root", "Primary", "ws://192.168.1.1:8765")

        val rA = topo.attachDevice("relayA", "Relay A", "root", relayCapable = true, "ws://192.168.1.2:8775", 4.0)
        val rB = topo.attachDevice("relayB", "Relay B", "root", relayCapable = true, "ws://192.168.1.3:8775", 5.0)
        assertNotNull(rA)
        assertNotNull(rB)

        // Root now has 2/2 children; third device attaches under relayA (depth 2)
        val p1 = topo.attachDevice("p1", "Phone 1", "root", relayCapable = false, null, 6.0)
        assertNotNull(p1)
        assertEquals("relayA", p1!!.parentDeviceId)
        assertEquals(2, p1.depth)
        assertEquals(10.0, p1.accumulatedUncertaintyMs, 0.01)

        // Depth 2 slots: relayA (2) and relayB (2) can hold p1, p2, p3, p4
        val p2 = topo.attachDevice("p2", "Phone 2", null, relayCapable = false, null, 3.0)
        val p3 = topo.attachDevice("p3", "Phone 3", null, relayCapable = false, null, 3.0)
        val p4 = topo.attachDevice("p4", "Phone 4", null, relayCapable = false, null, 3.0)
        assertNotNull(p2)
        assertNotNull(p3)
        assertNotNull(p4)
        // Now root (2/2), relayA (2/2), relayB (2/2) are all full -> p5 cannot attach
        val overflow = topo.attachDevice("p5", "Phone 5", null, relayCapable = false, null, 3.0)
        assertNull(overflow)

        // Disconnect relayA -> p1 and p2 are reassigned to relayB or returned cleanly
        val reassignments = topo.handleRelayDisconnect("relayA")
        assertTrue(reassignments.isNotEmpty())
    }
}

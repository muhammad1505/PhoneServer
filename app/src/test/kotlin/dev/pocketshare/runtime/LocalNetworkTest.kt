package dev.pocketshare.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkTest {
    @Test
    fun prefersApInterfaceOverWifiWhenHotspotIsActive() {
        val candidates =
            listOf(
                LocalIpv4("wlan0", "192.168.1.24"),
                LocalIpv4("ap0", "192.168.43.1"),
            )
        assertEquals("192.168.43.1", pickLocalIpv4(candidates, preferHotspot = true))
    }

    @Test
    fun prefersSecondaryWlanOverWlan0WhenHotspotIsActive() {
        val candidates =
            listOf(
                LocalIpv4("wlan0", "192.168.1.24"),
                LocalIpv4("wlan1", "192.168.43.1"),
            )
        assertEquals("192.168.43.1", pickLocalIpv4(candidates, preferHotspot = true))
    }

    @Test
    fun fallsBackToWlan0WhenItIsTheOnlyInterface() {
        val candidates = listOf(LocalIpv4("wlan0", "192.168.43.1"))
        assertEquals("192.168.43.1", pickLocalIpv4(candidates, preferHotspot = true))
    }

    @Test
    fun prefersHotspotInterfacePrefixes() {
        val candidates =
            listOf(
                LocalIpv4("wlan0", "192.168.1.24"),
                LocalIpv4("swlan0", "192.168.49.1"),
            )
        assertEquals("192.168.49.1", pickLocalIpv4(candidates, preferHotspot = true))
        assertEquals("192.168.49.1", pickLocalIpv4(candidates, preferHotspot = false))
    }

    @Test
    fun prefersHotspotSubnetWhenOneInterfaceHasTwoAddresses() {
        val candidates =
            listOf(
                LocalIpv4("wlan0", "192.168.1.24"),
                LocalIpv4("wlan0", "192.168.43.1"),
            )
        assertEquals("192.168.43.1", pickLocalIpv4(candidates, preferHotspot = true))
    }

    @Test
    fun recognizesHotspotInterfaceNames() {
        assertTrue(LocalNetwork.isHotspotInterface("ap0"))
        assertTrue(LocalNetwork.isHotspotInterface("swlan0"))
        assertTrue(LocalNetwork.isHotspotInterface("softap0"))
        assertTrue(LocalNetwork.isHotspotInterface("wlan1"))
        assertFalse(LocalNetwork.isHotspotInterface("wlan0"))
        assertFalse(LocalNetwork.isHotspotInterface("eth0"))
    }

    @Test
    fun returnsNullForNoCandidates() {
        assertNull(pickLocalIpv4(emptyList(), preferHotspot = true))
    }
}

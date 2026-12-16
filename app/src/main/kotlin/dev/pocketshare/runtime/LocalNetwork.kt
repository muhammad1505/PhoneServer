package dev.pocketshare.runtime

import java.net.Inet4Address
import java.net.NetworkInterface

/** One reachable IPv4 address on a local network interface. */
data class LocalIpv4(
    val interfaceName: String,
    val address: String,
)

/**
 * Finds the IPv4 address that other devices on the same Wi-Fi network or hotspot can reach.
 * Cellular interfaces are ignored because carriers do not route inbound connections to them.
 */
object LocalNetwork {
    private val ignoredPrefixes = listOf("rmnet", "ccmni", "pdp", "tun", "ppp", "p2p", "dummy", "sit", "lo")

    fun addresses(): List<LocalIpv4> =
        runCatching {
            NetworkInterface
                .getNetworkInterfaces()
                ?.toList()
                .orEmpty()
                .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
                .filterNot { iface -> ignoredPrefixes.any { iface.name.startsWith(it, ignoreCase = true) } }
                .flatMap { iface ->
                    iface.inetAddresses.toList().mapNotNull { address ->
                        if (address !is Inet4Address) return@mapNotNull null
                        if (address.isLoopbackAddress || address.isLinkLocalAddress || !address.isSiteLocalAddress) {
                            return@mapNotNull null
                        }
                        address.hostAddress?.let { host -> LocalIpv4(iface.name, host) }
                    }
                }
        }.getOrNull().orEmpty()

    /**
     * Returns the best local address. When [preferHotspot] is true, hotspot interfaces such as
     * `ap0`, `swlan0` and `wlan1` win over a regular `wlan0` Wi-Fi connection.
     */
    fun ipv4Address(preferHotspot: Boolean = false): String? = pickLocalIpv4(addresses(), preferHotspot)

    /** Returns an address on a hotspot/AP interface, or null when the hotspot uses plain wlan0. */
    fun hotspotIpv4Address(): String? =
        pickLocalIpv4(
            addresses().filter { candidate -> isHotspotInterface(candidate.interfaceName) },
            preferHotspot = true,
        )

    fun isHotspotInterface(interfaceName: String): Boolean = hotspotInterfaceRank(interfaceName.lowercase()) >= 0
}

private fun hotspotInterfaceRank(lowerName: String): Int =
    when {
        lowerName.startsWith("ap") -> 0
        lowerName.startsWith("swlan") -> 1
        lowerName.startsWith("softap") -> 2
        lowerName.contains("hotspot") -> 3
        lowerName.startsWith("wlan") && wlanInterfaceIndex(lowerName) > 0 -> 4
        else -> -1
    }

private fun wlanInterfaceIndex(lowerName: String): Int = lowerName.removePrefix("wlan").takeWhile { it.isDigit() }.toIntOrNull() ?: 0

internal fun pickLocalIpv4(
    candidates: List<LocalIpv4>,
    preferHotspot: Boolean,
): String? {
    val sorted =
        candidates.sortedWith(
            compareBy(
                { candidate -> interfacePriority(candidate.interfaceName, preferHotspot) },
                { candidate -> addressPriority(candidate.address) },
                { candidate -> candidate.interfaceName },
                { candidate -> candidate.address },
            ),
        )
    return sorted.firstOrNull()?.address
}

private fun interfacePriority(
    interfaceName: String,
    preferHotspot: Boolean,
): Int {
    val lower = interfaceName.lowercase()
    if (preferHotspot) {
        val hotspotRank = hotspotInterfaceRank(lower)
        if (hotspotRank >= 0) return hotspotRank
    }
    val general = PREFERRED_PREFIXES.indexOfFirst { lower.startsWith(it) }
    return HOTSPOT_RANK_OFFSET + if (general >= 0) general else PREFERRED_PREFIXES.size
}

private fun addressPriority(address: String): Int =
    when {
        address.startsWith("192.168.43.") -> 0
        address.startsWith("192.168.") -> 1
        else -> 2
    }

private val PREFERRED_PREFIXES = listOf("ap", "swlan", "softap", "wlan", "eth", "wifi", "bridge")
private const val HOTSPOT_RANK_OFFSET = 10

package dev.pocketshare.runtime

import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Finds the IPv4 address that other devices on the same Wi-Fi network or hotspot can reach.
 * Cellular interfaces are ignored because carriers do not route inbound connections to them.
 */
object LocalNetwork {
    private val preferredPrefixes = listOf("wlan", "ap", "swlan", "eth", "wifi")
    private val ignoredPrefixes = listOf("rmnet", "ccmni", "pdp", "tun", "ppp", "p2p", "dummy", "sit")

    fun ipv4Address(): String? =
        runCatching {
            NetworkInterface
                .getNetworkInterfaces()
                ?.toList()
                .orEmpty()
                .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
                .filterNot { iface -> ignoredPrefixes.any { iface.name.startsWith(it) } }
                .flatMap { iface -> iface.inetAddresses.toList().map { address -> iface.name to address } }
                .filter { (_, address) ->
                    address is Inet4Address &&
                        !address.isLoopbackAddress &&
                        !address.isLinkLocalAddress &&
                        address.isSiteLocalAddress
                }.sortedBy { (name, _) -> priority(name) }
                .firstOrNull()
                ?.second
                ?.hostAddress
        }.getOrNull()

    private fun priority(interfaceName: String): Int =
        preferredPrefixes
            .indexOfFirst { interfaceName.startsWith(it) }
            .let { index -> if (index >= 0) index else preferredPrefixes.size }
}

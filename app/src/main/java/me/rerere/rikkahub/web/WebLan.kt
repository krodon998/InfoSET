package me.rerere.rikkahub.web

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

internal data class WebLink(val name: String, val address: InetAddress)

/** A candidate, not a claim that the peer can reach the phone. Never advertise a VPN or mobile IP. */
internal fun webLanUrls(links: List<WebLink>, port: Int, localOnly: Boolean): List<String> {
    if (localOnly || port !in 1..65535) return emptyList()
    val priority = listOf("softap", "br_ap", "swlan", "sap", "ap", "wlan", "wifi", "rndis", "usb", "eth")
    return links.mapNotNull { (name, address) ->
        if (address !is Inet4Address || !address.isSiteLocalAddress) return@mapNotNull null
        val rank = priority.indexOfFirst { name.startsWith(it, ignoreCase = true) }
        if (rank < 0) return@mapNotNull null
        rank to "http://${address.hostAddress}:$port/"
    }.sortedBy { it.first }.map { it.second }.distinct()
}

internal fun readWebLinks(): List<WebLink> = runCatching {
    NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap { link ->
        runCatching {
            if (!link.isUp || link.isLoopback || link.isPointToPoint) emptyList()
            else link.inetAddresses.toList().map { WebLink(link.name, it) }
        }.getOrDefault(emptyList())
    }
}.getOrDefault(emptyList())

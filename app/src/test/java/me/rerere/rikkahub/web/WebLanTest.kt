package me.rerere.rikkahub.web

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebLanTest {
    private fun link(name: String, ip: String) = WebLink(name, InetAddress.getByName(ip))

    @Test fun hotspotWithActiveVpn() {
        val links = listOf(link("tun0", "10.8.0.1"), link("rmnet_data0", "10.1.1.1"),
            link("ap0", "10.12.13.100"), link("lo", "127.0.0.1"))
        assertEquals(listOf("http://10.12.13.100:8080/"), webLanUrls(links, 8080, false))
    }

    @Test fun prioritizesHotspotAndDeduplicates() {
        val links = listOf(link("wlan0", "192.168.0.2"), link("softap0", "172.17.0.3"),
            link("wlan1", "172.17.0.3"), link("eth0", "203.0.113.1"), link("wlan0", "::1"))
        assertEquals(listOf("http://172.17.0.3:9091/", "http://192.168.0.2:9091/"),
            webLanUrls(links, 9091, false))
    }

    @Test fun localOrUnavailableNeverSuggestsLoopback() {
        assertTrue(webLanUrls(listOf(link("wlan0", "192.168.0.2")), 8080, true).isEmpty())
        assertTrue(webLanUrls(emptyList(), 8080, false).isEmpty())
    }
}

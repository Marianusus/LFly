package org.sonora.android.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.sonora.android.cast.CastStreamServer.OwnAddress
import java.net.InetAddress

/** The link given to the Chromecast must carry an address it can reach. */
class CastAddressTest {
    private fun at(address: String) = InetAddress.getByName(address)
    private fun own(name: String, address: String, prefix: Int) = OwnAddress(name, at(address), prefix)
    private fun towards(device: String?, vararg own: OwnAddress) =
        CastStreamServer.addressTowards(device?.let(::at), own.toList())?.hostAddress

    private val wifi = own("wlan0", "192.168.1.20", 24)
    private val vpn = own("tun0", "10.111.222.1", 32)
    private val carrier = own("rmnet_data2", "10.44.3.9", 30)

    @Test
    fun `with a VPN on it is the Wi-Fi's address, not the VPN's`() {
        assertEquals("192.168.1.20", towards("192.168.1.55", vpn, wifi, carrier))
        assertEquals("192.168.1.20", towards(null, vpn, carrier, wifi))
    }

    @Test
    fun `on the phone's own hotspot it is the hotspot's, not the carrier's`() {
        assertEquals("192.168.43.1", towards("192.168.43.77", carrier, own("swlan0", "192.168.43.1", 24)))
        assertEquals("192.168.43.1", towards(null, carrier, own("ap_br_wlan2", "192.168.43.1", 24)))
    }

    @Test
    fun `with two local networks it is the one the Chromecast is on`() {
        val hotspot = own("wlan1", "192.168.43.1", 24)
        assertEquals("192.168.43.1", towards("192.168.43.77", wifi, hotspot))
        assertEquals("192.168.1.20", towards("192.168.1.55", hotspot, wifi))
        // 172.20.16.0/20 ends at 172.20.31.255.
        val office = own("wlan0", "172.20.16.4", 20)
        assertEquals("172.20.16.4", towards("172.20.31.200", hotspot, office))
        assertEquals("192.168.43.1", towards("172.20.32.1", hotspot, office))
    }

    @Test
    fun `a Chromecast known only by an IPv6 address still gets an IPv4 link`() {
        assertEquals("192.168.1.20", towards("fe80::1", own("wlan0", "fe80::2", 64), vpn, wifi))
    }

    @Test
    fun `without a local network there is no link`() {
        assertNull(towards("192.168.1.55", own("wlan0", "fe80::2", 64)))
        assertNull(towards(null))
    }
}

package org.schabi.newpipe.player.cast

import java.net.Inet6Address
import java.net.InetAddress
import org.fcast.sender_sdk.DeviceInfo
import org.fcast.sender_sdk.ProtocolType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FCastDeviceTest {
    @Test
    fun `control connection cannot race a link-local IPv6 media route`() {
        val scoped = InetAddress.getByName("fe80::2").toFCastAddress()
        val ipv4 = InetAddress.getByName("192.0.2.2").toFCastAddress()
        val ipv6 = InetAddress.getByName("fd00::2").toFCastAddress()
        val identity = mapOf("fp" to "receiver-certificate-fingerprint", "version" to "4")
        val receiver = DeviceInfo(
            "Receiver",
            ProtocolType.F_CAST,
            listOf(scoped, ipv4, ipv6),
            46899u.toUShort(),
            identity
        )

        val eligible = receiver.withMediaRoutes()

        assertEquals(listOf(ipv4, ipv6), eligible.addresses)
        assertEquals(identity, eligible.txtRecords)
        assertEquals(receiver.port, eligible.port)
        assertEquals(receiver.name, eligible.name)
        assertEquals(listOf(scoped, ipv4, ipv6), receiver.addresses)
        assertEquals(listOf(ipv6), receiver.copy(addresses = listOf(ipv6)).withMediaRoutes().addresses)
        assertTrue(receiver.copy(addresses = listOf(scoped)).withMediaRoutes().addresses.isEmpty())
    }

    @Test
    fun `receiver links have the padding expected by the installed sender SDK`() {
        assertEquals("fcast://r/Zg==", normalizeFCastReceiverLink(" fcast://r/Zg "))
        assertEquals("fcast://r/Zg==", normalizeFCastReceiverLink("fcast://r/Zg=="))
        assertEquals("fcast://r/Zm9v", normalizeFCastReceiverLink("fcast://r/Zm9v"))
        assertEquals("fcast://other/Zg", normalizeFCastReceiverLink("fcast://other/Zg"))
    }

    @Test
    fun `IPv4 octets survive signed byte conversion`() {
        val bytes = byteArrayOf(192.toByte(), 168.toByte(), 254.toByte(), 255.toByte())
        val address = InetAddress.getByAddress(bytes)

        assertArrayEquals(bytes, address.toFCastAddress().toInetAddress().address)
    }

    @Test
    fun `link local IPv6 keeps its interface scope`() {
        val bytes = ByteArray(16).apply {
            this[0] = 0xfe.toByte()
            this[1] = 0x80.toByte()
            this[15] = 1
        }
        val address = Inet6Address.getByAddress(null, bytes, 7)

        val restored = address.toFCastAddress().toInetAddress() as Inet6Address

        assertArrayEquals(bytes, restored.address)
        assertEquals(7, restored.scopeId)
    }

    @Test
    fun `resolved device keeps addresses and TXT identity after discovery updates`() {
        val addresses = mutableListOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 2)).toFCastAddress())
        val records = mutableMapOf("fp" to "receiver-certificate-fingerprint", "version" to "4")
        val info = DeviceInfo("Living room", ProtocolType.F_CAST, addresses, 46899u.toUShort(), records)
        val device = FCastDevice(info)

        addresses.clear()
        records["fp"] = "different-fingerprint"
        info.name = "Changed"
        info.port = 1u.toUShort()

        assertEquals("Living room", device.name)
        assertEquals("10.0.0.2", device.host)
        assertEquals(46899, device.port)
        assertEquals(1, device.info.addresses.size)
        assertEquals("receiver-certificate-fingerprint", device.info.txtRecords["fp"])
        assertEquals("4", device.info.txtRecords["version"])
    }
}

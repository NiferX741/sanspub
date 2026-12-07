package fr.niferx.sanspub

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class PacketTest {
    @Test
    fun ipv4RoundTripAndChecksum() {
        val src = InetAddress.getByName("10.0.0.8")
        val dst = InetAddress.getByName("10.7.0.2")
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val packet = IpPackets.buildUdp(src, dst, 53000, 53, payload)
        assertTrue(IpPackets.checksumsValid(packet))
        val parsed = IpPackets.parseUdp(packet)!!
        assertEquals(53000, parsed.srcPort)
        assertEquals(53, parsed.dstPort)
        assertEquals(dst, parsed.dst)
        assertArrayEquals(payload, parsed.payload)
        val response = IpPackets.respondUdp(parsed, byteArrayOf(9, 9))
        assertTrue(IpPackets.checksumsValid(response))
        val back = IpPackets.parseUdp(response)!!
        assertEquals(53, back.srcPort)
        assertEquals(53000, back.dstPort)
        assertEquals(dst, back.src)
        assertEquals(src, back.dst)
        assertArrayEquals(byteArrayOf(9, 9), back.payload)
        packet[28] = (packet[28].toInt() xor 0xFF).toByte()
        assertFalse(IpPackets.checksumsValid(packet))
    }

    @Test
    fun ipv6RoundTrip() {
        val src = InetAddress.getByName("2001:db8::8")
        val dst = InetAddress.getByName("fd00:ad:b10c::2")
        val payload = byteArrayOf(9, 8, 7)
        val packet = IpPackets.buildUdp(src, dst, 1200, 53, payload)
        assertTrue(IpPackets.checksumsValid(packet))
        val parsed = IpPackets.parseUdp(packet)!!
        assertEquals(payload.size, parsed.payload.size)
        assertArrayEquals(payload, parsed.payload)
        val response = IpPackets.respondUdp(parsed, byteArrayOf(1))
        assertTrue(IpPackets.checksumsValid(response))
        val back = IpPackets.parseUdp(response)!!
        assertEquals(dst, back.src)
        assertEquals(src, back.dst)
        assertEquals(53, back.srcPort)
    }

    @Test
    fun tcpSynGetsAReset() {
        val raw = ByteArray(40)
        raw[0] = 0x45.toByte()
        put16(raw, 2, 40)
        raw[8] = 64.toByte()
        raw[9] = 6.toByte()
        raw[12] = 1.toByte()
        raw[13] = 2.toByte()
        raw[14] = 3.toByte()
        raw[15] = 4.toByte()
        raw[16] = 8.toByte()
        raw[17] = 8.toByte()
        raw[18] = 8.toByte()
        raw[19] = 8.toByte()
        put16(raw, 10, foldChecksum(sumWords(raw, 20)))
        put16(raw, 20, 40000)
        put16(raw, 22, 853)
        put32(raw, 24, 1000)
        raw[32] = 0x50.toByte()
        raw[33] = 0x02.toByte()
        val reset = IpPackets.tcpReset(raw)
        assertNotNull(reset)
        assertTrue(IpPackets.checksumsValid(reset!!))
        assertEquals(853, u16(reset, 20))
        assertEquals(40000, u16(reset, 22))
        assertEquals(0x14, reset[33].toInt() and 0xFF)
        assertEquals(1001L, u32(reset, 28))
        assertEquals(8.toByte(), reset[12])
        assertEquals(1.toByte(), reset[16])
    }

    @Test
    fun udpIsNotATcpReset() {
        val packet = IpPackets.buildUdp(
            InetAddress.getByName("10.0.0.2"),
            InetAddress.getByName("1.1.1.1"),
            1,
            53,
            byteArrayOf(0, 0),
        )
        assertNull(IpPackets.tcpReset(packet))
    }
}

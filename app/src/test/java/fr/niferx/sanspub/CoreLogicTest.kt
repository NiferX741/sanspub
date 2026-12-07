package fr.niferx.sanspub

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {
    @Test
    fun blocksSubdomainsButNotLookalikes() {
        val filter = DomainFilter(setOf("doubleclick.net", "ad.xiaomi.com"))
        assertTrue(filter.isBlocked("doubleclick.net"))
        assertTrue(filter.isBlocked("ads.doubleclick.net"))
        assertTrue(filter.isBlocked("a.b.doubleclick.net"))
        assertFalse(filter.isBlocked("notdoubleclick.net"))
        assertFalse(filter.isBlocked("doubleclick.net.evil.com"))
        assertTrue(filter.isBlocked("api.ad.xiaomi.com"))
        assertFalse(filter.isBlocked("account.xiaomi.com"))
    }

    @Test
    fun allowListWinsOverBlockList() {
        val filter = DomainFilter(setOf("gstatic.com", "connectivitycheck.gstatic.com", "doubleclick.net"))
        assertFalse(filter.isBlocked("connectivitycheck.gstatic.com"))
        assertFalse(filter.isBlocked("fonts.gstatic.com"))
        assertTrue(filter.isBlocked("ads.doubleclick.net"))
    }

    @Test
    fun localNamesAreNeverBlocked() {
        val filter = DomainFilter(setOf("home", "printer.local"))
        assertFalse(filter.isBlocked("printer.local"))
        assertFalse(filter.isBlocked("nas.home"))
        assertFalse(filter.isBlocked("localhost"))
    }

    @Test
    fun criticalParentsAreRejected() {
        assertTrue(Policy.blocksCritical("com"))
        assertTrue(Policy.blocksCritical("google.com"))
        assertTrue(Policy.blocksCritical("xiaomi.com"))
        assertTrue(Policy.blocksCritical("gstatic.com"))
        assertFalse(Policy.blocksCritical("ad.xiaomi.com"))
        assertFalse(Policy.blocksCritical("doubleclick.net"))
        assertFalse(Policy.blocksCritical("adservice.google.com"))
        assertFalse(Policy.blocksCritical("ads.google.com"))
    }

    @Test
    fun parserReadsHostsAndPlainDomains() {
        assertEquals("doubleclick.net", BlocklistParser.parseLine("0.0.0.0 doubleclick.net"))
        assertEquals("doubleclick.net", BlocklistParser.parseLine("doubleclick.net"))
        assertEquals("ads.example.com", BlocklistParser.parseLine("127.0.0.1 ads.example.com # pub"))
        assertEquals(null, BlocklistParser.parseLine("# commentaire"))
        assertEquals(null, BlocklistParser.parseLine("0.0.0.0 localhost"))
        assertEquals(null, BlocklistParser.parseLine("0.0.0.0 google.com"))
        assertEquals(null, BlocklistParser.parseLine("0.0.0.0 com"))
        assertEquals(null, BlocklistParser.parseLine(""))
    }

    @Test
    fun blockedQueryReturnsNullAddress() {
        val gate = DnsGate { DomainFilter(setOf("doubleclick.net")) }
        val query = dnsQuery("ads.doubleclick.net", DnsMessage.TYPE_A, 0x1234)
        val decision = gate.decide(query) as Decision.Reply
        val reply = decision.payload
        assertEquals(0x1234, DnsMessage.id(reply))
        assertEquals(1, u16(reply, 2) ushr 15)
        assertEquals(1, u16(reply, 6))
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), reply.copyOfRange(reply.size - 4, reply.size))
        assertEquals("ads.doubleclick.net", DnsMessage.question(reply)?.name)
    }

    @Test
    fun blockedIpv6QueryReturnsZeros() {
        val gate = DnsGate { DomainFilter(setOf("doubleclick.net")) }
        val query = dnsQuery("doubleclick.net", DnsMessage.TYPE_AAAA, 7)
        val reply = (gate.decide(query) as Decision.Reply).payload
        assertEquals(1, u16(reply, 6))
        assertArrayEquals(ByteArray(16), reply.copyOfRange(reply.size - 16, reply.size))
    }

    @Test
    fun otherTypesGetAnEmptyAnswer() {
        val gate = DnsGate { DomainFilter(setOf("doubleclick.net")) }
        val reply = (gate.decide(dnsQuery("doubleclick.net", 16, 9)) as Decision.Reply).payload
        assertEquals(0, u16(reply, 6))
        assertEquals(1, u16(reply, 2) ushr 15)
    }

    @Test
    fun allowedQueryIsForwarded() {
        val gate = DnsGate { DomainFilter(setOf("doubleclick.net")) }
        val query = dnsQuery("example.com", DnsMessage.TYPE_A, 3)
        assertTrue(gate.decide(query) is Decision.Forward)
    }

    @Test
    fun compressedNameIsRead() {
        // Le nom de la question est un pointeur vers « example.com » écrit plus loin.
        val packet = ByteArray(18 + 13)
        put16(packet, 0, 1)
        put16(packet, 2, 0x0100)
        put16(packet, 4, 1)
        packet[12] = 0xC0.toByte()
        packet[13] = 18.toByte()
        put16(packet, 14, DnsMessage.TYPE_A)
        put16(packet, 16, 1)
        var offset = 18
        packet[offset++] = 7.toByte()
        "example".toByteArray().copyInto(packet, offset)
        offset += 7
        packet[offset++] = 3.toByte()
        "com".toByteArray().copyInto(packet, offset)
        offset += 3
        packet[offset] = 0.toByte()
        val question = DnsMessage.question(packet)
        assertEquals("example.com", question?.name)
        assertEquals(DnsMessage.TYPE_A, question?.type)
    }

    private fun dnsQuery(name: String, type: Int, id: Int): ByteArray {
        val labels = name.split('.')
        val size = 12 + labels.sumOf { it.length + 1 } + 1 + 4
        val out = ByteArray(size)
        put16(out, 0, id)
        put16(out, 2, 0x0100)
        put16(out, 4, 1)
        var offset = 12
        for (label in labels) {
            out[offset] = label.length.toByte()
            label.toByteArray().copyInto(out, offset + 1)
            offset += label.length + 1
        }
        out[offset] = 0.toByte()
        put16(out, offset + 1, type)
        put16(out, offset + 3, 1)
        return out
    }
}

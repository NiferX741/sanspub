package fr.niferx.sanspub

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

internal data class UdpPacket(
    val src: InetAddress,
    val dst: InetAddress,
    val srcPort: Int,
    val dstPort: Int,
    val payload: ByteArray,
)

internal object IpPackets {
    private const val PROTO_TCP = 6
    private const val PROTO_UDP = 17
    private val ipId = AtomicInteger(1)

    fun parseUdp(raw: ByteArray, length: Int = raw.size): UdpPacket? {
        if (length < 1) return null
        return when ((raw[0].toInt() ushr 4) and 0xF) {
            4 -> parseUdp4(raw, length)
            6 -> parseUdp6(raw, length)
            else -> null
        }
    }

    fun buildUdp(
        src: InetAddress,
        dst: InetAddress,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
    ): ByteArray {
        val source = src.address
        val destination = dst.address
        require(source.size == destination.size) { "familles IP différentes" }
        return if (source.size == 4) {
            build4(source, destination, srcPort, dstPort, payload)
        } else {
            build6(source, destination, srcPort, dstPort, payload)
        }
    }

    fun respondUdp(request: UdpPacket, payload: ByteArray): ByteArray =
        buildUdp(request.dst, request.src, request.dstPort, request.srcPort, payload)

    fun tcpReset(raw: ByteArray, length: Int = raw.size): ByteArray? {
        if (length < 1) return null
        return when ((raw[0].toInt() ushr 4) and 0xF) {
            4 -> tcpReset4(raw, length)
            6 -> tcpReset6(raw, length)
            else -> null
        }
    }

    fun checksumsValid(packet: ByteArray): Boolean {
        if (packet.isEmpty()) return false
        return when ((packet[0].toInt() ushr 4) and 0xF) {
            4 -> {
                val headerLength = (packet[0].toInt() and 0xF) * 4
                if (headerLength < 20 || packet.size < headerLength) return false
                if (!ipv4HeaderOk(packet, headerLength)) return false
                val protocol = packet[9].toInt() and 0xFF
                if (protocol != PROTO_UDP && protocol != PROTO_TCP) return true
                transportOk(packet, 4, headerLength, protocol)
            }
            6 -> {
                if (packet.size < 40) return false
                val protocol = packet[6].toInt() and 0xFF
                if (protocol != PROTO_UDP && protocol != PROTO_TCP) return true
                transportOk(packet, 6, 40, protocol)
            }
            else -> false
        }
    }

    private fun parseUdp4(raw: ByteArray, length: Int): UdpPacket? {
        if (length < 28) return null
        val headerLength = (raw[0].toInt() and 0xF) * 4
        if (headerLength < 20 || length < headerLength + 8) return null
        if (u16(raw, 6) and 0x3FFF != 0) return null
        if ((raw[9].toInt() and 0xFF) != PROTO_UDP) return null
        val total = u16(raw, 2)
        if (total < headerLength + 8 || total > length) return null
        val udpLength = u16(raw, headerLength + 4)
        if (udpLength < 8 || headerLength + udpLength > total) return null
        return UdpPacket(
            src = InetAddress.getByAddress(raw.copyOfRange(12, 16)),
            dst = InetAddress.getByAddress(raw.copyOfRange(16, 20)),
            srcPort = u16(raw, headerLength),
            dstPort = u16(raw, headerLength + 2),
            payload = raw.copyOfRange(headerLength + 8, headerLength + udpLength),
        )
    }

    private fun parseUdp6(raw: ByteArray, length: Int): UdpPacket? {
        if (length < 48) return null
        if ((raw[6].toInt() and 0xFF) != PROTO_UDP) return null
        val payloadLength = u16(raw, 4)
        if (payloadLength < 8 || 40 + payloadLength > length) return null
        val udpLength = u16(raw, 44)
        if (udpLength < 8 || udpLength > payloadLength) return null
        return UdpPacket(
            src = InetAddress.getByAddress(raw.copyOfRange(8, 24)),
            dst = InetAddress.getByAddress(raw.copyOfRange(24, 40)),
            srcPort = u16(raw, 40),
            dstPort = u16(raw, 42),
            payload = raw.copyOfRange(48, 40 + udpLength),
        )
    }

    private fun build4(
        src: ByteArray,
        dst: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
    ): ByteArray {
        val udpLength = 8 + payload.size
        val packet = ByteArray(20 + udpLength)
        packet[0] = 0x45.toByte()
        put16(packet, 2, packet.size)
        put16(packet, 4, ipId.getAndIncrement() and 0xFFFF)
        packet[6] = 0x40.toByte()
        packet[8] = 64.toByte()
        packet[9] = PROTO_UDP.toByte()
        src.copyInto(packet, 12)
        dst.copyInto(packet, 16)
        put16(packet, 10, foldChecksum(sumWords(packet, 20)))
        put16(packet, 20, srcPort)
        put16(packet, 22, dstPort)
        put16(packet, 24, udpLength)
        payload.copyInto(packet, 28)
        val checksum = transportChecksum(
            sumWords(packet.copyOfRange(20, packet.size), udpLength, pseudoSum(src, dst, PROTO_UDP, udpLength)),
        )
        put16(packet, 26, checksum)
        return packet
    }

    private fun build6(
        src: ByteArray,
        dst: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
    ): ByteArray {
        val udpLength = 8 + payload.size
        val packet = ByteArray(40 + udpLength)
        packet[0] = 0x60.toByte()
        put16(packet, 4, udpLength)
        packet[6] = PROTO_UDP.toByte()
        packet[7] = 64.toByte()
        src.copyInto(packet, 8)
        dst.copyInto(packet, 24)
        put16(packet, 40, srcPort)
        put16(packet, 42, dstPort)
        put16(packet, 44, udpLength)
        payload.copyInto(packet, 48)
        val checksum = transportChecksum(
            sumWords(packet.copyOfRange(40, packet.size), udpLength, pseudoSum(src, dst, PROTO_UDP, udpLength)),
        )
        put16(packet, 46, checksum)
        return packet
    }

    private fun tcpReset4(raw: ByteArray, length: Int): ByteArray? {
        if (length < 40) return null
        val headerLength = (raw[0].toInt() and 0xF) * 4
        if (headerLength < 20 || length < headerLength + 20) return null
        if (u16(raw, 6) and 0x3FFF != 0) return null
        if ((raw[9].toInt() and 0xFF) != PROTO_TCP) return null
        val dataOffset = ((raw[headerLength + 12].toInt() ushr 4) and 0xF) * 4
        if (dataOffset < 20 || headerLength + dataOffset > length) return null
        val flags = raw[headerLength + 13].toInt() and 0xFF
        if (flags and 0x04 != 0) return null
        val seq = u32(raw, headerLength + 4)
        val ack = u32(raw, headerLength + 8)
        val syn = flags and 0x02 != 0
        return finishTcp4(
            src = raw.copyOfRange(16, 20),
            dst = raw.copyOfRange(12, 16),
            srcPort = u16(raw, headerLength + 2),
            dstPort = u16(raw, headerLength),
            seq = if (syn) 0 else ack,
            ack = if (syn) (seq + 1) and 0xFFFFFFFFL else 0,
            flags = if (syn) 0x14 else 0x04,
        )
    }

    private fun tcpReset6(raw: ByteArray, length: Int): ByteArray? {
        if (length < 60) return null
        if ((raw[6].toInt() and 0xFF) != PROTO_TCP) return null
        val payloadLength = u16(raw, 4)
        if (payloadLength < 20 || 40 + payloadLength > length) return null
        val dataOffset = ((raw[52].toInt() ushr 4) and 0xF) * 4
        if (dataOffset < 20 || dataOffset > payloadLength) return null
        val flags = raw[53].toInt() and 0xFF
        if (flags and 0x04 != 0) return null
        val seq = u32(raw, 44)
        val ack = u32(raw, 48)
        val syn = flags and 0x02 != 0
        return finishTcp6(
            src = raw.copyOfRange(24, 40),
            dst = raw.copyOfRange(8, 24),
            srcPort = u16(raw, 42),
            dstPort = u16(raw, 40),
            seq = if (syn) 0 else ack,
            ack = if (syn) (seq + 1) and 0xFFFFFFFFL else 0,
            flags = if (syn) 0x14 else 0x04,
        )
    }

    private fun finishTcp4(
        src: ByteArray,
        dst: ByteArray,
        srcPort: Int,
        dstPort: Int,
        seq: Long,
        ack: Long,
        flags: Int,
    ): ByteArray {
        val packet = ByteArray(40)
        packet[0] = 0x45.toByte()
        put16(packet, 2, 40)
        put16(packet, 4, ipId.getAndIncrement() and 0xFFFF)
        packet[6] = 0x40.toByte()
        packet[8] = 64.toByte()
        packet[9] = PROTO_TCP.toByte()
        src.copyInto(packet, 12)
        dst.copyInto(packet, 16)
        put16(packet, 10, foldChecksum(sumWords(packet, 20)))
        writeTcp(packet, 20, srcPort, dstPort, seq, ack, flags)
        val checksum = transportChecksum(
            sumWords(packet.copyOfRange(20, 40), 20, pseudoSum(src, dst, PROTO_TCP, 20)),
        )
        put16(packet, 36, checksum)
        return packet
    }

    private fun finishTcp6(
        src: ByteArray,
        dst: ByteArray,
        srcPort: Int,
        dstPort: Int,
        seq: Long,
        ack: Long,
        flags: Int,
    ): ByteArray {
        val packet = ByteArray(60)
        packet[0] = 0x60.toByte()
        put16(packet, 4, 20)
        packet[6] = PROTO_TCP.toByte()
        packet[7] = 64.toByte()
        src.copyInto(packet, 8)
        dst.copyInto(packet, 24)
        writeTcp(packet, 40, srcPort, dstPort, seq, ack, flags)
        val checksum = transportChecksum(
            sumWords(packet.copyOfRange(40, 60), 20, pseudoSum(src, dst, PROTO_TCP, 20)),
        )
        put16(packet, 56, checksum)
        return packet
    }

    private fun writeTcp(
        packet: ByteArray,
        offset: Int,
        srcPort: Int,
        dstPort: Int,
        seq: Long,
        ack: Long,
        flags: Int,
    ) {
        put16(packet, offset, srcPort)
        put16(packet, offset + 2, dstPort)
        put32(packet, offset + 4, seq)
        put32(packet, offset + 8, ack)
        packet[offset + 12] = 0x50.toByte()
        packet[offset + 13] = flags.toByte()
    }

    private fun ipv4HeaderOk(packet: ByteArray, headerLength: Int): Boolean {
        val stored = u16(packet, 10)
        val header = packet.copyOfRange(0, headerLength)
        header[10] = 0.toByte()
        header[11] = 0.toByte()
        return foldChecksum(sumWords(header, headerLength)) == stored
    }

    private fun transportOk(packet: ByteArray, version: Int, headerLength: Int, protocol: Int): Boolean {
        val segment = packet.copyOfRange(headerLength, packet.size)
        val checksumOffset = if (protocol == PROTO_UDP) 6 else 16
        if (segment.size < checksumOffset + 2) return false
        val stored = u16(segment, checksumOffset)
        if (protocol == PROTO_UDP && version == 4 && stored == 0) return true
        segment[checksumOffset] = 0.toByte()
        segment[checksumOffset + 1] = 0.toByte()
        val addressLength = if (version == 4) 4 else 16
        val sourceOffset = if (version == 4) 12 else 8
        val source = packet.copyOfRange(sourceOffset, sourceOffset + addressLength)
        val destination = packet.copyOfRange(sourceOffset + addressLength, sourceOffset + addressLength * 2)
        val computed = transportChecksum(
            sumWords(segment, segment.size, pseudoSum(source, destination, protocol, segment.size)),
        )
        return computed == stored
    }
}

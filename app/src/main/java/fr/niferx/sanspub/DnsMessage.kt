package fr.niferx.sanspub

internal data class DnsQuestion(val name: String, val type: Int, val clazz: Int)

internal object DnsMessage {
    const val TYPE_A = 1
    const val TYPE_AAAA = 28
    private const val TTL_SECONDS = 300

    fun id(packet: ByteArray): Int = u16(packet, 0)

    fun setId(packet: ByteArray, id: Int) {
        put16(packet, 0, id)
    }

    fun question(packet: ByteArray): DnsQuestion? {
        if (packet.size < 12) return null
        if (u16(packet, 4) < 1) return null
        val (name, position) = readName(packet, 12) ?: return null
        if (position + 4 > packet.size) return null
        return DnsQuestion(name, u16(packet, position), u16(packet, position + 2))
    }

    /**
     * Réponse locale. A et AAAA renvoient une adresse nulle, mise en cache 5 minutes.
     * Les autres types reçoivent une réponse vide : le client retombe sur A ou AAAA.
     */
    fun blockedResponse(request: ByteArray, question: DnsQuestion): ByteArray {
        val name = encodeName(question.name)
        val questionBytes = ByteArray(name.size + 4)
        name.copyInto(questionBytes)
        put16(questionBytes, name.size, question.type)
        put16(questionBytes, name.size + 2, question.clazz)
        val answer = when (question.type) {
            TYPE_A -> record(TYPE_A, ByteArray(4))
            TYPE_AAAA -> record(TYPE_AAAA, ByteArray(16))
            else -> null
        }
        val out = ByteArray(12 + questionBytes.size + (answer?.size ?: 0))
        put16(out, 0, id(request))
        out[2] = 0x81.toByte()
        out[3] = 0x80.toByte()
        put16(out, 4, 1)
        put16(out, 6, if (answer == null) 0 else 1)
        questionBytes.copyInto(out, 12)
        answer?.copyInto(out, 12 + questionBytes.size)
        return out
    }

    private fun record(type: Int, data: ByteArray): ByteArray {
        val out = ByteArray(12 + data.size)
        out[0] = 0xC0.toByte()
        out[1] = 0x0C.toByte()
        put16(out, 2, type)
        put16(out, 4, 1)
        put32(out, 6, TTL_SECONDS.toLong())
        put16(out, 10, data.size)
        data.copyInto(out, 12)
        return out
    }

    private fun encodeName(name: String): ByteArray {
        val labels = name.split('.')
        val size = labels.sumOf { it.length + 1 } + 1
        val out = ByteArray(size)
        var offset = 0
        for (label in labels) {
            if (label.isEmpty()) continue
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out[offset] = bytes.size.toByte()
            bytes.copyInto(out, offset + 1)
            offset += 1 + bytes.size
        }
        out[offset] = 0.toByte()
        return if (offset + 1 == out.size) out else out.copyOf(offset + 1)
    }

    private fun readName(packet: ByteArray, start: Int): Pair<String, Int>? {
        val labels = ArrayList<String>(6)
        var position = start
        var end = -1
        var hops = 0
        while (position < packet.size && hops < 20) {
            val length = packet[position].toInt() and 0xFF
            if (length == 0) {
                if (end < 0) end = position + 1
                break
            }
            if (length and 0xC0 == 0xC0) {
                if (position + 1 >= packet.size) return null
                if (end < 0) end = position + 2
                val pointer = ((length and 0x3F) shl 8) or (packet[position + 1].toInt() and 0xFF)
                if (pointer >= packet.size) return null
                position = pointer
                hops++
                continue
            }
            if (length and 0xC0 != 0) return null
            if (position + 1 + length > packet.size || length > 63) return null
            labels.add(
                packet.copyOfRange(position + 1, position + 1 + length)
                    .toString(Charsets.US_ASCII)
                    .lowercase(),
            )
            position += 1 + length
        }
        if (end < 0 || labels.isEmpty()) return null
        return labels.joinToString(".") to end
    }
}

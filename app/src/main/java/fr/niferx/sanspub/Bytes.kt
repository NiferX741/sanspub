package fr.niferx.sanspub

internal fun u16(b: ByteArray, off: Int): Int =
    ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

internal fun put16(b: ByteArray, off: Int, value: Int) {
    b[off] = (value ushr 8).toByte()
    b[off + 1] = value.toByte()
}

internal fun u32(b: ByteArray, off: Int): Long =
    ((b[off].toLong() and 0xFF) shl 24) or
        ((b[off + 1].toLong() and 0xFF) shl 16) or
        ((b[off + 2].toLong() and 0xFF) shl 8) or
        (b[off + 3].toLong() and 0xFF)

internal fun put32(b: ByteArray, off: Int, value: Long) {
    val v = value and 0xFFFFFFFFL
    b[off] = (v ushr 24).toByte()
    b[off + 1] = (v ushr 16).toByte()
    b[off + 2] = (v ushr 8).toByte()
    b[off + 3] = v.toByte()
}

internal fun sumWords(data: ByteArray, length: Int = data.size, initial: Long = 0): Long {
    var sum = initial
    var i = 0
    val even = length and 1.inv()
    while (i < even) {
        sum += ((data[i].toLong() and 0xFF) shl 8) or (data[i + 1].toLong() and 0xFF)
        i += 2
    }
    if (i < length) sum += (data[i].toLong() and 0xFF) shl 8
    return sum
}

/** Complément à un sur 16 bits. Un résultat 0 est valide pour l'en-tête IPv4. */
internal fun foldChecksum(sum: Long): Int {
    var s = sum
    while (s ushr 16 != 0L) s = (s and 0xFFFF) + (s ushr 16)
    return s.inv().toInt() and 0xFFFF
}

/** UDP et TCP réservent 0x0000 : un checksum nul est transmis comme 0xFFFF. */
internal fun transportChecksum(sum: Long): Int {
    val folded = foldChecksum(sum)
    return if (folded == 0) 0xFFFF else folded
}

internal fun pseudoSum(src: ByteArray, dst: ByteArray, protocol: Int, segmentLength: Int): Long {
    var sum = sumWords(src)
    sum = sumWords(dst, dst.size, sum)
    val tail = if (src.size == 4) {
        byteArrayOf(
            0,
            protocol.toByte(),
            (segmentLength ushr 8).toByte(),
            segmentLength.toByte(),
        )
    } else {
        byteArrayOf(
            (segmentLength ushr 24).toByte(),
            (segmentLength ushr 16).toByte(),
            (segmentLength ushr 8).toByte(),
            segmentLength.toByte(),
            0,
            0,
            0,
            protocol.toByte(),
        )
    }
    return sumWords(tail, tail.size, sum)
}

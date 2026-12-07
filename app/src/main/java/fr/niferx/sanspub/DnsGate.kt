package fr.niferx.sanspub

internal sealed class Decision {
    class Reply(val payload: ByteArray) : Decision()
    data object Forward : Decision()
    data object Ignore : Decision()
}

internal class DnsGate(
    private val filter: () -> DomainFilter = { EngineState.filter },
) {
    fun decide(payload: ByteArray): Decision {
        if (payload.size < 12 || payload.size > 4096) return Decision.Ignore
        val flags = u16(payload, 2)
        if (flags ushr 15 == 1) return Decision.Ignore
        val opcode = (flags ushr 11) and 0xF
        if (opcode != 0) return Decision.Forward
        val question = DnsMessage.question(payload) ?: return Decision.Forward
        if (filter().isBlocked(question.name)) {
            return Decision.Reply(DnsMessage.blockedResponse(payload, question))
        }
        return Decision.Forward
    }
}

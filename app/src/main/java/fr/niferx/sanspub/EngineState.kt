package fr.niferx.sanspub

import java.util.concurrent.atomic.AtomicLong

internal enum class Upstream(val pref: String, val ip: String, val label: String) {
    CLOUDFLARE("cloudflare", "1.1.1.1", "Cloudflare — 1.1.1.1"),
    QUAD9("quad9", "9.9.9.9", "Quad9 — 9.9.9.9"),
    ADGUARD("adguard", "94.140.14.14", "AdGuard — bloque encore plus"),
    ;

    companion object {
        fun fromPref(value: String?): Upstream = entries.firstOrNull { it.pref == value } ?: CLOUDFLARE
    }
}

internal object Prefs {
    const val FILE = "sanspub"
    const val ENABLED = "enabled"
    const val UPSTREAM = "upstream"
}

internal object EngineState {
    val blocked = AtomicLong()
    val forwarded = AtomicLong()
    val encryptedRefused = AtomicLong()

    @Volatile
    var running: Boolean = false

    @Volatile
    var domains: Int = 0

    @Volatile
    var listReady: Boolean = false

    @Volatile
    var lastError: String? = null

    @Volatile
    var upstreamLabel: String = Upstream.CLOUDFLARE.label

    @Volatile
    var filter: DomainFilter = DomainFilter(emptySet())
}

package fr.niferx.sanspub

/**
 * Domaines qui doivent continuer à répondre, même s'ils apparaissent dans une liste.
 * Un suffixe autorisé laisse aussi passer ses sous-domaines.
 */
internal object Policy {
    val allowSuffixes: Set<String> = setOf(
        "gstatic.com",
        "googleapis.com",
        "gvt1.com",
        "gvt2.com",
        "gvt3.com",
        "googlevideo.com",
        "ytimg.com",
        "ggpht.com",
        "googleusercontent.com",
        "android.com",
        "account.xiaomi.com",
        "api.io.mi.com",
        "connect.rom.miui.com",
        "update.miui.com",
        "update.intl.miui.com",
        "windowsupdate.com",
    )

    /**
     * Si bloquer [domain] couperait un de ces noms (le nom lui-même ou un parent),
     * la ligne est rejetée au chargement.
     */
    val critical: Set<String> = allowSuffixes + setOf(
        "google.com",
        "www.google.com",
        "youtube.com",
        "play.google.com",
        "accounts.google.com",
        "xiaomi.com",
        "mi.com",
        "miui.com",
        "apple.com",
        "icloud.com",
        "microsoft.com",
        "live.com",
        "github.com",
        "cloudflare.com",
    )

    val localSuffixes: List<String> = listOf(
        ".local",
        ".arpa",
        ".lan",
        ".home",
        ".localdomain",
        ".localhost",
    )

    val publicSuffixes: Set<String> = setOf(
        "co.uk",
        "com.br",
        "co.jp",
        "com.au",
        "co.in",
        "com.cn",
        "com.tr",
        "com.mx",
        "co.kr",
        "com.ar",
        "co.za",
        "com.hk",
        "com.tw",
        "com.sg",
        "co.id",
        "com.vn",
        "com.ua",
        "co.il",
        "com.pl",
        "com.ru",
        "co.nz",
    )

    fun blocksCritical(domain: String): Boolean {
        for (name in critical) {
            if (name == domain || name.endsWith(".$domain")) return true
        }
        return false
    }
}

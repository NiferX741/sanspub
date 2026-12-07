package fr.niferx.sanspub

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BlocklistSafetyTest {
    @Test
    fun shippedListBlocksAdsAndKeepsThePhoneUsable() {
        val dir = assetsDir()
        val blocked = HashSet<String>()
        val allow = HashSet<String>()
        for (name in listOf("blocklist.txt", "extra-block.txt")) {
            File(dir, name).bufferedReader().useLines { lines ->
                lines.forEach { line -> BlocklistParser.parseLine(line)?.let(blocked::add) }
            }
        }
        File(dir, "allowlist.txt").bufferedReader().useLines { lines ->
            lines.forEach { line ->
                BlocklistParser.parseLine(line, rejectCritical = false)?.let(allow::add)
            }
        }
        assertTrue(blocked.size > 50_000)
        val filter = DomainFilter(blocked, allow)
        assertTrue(filter.isBlocked("doubleclick.net"))
        assertTrue(filter.isBlocked("ads.doubleclick.net"))
        assertTrue(filter.isBlocked("pagead2.googlesyndication.com"))
        assertTrue(filter.isBlocked("api.ad.xiaomi.com"))
        assertTrue(filter.isBlocked("tracking.miui.com"))
        assertTrue(filter.isBlocked("tracking.intl.miui.com"))
        assertFalse(filter.isBlocked("google.com"))
        assertFalse(filter.isBlocked("www.google.com"))
        assertFalse(filter.isBlocked("youtube.com"))
        assertFalse(filter.isBlocked("googlevideo.com"))
        assertFalse(filter.isBlocked("connectivitycheck.gstatic.com"))
        assertFalse(filter.isBlocked("play.googleapis.com"))
        assertFalse(filter.isBlocked("account.xiaomi.com"))
        assertFalse(filter.isBlocked("update.miui.com"))
        assertFalse(filter.isBlocked("notdoubleclick.net"))
    }

    private fun assetsDir(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets"),
            File("sanspub/app/src/main/assets"),
        )
        return candidates.firstOrNull { File(it, "extra-block.txt").isFile }
            ?: error("assets introuvables depuis ${File(".").absolutePath}")
    }
}

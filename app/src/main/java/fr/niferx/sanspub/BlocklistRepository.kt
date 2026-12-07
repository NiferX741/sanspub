package fr.niferx.sanspub

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

internal object BlocklistRepository {
    private const val SOURCE = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"

    fun load(context: Context): Set<String> {
        val blocked = HashSet<String>(100_000)
        val downloaded = File(context.filesDir, "blocklist.txt")
        if (downloaded.isFile && downloaded.length() > 0) {
            readFile(downloaded, blocked, rejectCritical = true)
        } else {
            readAsset(context, "blocklist.txt", blocked, rejectCritical = true)
        }
        readAsset(context, "extra-block.txt", blocked, rejectCritical = true)
        return blocked
    }

    fun allow(context: Context): Set<String> {
        val extra = HashSet<String>()
        readAsset(context, "allowlist.txt", extra, rejectCritical = false)
        return extra
    }

    fun apply(context: Context) {
        val blocked = load(context)
        val filter = DomainFilter(blocked, allow(context))
        EngineState.filter = filter
        EngineState.domains = blocked.count { filter.isBlocked(it) }
        EngineState.listReady = true
    }

    fun download(context: Context): String {
        val connection = (URL(SOURCE).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "SansPub/1.0")
        }
        return try {
            if (connection.responseCode != 200) {
                return "Téléchargement refusé (${connection.responseCode}). Liste inchangée."
            }
            val temp = File(context.filesDir, "blocklist.txt.tmp")
            connection.inputStream.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            val parsed = HashSet<String>()
            readFile(temp, parsed, rejectCritical = true)
            if (parsed.size < 1_000) {
                temp.delete()
                return "Liste inutilisable. L'ancienne est conservée."
            }
            val dest = File(context.filesDir, "blocklist.txt")
            if (!temp.renameTo(dest)) {
                temp.copyTo(dest, overwrite = true)
                temp.delete()
            }
            apply(context)
            "Liste à jour : ${EngineState.domains} domaines."
        } catch (_: Exception) {
            "Pas de réseau. La liste déjà installée est conservée."
        } finally {
            connection.disconnect()
        }
    }

    private fun readAsset(context: Context, name: String, into: MutableSet<String>, rejectCritical: Boolean) {
        runCatching {
            context.assets.open(name).bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    BlocklistParser.parseLine(line, rejectCritical)?.let(into::add)
                }
            }
        }
    }

    private fun readFile(file: File, into: MutableSet<String>, rejectCritical: Boolean) {
        file.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                BlocklistParser.parseLine(line, rejectCritical)?.let(into::add)
            }
        }
    }
}

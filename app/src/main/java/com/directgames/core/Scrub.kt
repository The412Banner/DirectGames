package com.directgames.core

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Takes out of a log what belongs to the user: sign-ins, codes, account names, mail addresses, the
 * phone's own public addresses. The rules are Bannerlator's (LogRedactor.kt, SteamLogRedactor.java,
 * GPL-3.0), so a log from either app is safe to pass on. Kept on purpose: result codes, server
 * names, times, app numbers and file paths, because they are what a log is read for.
 */
object Scrub {
    private val email = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")
    private val jwtNumber = Regex("(?i)(\\bJWT[\\s=:]+)(\\d{8,})")
    private val jwt = Regex("ey[A-Za-z0-9_\\-]{6,}\\.[A-Za-z0-9_\\-]{2,}\\.[A-Za-z0-9_\\-]{2,}")
    private val guid = Regex("\\b[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}\\b")
    private val secret = Regex("(?i)\\b([a-z_]*(?:access[_-]?token|refresh[_-]?token|auth[_-]?token|authtoken|token|authcode|auth[_-]?password|auth[_-]?ticket|ticket|sessionid|steamloginsecure|webapikey|api[_-]?key|machine[_-]?auth(?:[_-]?token)?|machineauth|password|passwd|pwd|secret|bridge_key))(\\s*[=:]\\s*|=)([^\\s\"'<>&;,]{4,})")
    private val guard = Regex("(?i)((?:steam\\s*)?guard\\s*code[\\s:=]*|two[\\s-]?factor[\\s:=]*|2fa[\\s:=]*)([A-Za-z0-9]{5})")
    private val key = Regex("\\b[0-9A-Fa-f]{32}\\b")
    private val rest = Regex("(?i)\\b(jwt|token|ticket|sessionid|steamloginsecure|machineauth)\\b[\\s=:]*([A-Za-z0-9+/=_\\-]{12,})")
    /** The agent shows how a sign-in begins and ends. */
    private val pieces = Regex("(?i)\\b(prefix|suffix)=\\S+")
    private val long = Regex("[A-Za-z0-9_\\-]{88,}")
    private val steam64 = Regex("\\b(76561)(\\d{8})(\\d{4})\\b")
    private val steam3 = Regex("\\[U:1:(\\d+)]")
    /** The same account as a plain number, the way Steam names its folders and writes some lines. */
    private val short = Regex("(?i)(\\buserdata[/\\\\]+|\\bfor user |\\baccount ?id[\\s:=\"]+)(\\d{5,10})\\b")
    private val home = Regex("(?<![0-9.])(?:192\\.168|10\\.\\d{1,3}|172\\.(?:1[6-9]|2\\d|3[01]))\\.\\d{1,3}\\.\\d{1,3}(?![0-9.])")
    private val outside = Regex("(?i)(external\\s+(?:ip\\s+)?address\\s*[:=]?\\s*['\"]?|external\\s+ip\\s*[:=]?\\s*['\"]?)([0-9A-Fa-f:.]{7,})")
    /** A Steam sign-in names the address it was made from and the one it was confirmed from. */
    private val signIn = Regex("(?i)(\\bip_(?:subject|confirmer)\\b[\\\\\"'\\s:=]*)([0-9A-Fa-f:.]{3,})")
    private val login = Regex("(OnLoginStateChange |OnLoginUsersChanged )(\\S.*)$")

    @Volatile private var names: List<Regex> = emptyList()
    @Volatile private var own: List<Regex> = emptyList()

    private fun word(s: String) = Regex("(?i)(?<![A-Za-z0-9_])" + Regex.escape(s) + "(?![A-Za-z0-9_])")

    /** Names and secrets that are known; shorter ones would spoil every line. */
    fun learn(values: Collection<String?>) {
        val new = values.mapNotNull { it?.trim() }.filter { it.length >= 3 }.distinct().map(::word)
        names = (names + new.filter { n -> names.none { it.pattern == n.pattern } })
    }

    /** Every account Steam's own client has written down in a game's Windows. */
    fun learnSteam(windows: File) {
        val f = File(windows, "drive_c/Program Files (x86)/Steam/config/loginusers.vdf").takeIf { it.isFile } ?: return
        runCatching { learn(Regex("\"(?:AccountName|PersonaName)\"\\s+\"([^\"]*)\"").findAll(f.readText()).map { it.groupValues[1] }.toList()) }
        runCatching { learn(Regex("\"(7656119\\d{10})\"").findAll(f.readText()).map { number(it.groupValues[1]) }.toList()) }
    }

    /** Steam's long account number without its fixed part. */
    fun number(steam64: String) = (steam64.toLong() - 76561197960265728L).toString()

    /** The phone's public addresses; those of the home network are known by their form. */
    fun learnAddresses(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        runCatching { own(cm.getLinkProperties(cm.activeNetwork)?.linkAddresses.orEmpty().map { it.address }) }
    }

    fun own(all: List<InetAddress>) {
        own = all.filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isSiteLocalAddress }.mapNotNull { a ->
            when (a) {
                is Inet4Address -> Regex("(?<![0-9.])" + Regex.escape(a.hostAddress!!) + "(?![0-9.])")
                // The second half of an IPv6 address changes all the time; the first half is the user's line.
                is Inet6Address -> a.address.toList().chunked(2).take(4).joinToString(":") { (h, l) -> "0{0,3}" + Integer.toHexString((h.toInt() and 255 shl 8) or (l.toInt() and 255)) }.let { Regex("(?i)(?<![0-9A-Fa-f:])$it(?::[0-9A-Fa-f]{0,4}){1,4}(?:%[A-Za-z0-9_.]+)?") }
                else -> null
            }
        }
    }

    /** [strict]: for the logs of stores and sign-ins. Elsewhere Windows' class numbers and the like stay readable. */
    fun line(line: String, strict: Boolean = false): String {
        if (line.isEmpty()) return line
        return try {
            var t = line
            if (strict) t = guid.replace(t, "<redacted:guid>")
            t = jwtNumber.replace(t) { it.groupValues[1] + "<redacted:jwt>" }
            t = jwt.replace(t, "<redacted:jwt>")
            t = secret.replace(t) { it.groupValues[1] + it.groupValues[2] + "<redacted:token>" }
            if ("token" in t) t = pieces.replace(t) { it.groupValues[1] + "=<redacted:token>" }
            t = guard.replace(t) { it.groupValues[1] + "<redacted:code>" }
            if (strict) t = key.replace(t, "<redacted:key>")
            // Masked, not removed: the last digits tell two accounts' lines apart.
            t = steam64.replace(t) { it.groupValues[1] + "********" + it.groupValues[3] }
            t = steam3.replace(t) { m -> m.groupValues[1].let { "[U:1:" + (if (it.length > 4) "*".repeat(it.length - 4) + it.takeLast(4) else it) + "]" } }
            t = short.replace(t) { it.groupValues[1] + "<redacted:account>" }
            t = home.replace(t, "<redacted:home-ip>")
            t = outside.replace(t) { it.groupValues[1] + "<redacted:ip>" }
            t = signIn.replace(t) { it.groupValues[1] + "<redacted:ip>" }
            for (r in own) t = r.replace(t, "<redacted:ip>")
            t = login.replace(t) { it.groupValues[1] + "<redacted:account>" }
            for (r in names) t = r.replace(t, "<redacted:account>")
            t = email.replace(t, "<redacted:email>")
            t = rest.replace(t) { it.groupValues[1] + "=<redacted:token>" }
            long.replace(t, "<redacted:token>")
        } catch (e: Throwable) { "<redaction failed; line withheld>" }
    }

    fun strict(name: String) = name.startsWith("steam") || name.startsWith("store")

    private const val MOST = 12L shl 20
    private const val HEAD = 2L shl 20

    /** Cleans [f] where it lies. Of a very large log the beginning and the end stay, where the setup and the failure are. */
    fun file(f: File) {
        val next = File(f.path + ".tmp")
        try {
            val size = f.length()
            next.bufferedWriter().use { out ->
                var at = 0L; var cut = false
                f.bufferedReader(Charsets.UTF_8).useLines { lines -> for (l in lines) {
                    at += l.length + 1
                    if (size > MOST && at > HEAD && at < size - (MOST - HEAD)) { if (!cut) { cut = true; out.write("\n[... ${(size - MOST) / 1024} KB left out here ...]\n\n") }; continue }
                    out.write(line(l, strict(f.name))); out.write("\n")
                } }
            }
            val t = f.lastModified()
            if (!next.renameTo(f)) f.delete() else f.setLastModified(t)
        } catch (e: Throwable) { f.writeText("(could not be cleaned, so it was withheld: ${e.javaClass.simpleName})") } finally { next.delete() }
    }
}

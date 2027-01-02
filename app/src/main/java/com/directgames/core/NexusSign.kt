package com.directgames.core

import com.directgames.stores.Vault
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Signing in at Nexus Mods the way the site wants it from registered apps: OAuth 2 with a code and PKCE (RFC 7636), on the
 * site's own page. The app reads nothing on that page, needs no personal key and holds no secret of its own. What it gets
 * lies encrypted on the phone ([Vault]) and goes to nobody but Nexus Mods.
 */
object NexusSign {
    /** What Nexus Mods calls the app once it is registered. Until then it is empty, and testers use their personal key. */
    internal var client = ""
    val ready get() = client.isNotEmpty()

    /** Whether the site's page is shown inside the app or in the phone's browser (RFC 8252). Inside, members who do not pay sign in once for the download's page, too. */
    internal var inside = true

    /** Where the browser leads back to; registered with Nexus Mods letter by letter. */
    const val BACK = "com.directgames://oauth/callback"
    private const val HOME = "https://users.nexusmods.com/oauth"
    /** So long may the user take in the browser. */
    private const val PATIENCE = 600L

    internal class Answer(val code: Int, val text: String)
    /** Only tests change these. */
    internal var send: (String, Map<String, String>) -> Answer = ::post
    internal var now: () -> Long = { System.currentTimeMillis() / 1000 }
    private val vault by lazy { Vault("nexus") }
    internal var read: () -> JSONObject = { vault.read() }
    internal var write: (JSONObject) -> Unit = { vault.write(it) }

    private fun chance(bytes: Int) = code(ByteArray(bytes).also { SecureRandom().nextBytes(it) })
    private fun code(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    private fun form(v: Map<String, String>) = v.entries.joinToString("&") { (k, x) -> k + "=" + URLEncoder.encode(x, "UTF-8") }
    private fun copy() = JSONObject(read().toString())

    /** The page to open in the browser. What is needed afterwards is kept, as Android may end the app meanwhile. */
    @Synchronized fun begin(): String {
        val proof = chance(48); val state = chance(24)
        write(copy().put("begun", JSONObject().put("proof", proof).put("state", state).put("at", now())))
        val seal = code(MessageDigest.getInstance("SHA-256").digest(proof.toByteArray(Charsets.US_ASCII)))
        return "$HOME/authorize?" + form(linkedMapOf("response_type" to "code", "client_id" to client, "redirect_uri" to BACK, "scope" to "openid", "state" to state, "code_challenge" to seal, "code_challenge_method" to "S256"))
    }

    /** The browser came back with [link]. Each sign-in counts once, whatever comes of it. */
    @Synchronized fun finish(link: String) {
        if (!link.startsWith("$BACK?")) throw IOException(NOT)
        val all = link.substringAfter('?').substringBefore('#').split('&').map { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        fun one(k: String) = all.filter { it.first == k }.let { if (it.size > 1) throw IOException(NOT); it.firstOrNull()?.second?.ifEmpty { null } }
        val o = copy(); val b = o.optJSONObject("begun") ?: throw IOException(NOT)
        // Another app may send such a link, too; it does not know the word and changes nothing.
        if (!MessageDigest.isEqual(one("state").orEmpty().toByteArray(), b.getString("state").toByteArray())) throw IOException(NOT)
        o.remove("begun"); write(o)
        if (now() - b.getLong("at") !in 0..PATIENCE) throw IOException(NOT)
        val code = one("code")
        if (code == null || one("error") != null) throw IOException(NOT)
        take(mapOf("grant_type" to "authorization_code", "client_id" to client, "redirect_uri" to BACK, "code" to code, "code_verifier" to b.getString("proof")))
    }

    /** What to show at Nexus Mods now. [refused]: this one was not accepted there. */
    @Synchronized fun token(refused: String? = null): String {
        val o = read(); val have = o.optString("access")
        if (have.isEmpty()) throw Nexus.SignedOut()
        if (have != refused && o.optLong("until") - now() > 60) return have
        val again = o.optString("refresh").ifEmpty { write(JSONObject()); throw Nexus.SignedOut() }
        try { take(mapOf("grant_type" to "refresh_token", "client_id" to client, "refresh_token" to again)) } catch (e: Nexus.SignedOut) { write(JSONObject()); throw e }
        return read().getString("access")
    }

    /** Takes the sign-in back at Nexus Mods, too, if the phone is online. */
    @Synchronized fun out() {
        val o = read(); write(JSONObject())
        for (k in listOf("refresh", "access")) o.optString(k).takeIf { it.isNotEmpty() }?.let { t -> runCatching { send("$HOME/revoke", mapOf("client_id" to client, "token" to t)) } }
    }

    private fun take(v: Map<String, String>) {
        val a = send("$HOME/token", v)
        val o = runCatching { JSONObject(a.text) }.getOrDefault(JSONObject())
        if (a.code in 400..401 && o.optString("error") == "invalid_grant") throw Nexus.SignedOut()
        if (a.code != 200) throw IOException("Nexus Mods does not answer (${a.code})")
        val access = o.optString("access_token"); val time = o.optLong("expires_in")
        if (access.isEmpty() || time <= 0 || !o.optString("token_type", "Bearer").equals("Bearer", true)) throw IOException(NOT)
        val who = user(access) ?: throw IOException(NOT)
        // A new one comes along each time; the old one is used up then.
        write(JSONObject().put("access", access).put("refresh", o.optString("refresh_token").ifEmpty { read().optString("refresh") }).put("until", now() + time).put("name", who.first).put("pays", who.second))
    }

    /** The name and whether the member pays, out of the token's middle part. It came straight from Nexus Mods and is only shown. */
    internal fun user(token: String): Pair<String, Boolean>? = runCatching {
        val u = JSONObject(String(Base64.getUrlDecoder().decode(token.split('.').also { require(it.size == 3) }[1]))).getJSONObject("user")
        val roles = u.optJSONArray("membership_roles")
        u.getString("username").trim().also { require(it.isNotEmpty() && it.length < 200) } to (0 until (roles?.length() ?: 0)).any { "premium" in roles!!.optString(it).lowercase() }
    }.getOrNull()

    private const val NOT = "That did not work"

    private fun post(url: String, v: Map<String, String>): Answer {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000; c.instanceFollowRedirects = false
            for ((k, x) in Nexus.names()) c.setRequestProperty(k, x)
            c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(form(v).toByteArray()) }
            val code = c.responseCode
            return Answer(code, (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty())
        } catch (e: java.net.UnknownHostException) { throw IOException("No connection", e) } catch (e: java.net.SocketTimeoutException) { throw IOException("No connection", e) } finally { c.disconnect() }
    }
}

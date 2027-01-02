package com.directgames

import com.directgames.core.Nexus
import com.directgames.core.NexusSign
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

/** The sign-in Nexus Mods wants from registered apps, against a stand-in for its server. */
class NexusSignTest {
    private val before = listOf(NexusSign.send, NexusSign.now, NexusSign.read, NexusSign.write, Nexus.ask)
    private var kept = JSONObject(); private var time = 1000L
    private val sent = ArrayList<Pair<String, Map<String, String>>>()
    private var answer: (Map<String, String>) -> Pair<Int, String> = { 500 to "" }

    @Before fun begin() {
        NexusSign.client = "test"; NexusSign.now = { time }; NexusSign.read = { kept }; NexusSign.write = { kept = it }
        NexusSign.send = { url, v -> sent += url.substringAfterLast('/') to v; answer(v).let { NexusSign.Answer(it.first, it.second) } }
    }
    @Suppress("UNCHECKED_CAST")
    @After fun back() {
        NexusSign.client = ""; NexusSign.send = before[0] as (String, Map<String, String>) -> NexusSign.Answer; NexusSign.now = before[1] as () -> Long
        NexusSign.read = before[2] as () -> JSONObject; NexusSign.write = before[3] as (JSONObject) -> Unit; Nexus.ask = before[4] as (String, String?, Map<String, String>) -> String
    }

    private fun token(name: String, vararg roles: String, n: Int = 1) = listOf("""{"alg":"RS256"}""", JSONObject().put("n", n).put("user", JSONObject().put("id", 5).put("username", name).put("membership_roles", org.json.JSONArray(roles.toList()))).toString(), "sign").joinToString(".") { Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray()) }
    private fun gives(access: String, refresh: String) = 200 to JSONObject().put("access_token", access).put("refresh_token", refresh).put("token_type", "Bearer").put("expires_in", 3600).toString()
    private fun query(url: String) = url.substringAfter('?').split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    private fun signIn(access: String = token("Somebody", "member", "premium")) { val q = query(NexusSign.begin()); answer = { gives(access, "r1") }; NexusSign.finish("${NexusSign.BACK}?code=abc&state=${q["state"]}"); sent.clear() }

    @Test fun `the page is asked for with a proof that only the app knows`() {
        val url = NexusSign.begin(); val q = query(url)
        assertTrue(url, url.startsWith("https://users.nexusmods.com/oauth/authorize?"))
        assertEquals(listOf("code", "test", "com.directgames://oauth/callback", "openid", "S256"), listOf("response_type", "client_id", "redirect_uri", "scope", "code_challenge_method").map { q[it] })
        answer = { gives(token("Somebody", "member", "premium"), "r1") }
        NexusSign.finish("${NexusSign.BACK}?code=a%2Bc&state=${q["state"]}")
        val (where, v) = sent.single(); assertEquals("token", where)
        assertEquals(listOf("authorization_code", "a+c", "test", "com.directgames://oauth/callback"), listOf("grant_type", "code", "client_id", "redirect_uri").map { v[it] })
        assertEquals(q["code_challenge"], Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(v["code_verifier"]!!.toByteArray())))
        assertTrue(v["code_verifier"]!!.length in 43..128); assertFalse("no secret", v.keys.any { "secret" in it })
        assertEquals("Somebody", kept.getString("name")); assertTrue(kept.getBoolean("pays")); assertFalse(kept.has("begun"))
    }

    @Test fun `a link that was not asked for changes nothing`() {
        val q = query(NexusSign.begin()); val was = kept.toString()
        for (bad in listOf("?code=x&state=other", "?code=x", "?state=&code=x", "?code=x&state=${q["state"]}&state=y")) assertThrows(bad, IOException::class.java) { NexusSign.finish(NexusSign.BACK + bad) }
        assertThrows(IOException::class.java) { NexusSign.finish("https://example.com/?code=x&state=${q["state"]}") }
        assertEquals(was, kept.toString()); assertTrue(sent.isEmpty())
        // The user said no, or took too long; and nothing counts twice.
        assertThrows(IOException::class.java) { NexusSign.finish("${NexusSign.BACK}?error=access_denied&state=${q["state"]}") }
        assertThrows(IOException::class.java) { NexusSign.finish("${NexusSign.BACK}?code=x&state=${q["state"]}") }
        val late = query(NexusSign.begin()); time += 601; assertThrows(IOException::class.java) { NexusSign.finish("${NexusSign.BACK}?code=x&state=${late["state"]}") }
        assertTrue(sent.isEmpty()); assertFalse(kept.has("access"))
    }

    @Test fun `the sign-in is renewed in time`() {
        val a = token("Somebody"); val b = token("Somebody", "lifetimepremium", n = 2); signIn(a)
        assertFalse(kept.getBoolean("pays")); assertEquals(a, NexusSign.token()); assertTrue(sent.isEmpty())
        time += 3590; answer = { v -> assertEquals("r1", v["refresh_token"]); gives(b, "r2") }
        assertEquals(b, NexusSign.token()); assertEquals("r2", kept.getString("refresh")); assertTrue(kept.getBoolean("pays"))
        // No answer: everything stays for the next try.
        time += 3590; answer = { 503 to "" }; assertThrows(IOException::class.java) { NexusSign.token() }; assertEquals("r2", kept.getString("refresh"))
        // Taken back on the site: signed out.
        answer = { 400 to """{"error":"invalid_grant"}""" }; assertThrows(Nexus.SignedOut::class.java) { NexusSign.token() }; assertEquals(0, kept.length())
    }

    @Test fun `loading shows the sign-in, and once more after a new one`() {
        val a = token("Somebody"); val b = token("Somebody", n = 2); signIn(a); answer = { gives(b, "r2") }
        val shown = ArrayList<Map<String, String>>()
        Nexus.ask = { _, _, h -> shown += h; if (shown.size == 1) throw Nexus.SignedOut(); """[{"URI":"https://cdn.example/x.zip"}]""" }
        assertEquals("https://cdn.example/x.zip", Nexus.address(Nexus.Link("sky", 1, 2, null, null)))
        assertEquals(listOf("Bearer $a", "Bearer $b"), shown.map { it["Authorization"] }); assertTrue(shown.none { "apikey" in it })
    }

    @Test fun `signing out takes it back on the site, too`() {
        val a = token("Somebody"); signIn(a); answer = { 200 to "{}" }; NexusSign.out()
        assertEquals(listOf("revoke" to "r1", "revoke" to a), sent.map { it.first to it.second["token"] }); assertEquals(0, kept.length())
        assertThrows(Nexus.SignedOut::class.java) { NexusSign.token() }
    }

    @Test fun `a key of a tester does not count as a sign-in`() {
        kept = JSONObject().put("key", "k").put("name", "Somebody"); Nexus.load(); assertFalse(Nexus.signedIn)
        NexusSign.client = ""; Nexus.load(); assertTrue(Nexus.signedIn); kept = JSONObject(); Nexus.load()
    }

    @Test fun `a token that says nothing is none`() { for (bad in listOf("", "a.b", "a.b.c", "a.e30.c")) assertNull(bad, NexusSign.user(bad)) }
}

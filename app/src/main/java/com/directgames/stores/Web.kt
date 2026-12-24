package com.directgames.stores

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import kotlin.concurrent.thread

/** Small web requests, and many downloads at once. */
object Web {
    class Refused(val code: Int, val answer: String) : IOException(if (code in 500..599) "The store does not answer right now ($code)" else "The store refused ($code)")

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    fun form(vararg p: Pair<String, String>) = p.joinToString("&") { "${enc(it.first)}=${enc(it.second)}" }

    /** Sends [body] (with GET when there is none) and returns the answer; anything but 2xx throws [Refused]. */
    fun ask(url: String, headers: Map<String, String> = emptyMap(), body: ByteArray? = null, method: String = if (body == null) "GET" else "POST"): ByteArray {
        val c = open(url, headers, method)
        if (body != null) { c.doOutput = true; c.setFixedLengthStreamingMode(body.size); c.outputStream.use { it.write(body) } }
        val code = c.responseCode
        if (code !in 200..299) throw Refused(code, runCatching { c.errorStream?.use { String(plain(c, it).readBytes()) } }.getOrNull().orEmpty())
        return plain(c, c.inputStream).use { it.readBytes() }
    }

    fun text(url: String, headers: Map<String, String> = emptyMap(), body: String? = null, type: String = "application/x-www-form-urlencoded", method: String = if (body == null) "GET" else "POST") =
        String(ask(url, if (body == null) headers else headers + ("Content-Type" to type), body?.toByteArray(), method))
    fun json(url: String, headers: Map<String, String> = emptyMap(), body: String? = null, type: String = "application/x-www-form-urlencoded", method: String = if (body == null) "GET" else "POST") = JSONObject(text(url, headers, body, type, method))

    private fun open(url: String, headers: Map<String, String>, method: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000; readTimeout = 40_000; requestMethod = method
        setRequestProperty("Accept-Encoding", "gzip")
        for ((k, v) in headers) setRequestProperty(k, v)
    }

    private fun plain(c: HttpURLConnection, i: InputStream): InputStream = when (c.contentEncoding?.lowercase()) { "gzip" -> GZIPInputStream(i); "deflate" -> InflaterInputStream(i); else -> i }

    /** One piece of a game, tried again on another of its [urls] when the net fails. */
    fun piece(urls: List<String>, headers: Map<String, String> = emptyMap(), task: Task): ByteArray {
        var last: IOException? = null
        for (n in 0 until 6) {
            task.check()
            try { return ask(urls[n % urls.size], headers) }
            catch (e: IOException) { last = e; if (e is Refused && e.code in listOf(401, 403, 404) && urls.size == 1) throw e; Thread.sleep(300L shl n) }
        }
        throw last ?: IOException("No connection")
    }

    /** Does [work] for all [items] on [hands] threads; the first failure ends all and is thrown. */
    fun <T> together(items: Collection<T>, hands: Int, task: Task, work: (T) -> Unit) {
        val left = ConcurrentLinkedQueue(items)
        val wrong = AtomicReference<Throwable>()
        val threads = (0 until minOf(hands, items.size)).map {
            thread(name = "store-load-$it") {
                while (wrong.get() == null) {
                    val x = left.poll() ?: break
                    try { task.check(); work(x) } catch (e: Throwable) { wrong.compareAndSet(null, e) }
                }
            }
        }
        try { threads.forEach { it.join() } } catch (e: InterruptedException) { task.stopped = true; threads.forEach { it.join() }; throw Task.Stopped() }
        wrong.get()?.let { throw it }
    }

    fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }

    /** [name] from a store, below [root]; it can never lead out of there. */
    fun inside(root: File, name: String): File {
        val parts = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." || '\u0000' in it || ':' in it }) throw IOException("The store named a wrong file")
        return File(root, parts.joinToString("/"))
    }
}

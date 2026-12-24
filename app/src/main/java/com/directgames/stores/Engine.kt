package com.directgames.stores

import com.directgames.core.Paths
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** The Rust engine behind all stores (libdgstores.so). */
object Engine {
    private val vaults = ConcurrentHashMap<String, Vault>()
    private val jobs = ConcurrentHashMap<String, Watcher>()
    /** Told what a store has to say on its own: store, what, data. Comes on any thread. */
    val listeners = CopyOnWriteArrayList<(StoreId, String, JSONObject) -> Unit>()

    interface Watcher { fun at(done: Long, total: Long); fun says(what: String?) }

    /** What the engine asks of the app. It calls these by name. */
    @Suppress("unused")
    private object Door {
        fun read(store: String): String? = vaults.getOrPut(store) { Vault(store.lowercase()) }.read().toString()
        fun write(store: String, text: String): String? { vaults.getOrPut(store) { Vault(store.lowercase()) }.write(JSONObject(if (text == "null") "{}" else text)); return null }
        fun at(job: String, done: String, total: String): String? { jobs[job]?.at(done.toLong(), total.toLong()); return null }
        fun says(job: String, what: String): String? { jobs[job]?.says(what.ifEmpty { null }); return null }
        fun event(store: String, what: String, data: String): String? { val id = StoreId.of(store); if (id != null) for (l in listeners) runCatching { l(id, what, JSONObject(data)) }; return null }
    }

    private val ready by lazy {
        System.loadLibrary("dgstores")
        val files = File(Paths.files, "stores").apply { mkdirs() }
        // Android keeps its certificates one by one; the engine wants them in one file.
        val certificates = File(files, "certificates.pem")
        if (!certificates.isFile) certificates.writeText(File("/system/etc/security/cacerts").listFiles().orEmpty().joinToString("\n") { f -> runCatching { f.readText().let { t -> t.substring(t.indexOf("-----BEGIN"), t.indexOf("-----END CERTIFICATE-----") + 25) } }.getOrDefault("") })
        open(Door, files.path, certificates.path)
    }

    @JvmStatic private external fun open(door: Any, files: String, certificates: String)
    @JvmStatic private external fun stop(job: String)
    @JvmStatic private external fun qr(text: String): String
    @JvmStatic private external fun ask(store: String, what: String, args: String, job: String): String?

    fun call(store: String, what: String, args: String, job: String): String? { ready; return ask(store, what, args, job) }
    /** [text] as a QR code: rows of 0 and 1. */
    fun code(text: String): String { ready; return qr(text) }
    /** Takes a part that came with the app to where the engine looks for it. */
    fun bring(name: String) {
        val to = File(Paths.files, "stores/parts/$name")
        if (File(to.path.removeSuffix(".tar.zst")).isDirectory || to.isFile) return
        val from = runCatching { app.assets.open("parts/$name") }.getOrNull() ?: return
        to.parentFile!!.mkdirs()
        from.use { i -> to.outputStream().use { i.copyTo(it) } }
    }
    lateinit var app: android.content.Context

    fun halt(job: String) { ready; stop(job) }
    fun watch(job: String, w: Watcher?) { if (w == null) jobs.remove(job) else jobs[job] = w }
}

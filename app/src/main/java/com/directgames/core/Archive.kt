package com.directgames.core

import android.system.Os
import com.github.luben.zstd.ZstdInputStreamNoFinalizer
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Unpacks what the community shares: tar in zstd, xz or gzip (.wcp, .tzst, .txz) and zip. */
object Archive {
    class Bad(message: String) : IOException(message)

    enum class Kind { ZSTD, XZ, GZIP, ZIP, UNKNOWN }

    fun kind(head: ByteArray): Kind {
        fun at(vararg b: Int) = head.size >= b.size && b.indices.all { head[it].toInt() and 0xff == b[it] }
        return when {
            at(0x28, 0xb5, 0x2f, 0xfd) -> Kind.ZSTD
            at(0xfd, 0x37, 0x7a, 0x58, 0x5a) -> Kind.XZ
            at(0x1f, 0x8b) -> Kind.GZIP
            at(0x50, 0x4b, 0x03, 0x04) -> Kind.ZIP
            else -> Kind.UNKNOWN
        }
    }

    /** A place inside [root] for an archive's [name], or null for "." and an error for anything outside. */
    fun place(root: File, name: String): File? {
        val parts = name.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." } || name.contains('\u0000')) throw Bad("unsafe path: $name")
        return if (parts.isEmpty()) null else File(root, parts.joinToString("/"))
    }

    private fun safeLink(root: File, at: File, target: String): Boolean {
        if (target.startsWith("/")) return false
        val end = File(at.parentFile, target).toPath().normalize()
        return end.startsWith(root.toPath().normalize())
    }

    /** Unpacks [input] into [root]. [onBytes] gets the number of packed bytes read so far. */
    fun unpack(input: InputStream, root: File, onBytes: (Long) -> Unit = {}) {
        val counted = Counting(input, onBytes)
        val stream = BufferedInputStream(counted, 1 shl 16)
        stream.mark(16)
        val head = ByteArray(8)
        val n = stream.read(head)
        stream.reset()
        root.mkdirs()
        when (kind(head.copyOf(maxOf(n, 0)))) {
            Kind.ZSTD -> tar(ZstdInputStreamNoFinalizer(stream), root)
            Kind.XZ -> tar(XZInputStream(stream), root)
            Kind.GZIP -> tar(GZIPInputStream(stream, 1 shl 16), root)
            Kind.ZIP -> zip(stream, root)
            Kind.UNKNOWN -> throw Bad("not a package this app knows")
        }
    }

    private fun zip(input: InputStream, root: File) {
        val zip = ZipInputStream(input)
        while (true) {
            val e = zip.nextEntry ?: break
            val f = place(root, e.name.replace('\\', '/')) ?: continue
            if (e.isDirectory) f.mkdirs() else {
                f.parentFile?.mkdirs()
                f.outputStream().use { zip.copyTo(it, 1 shl 16) }
            }
        }
    }

    private fun tar(raw: InputStream, root: File) {
        val input = BufferedInputStream(raw, 1 shl 17)
        val block = ByteArray(512)
        val buffer = ByteArray(1 shl 17)
        var longName: String? = null
        var longLink: String? = null
        while (full(input, block)) {
            if (block.all { it.toInt() == 0 }) break
            fun text(from: Int, size: Int): String {
                var end = from
                while (end < from + size && block[end].toInt() != 0) end++
                return String(block, from, end - from, Charsets.UTF_8)
            }
            val size = number(block, 124, 12)
            if (size < 0) throw Bad("damaged package")
            val type = block[156].toInt().toChar()
            val pad = (512 - size % 512) % 512
            if (type == 'L' || type == 'K' || type == 'x' || type == 'g') {
                if (size > 1 shl 20) throw Bad("damaged package")
                val data = ByteArray(size.toInt())
                if (!full(input, data)) throw EOFException()
                skip(input, pad)
                when (type) {
                    'L' -> longName = String(data).trimEnd('\u0000')
                    'K' -> longLink = String(data).trimEnd('\u0000')
                    'x' -> pax(data).let { p -> p["path"]?.let { longName = it }; p["linkpath"]?.let { longLink = it } }
                }
                continue
            }
            val prefix = if (text(257, 5) == "ustar") text(345, 155) else ""
            val name = longName ?: if (prefix.isEmpty()) text(0, 100) else prefix + "/" + text(0, 100)
            val link = longLink ?: text(157, 100)
            longName = null; longLink = null
            val f = place(root, name)
            when (type) {
                '5' -> f?.mkdirs()
                '2' -> if (f != null) {
                    f.parentFile?.mkdirs()
                    if (!safeLink(root, f, link)) throw Bad("unsafe link: $name")
                    f.delete()
                    Os.symlink(link, f.path)
                }
                '1' -> if (f != null) {
                    val from = place(root, link) ?: throw Bad("damaged package")
                    f.parentFile?.mkdirs()
                    from.copyTo(f, overwrite = true)
                }
                '0', '\u0000' -> if (f != null) {
                    f.parentFile?.mkdirs()
                    // Never write through a link an earlier entry may have made.
                    if (java.nio.file.Files.isSymbolicLink(f.toPath())) f.delete()
                    f.outputStream().use { out ->
                        var left = size
                        while (left > 0) {
                            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                            if (n < 0) throw EOFException()
                            out.write(buffer, 0, n)
                            left -= n
                        }
                    }
                    if (number(block, 100, 8) and 0b001_000_000 != 0L) f.setExecutable(true, true)
                    skip(input, pad)
                    continue
                }
            }
            skip(input, size + pad)
        }
    }

    private fun pax(data: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        var i = 0
        while (i < data.size) {
            val space = (i until data.size).firstOrNull { data[it] == ' '.code.toByte() } ?: break
            val length = String(data, i, space - i).toIntOrNull() ?: break
            if (length <= space - i || i + length > data.size) break
            val line = String(data, space + 1, i + length - space - 2, Charsets.UTF_8)
            out[line.substringBefore('=')] = line.substringAfter('=')
            i += length
        }
        return out
    }

    private fun number(b: ByteArray, from: Int, size: Int): Long {
        if (b[from].toInt() and 0x80 != 0) {
            var v = (b[from].toInt() and 0x7f).toLong()
            for (i in 1 until size) v = (v shl 8) or (b[from + i].toLong() and 0xff)
            return v
        }
        var v = 0L
        for (i in from until from + size) {
            val c = b[i].toInt()
            if (c in '0'.code..'7'.code) v = v * 8 + (c - '0'.code) else if (c == 0 || c == ' '.code) { if (v != 0L) break } else return -1
        }
        return v
    }

    private fun full(input: InputStream, into: ByteArray): Boolean {
        var at = 0
        while (at < into.size) {
            val n = input.read(into, at, into.size - at)
            if (n < 0) return if (at == 0) false else throw EOFException()
            at += n
        }
        return true
    }

    private fun skip(input: InputStream, count: Long) {
        var left = count
        while (left > 0) {
            val n = input.skip(left)
            if (n > 0) left -= n else if (input.read() < 0) throw EOFException() else left--
        }
    }

    private class Counting(val from: InputStream, val tell: (Long) -> Unit) : InputStream() {
        private var total = 0L
        override fun read(): Int = from.read().also { if (it >= 0) tell(++total) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = from.read(b, off, len).also { if (it > 0) { total += it; tell(total) } }
        override fun close() = from.close()
    }
}

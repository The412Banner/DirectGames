package com.directgames.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads a Windows program's name, icon and kind from the file itself. */
class ExeInfo private constructor(val is64: Boolean, val product: String?, val icon: ByteArray?) {
    companion object {
        /** True for 64-bit, false for 32-bit, null when it is not a Windows program. */
        fun is64Bit(f: File): Boolean? = runCatching { RandomAccessFile(f, "r").use { header(it)?.is64 } }.getOrNull()

        /** Whether .NET runs it. (64-bit ones name no .dll that would say so.) */
        fun isDotNet(f: File) = runCatching { RandomAccessFile(f, "r").use { header(it)?.dotNet } }.getOrNull() == true

        /** What processor a program was made for. */
        fun machine(f: File): String? = runCatching {
            RandomAccessFile(f, "r").use { r ->
                if (header(r) == null) return null
                when (bytes(r, bytes(r, 0, 64).getInt(60).toLong(), 6).getShort(4).toInt() and 0xffff) { 0x8664 -> "x86-64"; 0x14c -> "x86 (32 bit)"; 0xaa64 -> "ARM64"; else -> null }
            }
        }.getOrNull()

        fun read(f: File): ExeInfo? = runCatching {
            RandomAccessFile(f, "r").use { r ->
                val h = header(r) ?: return null
                val res = runCatching { resources(r, h) }.getOrNull()
                ExeInfo(h.is64, res?.first, res?.second)
            }
        }.getOrNull()

        private class Section(val address: Long, val size: Long, val offset: Long)
        private class Header(val is64: Boolean, val resource: Long, val imports: Long, val delayed: Long, val dotNet: Boolean, val sections: List<Section>) {
            fun offset(address: Long) = sections.firstOrNull { address >= it.address && address < it.address + it.size }?.let { it.offset + address - it.address }
        }

        private fun bytes(r: RandomAccessFile, at: Long, size: Int): ByteBuffer {
            require(at >= 0 && size in 0..(16 shl 20))
            val b = ByteArray(size)
            r.seek(at)
            r.readFully(b)
            return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        }

        private fun header(r: RandomAccessFile): Header? {
            if (r.length() < 512) return null
            val dos = bytes(r, 0, 64)
            if (dos.getShort(0).toInt() != 0x5a4d) return null
            val pe = dos.getInt(60).toLong()
            val h = bytes(r, pe, 24)
            if (h.getInt(0) != 0x4550) return null
            val sections = h.getShort(6).toInt() and 0xffff
            val optional = h.getShort(20).toInt() and 0xffff
            val o = bytes(r, pe + 24, optional)
            val is64 = o.getShort(0).toInt() == 0x20b
            // The list of tables: 1 = imports, 2 = resources, 13 = imports loaded later, 14 = .NET.
            fun table(n: Int): Long { val at = (if (is64) 112 else 96) + n * 8; return if (optional >= at + 8) o.getInt(at).toLong() and 0xffffffffL else 0 }
            val list = (0 until sections).map { i ->
                val s = bytes(r, pe + 24 + optional + 40L * i, 40)
                Section(s.getInt(12).toLong() and 0xffffffffL, maxOf(s.getInt(8), s.getInt(16)).toLong() and 0xffffffffL, s.getInt(20).toLong() and 0xffffffffL)
            }
            return Header(is64, table(2), table(1), table(13), table(14) != 0L, list)
        }

        /** The .dll files a program names, in lower case. */
        fun imports(f: File): Set<String> = runCatching {
            RandomAccessFile(f, "r").use { r ->
                val h = header(r) ?: return emptySet()
                val out = HashSet<String>()
                fun name(address: Long) {
                    val at = h.offset(address) ?: return
                    val b = bytes(r, at, minOf(260L, r.length() - at).toInt()).array()
                    val n = String(b, 0, b.indexOf(0).coerceAtLeast(0), Charsets.US_ASCII).lowercase()
                    if (n.endsWith(".dll")) out += n
                }
                fun walk(address: Long, size: Int, field: Int) {
                    var at = h.offset(address) ?: return
                    repeat(1000) {
                        val e = bytes(r, at, size)
                        val n = e.getInt(field).toLong() and 0xffffffffL
                        if (n == 0L) return
                        name(n)
                        at += size
                    }
                }
                if (h.imports != 0L) walk(h.imports, 20, 12)
                if (h.delayed != 0L) walk(h.delayed, 32, 4)
                out
            }
        }.getOrDefault(emptySet())

        /** Product name, and the best icon as a one-picture .ico file. */
        private fun resources(r: RandomAccessFile, h: Header): Pair<String?, ByteArray?> {
            val base = h.offset(h.resource) ?: return null to null
            fun entries(at: Long): List<Pair<Int, Long>> {
                val d = bytes(r, at, 16)
                val n = (d.getShort(12).toInt() and 0xffff) + (d.getShort(14).toInt() and 0xffff)
                val e = bytes(r, at + 16, 8 * minOf(n, 2000))
                return (0 until minOf(n, 2000)).map { e.getInt(8 * it) to (e.getInt(8 * it + 4).toLong() and 0xffffffffL) }
            }
            fun first(at: Long): ByteBuffer? {
                var next = at
                repeat(3) {
                    if (next and 0x80000000L == 0L) {
                        val d = bytes(r, base + next, 16)
                        val size = d.getInt(4)
                        return h.offset(d.getInt(0).toLong() and 0xffffffffL)?.let { o -> bytes(r, o, size) }
                    }
                    next = entries(base + (next and 0x7fffffffL)).firstOrNull()?.second ?: return null
                }
                return null
            }
            val types = entries(base).toMap()
            fun named(type: Int) = types[type]?.let { entries(base + (it and 0x7fffffffL)) }.orEmpty()

            val product = named(16).firstOrNull()?.let { first(it.second) }?.let { versionText(it.array(), "ProductName") }
            val group = named(14).firstOrNull()?.let { first(it.second) }
            val icon = group?.let { g ->
                val count = g.getShort(4).toInt() and 0xffff
                val best = (0 until count).maxByOrNull { i ->
                    val at = 6 + 14 * i
                    val w = (g.get(at).toInt() and 0xff).let { if (it == 0) 256 else it }
                    w * 100 + (g.getShort(at + 6).toInt() and 0xffff)
                } ?: return@let null
                val at = 6 + 14 * best
                val data = named(3).firstOrNull { it.first == (g.getShort(at + 12).toInt() and 0xffff) }?.let { first(it.second) }?.array() ?: return@let null
                val out = ByteBuffer.allocate(22 + data.size).order(ByteOrder.LITTLE_ENDIAN)
                out.putShort(0).putShort(1).putShort(1)
                for (i in 0 until 8) out.put(g.get(at + i))
                out.putInt(data.size).putInt(22).put(data)
                out.array()
            }
            return product to icon
        }

        fun versionText(data: ByteArray, key: String): String? {
            val want = (key + "\u0000").toByteArray(Charsets.UTF_16LE)
            var at = -1
            for (i in 0..data.size - want.size step 2) if (want.indices.all { data[i + it] == want[it] }) { at = i; break }
            if (at < 0) return null
            // The entry's whole length stands three numbers before its name. Many programs leave the
            // text empty; what follows then is already the next entry.
            val limit = if (at >= 6) minOf(data.size, at - 6 + (data[at - 6].toInt() and 0xff) + ((data[at - 5].toInt() and 0xff) shl 8)) else data.size
            at += want.size
            while (at + 1 < limit && data[at].toInt() == 0 && data[at + 1].toInt() == 0) at += 2
            var end = at
            while (end + 1 < limit && (data[end].toInt() != 0 || data[end + 1].toInt() != 0)) end += 2
            return String(data, at, end - at, Charsets.UTF_16LE).trim().ifEmpty { null }
        }
    }
}

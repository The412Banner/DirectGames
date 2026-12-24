package com.directgames.core

import java.util.zip.Inflater

/** Reads Microsoft's cabinets (.cab), as they lie inside its installers. */
object Cabinet {
    private class Reader(val b: ByteArray, val base: Int) {
        fun u16(at: Int) = (b[base + at].toInt() and 255) or (b[base + at + 1].toInt() and 255 shl 8)
        fun i32(at: Int) = u16(at) or (u16(at + 2) shl 16)
    }

    /** Where cabinets begin in a file. */
    fun find(b: ByteArray): List<Int> {
        val out = ArrayList<Int>()
        var i = 0
        while (i < b.size - 36) {
            if (b[i] == 'M'.code.toByte() && b[i + 1] == 'S'.code.toByte() && b[i + 2] == 'C'.code.toByte() && b[i + 3] == 'F'.code.toByte()) {
                val r = Reader(b, i)
                val size = r.i32(8)
                if (r.i32(4) == 0 && size in 37..b.size - i && r.u16(24) == 0x103) { out += i; i += size; continue }
            }
            i++
        }
        return out
    }

    /** The files in the cabinet at [at] by name, those [want] takes by name and first four letters. */
    fun read(b: ByteArray, at: Int = 0, want: (String, String) -> Boolean = { _, _ -> true }): Map<String, ByteArray> {
        val r = Reader(b, at)
        val (folders, files, flags) = Triple(r.u16(26), r.u16(28), r.u16(30))
        var o = 36
        var folderExtra = 0
        var blockExtra = 0
        if (flags and 4 != 0) { folderExtra = b[at + 38].toInt() and 255; blockExtra = b[at + 39].toInt() and 255; o += 4 + r.u16(36) }
        if (flags and 3 != 0) throw Archive.Bad("A cabinet in several pieces")
        val contents = (0 until folders).map { n -> val f = o + n * (8 + folderExtra); unpack(b, r, r.i32(f), r.u16(f + 4), r.u16(f + 6), blockExtra) }
        val out = LinkedHashMap<String, ByteArray>()
        o = r.i32(16)
        repeat(files) {
            val size = r.i32(o)
            val from = r.i32(o + 4)
            val folder = r.u16(o + 8)
            var end = at + o + 16
            while (b[end].toInt() != 0) end++
            val name = String(b, at + o + 16, end - at - o - 16, Charsets.ISO_8859_1)
            if (want(name, String(contents[folder], from, minOf(4, size), Charsets.ISO_8859_1))) out[name] = contents[folder].copyOfRange(from, from + size)
            o = end - at + 1
        }
        return out
    }

    /** One folder: blocks of up to 32 KB; each may refer to the one before. */
    private fun unpack(b: ByteArray, r: Reader, start: Int, blocks: Int, type: Int, extra: Int): ByteArray {
        if (type and 15 > 1) throw Archive.Bad("A cabinet of another kind")
        val sizes = IntArray(blocks)
        var p = start
        for (i in 0 until blocks) { sizes[i] = r.u16(p + 6); p += 8 + extra + r.u16(p + 4) }
        val out = ByteArray(sizes.sum())
        var done = 0
        p = start
        val inflater = Inflater(true)
        try {
            for (size in sizes) {
                val packed = r.u16(p + 4)
                p += 8 + extra
                if (type and 15 == 0) System.arraycopy(b, r.base + p, out, done, size)
                else {
                    inflater.reset()
                    if (done > 0) inflater.setDictionary(out, maxOf(0, done - 32768), minOf(done, 32768))
                    // Each begins with "CK".
                    inflater.setInput(b, r.base + p + 2, packed - 2)
                    var got = 0
                    while (got < size) { val n = inflater.inflate(out, done + got, size - got); if (n <= 0) throw Archive.Bad("The cabinet is damaged"); got += n }
                }
                done += size
                p += packed
            }
        } finally { inflater.end() }
        return out
    }
}

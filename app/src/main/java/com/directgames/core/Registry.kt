package com.directgames.core

import java.io.File

/** Changes single values in one of Wine's registry files. Only while no Wine runs in that folder. */
class Registry(private val file: File) {
    // Wine writes these files byte by byte; what is not ASCII is escaped, so nothing gets lost here.
    private val lines = file.readText(Charsets.ISO_8859_1).split('\n').toMutableList()

    /** [key] as Windows writes it; [name] null is the key's own value. */
    fun set(key: String, name: String?, text: String) = raw(key, name, "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")

    /** [stands]: the value as it stands in the file ("dword:00000001"). */
    fun raw(key: String, name: String?, stands: String): Registry {
        val head = "[" + key.replace("\\", "\\\\") + "]"
        val left = (if (name == null) "@" else "\"$name\"") + "="
        val value = left + stands
        val at = lines.indexOfFirst { it.startsWith(head, true) }
        if (at < 0) {
            while (lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.size - 1)
            lines += listOf("", "$head 1", value, "")
            return this
        }
        var i = at + 1
        while (i < lines.size && !lines[i].startsWith("[")) {
            if (lines[i].startsWith(left, true)) { lines[i] = value; return this }
            i++
        }
        // Its time stamp stays right below the key.
        lines.add(if (lines.getOrNull(at + 1)?.startsWith("#") == true) at + 2 else at + 1, value)
        return this
    }

    fun save() {
        val next = File(file.path + ".new")
        next.writeText(lines.joinToString("\n"), Charsets.ISO_8859_1)
        next.renameTo(file)
    }
}

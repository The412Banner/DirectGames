package com.directgames.core

import java.text.Normalizer

/** The ways the library can look. [letters]: it has a bar of letters to jump with. */
enum class GameLayout(val title: String, val letters: Boolean) {
    SHELF("Shelf", true), ROWS("Rows", false), WALL("Wall", true), LIST("List", true), SHOWCASE("Showcase", false);

    companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } ?: SHELF }
}

/** Games by their first letter. */
object Letters {
    /** Everything that is no letter from A to Z goes under the first sign. */
    const val ALL = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ"

    fun of(name: String): Char {
        val c = Normalizer.normalize(name.trimStart().take(1), Normalizer.Form.NFD).firstOrNull()?.uppercaseChar() ?: return '#'
        return if (c in 'A'..'Z') c else '#'
    }

    /** Where in [names], which are in order from [from] on, the games with [letter] begin; without any, those with the next one, else the last. -1: there are none at all. */
    fun find(names: List<String>, from: Int, letter: Char): Int {
        if (from >= names.size) return -1
        var next = -1
        var best = Int.MAX_VALUE
        for (i in from until names.size) {
            val at = ALL.indexOf(of(names[i]))
            if (at == ALL.indexOf(letter)) return i
            if (at > ALL.indexOf(letter) && at < best) { best = at; next = i }
        }
        return if (next >= 0) next else names.lastIndex
    }
}

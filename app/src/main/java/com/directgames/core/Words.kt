package com.directgames.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The app's texts in other languages. In the code all of them are English and stay so (lines are found
 * again by them); they are translated when they are shown. `words/en.json` lists every text, the other
 * files there have the same texts as keys. {} stands for a name, {#} for a number.
 */
object Words {
    /** All languages there are, by Android's names, each with its own name. */
    val languages = linkedMapOf(
        "en" to "English", "ar" to "العربية", "bg" to "Български", "cs" to "Čeština", "da" to "Dansk", "de" to "Deutsch", "el" to "Ελληνικά", "es" to "Español (España)", "es-419" to "Español (Latinoamérica)",
        "fi" to "Suomi", "fr" to "Français", "hi" to "हिन्दी", "hu" to "Magyar", "id" to "Indonesia", "it" to "Italiano", "ja" to "日本語", "ko" to "한국어", "ms" to "Melayu", "nb" to "Norsk", "nl" to "Nederlands",
        "pl" to "Polski", "pt-BR" to "Português (Brasil)", "pt-PT" to "Português (Portugal)", "ro" to "Română", "ru" to "Русский", "sv" to "Svenska", "th" to "ไทย", "tr" to "Türkçe", "uk" to "Українська", "vi" to "Tiếng Việt",
        "zh-CN" to "简体中文", "zh-HK" to "繁體中文（香港）", "zh-TW" to "繁體中文（台灣）",
    )

    private class Pattern(val find: Regex, val to: String)
    private class Table(val name: String, val exact: Map<String, String>, val patterns: List<Pattern>) { val known = ConcurrentHashMap<String, String>() }
    private var table by mutableStateOf(Table("en", emptyMap(), emptyList()))

    /** The language shown now, one of [languages]. */
    val language get() = table.name
    /** For dates, and for what games and stores are told: the user's choice, else the phone's. */
    val locale: Locale get() = Settings.language.let { if (it.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(if (it == "es-419") "es-MX" else it) }
    val rightToLeft get() = language == "ar"

    /** The nearest of [languages] to what the phone speaks. */
    internal fun nearest(l: Locale): String {
        val tag = l.toLanguageTag()
        return when (val s = l.language) {
            "zh" -> when { l.country in setOf("HK", "MO") -> "zh-HK"; l.country == "TW" || l.script == "Hant" -> "zh-TW"; else -> "zh-CN" }
            "pt" -> if (l.country.isEmpty() || l.country == "BR") "pt-BR" else "pt-PT"
            "es" -> if (l.country.isEmpty() || l.country in setOf("ES", "GQ", "EA", "IC")) "es" else "es-419"
            "no", "nn" -> "nb"
            "in" -> "id"
            else -> languages.keys.firstOrNull { it == tag } ?: s.takeIf { it in languages } ?: "en"
        }
    }

    /** Takes the user's language, or the phone's. */
    fun load(context: Context) {
        val name = Settings.language.takeIf { it in languages } ?: context.resources.configuration.locales.let { l -> (0 until l.size()).map { nearest(l[it]) }.firstOrNull { it != "en" || l[0].language == "en" } ?: "en" }
        if (name == table.name) return
        take(name, if (name == "en") "{}" else runCatching { context.assets.open("words/$name.json").use { it.reader().readText() } }.getOrDefault("{}"))
    }

    internal fun take(name: String, json: String) {
        val o = JSONObject(json)
        val all = o.keys().asSequence().associateWith { o.getString(it) }
        table = Table(name, all, all.filterKeys(::isPattern).map { (k, v) -> Pattern(Regex(pattern(k), RegexOption.DOT_MATCHES_ALL), v) })
    }

    /** A text with a gap is looked for in what is shown when enough of it is fixed; the others need [of] with their parts. */
    internal fun isPattern(k: String) = "{#}" in k && "{}" !in k || "{}" in k && (k.count { it.isLetter() } >= 7 || k == "D-pad {}")
    private fun pattern(k: String): String = gap.split(k).map(Regex::escape).let { fixed -> val gaps = gap.findAll(k).map { if (it.value == "{#}") "([\\d.,]+)" else "(.+?)" }.toList(); fixed.withIndex().joinToString("") { (i, f) -> f + gaps.getOrElse(i) { "" } } }

    private val gap get() = Regex("\\{#?\\}")
    private fun fill(to: String, parts: List<String>): String { var i = 0; return gap.replace(to) { parts.getOrElse(i++) { "" } } }

    private val between = Regex("\n| {1,2}· {1,2}| \\+ |^‹ {2}")

    /** [text] as it is shown in the user's language; what is no text of ours comes back as it is. */
    fun of(text: String): String {
        val t = table
        if (t.exact.isEmpty() || text.isEmpty()) return text
        return t.known.getOrPut(text) { if (t.known.size > 4000) t.known.clear(); find(t, text) }
    }

    private fun find(t: Table, text: String): String {
        t.exact[text]?.let { return it }
        for (p in t.patterns) p.find.matchEntire(text)?.let { m -> return fill(p.to, m.groupValues.drop(1).map { if (it == text) it else of(it) }) }
        if (!between.containsMatchIn(text)) return text
        val out = StringBuilder()
        var at = 0
        for (b in between.findAll(text)) { out.append(of(text.substring(at, b.range.first))).append(b.value); at = b.range.last + 1 }
        return out.append(of(text.substring(at))).toString()
    }

    /** A text with its gaps filled by [parts], in order. */
    fun of(text: String, vararg parts: String): String = fill(table.exact[text] ?: text, parts.toList())
}

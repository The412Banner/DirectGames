package com.directgames.play

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import com.directgames.core.Library
import com.directgames.core.Settings
import com.directgames.ui.AppTheme
import com.directgames.ui.EditorPanel

/** Changing a layout where it is used: controls are dragged about, a tap opens what one does. Every change is kept at once. */
class LayoutEditor(private val view: OnScreen, private val onDone: () -> Unit) {
    var layout by mutableStateOf(view.layout); private set
    /** The control whose choices are open. */
    var picked by mutableStateOf<Int?>(null)

    init {
        view.onPick = { picked = it }
        view.onMove = { n, x, y -> change(n) { it.copy(x = x, y = y) } }
        view.editing = true
    }

    private fun items(now: List<Item>, chosen: Int?) { layout = layout.with(now); layout.save(); view.layout = layout; view.chosen = chosen }
    fun change(n: Int, how: (Item) -> Item) = items(layout.items.mapIndexed { i, t -> if (i == n) how(t) else t }, n)
    fun remove(n: Int) { picked = null; items(layout.items.filterIndexed { i, _ -> i != n }, null) }
    fun add(t: Item) { items(layout.items + t, layout.items.size); picked = layout.items.size - 1 }
    fun again(n: Int) = add(layout.items[n].let { it.copy(x = (it.x + 0.05f).coerceAtMost(0.95f), y = (it.y + 0.05f).coerceAtMost(0.95f)) })
    fun name(n: String) { layout = layout.with(name = n); layout.save() }
    /** The number [p] has in this layout from now on; null when it is full. */
    fun number(p: Picture): Int? {
        val have = layout.pictures.filterKeys { it in layout.shown }
        have.entries.firstOrNull { it.value == p }?.let { return it.key }
        return Layout.OWN.firstOrNull { it !in have }?.also { layout = layout.with(pictures = have + (it to p)) }
    }
    fun done() { view.editing = false; Layout.sweep(); onDone() }
}

/** The editor on its own, for a game that is not running. */
class EditorActivity : ComponentActivity() {
    companion object {
        /** For [game], or without one for all that have no layout of their own. */
        fun open(c: Context, game: String?) = c.startActivity(Intent(c, EditorActivity::class.java).putExtra("game", game))
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val game = intent.getStringExtra("game")?.let { id -> Library.load().firstOrNull { it.id == id } ?: return finish() }
        com.directgames.core.Handling.now = com.directgames.core.Handling.of(game)
        window.setDecorFitsSystemWindows(false)
        val view = OnScreen(this, {}, Touch({ _, _, _, _ -> }, { _, _ -> }), { false }) {}
        val panel = ComposeView(this)
        setContentView(FrameLayout(this).apply { setBackgroundColor(0xFF1B2436.toInt()); addView(view, MATCH_PARENT, MATCH_PARENT); addView(panel, MATCH_PARENT, MATCH_PARENT) })
        // The screen's size has to be known to make a copy of a built-in layout.
        view.post {
            val (w, h) = view.sizeDp
            var l = Layout.of(game?.layout)
            if (!l.own) { l = Layout.copy(l, w, h); if (game != null) Library.change(game.id) { it.copy(layout = l.id) } else Settings.layout = l.id }
            view.layout = l
            val editor = LayoutEditor(view) { finish() }
            panel.setContent { AppTheme { EditorPanel(editor) } }
        }
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (focus) window.whole()
    }
}

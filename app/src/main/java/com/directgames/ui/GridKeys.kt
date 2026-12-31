package com.directgames.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Up and down in a grid stay in their column. Compose makes a row that is out of sight tile by tile and
 * takes the first one it gets, so the choice jumped to the edge. Here such a row comes into sight first.
 */
internal class GridKeys(private val grid: LazyGridState, private val scope: CoroutineScope) {
    private val tiles = HashMap<Int, FocusRequester>()
    private var at = -1
    private var way: Job? = null

    /** For the grid itself. */
    val keys = Modifier.onPreviewKeyEvent { e ->
        val step = when (e.key) { Key.DirectionDown -> 1; Key.DirectionUp -> -1; else -> 0 }
        // Another key goes its own way: what is still waiting must not take the choice back.
        if (e.type != KeyEventType.KeyDown) false else if (step == 0) { way?.cancel(); false } else if (way?.isActive == true) true else go(step)
    }

    /** False: the usual search finds the next one. */
    private fun go(step: Int): Boolean {
        val info = grid.layoutInfo
        val seen = info.visibleItemsInfo
        val wide = info.maxSpan
        val to = target(at, step, wide, info.totalItemsCount) ?: return false
        if (at !in tiles || seen.none { it.index == at } || seen.any { it.index == to }) return false
        val row = (seen.maxOf { it.size.height } + info.mainAxisItemSpacing).toFloat()
        way = scope.launch {
            grid.scrollBy(step * row)
            // What has just come into sight can be chosen a moment later.
            repeat(8) { withFrameNanos { }; if (runCatching { tiles[to]?.requestFocus() }.getOrNull() == true) return@launch }
        }
        return true
    }

    /** For the tile [i]. */
    @Composable
    fun tile(i: Int): Modifier {
        val focus = remember { FocusRequester() }
        val has = remember { booleanArrayOf(false) }
        // The list was sorted anew: the chosen tile has another place now.
        DisposableEffect(i) { tiles[i] = focus; if (has[0]) at = i; onDispose { if (tiles[i] === focus) tiles.remove(i) } }
        return Modifier.focusRequester(focus).onFocusChanged { if (it.hasFocus) at = i else if (has[0] && at == i) at = -1; has[0] = it.hasFocus }
    }

    companion object {
        /** The tile above or below [at], in a last row that is shorter its last one; null where there is none. */
        fun target(at: Int, step: Int, wide: Int, count: Int): Int? = when {
            at < 0 || at >= count || wide < 1 -> null
            step < 0 -> (at - wide).takeIf { it >= 0 }
            at / wide >= (count - 1) / wide -> null
            else -> minOf(at + wide, count - 1)
        }
    }
}

@Composable
internal fun rememberGridKeys(grid: LazyGridState): GridKeys { val scope = rememberCoroutineScope(); return remember(grid) { GridKeys(grid, scope) } }

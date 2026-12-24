package com.directgames.ui

import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Where a list of lines stands. It always comes to rest with a whole line at its top; only the
 * last one at the bottom may be cut, which shows that there is more.
 */
class ListPlace {
    val scroll = ScrollState(0)
    /** Where each line begins, and the height there is to show them in. */
    var tops by mutableStateOf(listOf(0)); private set
    var room by mutableIntStateOf(0)
    var content: LayoutCoordinates? = null

    val arrangement = object : Arrangement.Vertical {
        override val spacing = 6.dp
        override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
            var at = 0
            sizes.forEachIndexed { i, s -> outPositions[i] = at; at += s + spacing.roundToPx() }
            val now = outPositions.toList()
            if (now != tops) tops = now
        }
    }

    suspend fun to(wanted: Int, still: Boolean) {
        val value = wanted.coerceIn(0, scroll.maxValue)
        if (value == scroll.value && !scroll.isScrollInProgress) return
        try { scroll.animateScrollTo(value, if (still) snap() else tween(160)) }
        // A finger or another movement took over; only the end of the menu itself ends the caller.
        catch (e: CancellationException) { currentCoroutineContext().ensureActive() }
    }

    companion object {
        /** The next line that begins at or below [y], or the last one. */
        fun after(tops: List<Int>, y: Int) = tops.firstOrNull { it >= y - 2 } ?: tops.lastOrNull() ?: 0

        fun nearest(tops: List<Int>, y: Int) = tops.minByOrNull { kotlin.math.abs(it - y) } ?: 0

        /** How far a list can go so that even at its end a whole line is at the top; never more than one [line] of empty space for that. */
        fun end(tops: List<Int>, height: Int, room: Int, line: Int): Int {
            if (height <= room) return 0
            val at = after(tops, height - room)
            return if (at - (height - room) in 0..line) at else height - room
        }

        /** Shows everything from [top] to [bottom], moving as little as possible from [now]. */
        fun show(tops: List<Int>, now: Int, top: Int, bottom: Int, room: Int) = when {
            top < now -> top
            bottom > now + room -> minOf(after(tops, bottom - room), top)
            else -> after(tops, now)
        }
    }
}

val LocalPlace = staticCompositionLocalOf<ListPlace?> { null }

/** The lines of a menu. */
@Composable
fun Lines(place: ListPlace, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val input = LocalInputModeManager.current
    val still = !moving()
    val picks = LocalPicks.current
    LaunchedEffect(place, picks) {
        // From where it went where since a finger last moved it.
        val gone = HashSet<Triple<Int, Int, List<Int>>>()
        launch { place.scroll.interactionSource.interactions.collect { if (it is DragInteraction.Start) gone.clear() } }
        snapshotFlow { listOf(place.scroll.isScrollInProgress, place.scroll.value, place.tops, picks.open) }.collect {
            // An open list has found its place by itself.
            if (place.scroll.isScrollInProgress || picks.open != null) return@collect
            // Lets a list that has just opened or closed find its own place first.
            repeat(3) { withFrameNanos { } }
            if (place.scroll.isScrollInProgress || picks.open != null) return@collect
            val at = place.scroll.value
            val goal = if (input.inputMode == InputMode.Touch) ListPlace.nearest(place.tops, at) else ListPlace.after(place.tops, at)
            if (gone.size > 200) gone.clear()
            // Something else may want the list elsewhere, such as a selected line that would be cut off.
            // The two would push it back and forth for ever; so each way is gone only once.
            if (goal == at || !gone.add(Triple(at, goal, place.tops))) return@collect
            place.to(goal, still)
        }
    }
    CompositionLocalProvider(LocalPlace provides place) {
        Column(
            modifier
                .layout { m, c -> if (place.room != c.maxHeight) place.room = c.maxHeight; val p = m.measure(c); layout(p.width, p.height) { p.place(0, 0) } }
                .verticalScroll(place.scroll)
                .layout { m, c ->
                    val p = m.measure(c)
                    val end = ListPlace.end(place.tops, p.height, place.room, 60.dp.roundToPx())
                    layout(p.width, if (end == 0) p.height else end + place.room) { p.place(0, 0) }
                }
                .onPlaced { place.content = it },
            verticalArrangement = place.arrangement, content = content,
        )
    }
}

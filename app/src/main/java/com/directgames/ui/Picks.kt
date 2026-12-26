package com.directgames.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Which drop-down list of a menu is open (never more than one), and which groups are unfolded. */
class Picks {
    var open by mutableStateOf<String?>(null)
    val unfolded = mutableStateMapOf<String, Boolean>()
}

val LocalPicks = staticCompositionLocalOf { Picks() }

/** The line of a list that was used last, so that the list can be entered there again. */
class LineMemory(last: String? = null) {
    var last by mutableStateOf(last); private set
    val focus = FocusRequester()
    fun used(title: String) { last = title }
}

val LocalLines = staticCompositionLocalOf<LineMemory?> { null }

/** [step]: left and right make [note] one less or one more. */
class Option<T>(val name: String, val value: T, val note: String? = null, val step: ((Int) -> Unit)? = null)

/** A line that drops down a list of choices and closes it once one is taken. [onAdd]: more choices can be brought in, with a button below the list; [buttons]: others there. [note]: small below the title. */
@Composable
fun <T> Pick(title: String, options: List<Option<T>>, now: T, value: String? = null, onAdd: (() -> Unit)? = null, buttons: List<Pair<String, () -> Unit>> = listOfNotNull(onAdd?.let { "Add" to it }), note: String? = null, onPick: (T) -> Unit) {
    val picks = LocalPicks.current
    val at = options.indexOfFirst { it.value == now }
    DropDown(title, value ?: options.getOrNull(at)?.name ?: "$now", options, { it == at }, at, buttons, note) { onPick(options[it].value); picks.open = null }
}

/** The same for choices that go together: each is switched on or off and the list stays open. */
@Composable
fun <T> PickSome(title: String, options: List<Option<T>>, on: Set<T>, onSwitch: (T) -> Unit) {
    val names = options.filter { it.value in on }.map { it.name }
    DropDown(title, when (names.size) { 0 -> "Off"; 1 -> names[0]; options.size -> "All"; else -> "${names.size} on" }, options, { options[it].value in on }, 0) { onSwitch(options[it].value) }
}

/** Lines of a group stand a little to the right. */
private val LocalInset = compositionLocalOf { 0.dp }

/** Lines that are seldom needed, folded into one. */
@Composable
fun Fold(title: String, value: String, inset: Boolean = true, content: @Composable () -> Unit) {
    val picks = LocalPicks.current
    val open = picks.unfolded[title] == true
    Line(title, value, open = open) { picks.unfolded[title] = !open; picks.open = null }
    if (open) CompositionLocalProvider(LocalInset provides if (inset) 14.dp else 0.dp) { content() }
}

private val ROW = 46.dp
private val BUTTON = 60.dp

@Composable
private fun DropDown(title: String, value: String, options: List<Option<*>>, marked: (Int) -> Boolean, at: Int, buttons: List<Pair<String, () -> Unit>> = emptyList(), note: String? = null, onPick: (Int) -> Unit) {
    val picks = LocalPicks.current
    val open = picks.open == title
    val head = remember { FocusRequester() }
    var was by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val place = LocalPlace.current
    val still = !moving()
    val whole = remember { BringIntoViewRequester() }
    var here by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var before by remember { mutableIntStateOf(0) }
    // The line together with its list, or the line alone, is brought into view as a whole.
    suspend fun show(from: Int) {
        withFrameNanos { }
        val at = here?.takeIf { it.isAttached }
        val all = place?.content?.takeIf { it.isAttached }
        if (place == null || at == null || all == null) { whole.bringIntoView(); return }
        val top = all.localPositionOf(at, Offset.Zero).y.roundToInt()
        place.to(ListPlace.show(place.tops, from, top, top + at.size.height, place.room), still)
    }
    LaunchedEffect(open) {
        if (open) {
            before = place?.scroll?.value ?: 0
            withFrameNanos { }
            show(before)
        } else if (was && picks.open == null) {
            // Back to the line itself, and the menu to where it stood, unless another list was opened instead.
            runCatching { head.requestFocus() }
            show(before)
        }
        was = open
    }
    Column(
        Modifier.padding(start = LocalInset.current).bringIntoViewRequester(whole).onPlaced { here = it }.onPreviewKeyEvent { e ->
            val back = e.key == Key.ButtonB || e.key == Key.Back || e.key == Key.Escape
            when {
                back && open && e.type == KeyEventType.KeyDown -> { closing = true; picks.open = null; true }
                back && closing -> { if (e.type == KeyEventType.KeyUp) closing = false; true }
                else -> false
            }
        },
    ) {
        Line(title, value, focus = head, open = open, note = note) { picks.open = if (open) null else title }
        if (open) Options(options, marked, at.coerceAtLeast(0), buttons, onPick)
    }
}

/** A number between two arrows. A finger that stays on one makes it run. */
@Composable
private fun Stepper(value: String, step: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    val now by rememberUpdatedState(step)
    @Composable fun arrow(sign: String, by: Int) = Box(
        Modifier.size(44.dp, 36.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.12f)).pointerInput(by) {
            awaitEachGesture {
                awaitFirstDown().consume()
                now(by)
                var wait = 400L
                while (true) {
                    // Null: the finger is still there.
                    val up = withTimeoutOrNull(wait) { waitForUpOrCancellation()?.consume(); true }
                    if (up != null) break
                    now(by)
                    wait = 60L
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) { Text(sign, color = Color.White, fontWeight = FontWeight.Bold) }
    arrow("‹", -1)
    Text(value, Modifier.widthIn(min = 76.dp), textAlign = TextAlign.Center, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
    arrow("›", 1)
}

/** The selected row asks to be brought into view; here nobody hears it, since list and menu see to that themselves. */
private object Quiet : ModifierNodeElement<Quiet.Node>() {
    class Node : Modifier.Node(), BringIntoViewModifierNode {
        override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {}
    }
    override fun create() = Node()
    override fun update(node: Node) {}
    override fun hashCode() = 1
    override fun equals(other: Any?) = other === this
}

/** How many rows a list shows: all of up to three, else three and a half, and fewer where the button below them would not fit any more. */
private fun rowsShown(size: Int, room: Dp, button: Boolean): Float {
    val most = if (!button || room <= 0.dp) 3.5f else ((room - 54.dp - BUTTON) / ROW).let { if (it >= 3.5f) 3.5f else if (it >= 2.5f) 2.5f else 1.5f }
    return if (size <= most) size.toFloat() else most
}

/** Three and a half rows: the half one, fading out, says that there is more. The button to add one stays below them. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Options(options: List<Option<*>>, marked: (Int) -> Boolean, at: Int, buttons: List<Pair<String, () -> Unit>>, onPick: (Int) -> Unit) {
    val row = with(LocalDensity.current) { ROW.toPx() }
    val place = LocalPlace.current
    val shown = with(LocalDensity.current) { rowsShown(options.size, (place?.room ?: 0).toDp(), buttons.isNotEmpty()) }
    val whole = shown.toInt()
    val scroll = rememberScrollState(((at - whole + 1).coerceAtLeast(0) * row).roundToInt())
    // Each button counts as one more row.
    val rows = remember(options.size, buttons.size) { List(options.size + buttons.size) { FocusRequester() } }
    var here by remember { mutableIntStateOf(at) }
    LaunchedEffect(Unit) { runCatching { rows[at].requestFocus() } }
    // Comes to rest on whole rows, so that it is always the last one that is cut.
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.isScrollInProgress }.collect { moves ->
            val rest = ((scroll.value / row).roundToInt() * row).roundToInt().coerceAtMost(scroll.maxValue)
            if (!moves && scroll.value != scroll.maxValue && rest != scroll.value) scroll.animateScrollTo(rest)
        }
    }
    // The selected row and half of the next one stay in sight. Compose's own way would pass on to the
    // menu around what this list cannot scroll itself.
    LaunchedEffect(here) {
        if (here >= options.size) return@LaunchedEffect
        val top = ceil(scroll.value / row - 0.05f).toInt()
        val to = ((if (here < top) here else if (here > top + whole - 1) here - whole + 1 else return@LaunchedEffect) * row).roundToInt().coerceIn(0, scroll.maxValue)
        if (to != scroll.value) try { scroll.animateScrollTo(to) } catch (e: CancellationException) { currentCoroutineContext().ensureActive() }
    }
    // A finger that reaches the end of the list does not go on to move the menu; one that starts there does.
    val began = remember { booleanArrayOf(true, true) }
    val alone = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = if (began[if (available.y > 0) 0 else 1]) Offset.Zero else available
            override suspend fun onPostFling(consumed: Velocity, available: Velocity) = if (began[if (available.y > 0) 0 else 1]) Velocity.Zero else available
        }
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.padding(start = 14.dp, top = 4.dp).fillMaxWidth().clip(shape).background(Color.Black.copy(alpha = 0.28f))
            // The controller stays in the open list until something is chosen or B closes it.
            .onPreviewKeyEvent { e ->
                val step = when (e.key) { Key.DirectionDown -> 1; Key.DirectionUp -> -1; Key.DirectionLeft, Key.DirectionRight -> 0; else -> return@onPreviewKeyEvent false }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                // Held down, a key comes again by itself.
                val side = if (e.key == Key.DirectionRight) 1 else -1
                if (step == 0 && here >= options.size) (here + side).takeIf { it >= options.size && it in rows.indices }?.let { runCatching { rows[it].requestFocus() } }
                else if (step == 0) options.getOrNull(here)?.step?.invoke(side)
                // Up from any of the buttons is the last row, down from the last row the first button.
                else if (here >= options.size) { if (step < 0) runCatching { rows[options.size - 1].requestFocus() } }
                else if (here + step in rows.indices) runCatching { rows[here + step].requestFocus() }
                true
            }
            .focusGroup(),
    ) {
        Column(
            Modifier.fillMaxWidth().height(ROW * shown)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    if (scroll.canScrollForward) drawRect(Brush.verticalGradient(0.78f to Color.Black, 1f to Color.Black.copy(alpha = 0.15f)), blendMode = BlendMode.DstIn)
                    if (scroll.canScrollBackward) drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.14f to Color.Black), blendMode = BlendMode.DstIn)
                }
                .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); began[0] = scroll.value == 0; began[1] = scroll.value == scroll.maxValue } }
                .nestedScroll(alone).verticalScroll(scroll).then(Quiet),
        ) {
            options.forEachIndexed { i, o ->
                val on = marked(i)
                Row(
                    Modifier.fillMaxWidth().height(ROW).background(if (on) Cyan.copy(alpha = 0.12f) else Color.Transparent)
                        .drawBehind { if (i > 0) drawLine(Color.White.copy(alpha = 0.14f), Offset(14.dp.toPx(), 0f), Offset(size.width - 14.dp.toPx(), 0f), 1f) }
                        .choice(shape, 1f, rows[i], onFocus = { here = i }) { onPick(i) }.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(o.name, Modifier.weight(1f), color = Color.White.copy(alpha = if (on) 1f else 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    if (o.step != null) Stepper(o.note ?: "", o.step)
                    else if (o.note != null) Text(o.note, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                    if (on) Text("✓", color = Cyan, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (buttons.isNotEmpty()) Row(
            Modifier.fillMaxWidth().height(BUTTON).drawBehind { drawLine(Color.White.copy(alpha = 0.14f), Offset(14.dp.toPx(), 0f), Offset(size.width - 14.dp.toPx(), 0f), 1f) }
                .padding(horizontal = 14.dp).then(Quiet).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            buttons.forEachIndexed { i, (text, go) -> PillButton(text, Modifier.onFocusChanged { if (it.hasFocus) here = options.size + i }, main = i == buttons.size - 1, focus = rows[options.size + i]) { go() } }
        }
    }
}

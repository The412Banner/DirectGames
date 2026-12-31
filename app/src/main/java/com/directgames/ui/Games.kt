package com.directgames.ui

import android.icu.text.DisplayContext
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.ULocale
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.directgames.R
import com.directgames.core.GameEntry
import com.directgames.core.GameLayout
import com.directgames.core.Letters
import com.directgames.core.Settings
import com.directgames.core.Words
import com.directgames.stores.Shelf
import com.directgames.stores.StoreId
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** What all layouts of the library show, and what they can ask for. */
internal class Games(
    val all: List<GameEntry>,
    /** So many at the start are installed or kept, the last played first; the others follow by name. */
    val own: Int,
    val front: GameEntry?, val wide: Boolean,
    /** Those that can be streamed. */
    val clouds: Set<String>,
    /** Everything is shown: the rows are the stores. */
    val whole: Boolean,
    val none: String,
    /** Nothing lies over the page, so a trailer may play. */
    val plays: Boolean,
    val onFront: (GameEntry) -> Unit, val onAdd: () -> Unit, val onPlay: (GameEntry) -> Unit, val onDetails: (GameEntry) -> Unit, val onOptions: (GameEntry) -> Unit,
) {
    val at = all.indexOfFirst { it.id == front?.id }
    fun bright(g: GameEntry) = g.here || g.streamed || g.id in clouds
    /** A touch brings a game to the front, the next one starts it or, when it is not installed, opens its page; the controller's focus has already done the first. */
    fun tap(g: GameEntry) { if (g.id != front?.id) onFront(g) else if (g.here) onPlay(g) else onDetails(g) }
    fun hold(g: GameEntry) { onFront(g); onOptions(g) }
}

/** The game a list is moved to and the controller is put on. */
private class Aim(at: Int) {
    var at by mutableIntStateOf(at); private set
    var times by mutableIntStateOf(0); private set
    val focus = FocusRequester()
    fun to(i: Int) { at = i; times++ }
    fun on(i: Int) = if (i == at) focus else null

    @Composable
    fun Follow(scroll: suspend (Int) -> Unit) = LaunchedEffect(times) {
        if (times == 0) return@LaunchedEffect
        scroll(at)
        // What has just come into sight can be chosen a moment later.
        repeat(8) { withFrameNanos { }; if (runCatching { focus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect; delay(40) }
    }
}

private val COVER = RoundedCornerShape(16.dp)
private val SMALL = RoundedCornerShape(13.dp)
private val PLAIN = Color(0xFF151C2E)

/** The library in the layout the user has chosen. [turn] goes up and down with the controller's triggers: to the next letter. [back] goes up when the controller has to come back to the games. */
@Composable
internal fun GamesPage(g: Games, layout: GameLayout, letters: Boolean, turn: Int, back: Int) {
    val aim = remember { Aim(g.at.coerceAtLeast(0)) }
    FocusFirst(aim.focus, g.all.isEmpty())
    // A few games are found without it, and the installed ones are not in order of letters.
    val bar = letters && layout.letters && g.all.size - g.own > 12
    val names = remember(g.all) { g.all.map { it.name } }
    val there = remember(g.all, g.own) { names.drop(g.own).map { Letters.of(it) }.toSet() }
    val now = if (g.at >= g.own) g.front?.let { Letters.of(it.name) } else null
    fun jump(to: Int) { if (to in g.all.indices) { aim.to(to); g.onFront(g.all[to]) } }
    var seen by remember { mutableIntStateOf(turn) }
    LaunchedEffect(turn) {
        val step = turn - seen
        seen = turn
        if (step == 0 || !bar) return@LaunchedEffect
        val at = now?.let(Letters.ALL::indexOf) ?: -1
        val next = if (step > 0) Letters.ALL.drop(at + 1).firstOrNull { it in there } else Letters.ALL.take(maxOf(at, 0)).lastOrNull { it in there }
        if (next != null) jump(Letters.find(names, g.own, next)) else if (step < 0) jump(0)
    }
    var was by remember { mutableIntStateOf(back) }
    LaunchedEffect(back) { if (back != was) { was = back; if (g.at >= 0) aim.to(g.at) } }
    val signs = @Composable { modifier: Modifier, upright: Boolean -> LetterBar(now, there, upright, modifier) { jump(Letters.find(names, g.own, it)) } }
    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent { e -> if (e.key == Key.ButtonStart && g.front != null) { if (e.type == KeyEventType.KeyUp) g.onDetails(g.front); true } else false }) {
        when (layout) {
            GameLayout.SHELF -> ShelfView(g, aim, maxHeight, signs.takeIf { bar })
            GameLayout.ROWS -> RowsView(g, aim, maxHeight)
            GameLayout.WALL -> WallView(g, aim, maxHeight, signs.takeIf { bar })
            GameLayout.LIST -> ListView(g, aim, maxHeight, signs.takeIf { bar })
            GameLayout.SHOWCASE -> ShowcaseView(g, aim, maxWidth, maxHeight)
        }
    }
}

private typealias Bar = @Composable (Modifier, Boolean) -> Unit

// ---- the layouts

/** The chosen game large, all covers on a shelf below: the same page upright and sideways. */
@Composable
private fun ShelfView(g: Games, aim: Aim, height: Dp, bar: Bar?) {
    val list = rememberLazyListState(aim.at)
    aim.Follow { list.scrollToItem(it) }
    // On very low screens the shelf has the page to itself; the rest grows with the room there is.
    val title = height > 230.dp
    val room = height > 340.dp
    val logo: Dp = (height * if (g.wide) 0.17f else 0.2f).coerceIn(44.dp, 110.dp)
    val foot = if (room && g.all.size > 6) 26.dp else 0.dp
    val cover: Dp = (if (g.wide) height - (if (title) logo + 76.dp else 0.dp) - (if (room) 34.dp else 0.dp) - foot - 32.dp else height * 0.4f).coerceIn(90.dp, 320.dp)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
        if (title) Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), horizontalAlignment = if (g.wide) Alignment.Start else Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Title(g.front, g.wide, logo, g.none)
            if (room) Facts(g, !g.wide)
            Buttons(g)
        }
        LazyRow(state = list, contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 14.dp, bottom = if (foot > 0.dp) 10.dp else 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(g.all, key = { _, x -> x.id }) { i, x -> Cover(g, x, (i - g.at).coerceIn(-1, 1), Modifier.height(cover).aspectRatio(2f / 3f), aim.on(i)) }
            item("add") { AddCard(Modifier.height(cover).aspectRatio(2f / 3f), if (g.all.isEmpty()) aim.focus else null, onClick = g.onAdd) }
        }
        if (foot > 0.dp) Row(Modifier.fillMaxWidth().height(foot).padding(start = 24.dp, end = 24.dp, bottom = 4.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            if (bar != null) bar(Modifier.weight(1f).fillMaxHeight(), false) else Place(g, Modifier.weight(1f))
            Name("${g.at + 1} / ${g.all.size}", color = Color.White.copy(alpha = 0.7f), maxLines = 1, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Games side by side under a heading. [from]: where they begin among all. */
private class Band(val title: String, val picture: Int?, val games: List<GameEntry>, val from: List<Int>, val large: Boolean = false)

private fun bands(g: Games): List<Band> {
    val all = g.all.withIndex().toList()
    val rest = all.drop(g.own)
    fun band(title: String, picture: Int?, l: List<IndexedValue<GameEntry>>, large: Boolean = false) = Band(title, picture, l.map { it.value }, l.map { it.index }, large)
    val last = all.take(minOf(g.own, 10))
    val more = all.subList(last.size, g.own)
    return listOfNotNull(band("Continue", null, last, true).takeIf { last.isNotEmpty() || g.all.isEmpty() }, band("Installed", null, more).takeIf { more.isNotEmpty() }) + when {
        rest.isEmpty() -> emptyList()
        g.whole -> StoreId.entries.mapNotNull { s -> rest.filter { it.value.origin?.store == s }.takeIf { it.isNotEmpty() }?.let { band(s.short, s.picture, it) } }
        rest.size <= 12 -> listOf(band("", null, rest))
        else -> rest.groupBy { Letters.of(it.value.name) }.toSortedMap().map { (c, l) -> band("$c", null, l) }
    }
}

/** What was played last in wide pictures, and below it a row for every store, or for every letter of one store. */
@Composable
private fun RowsView(g: Games, aim: Aim, height: Dp) {
    val bands = remember(g.all, g.own, g.whole) { bands(g) }
    val first = remember { bands.indexOfFirst { aim.at in it.from }.coerceAtLeast(0) }
    val list = rememberLazyListState(first)
    aim.Follow { }
    val scope = rememberCoroutineScope()
    val head = height > 300.dp
    val cover = if (g.wide) (height * 0.29f).coerceIn(110.dp, 160.dp) else (height * 0.21f).coerceIn(130.dp, 190.dp)
    val large = cover * 0.86f
    Column(Modifier.fillMaxSize()) {
        if (head) {
            if (g.wide) Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 10.dp), Arrangement.spacedBy(24.dp), Alignment.Bottom) {
                Box(Modifier.width(280.dp)) { Title(g.front, true, 88.dp, g.none) }
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) { Facts(g, false); Buttons(g) }
            } else Column(Modifier.fillMaxWidth().padding(top = (height * 0.12f), bottom = 10.dp, start = 24.dp, end = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                Title(g.front, false, 84.dp, g.none)
                Buttons(g)
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), list, PaddingValues(top = 4.dp, bottom = 10.dp)) {
            itemsIndexed(bands, key = { _, b -> b.title + b.large }) { _, b ->
                val whole = remember { BringIntoViewRequester() }
                val row = rememberLazyListState(b.from.indexOf(aim.at).coerceAtLeast(0))
                // The heading comes along with the games.
                fun shown(x: GameEntry) { g.onFront(x); scope.launch { whole.bringIntoView() } }
                Column(Modifier.bringIntoViewRequester(whole)) {
                    if (b.title.isNotEmpty()) Row(Modifier.padding(start = 24.dp, top = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        if (b.picture != null) Image(painterResource(b.picture), null, Modifier.size(16.dp))
                        Text(b.title, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                        if (!b.large) Name("${b.games.size}", color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.labelLarge)
                    }
                    LazyRow(state = row, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(b.games, key = { _, x -> x.id }) { i, x ->
                            val focus = aim.on(b.from[i])
                            if (b.large) WideCard(g, x, Modifier.height(large).aspectRatio(1.85f), focus) { shown(x) }
                            else Cover(g, x, null, Modifier.height(cover).aspectRatio(2f / 3f), focus) { shown(x) }
                        }
                        if (b.large) item("add") { AddCard(Modifier.height(large).aspectRatio(1f), if (g.all.isEmpty()) aim.focus else null, 1f, g.onAdd) }
                    }
                }
            }
        }
    }
}

/** As many covers as fit; the chosen game stands beside them, upright below them. */
@Composable
private fun WallView(g: Games, aim: Aim, height: Dp, bar: Bar?) {
    val grid = rememberLazyGridState(aim.at)
    aim.Follow { grid.scrollToItem(it) }
    val rows = rememberGridKeys(grid)
    val covers = @Composable { modifier: Modifier ->
        LazyVerticalGrid(GridCells.Adaptive(if (g.wide) 108.dp else 104.dp), modifier.then(rows.keys), grid, PaddingValues(6.dp), horizontalArrangement = Arrangement.spacedBy(11.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            itemsIndexed(g.all, key = { _, x -> x.id }) { i, x -> Cover(g, x, null, rows.tile(i).fillMaxWidth().aspectRatio(2f / 3f), aim.on(i)) }
            item("add") { AddCard(rows.tile(g.all.size).fillMaxWidth().aspectRatio(2f / 3f), if (g.all.isEmpty()) aim.focus else null, 1f, g.onAdd) }
        }
    }
    if (g.wide) Row(Modifier.fillMaxSize().padding(start = 16.dp, end = 10.dp, top = 6.dp), Arrangement.spacedBy(10.dp)) {
        Column(Modifier.width(262.dp).fillMaxHeight().padding(bottom = 10.dp).clip(RoundedCornerShape(22.dp)).background(PLAIN.copy(alpha = 0.8f)).glass(RoundedCornerShape(22.dp), 0.5f)) {
            val front = g.front
            if (front != null && height > 300.dp) Box(Modifier.fillMaxWidth().weight(1f)) { Picture(g, front, Modifier.fillMaxSize().melting(0.6f)) } else Spacer(Modifier.weight(1f))
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), Arrangement.spacedBy(10.dp)) {
                Title(front, true, 58.dp, g.none)
                Facts(g, false)
                Buttons(g, upright = true)
            }
        }
        covers(Modifier.weight(1f).fillMaxHeight())
        bar?.invoke(Modifier.width(22.dp).fillMaxHeight().padding(vertical = 4.dp), true)
    } else Column(Modifier.fillMaxSize().padding(top = 2.dp)) {
        Row(Modifier.fillMaxWidth().weight(1f).padding(start = 10.dp, end = if (bar == null) 10.dp else 4.dp)) {
            covers(Modifier.weight(1f).fillMaxHeight())
            bar?.invoke(Modifier.width(24.dp).fillMaxHeight().padding(vertical = 4.dp), true)
        }
        val front = g.front
        if (front != null) Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp).clip(RoundedCornerShape(22.dp)).background(PLAIN).glass(RoundedCornerShape(22.dp), 0.5f).padding(10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            val picture = rememberPicture(front.picture(), 240, front.artDate)
            if (picture != null) Image(picture, null, Modifier.height(90.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
            Column(Modifier.weight(1f), Arrangement.spacedBy(7.dp)) {
                Name(front.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Facts(g, false)
            }
            Buttons(g, upright = true, few = true, modifier = Modifier.width(IntrinsicSize.Max))
        } else Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { Title(null, false, 44.dp, g.none) }
    }
}

/** The names below each other and one large picture. */
@Composable
private fun ListView(g: Games, aim: Aim, height: Dp, bar: Bar?) {
    val list = rememberLazyListState(aim.at)
    aim.Follow { list.scrollToItem(it) }
    val names = @Composable { modifier: Modifier ->
        LazyColumn(modifier, list, PaddingValues(horizontal = 4.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            itemsIndexed(g.all, key = { _, x -> x.id }) { i, x -> NameLine(g, x, aim.on(i)) }
            item("add") { Line("Add game", icon = { Text("+", Modifier.width(38.dp), textAlign = TextAlign.Center, color = Cyan, style = MaterialTheme.typography.titleLarge) }, focus = if (g.all.isEmpty()) aim.focus else null) { g.onAdd() } }
        }
    }
    if (g.wide) Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 24.dp, top = 4.dp)) {
        names(Modifier.width(346.dp).fillMaxHeight())
        if (bar != null) bar(Modifier.width(24.dp).fillMaxHeight().padding(bottom = 10.dp), true)
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp, bottom = 22.dp), Arrangement.spacedBy(12.dp, Alignment.Bottom)) {
            Title(g.front, true, (height * 0.22f).coerceIn(50.dp, 112.dp), g.none)
            Facts(g, false)
            Buttons(g)
        }
    } else Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(top = height * 0.11f, bottom = 10.dp, start = 24.dp, end = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Title(g.front, false, 80.dp, g.none)
            Buttons(g)
        }
        Row(Modifier.fillMaxWidth().weight(1f).padding(start = 10.dp, end = if (bar == null) 10.dp else 4.dp)) {
            names(Modifier.weight(1f).fillMaxHeight())
            bar?.invoke(Modifier.width(24.dp).fillMaxHeight().padding(vertical = 4.dp), true)
        }
    }
}

/** One game at a time, as large as there is room; a swipe, or left and right, brings the next one. */
@Composable
private fun ShowcaseView(g: Games, aim: Aim, width: Dp, height: Dp) {
    val pager = rememberPagerState(aim.at) { g.all.size + 1 }
    val scope = rememberCoroutineScope()
    val still = !moving()
    var way by remember { mutableStateOf<Job?>(null) }
    fun go(to: Int) {
        val page = to.coerceIn(0, g.all.size)
        if (page < g.all.size) g.onFront(g.all[page])
        way?.cancel()
        way = scope.launch { if (still || abs(page - pager.currentPage) > 3) pager.scrollToPage(page) else pager.animateScrollToPage(page, animationSpec = tween(260)) }
    }
    // Only a finger moves the pages by itself; everything else says where it wants to go.
    val moved by rememberUpdatedState { page: Int -> if (page < g.all.size) g.onFront(g.all[page]) }
    LaunchedEffect(pager) {
        var finger = false
        launch { pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) { way?.cancel(); finger = true } } }
        snapshotFlow { pager.isScrollInProgress to pager.settledPage }.collect { (moves, page) -> if (!moves && finger) { finger = false; moved(page) } }
    }
    aim.Follow { }
    val buttons = remember { FocusRequester() }
    val strip = g.wide && height > 330.dp
    val low = if (g.wide) (if (strip) 100.dp else 14.dp) else 172.dp
    val high = (height - low - 14.dp).coerceAtLeast(120.dp)
    val card = if (g.wide) minOf(width * 0.68f, high * 1.9f) else minOf(width * 0.78f, high * (2f / 3f))
    val tall = if (g.wide) minOf(high, card * 0.62f) else card * 1.5f
    val turned = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val shape = RoundedCornerShape(26.dp)
    val at = pager.targetPage
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().weight(1f).onPreviewKeyEvent { e ->
                if (e.key == Key.ButtonX && g.front != null && at < g.all.size) { if (e.type == KeyEventType.KeyUp) g.onOptions(g.front); true } else false
            },
            contentAlignment = Alignment.Center,
        ) {
            // The controller stays on the middle of the page while the games pass by; a page of its own would lose it with every step.
            val middle = g.all.getOrNull(at)
            Box(
                Modifier.fillMaxWidth().height(tall + 20.dp).focusRequester(aim.focus).focusProperties { if (middle != null) down = buttons }
                    .onPreviewKeyEvent { e ->
                        val step = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 } * turned.toInt()
                        val chosen = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                        if (step != 0 && e.type == KeyEventType.KeyDown) go(pager.targetPage + step)
                        if (chosen && e.type == KeyEventType.KeyUp) { if (middle == null) g.onAdd() else if (middle.here) g.onPlay(middle) else g.onDetails(middle) }
                        step != 0 || chosen
                    }.semantics { contentDescription = middle?.name ?: Words.of("Add game") }.focusable(),
            ) {
            HorizontalPager(pager, Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = ((width - card) / 2).coerceAtLeast(0.dp)), pageSize = PageSize.Fixed(card), beyondViewportPageCount = 1, key = { g.all.getOrNull(it)?.id ?: "add" }, verticalAlignment = Alignment.CenterVertically) { page ->
                val x = g.all.getOrNull(page)
                Box(
                    // The neighbours stand behind, turned a little towards the middle one.
                    Modifier.zIndex(-abs(page - at).toFloat()).size(card, tall).graphicsLayer {
                        val off = ((pager.currentPage - page) + pager.currentPageOffsetFraction).coerceIn(-1.5f, 1.5f)
                        val s = 1f - 0.18f * abs(off).coerceAtMost(1f)
                        scaleX = s; scaleY = s
                        translationX = off * turned * size.width * if (g.wide) 0.3f else 0.02f
                        rotationY = off * turned * 22f
                        cameraDistance = 12f * density
                    }.focusProperties { canFocus = false }
                        .choice(shape, 1.01f, onLong = { x?.let(g::hold) }) { if (page != at) go(page) else if (x == null) g.onAdd() else if (x.here) g.onPlay(x) else g.onDetails(x) }
                        .background(PLAIN).then(if (page == at) Modifier.border(2.5.dp, Brush.linearGradient(listOf(Cyan, Indigo)), shape) else Modifier.border(1.dp, Color.White.copy(alpha = 0.25f), shape)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (x == null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("+", style = MaterialTheme.typography.displayMedium, color = Cyan)
                        Text("Add game", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    } else Picture(g, x, Modifier.fillMaxSize(), upright = !g.wide, trailer = page == at, named = page != at)
                    if (page != at) Box(Modifier.fillMaxSize().background(Night.copy(alpha = 0.45f)))
                    else if (g.wide && x != null) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Night.copy(alpha = 0.9f))))
                }
            }
            }
            if (g.wide && at < g.all.size && g.front != null) Row(Modifier.width(card).height(tall).padding(horizontal = 24.dp, vertical = 20.dp), Arrangement.spacedBy(16.dp), Alignment.Bottom) {
                Box(Modifier.weight(1f)) { Title(g.front, true, (tall * 0.24f).coerceIn(40.dp, 84.dp), "") }
                Buttons(g, focus = buttons, up = aim.focus)
            }
        }
        if (strip) {
            val list = rememberLazyListState()
            LaunchedEffect(at) { (at - 5).coerceAtLeast(0).let { if (still || abs(it - list.firstVisibleItemIndex) > 12) list.scrollToItem(it) else list.animateScrollToItem(it) } }
            // For fingers; the controller has left and right above.
            LazyRow(Modifier.height(100.dp).widthIn(max = width * 0.8f).focusProperties { canFocus = false }, list, PaddingValues(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                itemsIndexed(g.all, key = { _, x -> x.id }) { i, x -> Thumb(x, i == at) { go(i) } }
            }
        } else if (!g.wide) Column(Modifier.fillMaxWidth().height(172.dp).padding(horizontal = 20.dp), Arrangement.spacedBy(11.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            if (at < g.all.size || g.all.isEmpty()) {
                Name(g.front?.name ?: Words.of(g.none), color = Color.White, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                Facts(g, true)
                Buttons(g, focus = buttons, up = aim.focus)
            }
        }
    }
}

// ---- their parts

/** What is known at once about the chosen game: its store, how one has it, where it lies, when it was played. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Facts(g: Games, middle: Boolean) {
    val x = g.front ?: return
    @Composable fun fact(text: String, picture: Int? = null, plain: Boolean = false) = Row(Modifier.background(Night.copy(alpha = 0.7f), RoundedCornerShape(9.dp)).padding(horizontal = 9.dp).height(24.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        if (picture != null) Image(painterResource(picture), null, Modifier.size(13.dp))
        Name(if (plain) text else Words.of(text), color = Color.White.copy(alpha = 0.9f), maxLines = 1, style = MaterialTheme.typography.labelMedium)
    }
    FlowRow(horizontalArrangement = if (middle) Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally) else Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp), maxLines = 2) {
        x.origin?.store?.let { fact(it.short, it.picture) }
        if (x.app != null) fact("Android", plain = true)
        if (x.mac) fact("Mac", plain = true)
        if (x.id in g.clouds) fact("Cloud", R.drawable.cloud)
        if (!x.here) when (remember(x.id) { Shelf.find(x)?.access }) { "owned" -> fact("Owned"); "gamepass" -> fact("Game Pass") }
        if (x.exe.isNotEmpty()) fact(if (x.onCard) "SD card" else "Internal storage")
        val played = remember(x.lastPlayed, Words.language) { if (x.lastPlayed > 0) ago(x.lastPlayed) else null }
        if (played != null) fact("▶  $played", plain = true)
    }
}

/** "Today", "Yesterday", "3 weeks ago", in the app's language. */
internal fun ago(time: Long, now: Long = System.currentTimeMillis()): String? = runCatching {
    fun day(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
    val days = ChronoUnit.DAYS.between(day(time), day(now))
    val f = RelativeDateTimeFormatter.getInstance(ULocale(Words.language), null, RelativeDateTimeFormatter.Style.LONG, DisplayContext.CAPITALIZATION_FOR_STANDALONE)
    fun past(n: Long, unit: RelativeDateTimeFormatter.RelativeUnit) = f.format(n.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
    when {
        days <= 0 -> f.format(RelativeDateTimeFormatter.Direction.THIS, RelativeDateTimeFormatter.AbsoluteUnit.DAY)
        days == 1L -> f.format(RelativeDateTimeFormatter.Direction.LAST, RelativeDateTimeFormatter.AbsoluteUnit.DAY)
        days < 14 -> past(days, RelativeDateTimeFormatter.RelativeUnit.DAYS)
        days < 60 -> past(days / 7, RelativeDateTimeFormatter.RelativeUnit.WEEKS)
        days < 730 -> past(days / 30, RelativeDateTimeFormatter.RelativeUnit.MONTHS)
        else -> past(days / 365, RelativeDateTimeFormatter.RelativeUnit.YEARS)
    }
}.getOrNull()?.replaceFirstChar { it.uppercase() }

/** Glass alone is lost on a bright picture. */
private val DARK = Modifier.background(Night.copy(alpha = 0.42f), RoundedCornerShape(50))

/** What can be done with the chosen game. [upright]: below each other; [few]: without the options, where there is little room. [up]: where the controller goes from here. */
@Composable
private fun Buttons(g: Games, modifier: Modifier = Modifier, upright: Boolean = false, few: Boolean = false, focus: FocusRequester? = null, up: FocusRequester? = null) {
    val front = g.front
    val keys = modifier.onPreviewKeyEvent { e -> if (e.key == Key.ButtonX && front != null) { if (e.type == KeyEventType.KeyUp) g.onOptions(front); true } else false }.then(if (up != null) Modifier.focusProperties { this.up = up } else Modifier)
    // What is not installed is installed from its page, where its size and the rest stand.
    val first = front?.main?.takeIf { it != "Install" }
    if (front == null) { PillButton("Add game", modifier, main = true, focus = focus, onClick = g.onAdd); return }
    if (upright) Column(keys, Arrangement.spacedBy(8.dp)) {
        val each = Modifier.fillMaxWidth()
        if (first != null) PillButton(first, each, main = true, focus = focus) { g.onPlay(front) }
        if (front.here && !few) PillButton("Options", each, sign = "X") { g.onOptions(front) }
        PillButton("Details", each, main = first == null, sign = "Start".takeIf { !few }, focus = focus.takeIf { first == null }) { g.onDetails(front) }
    } else Row(keys, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (first != null) PillButton(first, main = true, focus = focus) { g.onPlay(front) }
        if (front.here) PillButton("Options", DARK, sign = "X") { g.onOptions(front) }
        PillButton("Details", if (first == null) Modifier else DARK, main = first == null, sign = "Start", focus = focus.takeIf { first == null }) { g.onDetails(front) }
    }
}

/** One cover. On the shelf the chosen one stands forward and turns with the sway, its neighbours lean away from it ([side]); elsewhere ([side] null) all stand straight. */
@Composable
private fun Cover(g: Games, game: GameEntry, side: Int?, modifier: Modifier, focus: FocusRequester? = null, onFocus: () -> Unit = { g.onFront(game) }) {
    val shape = if (side != null) COVER else SMALL
    val picture = rememberPicture(game.picture(), 420, game.artDate)
    val deep = side != null && Settings.art == "3d" && moving()
    // The store's own picture comes when the cover does.
    LaunchedEffect(game.id) { if (game.origin != null && !game.cover.isFile) { delay(150); withContext(Shelf.few) { Shelf.fetch(game, false) } } }
    val lean by animateFloatAsState(if (!deep) 0f else side!! * -16f, tween(260), label = "lean")
    val near by animateFloatAsState(if (side == null || side == 0) 1f else 0.9f, if (moving()) tween(260) else snap(), label = "near")
    val front = deep && side == 0
    Box(
        modifier.then(if (side == null) Modifier else Modifier.graphicsLayer { cameraDistance = 9f * density; rotationY = lean + if (front) Sway.x * 7f else 0f; rotationX = if (front) Sway.y * -4f else 0f; scaleX = near; scaleY = near })
            .options(g, game)
            .choice(shape, 1.05f, focus, onFocus, { g.hold(game) }) { g.tap(game) }.background(PLAIN).glass(shape)
            .then(if (side == null && game.id == g.front?.id) Modifier.border(2.5.dp, Brush.linearGradient(listOf(Cyan, Indigo)), shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (picture != null && game.cover.isFile) Image(picture, game.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (g.bright(game)) 1f else 0.55f)
        else Column(Modifier.fillMaxSize().padding(10.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            if (picture != null) Image(picture, null, Modifier.fillMaxWidth(0.55f).aspectRatio(1f))
            Name(game.name, Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        }
        Tags(game, game.id in g.clouds, Modifier.align(Alignment.BottomStart).padding(6.dp))
        // A light that wanders over the front cover.
        if (front) Box(Modifier.fillMaxSize().drawBehind {
            val at = size.width * (0.5f + Sway.x * 0.6f)
            drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), Color.Transparent), Offset(at - size.width * 0.5f, 0f), Offset(at + size.width * 0.5f, size.height)))
        })
    }
}

/** The controller's X on a game. */
private fun Modifier.options(g: Games, game: GameEntry) = onPreviewKeyEvent { e -> if (e.key == Key.ButtonX && e.type == KeyEventType.KeyUp) { g.hold(game); true } else false }

/** A game with its wide picture and its logo on it. */
@Composable
private fun WideCard(g: Games, game: GameEntry, modifier: Modifier, focus: FocusRequester?, onFocus: () -> Unit) = Box(
    modifier.options(g, game).choice(SMALL, 1.04f, focus, onFocus, { g.hold(game) }) { g.tap(game) }.background(PLAIN)
        .border(if (game.id == g.front?.id) 2.5.dp else 1.dp, if (game.id == g.front?.id) Brush.linearGradient(listOf(Cyan, Indigo)) else Brush.linearGradient(listOf(Color.White.copy(alpha = 0.3f), Color.White.copy(alpha = 0.12f))), SMALL),
) {
    Picture(g, game, Modifier.fillMaxSize(), named = true)
    val logo = rememberPicture(game.logo.takeIf { it.isFile }, 320, game.artDate)
    if (logo != null && game.art.isFile) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Night.copy(alpha = 0.75f))))
        Image(logo, null, Modifier.align(Alignment.BottomStart).padding(11.dp).fillMaxWidth(0.52f).fillMaxHeight(0.42f), alignment = Alignment.BottomStart)
    }
    if (game.onCard || game.id in g.clouds) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).background(Color(0xD90B0F1A), RoundedCornerShape(7.dp)).padding(horizontal = 5.dp).height(20.dp), contentAlignment = Alignment.Center) {
        if (game.onCard) Name("SD", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 12.sp) else Image(painterResource(R.drawable.cloud), null, Modifier.size(12.dp))
    }
}

/** A game's wide picture, else its cover; [upright] the cover. With the trailer over it, where trailers are wanted. */
@Composable
private fun Picture(g: Games, game: GameEntry, modifier: Modifier, upright: Boolean = false, trailer: Boolean = true, named: Boolean = false) {
    Shelf.pictures
    val art = game.art.takeIf { !upright && it.isFile }
    val picture = rememberPicture(art ?: game.picture(), if (art != null) 1280 else 640, game.artDate)
    LaunchedEffect(game.id) { if (game.origin != null && !game.cover.isFile) withContext(Shelf.few) { Shelf.fetch(game, false) } }
    Box(if (named) modifier.semantics { contentDescription = game.name } else modifier, contentAlignment = Alignment.Center) {
        Crossfade(picture, animationSpec = if (moving()) tween(300) else snap(), label = "picture") { p -> if (p != null) Image(p, null, Modifier.fillMaxSize(), alignment = if (art == null && !upright) BiasAlignment(0f, -0.5f) else Alignment.Center, contentScale = ContentScale.Crop) }
        if (picture == null) Name(game.name, Modifier.padding(14.dp), textAlign = TextAlign.Center, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (trailer && g.plays && Settings.previews && game.id == g.front?.id) Preview(game, Modifier.fillMaxSize())
    }
}

/** Fades out towards its lower edge. */
private fun Modifier.melting(from: Float) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(from to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

/** One game of the list. */
@Composable
private fun NameLine(g: Games, game: GameEntry, focus: FocusRequester?) {
    val chosen = game.id == g.front?.id
    val shape = RoundedCornerShape(14.dp)
    val picture = rememberPicture(game.picture(), 120, game.artDate)
    LaunchedEffect(game.id) { if (game.origin != null && !game.cover.isFile) { delay(150); withContext(Shelf.few) { Shelf.fetch(game, false) } } }
    Row(
        Modifier.fillMaxWidth().options(g, game).choice(shape, 1.01f, focus, { g.onFront(game) }, { g.hold(game) }) { g.tap(game) }
            .then(if (chosen) Modifier.background(Brush.horizontalGradient(listOf(Cyan.copy(alpha = 0.3f), Indigo.copy(alpha = 0.22f)))).border(2.dp, Cyan, shape) else Modifier)
            .height(52.dp).padding(start = 7.dp, end = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(39.dp).clip(RoundedCornerShape(9.dp)).background(PLAIN)) { if (picture != null) Image(picture, null, Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -0.55f), contentScale = ContentScale.Crop) }
        Name(game.name, Modifier.weight(1f), color = Color.White.copy(alpha = if (chosen || g.bright(game)) 1f else 0.62f), fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        if (game.onCard) Name("SD", color = Color.White.copy(alpha = 0.65f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
        if (game.id in g.clouds) Image(painterResource(R.drawable.cloud), null, Modifier.size(14.dp))
        game.origin?.let { Image(painterResource(it.store.picture), null, Modifier.size(15.dp)) }
    }
}

@Composable
private fun Thumb(game: GameEntry, chosen: Boolean, onClick: () -> Unit) {
    val picture = rememberPicture(game.picture(), 140, game.artDate)
    val shape = RoundedCornerShape(9.dp)
    LaunchedEffect(game.id) { if (game.origin != null && !game.cover.isFile) { delay(150); withContext(Shelf.few) { Shelf.fetch(game, false) } } }
    Box(Modifier.height(if (chosen) 76.dp else 64.dp).aspectRatio(2f / 3f).choice(shape, 1f, onClick = onClick).background(PLAIN).then(if (chosen) Modifier.border(2.5.dp, Cyan, shape) else Modifier)) {
        if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (chosen) 1f else 0.75f)
    }
}

@Composable
private fun AddCard(modifier: Modifier, focus: FocusRequester? = null, size: Float = 0.9f, onClick: () -> Unit) {
    val shape = if (size == 1f) SMALL else COVER
    Column(modifier.scale(size).choice(shape, 1.05f, focus, onClick = onClick).glass(shape).padding(8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text("+", style = MaterialTheme.typography.displaySmall, color = Cyan)
        Text("Add game", color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The letters games begin with; a finger on them, also a moving one, brings the first game with that letter. The controller has its triggers for it. */
@Composable
private fun LetterBar(now: Char?, there: Set<Char>, upright: Boolean, modifier: Modifier, onLetter: (Char) -> Unit) {
    val turned = LocalLayoutDirection.current == LayoutDirection.Rtl && !upright
    val pick by rememberUpdatedState(onLetter)
    val keys = showsKeys()
    @Composable fun sign(c: Char, m: Modifier, size: Float) = Box(m.then(if (c == now) Modifier.background(Cyan, RoundedCornerShape(7.dp)) else Modifier), contentAlignment = Alignment.Center) {
        Name("$c", color = if (c == now) Color(0xFF00252C) else Color.White.copy(alpha = if (c in there) 0.8f else 0.28f), fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = size.sp, maxLines = 1, softWrap = false)
    }
    val touch = Modifier.pointerInput(upright, turned) {
        awaitEachGesture {
            var last = -1
            fun at(p: Offset) {
                val part = if (upright) p.y / size.height else (p.x / size.width).let { if (turned) 1f - it else it }
                val i = (part * Letters.ALL.length).toInt().coerceIn(0, Letters.ALL.lastIndex)
                if (i != last) { last = i; pick(Letters.ALL[i]) }
            }
            val down = awaitFirstDown()
            down.consume(); at(down.position)
            while (true) {
                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (c.changedToUp() || !c.pressed) { c.consume(); break }
                c.consume(); at(c.position)
            }
        }
    }
    BoxWithConstraints(modifier) {
        val letter = ((if (upright) maxHeight else maxWidth) / Letters.ALL.length).value
        val size = minOf(if (upright) letter * 0.82f else letter * 0.8f, 12.5f)
        if (upright) Column(touch.fillMaxSize()) { for (c in Letters.ALL) sign(c, Modifier.fillMaxWidth().weight(1f), size) }
        else Row(Modifier.fillMaxSize(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            if (keys) KeySign("L2")
            Row(touch.weight(1f).fillMaxHeight()) { for (c in Letters.ALL) sign(c, Modifier.weight(1f).fillMaxHeight(), size) }
            if (keys) KeySign("R2")
        }
    }
}

/** Where one is on the shelf. */
@Composable
private fun Place(g: Games, modifier: Modifier) {
    val part by animateFloatAsState(if (g.all.size < 2) 0f else g.at.coerceAtLeast(0) / (g.all.size - 1f), if (moving()) tween(200) else snap(), label = "place")
    val turned = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.height(4.dp)) {
        val long = maxOf(size.width / g.all.size.coerceAtLeast(1), 34.dp.toPx())
        val round = CornerRadius(size.height / 2)
        drawRoundRect(Color.White.copy(alpha = 0.16f), cornerRadius = round)
        drawRoundRect(Cyan, Offset((size.width - long) * if (turned) 1f - part else part, 0f), Size(long, size.height), round)
    }
}

// ---- the choice

/** How the library looks, for each way the phone is held. */
@Composable
internal fun GameLayoutSheet(wide: Boolean, onChange: () -> Unit, onClose: () -> Unit) {
    var tab by remember { mutableIntStateOf(if (wide) 0 else 1) }
    var version by remember { mutableIntStateOf(0) }
    val now = remember(tab, version) { Settings.gameLayout(tab == 0) }
    fun change(what: () -> Unit) { what(); version++; onChange() }
    Sheet("Layout", onClose, tabs = listOf("Landscape", "Portrait"), tab = tab, onTab = { tab = it }, width = 660.dp) {
        val across = if (wide) GameLayout.entries.size else 3
        for (row in GameLayout.entries.chunked(across)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (l in row) {
                val shape = RoundedCornerShape(15.dp)
                Column(
                    Modifier.weight(1f).choice(shape, 1.03f) { change { Settings.setGameLayout(tab == 0, l) } }.background(if (l == now) Cyan.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.05f))
                        .then(if (l == now) Modifier.border(2.dp, Cyan, shape) else Modifier).padding(vertical = 9.dp, horizontal = 6.dp),
                    Arrangement.spacedBy(7.dp), Alignment.CenterHorizontally,
                ) {
                    Sketch(l, tab == 0)
                    Text(l.title, color = Color.White, fontWeight = if (l == now) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                }
            }
            repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
        }
        if (now.letters) Line("A–Z", onOff(Settings.letters(now))) { change { Settings.setLetters(now, !Settings.letters(now)) } }
    }
}

/** A layout in a few boxes. */
@Composable
private fun Sketch(l: GameLayout, wide: Boolean) = Canvas((if (wide) Modifier.fillMaxWidth().aspectRatio(1.65f) else Modifier.height(104.dp).aspectRatio(0.6f)).clip(RoundedCornerShape(8.dp)).background(Night)) {
    // Drawn on a sheet of 140 x 85, upright of 72 x 120.
    val k = size.width / if (wide) 140f else 72f
    fun box(x: Number, y: Number, w: Number, h: Number, on: Boolean = false, pale: Boolean = false) = drawRoundRect(if (on) Cyan else Color.White.copy(alpha = if (pale) 0.14f else 0.32f), Offset(x.toFloat() * k, y.toFloat() * k), Size(w.toFloat() * k, h.toFloat() * k), CornerRadius(3 * k))
    if (wide) when (l) {
        GameLayout.SHELF -> { box(8, 16, 34, 8); box(8, 28, 18, 7, true); for (i in 0..4) box(8 + i * 27, if (i == 0) 41 else 46, 23, if (i == 0) 38 else 33, i == 0) }
        GameLayout.ROWS -> { box(8, 8, 34, 8); for (i in 0..2) box(8 + i * 46, 22, 42, 23, i == 0); for (i in 0..6) box(8 + i * 19, 52, 15, 24) }
        GameLayout.WALL -> { box(6, 8, 38, 69, pale = true); box(11, 64, 28, 8, true); for (y in 0..2) for (i in 0..4) box(50 + i * 17, 8 + y * 24, 14, 21, i + y == 0) }
        GameLayout.LIST -> { for (i in 0..5) box(6, 8 + i * 12, 52, 9, i == 1); box(66, 8, 68, 69, pale = true); box(73, 60, 28, 9, true) }
        GameLayout.SHOWCASE -> { box(-14, 16, 40, 34); box(114, 16, 40, 34); box(24, 10, 92, 46, true); for (i in 0..6) box(29 + i * 12, 63, 9, 14) }
    } else when (l) {
        GameLayout.SHELF -> { box(17, 46, 38, 7); box(24, 57, 24, 7, true); box(6, 70, 28, 42, true); box(38, 74, 25, 37); box(67, 74, 25, 37) }
        GameLayout.ROWS -> { box(17, 20, 38, 8); box(6, 38, 44, 24, true); box(54, 38, 44, 24); for (y in 0..1) for (i in 0..3) box(6 + i * 20, 69 + y * 28, 16, 23) }
        GameLayout.WALL -> { for (y in 0..3) for (i in 0..3) box(5 + i * 16, 7 + y * 23, 13, 19, i + y == 0); box(5, 100, 62, 14, pale = true) }
        GameLayout.LIST -> { box(17, 14, 38, 8); box(24, 26, 24, 7, true); for (i in 0..5) box(5, 41 + i * 12.5f, 62, 9.5f, i == 0) }
        GameLayout.SHOWCASE -> { box(-26, 16, 30, 62); box(68, 16, 30, 62); box(9, 10, 54, 76, true); box(18, 94, 36, 7); box(24, 105, 24, 7) }
    }
}

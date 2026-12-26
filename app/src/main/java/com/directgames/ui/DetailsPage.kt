package com.directgames.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.directgames.core.Details
import com.directgames.core.GameEntry
import com.directgames.core.Settings
import com.directgames.core.Words
import com.directgames.play.whole
import com.directgames.stores.Owned
import com.directgames.stores.Shelf
import com.directgames.stores.StoreId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A button of the page; the first one is the main one. [sign]: the controller's button for it. */
class PageButton(val text: String, val sign: String? = null, val run: () -> Unit)

/** [lead] gives way when there is not enough room for both. */
private class Fact(val name: String, val value: String, val lead: String = "")

private val StoreId.colour get() = when (this) { StoreId.STEAM -> Color(0xFF1A6FA8); StoreId.EPIC -> Color(0xFFE5E7EB); StoreId.GOG -> Color(0xFF86328A); StoreId.AMAZON -> Color(0xFFB45309); StoreId.XBOX -> Color(0xFF107C10); StoreId.EA -> Color(0xFFE03A3A); StoreId.UBISOFT -> Color(0xFF3B5BDB) }
private val PALE = Color(0xFFE2E8F2)

/** Everything about one game. It shows what is known at once and fills in what the stores say. */
@Composable
fun DetailsPage(game: GameEntry, owned: Owned?, acts: List<PageButton>, onClose: () -> Unit) {
    val context = LocalContext.current
    val language = Words.language
    var info by remember(game.id) { mutableStateOf(Details.Info()) }
    var lost by remember(game.id) { mutableStateOf(emptySet<String>()) }
    var bytes by remember(game.id, game.exe) { mutableStateOf(Details.size(game)) }
    var room by remember { mutableStateOf<Pair<String, Long>?>(null) }
    LaunchedEffect(game.id, game.steam, language) {
        withContext(Dispatchers.IO) {
            val known = Details.known(game, owned, language)
            if (known != null) info = known.info
            if (known == null || known.old) runCatching { Details.load(game, owned, language) }.onFailure { android.util.Log.w("DirectGames", "details of ${game.name}", it) }.getOrNull()?.let { if (isActive) info = it }
        }
    }
    LaunchedEffect(game.id, game.exe) { withContext(Dispatchers.IO) { runCatching { Details.measure(game, owned) { isActive } }.getOrNull()?.let { bytes = it } } }
    LaunchedEffect(game.exe) { withContext(Dispatchers.IO) { room = runCatching { Details.room(context) }.getOrNull() } }
    // An installed game's pictures are the finder's and the user's business.
    LaunchedEffect(game.id) { if (game.exe.isEmpty() && game.origin != null) withContext(Shelf.few) { Shelf.fetch(game, true) } }

    val shots = info.shots.filter { it.small !in lost }
    var large by remember(game.id) { mutableStateOf<Int?>(null) }
    var closed by remember { mutableIntStateOf(0) }
    fun close() { if (large != null) { large = null; closed++ } else onClose() }
    val facts = listOfNotNull(
        bytes?.let { Fact("Size", Words.of(size(it))) }, room?.let { (name, n) -> Fact("Free", Words.of(size(n)), Words.of(name)) },
        info.language?.let { Words.languages[it] }?.let { Fact("Language", it) }, info.controller?.let { Fact("Controller", Words.of(if (it == "yes") "Yes" else "Partly")) },
    )

    Dialog(::close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { SameSize {
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.whole() }
        val main = remember { FocusRequester() }
        val back = remember { FocusRequester() }
        var last by remember(game.id) { mutableIntStateOf(0) }
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val focus = LocalFocusManager.current
        FocusFirst(main, listOf(game.id, acts.first().text))
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Night).onPreviewKeyEvent { e ->
                val act = if (e.key == Key.ButtonX) acts.firstOrNull { it.sign == "X" } else null
                val step = shoulder(e)
                if (large != null) false
                else if (act != null) { if (e.type == KeyEventType.KeyUp) act.run(); true }
                else if (step != 0) { if (e.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollTo(if (step > 0) scroll.maxValue else 0) }; true }
                else false
            }.onKeyEvent { e ->
                // Below the last thing that can be chosen there may be more to read.
                if (e.key != Key.DirectionDown || e.type != KeyEventType.KeyDown || large != null) false
                else { if (!focus.moveFocus(FocusDirection.Down)) scope.launch { scroll.animateScrollTo(scroll.maxValue) }; true }
            },
        ) {
            val wide = maxWidth > maxHeight
            val high = maxHeight
            val across = maxWidth
            val art = if (wide) high * 0.69f else minOf(across * 0.78f, high * 0.45f)
            val side = if (wide) 32.dp else 20.dp
            Shelf.pictures
            val file = game.art.takeIf { Settings.art != "off" && it.isFile }
            if (file == null) Backdrop(if (Settings.art == "off") null else game.picture())
            // Going back up to the buttons shows the page from its top again.
            val buttons = Modifier.onFocusChanged { if (it.hasFocus && scroll.value > 0) scope.launch { delay(50); scroll.animateScrollTo(0) } }
            Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
                if (file != null) Art(file, game.artDate, wide, art)
                Column(Modifier.fillMaxWidth().safeDrawingPadding()) {
                    if (wide) {
                        Column(Modifier.fillMaxWidth(0.58f).heightIn(min = high * 0.67f).padding(start = side, top = 62.dp), Arrangement.spacedBy(12.dp, Alignment.Bottom)) {
                            Headline(game, (high * 0.19f).coerceIn(56.dp, 110.dp), 0.dp)
                            Chips(game, info)
                            info.text?.let { Name(it, color = PALE, style = MaterialTheme.typography.bodyMedium) }
                            Row(buttons, Arrangement.spacedBy(12.dp)) { acts.forEachIndexed { i, a -> PillButton(a.text, Modifier.widthIn(min = 116.dp), main = i == 0, focus = if (i == 0) main else null, sign = a.sign, onClick = a.run) } }
                        }
                        Row(Modifier.padding(start = side, end = side, top = 18.dp, bottom = 18.dp), Arrangement.spacedBy(20.dp)) {
                            if (shots.isNotEmpty()) Shots(shots, 99.dp, 0.dp, last, back, Modifier.weight(1f), { lost = lost + it }) { last = it; large = it }
                            Facts(facts, if (shots.isEmpty()) 4 else 2, Modifier.weight(1f))
                        }
                    } else {
                        Column(Modifier.fillMaxWidth().padding(start = side, end = side, top = if (file == null) 80.dp else maxOf(art - 128.dp, 60.dp)), Arrangement.spacedBy(14.dp)) {
                            Headline(game, 88.dp, 88.dp)
                            Chips(game, info)
                            Row(buttons.fillMaxWidth(), Arrangement.spacedBy(12.dp)) { acts.forEachIndexed { i, a -> PillButton(a.text, Modifier.weight(1f), main = i == 0, focus = if (i == 0) main else null, sign = a.sign, onClick = a.run) } }
                            info.text?.let { Name(it, Modifier.padding(top = 2.dp), color = PALE, style = MaterialTheme.typography.bodyLarge) }
                        }
                        if (shots.isNotEmpty()) Shots(shots, across * 0.375f, side, last, back, Modifier.padding(top = 18.dp), { lost = lost + it }) { last = it; large = it }
                        Facts(facts, 2, Modifier.padding(start = side, end = side, top = 18.dp, bottom = 24.dp))
                    }
                }
            }
            Back(Modifier.safeDrawingPadding().padding(start = 16.dp, top = 12.dp), onClose)
            val now = large?.let(shots::getOrNull)
            if (now != null) Large(now, { step -> large = (large!! + step).coerceIn(0, shots.lastIndex); last = large!! }, ::close)
            LaunchedEffect(closed) { if (closed > 0) runCatching { back.requestFocus() } }
        }
    } }
}

/** The wide picture at the page's top, melting into the page; sideways also to the side the text is on. */
@Composable
private fun Art(file: File, version: Long, wide: Boolean, height: Dp) = Box(Modifier.fillMaxWidth().height(height)) {
    val picture = rememberPicture(file, 1920, version) ?: return@Box
    Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    if (wide) {
        val stops = listOf(0f to 1f, 0.1f to 1f, 0.42f to 0.52f, 0.76f to 0f)
        val turned = LocalLayoutDirection.current == LayoutDirection.Rtl
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(*(if (turned) stops.reversed().map { (x, a) -> 1f - x to a } else stops).map { (x, a) -> x to Night.copy(alpha = a) }.toTypedArray())))
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient((if (wide) 0.55f else 0.42f) to Color.Transparent, 0.97f to Night, 1f to Night)))
}

@Composable
private fun Back(modifier: Modifier, onClick: () -> Unit) {
    val name = Words.of("Back")
    val turned = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(modifier.choice(CircleShape, 1.05f, onClick = onClick).background(Night.copy(alpha = 0.45f)).background(Color.White.copy(alpha = 0.14f)).size(46.dp).semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(9.dp, 16.dp)) {
            val (from, to) = if (turned) 0f to size.width else size.width to 0f
            for (y in listOf(0f, size.height)) drawLine(Color.White, Offset(from, y), Offset(to, size.height / 2), 2.4.dp.toPx(), StrokeCap.Round)
        }
    }
}

/** The game's logo in its [height], or its name, standing on the ground of [least]. */
@Composable
private fun Headline(game: GameEntry, height: Dp, least: Dp) {
    Shelf.pictures
    if (Settings.art != "off" && game.logo.isFile) Title(game, true, height, "")
    else Box(Modifier.heightIn(min = least), contentAlignment = Alignment.BottomStart) { Name(game.name, color = Color.White, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineLarge) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(game: GameEntry, info: Details.Info) {
    val store = game.origin?.store
    val all = listOfNotNull(info.genre, info.developer, info.year)
    if (store == null && all.isEmpty()) return
    @Composable fun chip(text: String, colour: Color) = Name(text, Modifier.background(colour, RoundedCornerShape(50)).padding(horizontal = 11.dp, vertical = 4.dp), color = if (colour.alpha == 1f && colour.luminance() > 0.5f) Night else Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        store?.let { chip(it.short, it.colour) }
        for (t in all) chip(t, Color.White.copy(alpha = 0.14f))
    }
}

/** The screenshots in a row that can be moved. [last]: the one that was looked at. */
@Composable
private fun Shots(shots: List<Details.Shot>, height: Dp, side: Dp, last: Int, back: FocusRequester, modifier: Modifier, onLost: (String) -> Unit, onOpen: (Int) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(last) { if (list.layoutInfo.visibleItemsInfo.let { v -> v.isNotEmpty() && v.none { it.index == last } }) list.scrollToItem(last) }
    val shape = RoundedCornerShape(12.dp)
    LazyRow(modifier, list, PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(shots, key = { _, s -> s.small }) { i, s ->
            val picture = shot(s.small) { onLost(s.small) }
            val name = Words.of("Screenshot")
            Box(Modifier.height(height).aspectRatio(16f / 9f).choice(shape, 1f, if (i == last) back else null) { onOpen(i) }.background(Color.White.copy(alpha = 0.08f)).semantics { contentDescription = name }) {
                if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
    }
}

/** A picture of the net, kept as a file; [onLost] when it cannot be had. */
@Composable
private fun shot(url: String, width: Int = 600, onLost: () -> Unit = {}) = key(url) {
    val file by produceState<File?>(null) { value = withContext(Shelf.few) { Details.picture(url) }; if (value == null) onLost() }
    rememberPicture(file, width)
}

@Composable
private fun Facts(facts: List<Fact>, across: Int, modifier: Modifier) = Column(modifier, Arrangement.spacedBy(8.dp)) {
    for (row in facts.chunked(across)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for (f in row) Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 12.dp, vertical = 7.dp)) {
            Text(f.name, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val style = MaterialTheme.typography.bodyMedium
                if (f.lead.isNotEmpty()) Name(f.lead, Modifier.weight(1f, fill = false), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = style)
                Name(f.value, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = style)
            }
        }
        repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** One screenshot over the whole page. A touch, A or B closes it; left and right show the next one. */
@Composable
private fun Large(shot: Details.Shot, onStep: (Int) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    FocusFirst(focus, Unit)
    val small = shot(shot.small)
    val full = shot(shot.full, 1920)
    val name = Words.of("Screenshot")
    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { e ->
            val step = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; Key.DirectionUp, Key.DirectionDown -> 0; else -> shoulder(e).takeIf { it != 0 } }
            if (step != null && step != 0 && e.type == KeyEventType.KeyDown) onStep(step)
            step != null
        }.choice(RectangleShape, 1f, focus, onClick = onClose).background(Color(0xFF05070C)).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) { (full ?: small)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } }
}

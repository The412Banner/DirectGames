package com.directgames.ui

import android.graphics.BitmapFactory
import com.directgames.core.Words
import android.os.Build
import android.provider.Settings as SystemSettings
import android.view.InputDevice
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.directgames.play.whole
import com.directgames.play.Pads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

val Night = Color(0xFF0B0F1A)
val Cyan = Color(0xFF22D3EE)
val Indigo = Color(0xFF6366F1)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Cyan, onPrimary = Color(0xFF00252C), secondary = Indigo, onSecondary = Color.White, background = Night, onBackground = Color.White,
        surface = Color(0xFF131A2A), onSurface = Color.White, onSurfaceVariant = Color(0xFFB6C2D9), outline = Color(0x40FFFFFF), error = Color(0xFFFF8A8A),
    ),
) {
    val stays = remember { Stays() }
    CompositionLocalProvider(LocalStays provides stays) { SameSize(content); Forget(stays) }
}

/** What a [Sheet] remembers while another one takes its place: where its list stands and the line that was used last. */
class Stay {
    val place = ListPlace()
    val list = LazyListState()
    val lines = LineMemory()
}

/** Remembered until no sheet is open any more. */
class Stays {
    private val all = HashMap<Any, Stay>()
    var open by mutableIntStateOf(0)
    fun of(key: Any) = all.getOrPut(key) { Stay() }
    fun clear() = all.clear()
}

val LocalStays = staticCompositionLocalOf { Stays() }
val LocalStay = staticCompositionLocalOf<Stay?> { null }

/** One sheet goes and the next one comes in the same step, so this sees none open only when that is so. */
@Composable
private fun Forget(stays: Stays) { if (stays.open == 0) SideEffect { if (stays.open == 0) stays.clear() } }

/** Points to an inch of real screen, and the size of letters against Android's usual one, for everybody. */
private const val POINTS = 162f
private const val LETTERS = 0.86f

/**
 * Everything is equally large on every screen, whatever sizes are chosen in Android's settings: it
 * goes by the screen's real size, kept within what fits a small phone and a television. The app's
 * language says from which side it is read; a window of its own would take both from the phone.
 */
@Composable
fun SameSize(content: @Composable () -> Unit) {
    val m = LocalContext.current.resources.displayMetrics
    LocalConfiguration.current
    val short = minOf(m.widthPixels, m.heightPixels).toFloat()
    val inch = minOf(m.xdpi, m.ydpi).takeIf { it in 90f..900f } ?: m.densityDpi.toFloat()
    val points = (short / inch * POINTS).coerceIn(430f, 560f)
    CompositionLocalProvider(
        LocalDensity provides remember(short, points) { Density(short / points, LETTERS) },
        androidx.compose.ui.platform.LocalLayoutDirection provides if (Words.rightToLeft) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr, content = content,
    )
}

/** True unless Android's animations are switched off. */
@Composable
fun moving(): Boolean {
    val c = LocalContext.current
    return remember { SystemSettings.Global.getFloat(c.contentResolver, SystemSettings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
}

/** A sheet of glass: light from above, a bright edge. */
fun Modifier.glass(shape: Shape = RoundedCornerShape(20.dp), strength: Float = 1f) = this
    .clip(shape)
    .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f * strength), Color.White.copy(alpha = 0.06f * strength))))
    .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.16f)), start = Offset.Zero, end = Offset.Infinite), shape)

/** Anything that can be chosen: grows a little and glows while the controller is on it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.choice(shape: Shape = RoundedCornerShape(14.dp), grow: Float = 1.03f, focus: FocusRequester? = null, onFocus: () -> Unit = {}, onLong: (() -> Unit)? = null, enabled: Boolean = true, /** Only passing by here, the focus is not shown. */ wait: Boolean = false, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val has by source.collectIsFocusedAsState()
    var stayed by remember { mutableStateOf(!wait) }
    if (wait) LaunchedEffect(has) { stayed = false; if (has) { delay(150); stayed = true } }
    val focused = has && stayed
    val size by animateFloatAsState(if (focused) grow else 1f, if (moving()) tween(140) else snap(), label = "size")
    LaunchedEffect(focused) { if (focused) onFocus() }
    return this
        .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
        .scale(size)
        .clip(shape)
        .then(if (focused) Modifier.border(2.5.dp, Brush.linearGradient(listOf(Cyan, Indigo)), shape) else Modifier)
        .combinedClickable(source, ripple(), enabled = enabled, role = Role.Button, onLongClick = onLong, onClick = onClick)
}

/** A picture from a file, read off the main thread and no larger than needed. */
@Composable
fun rememberPicture(file: File?, width: Int, version: Any? = null): ImageBitmap? {
    var picture by remember(file?.path) { mutableStateOf<ImageBitmap?>(null) }
    // A store's picture has arrived.
    com.directgames.stores.Shelf.pictures
    LaunchedEffect(file?.path, file?.lastModified(), version) {
        picture = withContext(Dispatchers.IO) {
            if (file == null || !file.isFile) null else runCatching {
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, size)
                var step = 1
                while (size.outWidth / (step * 2) >= width) step *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = step })?.asImageBitmap()
            }.getOrNull()
        }
    }
    return picture
}

/** The page behind everything: the chosen game's art, soft and dark. */
@Composable
fun Backdrop(art: File?) {
    Box(Modifier.fillMaxSize().background(Night)) {
        val picture = rememberPicture(art, 480)
        Crossfade(picture, animationSpec = if (moving()) tween(400) else snap(), label = "art") { p ->
            if (p != null) Image(
                p, null, contentScale = ContentScale.Crop, alpha = if (Build.VERSION.SDK_INT >= 31) 0.6f else 0.25f,
                modifier = Modifier.fillMaxSize().then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(36.dp) else Modifier),
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Indigo.copy(alpha = 0.32f), Color.Transparent), center = Offset(0f, 0f), radius = 1400f)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Night.copy(alpha = 0.30f), Night.copy(alpha = 0.82f)))))
    }
}

@Composable
fun PillButton(text: String, modifier: Modifier = Modifier, main: Boolean = false, enabled: Boolean = true, focus: FocusRequester? = null, /** The controller's button for it. */ sign: String? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier.choice(shape, 1.05f, focus, enabled = enabled, onClick = onClick)
            .then(if (main) Modifier.background(Brush.horizontalGradient(listOf(Cyan, Color(0xFF38BDF8)))) else Modifier.glass(shape))
            .heightIn(min = 48.dp).padding(horizontal = 22.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(text, Modifier.weight(1f, fill = false), color = (if (main) Color(0xFF00252C) else Color.White).copy(alpha = if (enabled) 1f else 0.4f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            if (sign != null && showsKeys()) KeySign(sign)
        }
    }
}

/** One line of a list: a title, and its value or a mark on the right. [open]: it drops something down. */
@Composable
fun Line(title: String, value: String? = null, chosen: Boolean = false, warn: Boolean = false, focus: FocusRequester? = null, onLong: (() -> Unit)? = null, icon: (@Composable () -> Unit)? = null, open: Boolean? = null, /** Tells lines with the same title apart. */ id: String = title, /** The colour of the value. */ tint: Color? = null, /** Small below the title, never translated. */ note: String? = null, onClick: () -> Unit) {
    val lines = LocalLines.current
    Row(
        Modifier.fillMaxWidth().then(if (lines != null && lines.last == id) Modifier.focusRequester(lines.focus) else Modifier)
            .choice(RoundedCornerShape(14.dp), 1.015f, focus, onFocus = { lines?.used(id) }, onLong = onLong) { lines?.used(id); onClick() }
            .background(if (chosen) Cyan.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.05f)).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, color = if (warn) MaterialTheme.colorScheme.error else Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (note != null) Name(note, color = Color.White.copy(alpha = 0.4f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
        }
        if (value != null) Text(value, Modifier.widthIn(max = 180.dp), color = tint ?: MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        if (chosen) Text("✓", color = Cyan, fontWeight = FontWeight.Bold)
        if (open != null) Text(if (open) "▴" else "▾", color = Color.White.copy(alpha = 0.45f))
    }
}

/** Puts the controller's focus on [better] if that is there, else on the first choice, as soon as there is one. */
@Composable
fun FocusFirst(on: FocusRequester, key: Any?, better: FocusRequester? = null) {
    val input = LocalInputModeManager.current
    LaunchedEffect(key) {
        // After a touch Android hides the focus until a button is pressed; with a controller
        // attached it is wanted at once. Lists that are still loading get a few more tries.
        if (InputDevice.getDeviceIds().any { Pads.isPad(InputDevice.getDevice(it)) }) input.requestInputMode(InputMode.Keyboard)
        // A list that has just been put back shows its lines with the next frame.
        withFrameNanos { }
        repeat(20) {
            if (better != null && runCatching { better.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            if (runCatching { on.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            delay(80)
        }
    }
}

/** Sideways and with a controller: then its buttons are worth showing. */
@Composable
fun showsKeys(): Boolean {
    val wide = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
    return wide && remember { InputDevice.getDeviceIds().any { Pads.isPad(InputDevice.getDevice(it)) } }
}

@Composable
private fun showsWide() = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

/** The name of a controller's button, as a small sign. */
@Composable
fun KeySign(name: String) = Text(
    name, Modifier.border(1.dp, Color.White.copy(alpha = 0.32f), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
    color = Color.White.copy(alpha = 0.7f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall, maxLines = 1,
)

/** Tabs in a row; they share the width when [fill] is set. [keys]: the controller's shoulder that turns them (1 or 2). */
@Composable
fun TabRow(names: List<String>, now: Int, modifier: Modifier = Modifier, fill: Boolean = true, keys: Int = 0, /** Left and right of each word, unless they fill the width. */ side: Dp = 18.dp, onPick: (Int) -> Unit) {
    val signs = keys > 0 && names.size > 1 && showsKeys()
    if (signs) Row(modifier, Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { KeySign("L$keys"); Tabs(names, now, if (fill) Modifier.weight(1f) else Modifier, fill, side, onPick); KeySign("R$keys") }
    else Tabs(names, now, modifier, fill, side, onPick)
}

/** The largest letters in which all words fit side by side are used; when even the small ones are too wide, the row can be moved. */
@Composable
private fun Tabs(names: List<String>, now: Int, modifier: Modifier, fill: Boolean, edge: Dp, onPick: (Int) -> Unit) {
    val words = names.map { Words.of(it) }
    val looks = with(MaterialTheme.typography) { if (fill) listOf(labelLarge, labelMedium, labelSmall) else listOf(bodyMedium) }
    val letters = rememberTextMeasurer()
    val density = LocalDensity.current
    // Measured as the chosen one is drawn, so that nothing moves when another is chosen.
    val widths = remember(words, looks, density) { looks.map { l -> words.map { with(density) { letters.measure(it, l.copy(fontWeight = FontWeight.Bold), maxLines = 1).size.width.toDp() } + 1.dp } } }
    BoxWithConstraints(modifier.then(if (fill) Modifier.fillMaxWidth() else Modifier).glass(RoundedCornerShape(28.dp)).padding(4.dp)) {
        val side = if (fill) 5.dp else edge
        val room = maxWidth - 4.dp * (names.size - 1)
        fun needs(w: List<Dp>) = w.fold(0.dp) { a, b -> a + b + side * 2 }
        val at = widths.indices.firstOrNull { !fill || needs(widths[it]) <= room } ?: -1
        val own = widths[if (at < 0) widths.lastIndex else at]
        val spare = if (fill && at >= 0) (room - needs(own)) / names.size else 0.dp
        val scroll = rememberScrollState()
        val seen = remember(names.size) { List(names.size) { BringIntoViewRequester() } }
        if (at < 0) LaunchedEffect(now) { seen.getOrNull(now)?.bringIntoView() }
        Row(if (at < 0) Modifier.clip(RoundedCornerShape(24.dp)).horizontalScroll(scroll) else Modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            words.forEachIndexed { i, word ->
                Box(
                    // When the lines below change, Android puts the focus on a tab until it has found the new line.
                    Modifier.bringIntoViewRequester(seen[i]).width(own[i] + side * 2 + spare).choice(RoundedCornerShape(24.dp), wait = true) { onPick(i) }
                        .then(if (i == now) Modifier.background(Brush.horizontalGradient(listOf(Cyan.copy(alpha = 0.35f), Indigo.copy(alpha = 0.35f)))) else Modifier)
                        .heightIn(min = 48.dp),
                    contentAlignment = Alignment.Center,
                ) { Name(word, color = Color.White.copy(alpha = if (i == now) 1f else 0.7f), fontWeight = if (i == now) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false, style = looks[if (at < 0) looks.lastIndex else at]) }
            }
        }
    }
}

/** The controller's shoulder buttons inside a panel: -1 for the tab before, 1 for the one after. */
fun shoulder(e: KeyEvent): Int = when (e.key) {
    Key.ButtonL1, Key.ButtonL2 -> -1
    Key.ButtonR1, Key.ButtonR2 -> 1
    else -> 0
}

/** A long list in a [Sheet]. */
@Composable
fun SheetList(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) = LazyColumn(modifier, LocalStay.current?.list ?: rememberLazyListState(), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)

/** A panel over the page. Always closes by touch (✕, outside) and with B; long content scrolls. */
@Composable
fun Sheet(title: String, onClose: () -> Unit, scroll: Boolean = true, tabs: List<String> = emptyList(), tab: Int = 0, onTab: (Int) -> Unit = {}, /** Changes when the content does: the controller is put on it anew. */ part: Any? = null, width: Dp = 520.dp, /** Stands beside the ✕. */ action: (@Composable () -> Unit)? = null, bottom: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    // The place in the code tells sheets with the same title apart.
    val stays = LocalStays.current
    val key = listOf(currentCompositeKeyHashCode, title, tab, part)
    val stay = remember(key) { stays.of(key) }
    DisposableEffect(stays) { stays.open++; onDispose { stays.open-- } }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) { SameSize {
        // A panel is a window of its own; without this it brings Android's bars back.
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.whole() }
        val start = remember { FocusRequester() }
        val picks = remember(tab) { Picks() }
        FocusFirst(start, Triple(title, tab, part), stay.lines.focus)
        Box(Modifier.fillMaxSize().pointerInput(onClose) { detectTapGestures { onClose() } }.safeDrawingPadding().padding(12.dp), contentAlignment = if (tabs.isEmpty()) Alignment.Center else Alignment.TopCenter) {
            Column(
                // Taps on the panel itself must not close it.
                Modifier.widthIn(max = width).fillMaxWidth()
                    .onPreviewKeyEvent { e ->
                        val step = if (tabs.isEmpty()) 0 else shoulder(e)
                        if (step != 0 && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) onTab((tab + step + tabs.size) % tabs.size)
                        step != 0
                    }.pointerInput(Unit) { detectTapGestures { } }
                    .clip(RoundedCornerShape(24.dp)).background(Color(0xFF121828)).glass(RoundedCornerShape(24.dp), 0.6f).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (action != null) { action(); Spacer(Modifier.width(6.dp)) }
                    Box(Modifier.size(48.dp).choice(RoundedCornerShape(50), onClick = onClose), contentAlignment = Alignment.Center) { Text("✕", color = Color.White) }
                }
                if (tabs.isNotEmpty()) TabRow(tabs, tab, keys = 1, onPick = onTab)
                CompositionLocalProvider(LocalPicks provides picks, LocalStay provides stay, LocalLines provides stay.lines, LocalPlace provides null) {
                    val list = Modifier.weight(1f, fill = false).focusRequester(start).focusGroup()
                    if (scroll) Lines(stay.place, list, content) else Column(list, verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
                }
                if (bottom != null) Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), content = bottom)
            }
        }
    } }
}

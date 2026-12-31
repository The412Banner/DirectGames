package com.directgames.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.directgames.MainActivity
import com.directgames.R
import com.directgames.core.*
import com.directgames.play.GameActivity
import com.directgames.play.Hud
import com.directgames.play.SecondScreen
import com.directgames.stores.CloudSaves
import com.directgames.stores.Downloads
import com.directgames.stores.Ea
import com.directgames.stores.StoreId
import com.directgames.stores.Ubisoft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A page of lines. [top] stays where it is, only the lines move; always whole ones, as in the menus. */
@Composable
internal fun Page(key: Any? = null, focus: FocusRequester? = null, top: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    val place = remember(key) { ListPlace() }
    CompositionLocalProvider(LocalPicks provides remember(key) { Picks() }) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.height(4.dp))
            top?.invoke()
            Lines(place, Modifier.weight(1f).fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier).focusGroup(), content)
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(start = 6.dp, top = 8.dp), color = Cyan, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)

private const val RECOMMENDED = "Recommended"

/** The kinds of parts, with what is used unless a game says otherwise. */
@Composable
private fun ComponentLines(activity: MainActivity, files: (() -> Unit) -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<PartType?>(null) }
    var adding by remember { mutableStateOf(false) }
    var addType by remember { mutableStateOf<PartType?>(null) }
    var mali by remember { mutableStateOf(false) }
    var card by remember { mutableStateOf(false) }
    version.let { for (t in PartType.entries - PartType.BOX64) if (t == PartType.FEX) Line(TRANSLATOR, Translation(null).says) { open = t } else Line(t.title, Settings.part(t) ?: RECOMMENDED) { open = t }; if (Mali.here) Line("Mali", maliSays(null)) { mali = true }; Line("Graphics card games see", cardSays(Settings.card)) { card = true } }
    if (card) CardSheet(Settings.card, false, { card = false }) { Settings.card = it.orEmpty(); version++ }
    if (mali) MaliSheet(null, { mali = false }) { version++ }
    Row(Modifier.padding(top = 8.dp)) { PillButton("Add component", main = true) { files { adding = true } } }
    open?.let { t ->
        if (t == PartType.FEX) TranslatorSheet(Translation(null), { open = null }, { k -> open = null; files { addType = k; adding = true } }) { version++ }
        else if (t == PartType.DXVK) DirectXSheet(null, { open = null }, { open = null; files { addType = t; adding = true } }) { version++ }
        else PartChooser(t, Settings.part(t), Words.of(RECOMMENDED) + " (${Words.of(Components.recommended(t)?.name ?: Components.PHONE_DRIVER)})", { open = null }, removable = true, onAdd = { open = null; files { addType = t; adding = true } }) {
            Settings.setPart(t, it); version++; open = null
        }
    }
    if (adding) AddComponent(activity, addType, { adding = false; addType = null; version++ })
}

/** Adding a part: first its kind, then where it comes from, then which one. */
@Composable
internal fun AddComponent(
    activity: MainActivity, start: PartType?, onClose: () -> Unit,
    /** What to do with it. A Wine of the other kind is for the games that ask for it, not for all at once. */
    onAdded: (Part) -> Unit = { if (it.type != PartType.WINE || it.kind == Kind.ARM) Settings.setPart(it.type, it.name) },
) {
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(start) }
    var repo by remember { mutableStateOf<Repo?>(null) }
    var local by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }

    fun install(name: String, work: () -> Part) {
        busy = name; progress = 0f
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { work() } }
            busy = null
            r.onSuccess(onAdded)
            Toast.makeText(activity, r.fold({ Words.of("Added") + ": ${it.name}" }, { it.message ?: "That did not work" }), Toast.LENGTH_LONG).show()
            if (r.isSuccess) onClose()
        }
    }

    val t = type
    val from = repo
    val name = busy
    when {
        name != null -> Sheet(name, {}) { LinearProgressIndicator({ progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(16.dp)) }
        t == null -> Sheet("Add component", onClose) { for (k in PartType.entries) Line(k.title) { type = k } }
        local -> FilePicker(t.title, { local = false }, folder = false, accept = { it.extension.lowercase() in setOf("wcp", "zip", "tzst", "zst", "txz", "xz") }) { f ->
            local = false
            install(f.nameWithoutExtension) { f.inputStream().use { i -> Components.install(i, f.nameWithoutExtension, t) { n -> progress = n.toFloat() / f.length().coerceAtLeast(1) } } }
        }
        from != null -> {
            var problem by remember(from) { mutableStateOf(false) }
            val offers by produceState<List<Offer>?>(null, from) {
                value = runCatching { withContext(Dispatchers.IO) { from.offers(t) } }.onFailure { android.util.Log.w("DirectGames", "repo", it); problem = true }.getOrNull()
            }
            val have = remember { Components.list(t) }
            Sheet(from.title, { repo = null }, scroll = false) {
                val list = offers
                when {
                    problem -> Text("No connection", Modifier.padding(12.dp), color = Color.White)
                    list == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                    list.isEmpty() -> Text("Nothing for this phone yet", Modifier.padding(12.dp), color = Color.White)
                    else -> SheetList {
                        items(list, key = { it.url }) { o -> Line(o.name, have.firstOrNull { it.name == o.name || t == PartType.WINE && Components.sameWine(it.name, o.name) }?.let { if (it.ours) "Built in" else "Added" }) { install(o.name) { Components.download(o) { progress = it } } } }
                    }
                }
            }
        }
        else -> Sheet(t.title, { if (start == null) type = null else onClose() }) {
            Line("From this phone", icon = { Drawn(R.drawable.folder) }) { local = true }
            for (r in Repo.of(t)) Line(r.title) { repo = r }
        }
    }
}

/** Installed parts of one kind. */
@Composable
fun PartChooser(type: PartType, current: String?, none: String, onClose: () -> Unit, removable: Boolean = false, onAdd: (() -> Unit)? = null, onChoose: (String?) -> Unit) {
    var remove by remember { mutableStateOf<Part?>(null) }
    remove?.let { p -> RemovePart(p, { remove = null }) { if (current == p.name) onChoose(null); remove = null }; return }
    Sheet(type.title, onClose, bottom = if (onAdd != null) ({ PillButton("Add", main = true) { onAdd() } }) else null) {
        PartLines(type, current, none, if (removable) ({ remove = it }) else null, onChoose)
    }
}

@Composable
private fun RemovePart(p: Part, onClose: () -> Unit, onGone: () -> Unit) = Sheet(Words.of("Remove {}?", p.name), onClose, bottom = {
    PillButton("Keep") { onClose() }
    PillButton("Remove", main = true) { Components.remove(p); onGone() }
}) {}

@Composable
private fun PartLines(type: PartType, current: String?, none: String, onRemove: ((Part) -> Unit)?, onChoose: (String?) -> Unit) {
    val parts = remember(type) { Components.list(type) }
    Line(none, chosen = current == null) { onChoose(null) }
    if (type == PartType.DRIVER) Line(Components.PHONE_DRIVER, chosen = current == Components.PHONE_DRIVER) { onChoose(Components.PHONE_DRIVER) }
    for (p in parts) Line(p.name, if (p.ours) "Built in" else "Added", chosen = current == p.name) { onChoose(p.name) }
    if (type == PartType.VKD3D) Line(Components.NONE, chosen = current == Components.NONE) { onChoose(Components.NONE) }
    if (onRemove != null && parts.any { !it.ours }) {
        Heading("Remove")
        for (p in parts.filter { !it.ours }) Line(p.name, warn = true) { onRemove(p) }
    }
}


private val TURNS = listOf(Option("Auto", "auto"), Option("Landscape", "across"), Option("Portrait", "up"))

/** How the phone is held for a PC game. */
@Composable
internal fun GameTurnPick(now: String?, set: (String?) -> Unit) = Pick("Orientation", listOf(Option<String?>("As in the app", null, TURNS.first { it.value == Settings.gameTurn }.name)) + TURNS.map { Option<String?>(it.name, it.value) }, now) { set(it) }

/** How large the game is drawn: the usual sizes, or one of the user's own ([onCustom]). */
@Composable
internal fun SizePick(now: String?, usual: String, onCustom: () -> Unit, set: (String?) -> Unit) {
    val picks = LocalPicks.current
    Pick(
        "Picture size", listOf(recommended(usual)) + (listOfNotNull(now?.takeIf { it !in GameEntry.SIZES }) + GameEntry.SIZES).map { Option<String?>(it, it, "4:3".takeIf { _ -> it in GameEntry.OLD_SIZES }) }, now,
        buttons = listOf("Custom" to { picks.open = null; onCustom() }), onPick = set,
    )
}

/** The same in a running game, with the sheet for an own size. */
@Composable
internal fun SizeLine(game: GameEntry, set: (String?) -> Unit) {
    var own by remember { mutableStateOf(false) }
    SizePick(game.size, Runner.unsaid(game), { own = true }, set)
    if (own) SizeSheet(Runner.size(game), { own = false }) { own = false; set(it) }
}

@Composable
internal fun SizeSheet(start: String, onClose: () -> Unit, onDone: (String) -> Unit) {
    var width by remember { mutableStateOf(start.substringBefore('x')) }
    var height by remember { mutableStateOf(start.substringAfter('x')) }
    val size = GameEntry.size(width, height)
    Sheet("Picture size", onClose, bottom = { PillButton("Done", main = true, enabled = size != null) { size?.let(onDone) } }) {
        @Composable fun number(title: @Composable () -> Unit, now: String, range: IntRange, last: Boolean, modifier: Modifier, set: (String) -> Unit) = OutlinedTextField(
            now, { t -> set(t.filter { it in '0'..'9' }.take(4)) }, modifier, singleLine = true, isError = now.toIntOrNull() !in range, label = title, supportingText = { Text("${range.first}–${range.last}") },
            keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = if (last) ImeAction.Done else ImeAction.Next), keyboardActions = KeyboardActions(onDone = { size?.let(onDone) }),
        )
        Row(Modifier.fillMaxWidth().padding(6.dp), Arrangement.spacedBy(12.dp)) {
            number({ Text("Width") }, width, GameEntry.WIDTHS, false, Modifier.weight(1f)) { width = it }
            number({ Text("Height") }, height, GameEntry.HEIGHTS, true, Modifier.weight(1f)) { height = it }
        }
    }
}

private val syncs = Sync.entries.map { Option<String?>(it.title, it.id) }
private val arts = listOf(Option("3D", "3d"), Option("Flat", "flat"), Option("Off", "off"))
private fun recommended(what: String? = null) = Option<String?>(RECOMMENDED, null, what)

/** DXVK's version and its settings, for all games or for one. */
@Composable
private fun DirectXSheet(game: GameEntry?, onClose: () -> Unit, onAdd: (() -> Unit)? = null, keep: ((GameEntry) -> GameEntry) -> Unit = {}, onChange: () -> Unit = {}) {
    var version by remember { mutableIntStateOf(0) }
    var remove by remember { mutableStateOf<Part?>(null) }
    val type = PartType.DXVK
    fun part(n: String?) { if (game != null) keep { it.copy(parts = if (n == null) it.parts - type else it.parts + (type to n)) } else Settings.setPart(type, n); version++; onChange() }
    // What is the same as in general is not kept, so that it follows.
    fun set(d: DirectX, v: String?) { if (game != null) keep { it.copy(directX = if (v == null || v == d.of(null)) it.directX - d else it.directX + (d to v)) } else Settings.setDirectX(d, v?.takeIf { it != d.usual }); version++; onChange() }
    remove?.let { p -> RemovePart(p, { remove = null }) { if (Settings.part(type) == p.name) part(null); remove = null }; return }
    Sheet(type.title, onClose, bottom = if (onAdd != null) ({ PillButton("Add", main = true) { onAdd() } }) else null) {
        version.let {
            val own = if (game != null) game.parts[type] else Settings.part(type)
            PartPick("DXVK version", type, own) { part(it) }
            for (d in DirectX.entries) {
                val now = d.of(game)
                if (d.isSwitch) Line(d.title, onOff(now == "on")) { set(d, if (now == "on") "off" else "on") }
                else Pick(d.title, d.choices.map { Option(it.second, it.first) }, now) { set(d, it) }
            }
            if (game == null) Components.list(type).filter { !it.ours }.let { l -> if (l.isNotEmpty()) { Heading("Remove"); for (p in l) Line(p.name, warn = true) { remove = p } } }
        }
    }
}

/** Only on phones with a Mali chip. */
@Composable
private fun MaliSheet(game: GameEntry?, onClose: () -> Unit, keep: ((GameEntry) -> GameEntry) -> Unit = {}, onChange: () -> Unit = {}) {
    var version by remember { mutableIntStateOf(0) }
    // What is the same as in general is not kept, so that it follows.
    fun set(m: Mali, v: String) { if (game != null) keep { it.copy(mali = if (v == m.of(null)) it.mali - m else it.mali + (m to v)) } else Settings.setMali(m, v.takeIf { it != m.usual }); version++; onChange() }
    Sheet("Mali", onClose) {
        version.let {
            for (m in Mali.with(Components.chosen(PartType.DRIVER, game?.parts?.get(PartType.DRIVER)))) {
                val now = m.of(game)
                if (m == Mali.HIDDEN) {
                    val on = now.split(',').filter { it.isNotEmpty() }.toSet()
                    PickSome(m.title, Mali.features.map { (n, v) -> Option(n, v) }, on) { v -> set(m, (if (v in on) on - v else on + v).joinToString(",")) }
                } else if (m.isSwitch) Line(m.title, onOff(now == "on")) { set(m, if (now == "on") "off" else "on") }
                else Pick(m.title, m.choices.map { Option(it.second, it.first) }, now) { set(m, it) }
            }
        }
    }
}

private const val OWN_CHIP = "The phone's own chip"
private fun cardSays(id: String?) = if (id == null) RECOMMENDED else GraphicsCard.of(id)?.title ?: OWN_CHIP

/** Which graphics card games are told of, by maker. [game]: it may also follow the app. */
@Composable
private fun CardSheet(now: String?, game: Boolean, onClose: () -> Unit, onPick: (String?) -> Unit) {
    val card = GraphicsCard.of(now)
    Sheet("Graphics card games see", onClose) {
        val picks = LocalPicks.current
        LaunchedEffect(Unit) { card?.let { picks.unfolded[it.maker.title] = true } }
        if (game) Line("As in the app", GraphicsCard.of(Settings.card)?.title ?: OWN_CHIP, chosen = now == null) { onPick(null) }
        Line(OWN_CHIP, chosen = now != null && card == null) { onPick(GraphicsCard.OWN) }
        for (m in GraphicsCard.Maker.entries) Fold(m.title, card?.takeIf { it.maker == m }?.title ?: "") {
            for (c in GraphicsCard.all.filter { it.maker == m }) Line(c.title, chosen = c == card) { onPick(c.id) }
        }
    }
}

private fun maliSays(game: GameEntry?) = Mali.entries.count { it.of(game) != it.usual }.let { if (it == 0) RECOMMENDED else "$it changed" }

private const val TRANSLATOR = "PC code translator"

/** What translates PC code for [game], or in general, and how to change it. */
private class Translation(val game: GameEntry?, val keep: ((GameEntry) -> GameEntry) -> Unit = {}) {
    val wine = Components.chosen(PartType.WINE, game?.parts?.get(PartType.WINE))
    /** Wine made of ARM programs has a choice, one made of PC programs runs on Box64 as a whole. */
    val types = if (wine?.kind == Kind.X86) listOf(PartType.BOX64) else listOf(PartType.FEX, PartType.BOX64)

    fun own(t: PartType) = if (game != null) game.parts[t] else Settings.part(t)
    fun usual(t: PartType) = if (game != null) Components.chosen(t, null) else Components.recommended(t)
    fun part(t: PartType) = Components.chosen(t, game?.parts?.get(t))
    fun set(t: PartType, name: String?) = if (game != null) keep { it.copy(parts = if (name == null) it.parts - t else it.parts + (t to name)) } else Settings.setPart(t, name)

    /** Null also when it was one of the user's that is gone. */
    fun ownPreset(e: Engine) = (if (game != null) game.presets[e] else Settings.preset(e))?.takeIf { id -> (OwnPresets.of(e) + Presets.all(e)).any { it.id == id } }
    fun setPreset(e: Engine, id: String?) = if (game != null) keep { it.copy(presets = if (id == null) it.presets - e else it.presets + (e to id)) } else Settings.setPreset(e, id)

    val boxed get() = Presets.boxed(game)
    fun setBoxed(v: Boolean) = if (game != null) keep { it.copy(boxed = if (v == Settings.boxed) null else v) } else Settings.boxed = v

    val says get() = if (game != null && com.directgames.core.EasyAntiCheat.on(game)) "FEX" else if (wine?.kind == Kind.X86) "${Box64.NAME}, ${Presets.of(Engine.BOX64, game).title}" else part(types[0])?.let { "${it.name}, ${Presets.of(it.engine, game).title}" } ?: ""
}

@Composable
private fun TranslatorSheet(what: Translation, onClose: () -> Unit, onAdd: ((PartType) -> Unit)? = null, start: PartType? = null, onChange: () -> Unit = {}) {
    var tab by remember { mutableIntStateOf(what.types.indexOf(start).coerceAtLeast(0)) }
    var version by remember { mutableIntStateOf(0) }
    var remove by remember { mutableStateOf<Part?>(null) }
    fun changed() { version++; onChange() }
    var own by remember { mutableStateOf<OwnPresets.Own?>(null) }
    var bring by remember { mutableStateOf(false) }
    val context = LocalContext.current
    own?.let { p ->
        PresetSheet(p, OwnPresets.all().any { it.id == p.id }, { own = null }, { OwnPresets.drop(p.id); own = null; changed() }) { OwnPresets.keep(it); what.setPreset(it.engine, it.id); own = null; changed() }
        return
    }
    if (bring) {
        FilePicker("Preset file", { bring = false }, folder = false, accept = { it.extension.lowercase() in PresetFiles.kinds }) { f ->
            // Shown first, kept with Save.
            runCatching { PresetFiles.read(f) }.onSuccess { bring = false; own = it }.onFailure { Toast.makeText(context, PresetFiles.NONE, Toast.LENGTH_LONG).show() }
        }
        return
    }
    remove?.let { p -> RemovePart(p, { remove = null }) { if (what.own(p.type) == p.name) what.set(p.type, null); remove = null; changed() }; return }
    val type = what.types[tab.coerceAtMost(what.types.size - 1)]
    Sheet(TRANSLATOR, onClose, tabs = what.types.map { if (it == PartType.FEX) "FEXCore" else "Box64" }, tab = tab, onTab = { tab = it }, bottom = if (onAdd != null && what.wine?.kind != Kind.X86) ({ PillButton("Add", main = true) { onAdd(type) } }) else null) {
        version.let {
            val engine = what.part(type)?.engine ?: Engine.FEX
            // Beside FEXCore and its like it is only there for 32-bit programs.
            if (type == PartType.BOX64 && what.types.size > 1) Line("Use for 32-bit games", onOff(what.boxed)) { what.setBoxed(!what.boxed); changed() }
            val now = what.ownPreset(engine)?.let { id -> Presets.offered(engine, id).first { it.id == id } }
            // Cross86 has nothing to set.
            val buttons = if (Knob.of(engine).isEmpty()) emptyList() else listOfNotNull<Pair<String, () -> Unit>>(
                (now as? OwnPresets.Own)?.let { p -> "Edit" to { own = p } },
                "Import" to { bring = true },
                "New" to { own = OwnPresets.begin(engine, Presets.of(engine, what.game), what.game?.name ?: "${Words.of("Preset")} ${OwnPresets.of(engine).size + 1}") },
            )
            Pick("Preset", listOf(recommended((if (what.game != null) Presets.of(engine, null) else Presets.usual(engine)).title)) + Presets.offered(engine, what.ownPreset(engine)).map { Option<String?>(it.title, it.id, if (it is OwnPresets.Own) "Yours" else null) }, now?.id, buttons = buttons) { what.setPreset(engine, it); changed() }
            // Others than ours cannot run a whole Wine on Android yet (native/box64).
            if (what.wine?.kind == Kind.X86) Line(Box64.NAME, "Built in", chosen = true) {}
            else PartLines(type, what.own(type), Words.of(RECOMMENDED) + " (${what.usual(type)?.name})", if (what.game == null) ({ remove = it }) else null) { what.set(type, it); changed() }
        }
    }
}

/** The installed parts of one kind, as a drop-down list. */
@Composable
internal fun PartPick(title: String, type: PartType, now: String?, onAdd: (() -> Unit)? = null, set: (String?) -> Unit) = Pick(
    title,
    listOf(recommended()) + (if (type == PartType.DRIVER) listOf(Option<String?>(Components.PHONE_DRIVER, Components.PHONE_DRIVER)) else emptyList()) +
        Components.list(type).map { Option<String?>(it.name, it.name, if (it.ours) "Built in" else "Added") } + if (type == PartType.VKD3D) listOf(Option<String?>(Components.NONE, Components.NONE)) else emptyList(),
    now, onAdd = onAdd,
) { set(it) }

/** The refresh rates of the display at its present size. */
private fun rates(activity: MainActivity): List<Float> {
    val d = runCatching { activity.display }.getOrNull() ?: return listOf(60f)
    return d.supportedModes.filter { it.physicalWidth == d.mode.physicalWidth && it.physicalHeight == d.mode.physicalHeight }.map { it.refreshRate }
}

fun onOff(v: Boolean) = if (v) "On" else "Off"

@Composable
fun SettingsPage(activity: MainActivity, files: (() -> Unit) -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf("") }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val names = listOf("App", "Games", "Controls", "Components", "Device")
    val turn by activity.turn
    var seen by remember { mutableIntStateOf(turn) }
    LaunchedEffect(turn) { if (turn != seen) { tab = Math.floorMod(tab + turn - seen, names.size); seen = turn } }
    val first = remember { FocusRequester() }
    FocusFirst(first, tab)
    Page(tab, first, { TabRow(names, tab, keys = 2) { tab = it } }) {
        run {
            version.let {
                when (tab) {
                    0 -> {
                        Pick("Orientation", listOf(Option("Auto", "auto"), Option("Landscape", "landscape"), Option("Portrait", "portrait")), Settings.orientation) { Settings.orientation = it; activity.turn(); version++ }
                        Line("Layout", remember(version) { val (a, b) = Settings.gameLayout(true) to Settings.gameLayout(false); if (a == b) Words.of(a.title) else Words.of(a.title) + "  ·  " + Words.of(b.title) }) { open = "layout" }
                        Pick("Game art", arts, Settings.art) { Settings.art = it; version++ }
                        Line("Previews", onOff(Settings.previews)) { Settings.previews = !Settings.previews; version++ }
                        if (Settings.previews) {
                            Line("Preview sound", onOff(Settings.previewSound)) { Settings.previewSound = !Settings.previewSound; version++ }
                            Line("Previews on Wi-Fi only", onOff(Settings.previewWifi)) { Settings.previewWifi = !Settings.previewWifi; version++ }
                        }
                        Line("Language", languageName()) { open = "language" }
                    }
                    1 -> {
                        Pick("Game orientation", TURNS, Settings.gameTurn) { Settings.gameTurn = it; version++ }
                        if (remember { SecondScreen.any(activity) } || Settings.second != SecondScreen.AUTO) Pick("Second screen", SECONDS, Settings.second) { Settings.second = it; version++ }
                        SizePick(Settings.size, Runner.usual(), { open = "size" }) { Settings.size = it; version++ }
                        LimitPick(Settings.limit, null, Look(), 0, remember { rates(activity) }) { Settings.limit = it ?: 0; version++ }
                        if (remember { Hdr.possible(activity) }) Line("HDR", onOff(Settings.hdr)) { Settings.hdr = !Settings.hdr; version++ }
                        Pick("HUD", Hud.sizes.map { Option(Hud.name(it), it) }, Settings.hud) { Settings.hud = it; version++ }
                        Pick("Sync", listOf(recommended(Sync.ESYNC.title)) + syncs, Settings.sync) { Settings.sync = it; version++ }
                        Line("Processor cores", coresSay(Settings.cores)) { open = "cores" }
                        Line("Environment variables", Runner.variables(Settings.variables).size.let { if (it == 0) "None" else "$it" }) { open = "variables" }
                        Line("Back up saves after playing", onOff(Settings.autoBackup)) { Settings.autoBackup = !Settings.autoBackup; version++ }
                    }
                    2 -> {
                        // The editor may have been at work meanwhile.
                        val visits by activity.visits
                        ControlLines(Handling.app, Settings.layout, false, version + visits, { version++ }, {}, { files { com.directgames.play.EditorActivity.open(activity, null) } }) { Settings.layout = it }
                    }
                    3 -> ComponentLines(activity, files)
                    else -> {
                        Line("Storage", looked(version) { Words.of("{} free", Words.of(size(Downloads.free(android.os.Environment.getExternalStorageDirectory())))) }) { open = "storage" }
                        Line("Device info") { open = "device" }
                        Fold("Logs", onOff(Settings.logs)) {
                            Line("Record logs", onOff(Settings.logs)) { if (Settings.logs) { Settings.logs = false; version++ } else files { Settings.logs = true; version++ } }
                            val own = Settings.logPlace.takeIf { it != Logs.DOCUMENTS && it != Logs.DOWNLOADS }
                            Pick("Save logs in", listOf(Option("Documents", Logs.DOCUMENTS), Option("Downloads", Logs.DOWNLOADS)) + Option(own?.let { File(it).name } ?: "Choose a folder", own ?: "", if (own != null) "Own" else null), Settings.logPlace) { v -> if (v.isEmpty() || v == own) files { open = "place" } else { Settings.logPlace = v; version++ } }
                            Line("Share logs") { files { open = "logs" } }
                            Text("DirectGames ${activity.packageManager.getPackageInfo(activity.packageName, 0).versionName}  ·  ${Phone.current.shortName}", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                        var asks by remember { mutableStateOf(false) }
                        val scope = rememberCoroutineScope()
                        Line("Check for updates", if (asks) "…" else activity.packageManager.getPackageInfo(activity.packageName, 0).versionName) {
                            if (!asks) { asks = true; scope.launch {
                                val r = withContext(Dispatchers.IO) { runCatching { Updates.look(activity) } }
                                asks = false
                                if (r.getOrNull() == true) open = "update" else Toast.makeText(activity, if (r.isSuccess) "DirectGames is up to date" else "Updates cannot be checked right now", Toast.LENGTH_LONG).show()
                            } }
                        }
                    }
                }
            }
        }
    }
    when (open) {
        "update" -> UpdateSheet(activity, { open = "" }) { open = "" }
        "size" -> SizeSheet(Settings.size ?: Runner.usual(), { open = "" }) { Settings.size = it; version++; open = "" }
        "variables" -> VariablesSheet(Settings.variables, { open = "" }) { Settings.variables = it; version++ }
        "cores" -> version.let { CoresSheet(Settings.cores, Settings.coresSeen, remember { com.directgames.core.CpuCores.read().map { it.index } }, { open = "" }, { Settings.coresSeen = it; version++ }) { Settings.cores = it; version++ } }
        "language" -> LanguageSheet { open = ""; version++ }
        "device" -> DeviceSheet { open = "" }
        "storage" -> StorageSheet(activity) { open = ""; version++ }
        "layout" -> GameLayoutSheet(androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }, { version++ }) { open = "" }
        "place" -> FilePicker("Save logs in", { open = "" }, folder = true, accept = { false }) { f -> Settings.logPlace = f.path; open = ""; version++ }
        "logs" -> {
            var busy by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            Sheet("Share logs", { open = "" }) {
                val games = remember { Logs.games() }
                fun send(make: () -> File) { busy = true; scope.launch { val r = withContext(Dispatchers.IO) { runCatching(make) }; busy = false; open = ""; r.onSuccess { Logs.share(activity, it) }.onFailure { Toast.makeText(activity, it.message ?: "That did not work", Toast.LENGTH_LONG).show() } } }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                else {
                    if (games.isEmpty()) Text("No game logs yet", Modifier.padding(12.dp), color = Color.White)
                    for (g in games) Line(g.name + if (g.parentFile?.parentFile?.name == Logs.RETRO) "  ·  ${g.parentFile!!.name}" else "", day(File(g, "current/info.txt").lastModified())) {
                        send { Logs.pack(activity, g) }
                    }
                    Line("The app itself") { send { Logs.packApp(activity) } }
                }
            }
        }
    }
}

@Composable
fun GameOptions(activity: MainActivity, start: GameEntry, onClose: () -> Unit, files: (() -> Unit) -> Unit) {
    var game by remember { mutableStateOf(start) }
    var open by remember { mutableStateOf("") }
    var tab by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    val rates = remember { rates(activity) }
    fun keep(how: (GameEntry) -> GameEntry) { Library.change(game.id, how)?.let { game = it } }
    fun save(how: (GameEntry) -> GameEntry) { keep(how); open = "" }
    // A component is being added for this game; the sheet it was asked for from comes back after that.
    var newPart by remember { mutableStateOf<PartType?>(null) }
    var forEffects by remember { mutableStateOf(false) }
    var lastPart by remember { mutableStateOf<PartType?>(null) }
    fun add(t: PartType, effects: Boolean = false) = files { newPart = t; forEffects = effects; lastPart = t }
    val wanted = newPart

    val slot = Slot.entries.firstOrNull { it.name == open }
    when {
        // It is there for every game then, but only this one changes to it.
        wanted != null -> AddComponent(activity, wanted, { newPart = null }) { p -> keep { if (forEffects) it.copy(lookDriver = p.name) else it.copy(parts = it.parts + (p.type to p.name)) } }
        slot != null -> ArtChooser(game, slot, { open = "" }) { game = it }
        open == "lossless" -> LosslessPicker({ open = "" }) { f ->
            open = ""
            adding = true
            scope.launch {
                val wrong = withContext(Dispatchers.IO) { Lossless.add(f) }
                adding = false
                if (wrong != null) Toast.makeText(activity, wrong, Toast.LENGTH_LONG).show()
            }
        }
        open == "match" -> MatchChooser(game, { open = "" }) { game = it }
        open == "clip" -> ClipChooser(game, { open = "" }) { c -> save { it.copy(clip = c) } }
        open == "windows" -> WindowsPartsSheet(activity, game, { open = "" }) { g -> keep { it.copy(windowsParts = g.windowsParts) } }
        open == "installer" -> FilePicker("Run installer", { open = "" }, folder = false, accept = com.directgames.core.Runner::runs, start = File(game.exe).parentFile) { f -> open = ""; onClose(); GameActivity.open(activity, game, f) }
        open == "saves" -> SavesSheet(activity, game, { open = "" }) { g -> keep { it.copy(saveFolder = g.saveFolder) } }
        open == "name" -> TextSheet("Name", game.name, { open = "" }) { n -> if (n.isNotBlank()) save { it.copy(name = n.trim()) } else open = "" }
        open == "size" -> SizeSheet(Runner.size(game), { open = "" }) { v -> save { it.copy(size = v) } }
        open == "arguments" -> TextSheet("Start options", game.arguments, { open = "" }) { n -> save { it.copy(arguments = n.trim()) } }
        open == "directx" -> DirectXSheet(game, { open = "" }, { add(PartType.DXVK) }, keep = { how -> keep(how) })
        open == "card" -> CardSheet(game.card, true, { open = "" }) { v -> keep { it.copy(card = v) } }
        open == "mali" -> MaliSheet(game, { open = "" }, keep = { how -> keep(how) })
        open == "translator" -> TranslatorSheet(Translation(game) { how -> keep(how) }, { open = ""; lastPart = null }, { add(it) }, lastPart)
        open == "variables" -> VariablesSheet(game.variables, { open = "" }) { n -> keep { it.copy(variables = n) } }
        open == "cores" -> CoresSheet(game.cores, game.coresSeen ?: Settings.coresSeen, remember(game.id) { game.copy(cores = null).let { g -> Cores.plan(g)?.cores ?: com.directgames.core.CpuCores.read().map { it.index } } }, { open = "" }, { v -> keep { it.copy(coresSeen = v) } }) { v -> keep { it.copy(cores = v) } }
        open == "remove" -> RemoveSheet(activity, game, { open = "" }, onClose)
        open == "storage" -> GameStorageSheet(activity, game, { open = "" }, { game = it }, onClose)
        // Android runs it; only its place in the library is ours.
        game.app != null -> Sheet(game.name, onClose, tabs = listOf("Game", "Art"), tab = tab, onTab = { tab = it }) {
            if (tab == 0) {
                Line("Name", game.name) { open = "name" }
                Line("Remove", warn = true) { open = "remove" }
            } else ArtLines(game) { open = it }
        }
        game.mac -> MacOptions(activity, game, rates, adding, onClose, { open = it }, { t, n -> keep { it.copy(parts = if (n == null) it.parts - t else it.parts + (t to n)) } }, { add(PartType.DRIVER) }) { how -> keep(how) }
        else -> { val tabs = listOf("Game", "Store", "Controls", "Screen", "System").filter { it != "Store" || game.origin != null }
        Sheet(game.name, onClose, tabs = tabs, tab = tab, onTab = { tab = it }) {
            @Composable fun part(t: PartType) = PartPick(t.title, t, game.parts[t], { add(t) }) { n -> keep { it.copy(parts = if (n == null) it.parts - t else it.parts + (t to n)) } }
            when (tabs[tab]) {
                "Store" -> StoreLines(activity, game, onClose) { o -> keep { it.copy(origin = it.origin?.copy(options = o)) } }
                "Game" -> {
                    Line("Saves") { open = "saves" }
                    Line("Storage", storageSays(game)) { open = "storage" }
                    Fold("Name and art", "") { Line("Name", game.name) { open = "name" }; ArtLines(game) { open = it } }
                    Line("Start options", game.arguments.ifEmpty { "None" }) { open = "arguments" }
                    // Only for a game added by hand that has Ubisoft's or EA's part in it.
                    remember(game.exe, game.origin == null) { if (game.origin != null) null else if (Ea.there(game)) StoreId.EA else if (Ubisoft.there(game)) StoreId.UBISOFT else null }?.let { s ->
                        Line("${s.title} sign-in", onOff(game.account)) { keep { it.copy(account = !it.account) } }
                    }
                    Fold("Tools", "") {
                        Line("Open desktop") { onClose(); GameActivity.open(activity, game, desktop = true) }
                        Line("Run installer") { open = "installer" }
                        ShareLog(Logs.of(game.name, game.id))
                        Line("Use recommended") { save { it.copy(size = null, limit = null, hz = 0, vsync = 0, shape = 0, graph = false, look = Look(), plainLimit = null, lookDriver = null, parts = emptyMap(), sync = null, windowsParts = null, presets = emptyMap(), boxed = null, directX = emptyMap(), mali = emptyMap(), layout = null, controls = emptyMap()) } }
                    }
                    ToHomeScreen(activity, game)
                    Line(if (Downloads.ours(game) != null) "Uninstall" else "Remove", warn = true) { open = "remove" }
                }
                "Controls" -> {
                    var version by remember { mutableIntStateOf(0) }
                    val how = remember(game.id) { Handling.of(game) }
                    // The game as it is kept has changed; this sheet's copy follows.
                    ControlLines(how, game.layout, true, version, { version++; keep { it } }, {}, { onClose(); com.directgames.play.EditorActivity.open(activity, game.id) }) { l -> keep { it.copy(layout = l) } }
                }
                "Screen" -> {
                    SizePick(game.size, Runner.unsaid(game), { open = "size" }) { v -> keep { it.copy(size = v) } }
                    GameTurnPick(game.turn) { v -> keep { it.copy(turn = v) } }
                    if (remember { SecondScreen.any(activity) } || game.second != null) GameSecondPick(game.second) { v -> keep { it.copy(second = v) } }
                    PictureLines(game.shape, game.look, { v -> keep { it.copy(shape = v) } }) { l -> keep { it.copy(look = l) } }
                    LimitPick(game.limit, Settings.limit, game.look, game.hz, rates) { v -> keep { it.copy(limit = v) } }
                    MadeLines(game.look, adding, { open = "lossless" }) { l -> keep { it.with(l) } }
                    RefreshPick(game.hz, rates) { v -> keep { it.copy(hz = v) } }
                    VsyncPick(game.vsync) { v -> keep { it.copy(vsync = v) } }
                }
                "System" -> {
                    fun state(changed: Boolean) = if (changed) "Changed" else RECOMMENDED
                    Fold("Graphics", state(game.parts[PartType.DRIVER] != null || game.lookDriver != null || game.card != null || game.mali.isNotEmpty())) {
                        part(PartType.DRIVER)
                        if (Mali.here) Line("Mali", maliSays(game)) { open = "mali" }
                        PartPick("Effects driver", PartType.DRIVER, game.lookDriver, { add(PartType.DRIVER, effects = true) }) { n -> keep { it.copy(lookDriver = n) } }
                        Line("Graphics card games see", cardSays(game.card)) { open = "card" }
                    }
                    Fold("DirectX", state(listOf(PartType.DXVK, PartType.VKD3D).any { it in game.parts } || game.directX.isNotEmpty())) {
                        Line(PartType.DXVK.title, game.parts[PartType.DXVK] ?: RECOMMENDED) { open = "directx" }
                        part(PartType.VKD3D)
                    }
                    Fold("Windows", state(PartType.WINE in game.parts || game.windowsParts != null || game.variables.isNotBlank() || game.battleye != null)) {
                        part(PartType.WINE)
                        Line("Windows components", game.windowsParts?.let { if (it.isEmpty()) "Wine's own" else "${it.size} on" } ?: RECOMMENDED) { open = "windows" }
                        Line("Environment variables", Runner.variables(game.variables).size.let { if (it == 0) "None" else "$it" }) { open = "variables" }
                        if (com.directgames.core.BattlEye.splits(game)) Pick("BattlEye", listOf(Option("Ask", "")) + com.directgames.core.BattlEye.modes.map { Option(it.second, it.first.toString()) }, game.battleye?.toString() ?: "") { v -> keep { it.copy(battleye = v.toBooleanStrictOrNull()) } }
                        else if (com.directgames.core.BattlEye.there(game)) Line("BattlEye", onOff(com.directgames.core.BattlEye.on(game))) { keep { it.copy(battleye = !com.directgames.core.BattlEye.on(game)) } }
                    }
                    Line(TRANSLATOR, Translation(game).says) { open = "translator" }
                    Fold("Processor", state(game.sync != null || game.cores != null || game.coresSeen != null)) {
                        Pick("Sync", listOf(recommended()) + syncs, game.sync) { v -> keep { it.copy(sync = v) } }
                        Line("Processor cores", coresSay(game.cores)) { open = "cores" }
                    }
                }
            }
        } }
    }
}

/** Puts the game on the phone's home screen, where that takes something. */
@Composable
private fun ToHomeScreen(activity: MainActivity, game: GameEntry) {
    val scope = rememberCoroutineScope()
    if (remember { HomeScreen.takes(activity) }) Line("Add to home screen") { scope.launch { withContext(Dispatchers.IO) { HomeScreen.add(activity, game) } } }
}

/** Takes a game out of the library, and its files with it where our own list has put them there. */
@Composable
internal fun RemoveSheet(activity: MainActivity, game: GameEntry, onClose: () -> Unit, onGone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var saves by remember { mutableStateOf(false) }
    // Only a folder our own download list made is taken away with the game.
    val files = remember { Downloads.ours(game) }
    var busy by remember { mutableStateOf(false) }
    if (busy) Sheet(Words.of(if (files != null) "Uninstalling {}" else "Removing {}", game.name), {}) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
    else Sheet(Words.of(if (files != null) "Uninstall {}" else "Remove {}", game.name) + "?", onClose, bottom = {
        PillButton("Keep") { onClose() }
        PillButton(if (files != null) "Uninstall" else "Remove", main = true) {
            busy = true
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { Library.remove(game, saves) } }
                busy = false
                r.onFailure { Toast.makeText(activity, it.message ?: "That did not work", Toast.LENGTH_LONG).show(); return@launch }
                if (files != null) kotlin.concurrent.thread(name = "uninstall") { Downloads.wipe(files) }
                onGone()
            }
        }
    }) { if (game.app == null) Line("Delete its saves too", chosen = saves) { saves = !saves } }
}

/** Sends the logs of one game; nothing before its first start. */
@Composable
internal fun ShareLog(logs: File?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    if (logs != null) Line("Share log") { scope.launch { withContext(Dispatchers.IO) { runCatching { Logs.pack(context, logs) } }.onSuccess { Logs.share(context, it) }.onFailure { Toast.makeText(context, "That did not work", Toast.LENGTH_LONG).show() } } }
}

/** A Mac game has no Windows, so what belongs to that is left out. */
@Composable
private fun MacOptions(activity: MainActivity, game: GameEntry, rates: List<Float>, adding: Boolean, onClose: () -> Unit, open: (String) -> Unit, part: (PartType, String?) -> Unit, driver: () -> Unit, keep: ((GameEntry) -> GameEntry) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Game", "Store", "Controls", "Screen", "System").filter { it != "Store" || game.origin != null }
    Sheet(game.name, onClose, tabs = tabs, tab = tab, onTab = { tab = it }) {
        when (tabs[tab]) {
            "Store" -> StoreLines(activity, game, onClose) { o -> keep { it.copy(origin = it.origin?.copy(options = o)) } }
            "Game" -> {
                Line("Saves") { open("saves") }
                Line("Storage", storageSays(game)) { open("storage") }
                Fold("Name and art", "") { Line("Name", game.name) { open("name") }; ArtLines(game, open) }
                Line("Start options", game.arguments.ifEmpty { "None" }) { open("arguments") }
                Fold("Tools", "") {
                    ShareLog(Logs.of(game.name, game.id))
                    Line("Use recommended") { keep { it.copy(size = null, limit = null, hz = 0, shape = 0, look = Look(), plainLimit = null, lookDriver = null, parts = emptyMap(), cores = null) } }
                }
                ToHomeScreen(activity, game)
                Line(if (Downloads.ours(game) != null) "Uninstall" else "Remove", warn = true) { open("remove") }
            }
            "Controls" -> {
                var version by remember { mutableIntStateOf(0) }
                val how = remember(game.id) { Handling.of(game) }
                fun changed() { version++; keep { it } }
                version.let { MacPadPick(how, ::changed) }
                ControlLines(how, game.layout, true, version, ::changed, {}, { onClose(); com.directgames.play.EditorActivity.open(activity, game.id) }) { l -> keep { it.copy(layout = l) } }
            }
            "Screen" -> {
                SizePick(game.size, Runner.unsaid(game), { open("size") }) { v -> keep { it.copy(size = v) } }
                PictureLines(game.shape, game.look, { v -> keep { it.copy(shape = v) } }) { l -> keep { it.copy(look = l) } }
                LimitPick(game.limit, Settings.limit, game.look, game.hz, rates) { v -> keep { it.copy(limit = v) } }
                MadeLines(game.look, adding, { open("lossless") }) { l -> keep { it.with(l) } }
                RefreshPick(game.hz, rates) { v -> keep { it.copy(hz = v) } }
            }
            "System" -> {
                PartPick(PartType.DRIVER.title, PartType.DRIVER, game.parts[PartType.DRIVER], driver) { n -> part(PartType.DRIVER, n) }
                Line("Processor cores", coresSay(game.cores)) { open("cores") }
                Line("Environment variables", Runner.variables(game.variables).size.let { if (it == 0) "None" else "$it" }) { open("variables") }
            }
        }
    }
}

@Composable
private fun ArtLines(game: GameEntry, open: (String) -> Unit) {
    Line("Game", game.title ?: "Not found") { open("match") }
    for (s in Slot.entries) Line(s.title, if (s in game.ownArt) (if (Artwork.file(game, s).isFile) "Own" else "None") else if (Artwork.file(game, s).isFile) "Automatic" else "Not found") { open(s.name) }
    Line("Preview", when (game.clip) { null -> "Automatic"; "" -> "None"; else -> "Own" }) { open("clip") }
}

@Composable
internal fun TextSheet(title: String, start: String, onClose: () -> Unit, lines: Int = 1, example: String? = null, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(start) }
    Sheet(title, onClose, bottom = { PillButton("Done", main = true) { onDone(text) } }) {
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(6.dp), singleLine = lines == 1, minLines = lines, placeholder = example?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(imeAction = if (lines == 1) ImeAction.Done else ImeAction.Default, autoCorrectEnabled = false), keyboardActions = KeyboardActions(onDone = { onDone(text) }))
    }
}

/** Microsoft's own parts for one game; each is downloaded when it is first switched on. */
@Composable
private fun WindowsPartsSheet(activity: MainActivity, start: GameEntry, onClose: () -> Unit, onChange: (GameEntry) -> Unit) {
    val scope = rememberCoroutineScope()
    var game by remember { mutableStateOf(start) }
    var busy by remember { mutableStateOf<WindowsPart?>(null) }
    var progress by remember { mutableStateOf(0f) }
    // "Recommended" is what the game's own files ask for.
    val found by produceState(emptySet<WindowsPart>()) { value = withContext(Dispatchers.IO) { Runner.windowsParts(start.copy(windowsParts = null)) } }
    Sheet("Windows components", { if (busy == null) onClose() }) {
        Line(RECOMMENDED, chosen = game.windowsParts == null) { if (busy == null) { game = game.copy(windowsParts = null); onChange(game) } }
        for (p in WindowsPart.entries) {
            val now = game.windowsParts ?: found
            val on = p in now
            Line(p.title, if (busy == p) "${(progress * 100).toInt()} %" else if (p.installed) null else "${maxOf(1, (p.bytes + 524_288) / 1_048_576)} MB", chosen = on) {
                if (busy != null) return@Line
                if (on) { game = game.copy(windowsParts = now - p); onChange(game) }
                else {
                    busy = p; progress = 0f
                    scope.launch {
                        val r = runCatching { withContext(Dispatchers.IO) { p.install { progress = it } } }
                        busy = null
                        r.onSuccess { game = game.copy(windowsParts = now + p); onChange(game) }
                            .onFailure { Toast.makeText(activity, it.message ?: "That did not work", Toast.LENGTH_LONG).show() }
                    }
                }
            }
        }
    }
}

internal fun day(t: Long) = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, Words.locale).format(java.util.Date(t))

/** How a game's saves stand in its store's cloud. */
private fun cloud(s: CloudSaves.State) = when { s.both -> "Which saves?"; s.problem != null -> s.problem; s.at > 0 -> Words.of("Cloud, {}", day(s.at)); else -> "Not in the cloud yet" }

/** All games with the date of their newest backup. */
@Composable
fun SavesPage(activity: MainActivity, games: List<GameEntry>, files: (() -> Unit) -> Unit, onChange: () -> Unit) {
    var open by remember { mutableStateOf<GameEntry?>(null) }
    var version by remember { mutableIntStateOf(0) }
    // One tab for what the user added, one for each store there are games of.
    val kinds = remember(games) { listOf<StoreId?>(null).filter { games.any { g -> g.origin == null } } + StoreId.entries.filter { s -> games.any { it.origin?.store == s } } }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val turn by activity.turn
    var seen by remember { mutableIntStateOf(turn) }
    // Once there are games of old consoles, or saves of them.
    val retro by produceState(false, activity.visits.intValue) { value = withContext(Dispatchers.IO) { com.directgames.retro.RetroGames.open(activity); com.directgames.retro.RetroGames.games.isNotEmpty() || com.directgames.retro.RetroSaves.consoles().isNotEmpty() } }
    LaunchedEffect(turn) { val n = kinds.size + if (retro) 1 else 0; if (turn != seen) { if (n > 0) tab = Math.floorMod(tab + turn - seen, n); seen = turn } }
    val names = kinds.map { it?.short ?: "Added" } + if (retro) listOf("Retro") else emptyList()
    val now = tab.coerceIn(0, maxOf(0, names.size - 1))
    val tabs: @Composable () -> Unit = { TabRow(names, now, keys = 2) { tab = it } }
    if (retro && now == kinds.size) { RetroSavesGrid(activity, tabs) { files(it) }; return }
    val kind = kinds.getOrNull(now)
    Page(kind, top = if (names.isEmpty()) null else tabs) {
        if (games.isEmpty()) Text("No games yet", Modifier.padding(12.dp), color = Color.White)
        version.let { for (g in games.filter { it.origin?.store == kind }) Line(g.name, CloudSaves.state(g)?.takeIf { CloudSaves.on(g) }?.let(::cloud) ?: Saves.list(g).firstOrNull()?.let { day(it.date) } ?: "None", icon = g.origin?.let { o -> { Drawn(o.store.picture, 22) } }) { files { open = g } } }
    }
    open?.let { g -> SavesSheet(activity, g, { open = null; version++ }) { g2 -> Library.change(g.id) { it.copy(saveFolder = g2.saveFolder) }?.let { open = it }; onChange() } }
}

/** Back up, put back, bring in. */
@Composable
fun SavesSheet(activity: MainActivity, game: GameEntry, onClose: () -> Unit, onChange: (GameEntry) -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(Saves.list(game)) }
    var ask by remember { mutableStateOf<Saves.Backup?>(null) }
    var mode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    fun run(done: String, work: () -> Any?) {
        busy = true
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { work() } }
            busy = false; mode = ""; ask = null; version++
            list = Saves.list(game)
            Toast.makeText(activity, r.fold({ if (it == null) "Nothing to back up yet" else done }, { it.message ?: "That did not work" }), Toast.LENGTH_LONG).show()
        }
    }
    // What was brought in is offered for use at once.
    fun bring(f: File) {
        busy = true
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { Saves.take(game, f) } }
            busy = false; mode = ""; list = Saves.list(game); version++
            r.onSuccess { ask = it }.onFailure { Toast.makeText(activity, it.message ?: "That did not work", Toast.LENGTH_LONG).show() }
        }
    }
    val others by produceState(emptyList<File>(), version) { value = withContext(Dispatchers.IO) { runCatching { Saves.others(game) }.getOrDefault(emptyList()) } }
    val chosen = ask
    when {
        busy -> Sheet(game.name, {}) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        chosen != null -> Sheet(day(chosen.date), { ask = null }) {
            Line("Restore") { run("Restored") { Saves.restore(game, chosen.file); Unit } }
            if (!game.mac) Line("Export for Bannerlator") { run("Saved in Download/Winlator/Backups/GameSaves") { Saves.export(game, chosen.file) } }
            Line("Delete", warn = true) { chosen.file.delete(); list = Saves.list(game); ask = null }
        }
        mode == "import" -> FilePicker("Import backup", { mode = "" }, folder = false, accept = { it.extension.equals("zip", true) }) { f -> bring(f) }
        mode == "folder" -> FilePicker("Extra save folder", { mode = "" }, folder = true, accept = { false }, start = File(game.exe).parentFile) { f -> mode = ""; onChange(game.copy(saveFolder = f.path)) }
        else -> Sheet(game.name, onClose, bottom = { PillButton("Import") { mode = "import" }; PillButton("Back up now", main = true) { run("Backed up") { Saves.backUp(game, automatic = false) } } }) {
            val state = remember(busy, version) { CloudSaves.state(game) }
            if (state != null && CloudSaves.on(game)) {
                if (state.both) {
                    Line("Use this device's saves") { run("Saves are in the cloud") { CloudSaves.up(game); Unit } }
                    Line("Use the cloud's saves") { run("Saves are here") { CloudSaves.down(game); Unit } }
                } else Line("Sync with the cloud", cloud(state)) { run("Checked") { CloudSaves.sync(game, null); Unit } }
            }
            for (b in list) Line(day(b.date), if (b.automatic) "Automatic" else null) { ask = b }
            if (list.isEmpty()) Text("No backups yet", Modifier.padding(12.dp), color = Color.White)
            for (f in others) Line("From Bannerlator", day(f.lastModified())) { bring(f) }
            Line("Extra save folder", game.saveFolder?.let { File(it).name } ?: "None") { if (game.saveFolder == null) mode = "folder" else onChange(game.copy(saveFolder = null)) }
        }
    }
}

package com.directgames.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.os.StatFs
import android.os.storage.StorageManager
import android.text.format.Formatter
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.directgames.R
import com.directgames.core.ExeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** A place files are kept in: the phone itself, a card or a USB drive. */
class Storage(val name: String, @DrawableRes val picture: Int, val free: String, val dir: File)

/** What to call a storage. Cards often carry a name of their own ("android"), which says little. */
fun storageName(removable: Boolean, description: String, twice: Boolean = false): String = when {
    !removable -> "Internal storage"
    twice -> description
    description.contains("usb", true) -> "USB drive"
    else -> "SD card"
}

fun storages(context: Context): List<Storage> {
    val list = context.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { v -> v.directory?.let { Triple(v, v.getDescription(context), it) } }
    return list.map { (v, text, dir) ->
        val name = storageName(v.isRemovable, text)
        val twice = list.count { storageName(it.first.isRemovable, it.second) == name } > 1
        Storage(
            if (v.isRemovable) storageName(true, text, twice) else name,
            if (!v.isRemovable) R.drawable.internal else if (name == "USB drive") R.drawable.usb else R.drawable.sdcard,
            runCatching { Formatter.formatShortFileSize(context, StatFs(dir.path).availableBytes) + " free" }.getOrDefault(""), dir,
        )
    }
}

@Composable
fun Drawn(@DrawableRes picture: Int, size: Int = 32) = Image(painterResource(picture), null, Modifier.size(size.dp))

private val icons = LruCache<String, ImageBitmap>(200)
private val reading = Mutex()

/** A program's own icon; until it is read, or when it has none, a plain window. */
@Composable
fun ProgramIcon(file: File, size: Int = 32) {
    val key = file.path + file.lastModified()
    var icon by remember(key) { mutableStateOf(icons[key]) }
    LaunchedEffect(key) {
        if (icon == null) icon = withContext(Dispatchers.IO) {
            // One at a time: a folder can hold many programs, and a card is slow.
            reading.withLock { runCatching { ExeInfo.read(file)?.icon?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap() }.getOrNull() }
        }?.also { icons.put(key, it) }
    }
    icon?.let { Image(it, null, Modifier.size(size.dp)) } ?: Drawn(R.drawable.program, size)
}

@Composable
private fun FileIcon(file: File) = when {
    file.isDirectory -> Drawn(R.drawable.folder)
    file.extension.lowercase() == "exe" -> ProgramIcon(file)
    file.extension.lowercase() in setOf("msi", "bat", "cmd") -> Drawn(R.drawable.program)
    file.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") -> rememberPicture(file, 96)?.let { Image(it, null, Modifier.size(32.dp)) } ?: Drawn(R.drawable.file)
    else -> Drawn(R.drawable.file)
}

@Composable
private fun StorageTile(s: Storage, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.choice(RoundedCornerShape(18.dp), 1.03f, onClick = onClick).background(Color.White.copy(alpha = 0.05f)).padding(horizontal = 8.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Drawn(s.picture, 84)
        Text(s.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (s.free.isNotEmpty()) Text(s.free, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, style = MaterialTheme.typography.bodySmall)
    }
}

/** Folders and matching files, starting at the phone's storage and its cards. */
@Composable
fun FilePicker(title: String, onClose: () -> Unit, folder: Boolean, accept: (File) -> Boolean, start: File? = null, onPick: (File) -> Unit) {
    val context = LocalContext.current
    val roots = remember { storages(context) }
    var at by remember { mutableStateOf(start?.takeIf { it.isDirectory }) }
    var list by remember { mutableStateOf<List<File>>(emptyList()) }
    LaunchedEffect(at) {
        val dir = at
        list = if (dir == null) emptyList() else withContext(Dispatchers.IO) {
            dir.listFiles().orEmpty().filter { !it.name.startsWith(".") && (it.isDirectory || !folder && accept(it)) }.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        }
    }
    fun up() { val d = at; at = if (d == null || roots.any { it.dir == d }) null else d.parentFile }
    val here = at
    Sheet(roots.firstOrNull { it.dir == here }?.name ?: here?.name ?: title, { if (at == null) onClose() else up() }, scroll = false, bottom = { val d = at; if (folder && d != null) PillButton("Use this folder", main = true) { onPick(d) } }) {
        if (here == null) for (row in roots.chunked(2)) Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (s in row) StorageTile(s, Modifier.weight(1f)) { at = s.dir }
        } else LazyColumn(Modifier.heightIn(min = 200.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Line("↑ Back") { up() } }
            items(list, key = { it.path }) { f -> Line(f.name, icon = { FileIcon(f) }) { if (f.isDirectory) at = f else onPick(f) } }
        }
    }
}

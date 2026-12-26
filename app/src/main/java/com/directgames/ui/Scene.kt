package com.directgames.ui

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.directgames.core.Artwork
import com.directgames.core.GameEntry
import com.directgames.core.GameLayout
import com.directgames.core.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.sin

/** The slow sway that gives the art its depth: near things move against far ones. From -1 to 1. */
object Sway {
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)

    @Composable
    fun Run(on: Boolean) = LaunchedEffect(on) {
        try {
            var last = 0L
            // 60 steps a second are plenty for a movement this slow, also on faster screens.
            while (on) withFrameNanos { now ->
                if (now - last >= 16_000_000L) { last = now; val t = (now / 1_000_000) / 1000.0; x = sin(t * 0.55).toFloat(); y = sin(t * 0.41).toFloat() }
            }
        } finally { x = 0f; y = 0f }
    }
}

/** Moves and turns with the sway. [depth] in dp: far things negative, near things positive. [turn] in degrees. */
fun Modifier.floating(on: Boolean, depth: Float, turn: Float = 0f, grow: Float = 1f) = if (!on) this else graphicsLayer {
    translationX = Sway.x * depth.dp.toPx()
    translationY = Sway.y * depth.dp.toPx() * 0.6f
    rotationY = Sway.x * turn
    rotationX = -Sway.y * turn * 0.6f
    scaleX = grow; scaleY = grow
    cameraDistance = 10f * density
}

/** From the side the text is on to the other. */
@Composable
private fun side(vararg stops: Pair<Float, Color>) = if (LocalLayoutDirection.current == LayoutDirection.Rtl) Brush.horizontalGradient(*stops.reversed().map { (x, c) -> 1f - x to c }.toTypedArray()) else Brush.horizontalGradient(*stops)

/** The chosen game's art behind the library, sharp and with depth; its preview over it when there is one. */
@Composable
fun Scene(game: GameEntry?, wide: Boolean, play: Boolean, layout: GameLayout = GameLayout.SHELF) {
    val style = Settings.art
    val deep = style == "3d" && moving()
    // The art follows when the choice rests, not at every step along the shelf.
    var shown by remember { mutableStateOf(game) }
    LaunchedEffect(game?.id) { if (shown != null) delay(140); shown = game }
    val g = if (shown?.id == game?.id) game else shown
    // The store's own picture may just have arrived.
    com.directgames.stores.Shelf.pictures
    val file = g?.let { it.art.takeIf { f -> f.isFile } }
    if (style == "off" || g == null) { Backdrop(null); return }
    // These show the picture themselves, larger or beside their covers.
    if (layout == GameLayout.WALL || layout == GameLayout.SHOWCASE) { Backdrop(file ?: g.picture()); return }
    // How much of the page the picture has when the phone is upright.
    val part = when (layout) { GameLayout.ROWS -> 0.46f; GameLayout.LIST -> 0.42f; else -> 0.56f }
    if (file == null) { Backdrop(g.picture()); if (Settings.previews && play) Preview(g, Modifier.fillMaxWidth().fillMaxHeight(if (wide) 1f else part)); return }
    Sway.Run(deep)
    Box(Modifier.fillMaxSize().background(Night).clipToBounds()) {
        if (!wide) Backdrop(file)
        // Upright the picture has the upper half and melts into the page below it.
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(if (wide) 1f else part).then(if (wide) Modifier else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0f to Color.Black, 0.62f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            }).clipToBounds(),
        ) {
            val picture = rememberPicture(file, 1920, g.artDate)
            Crossfade(picture, animationSpec = if (moving()) tween(450) else snap(), label = "scene") { p ->
                if (p != null) Image(p, null, Modifier.fillMaxSize().floating(deep, -16f, 1.6f, 1.12f), contentScale = ContentScale.Crop)
            }
            if (Settings.previews && play) Preview(g, Modifier.fillMaxSize())
        }
        if (wide) {
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night.copy(alpha = 0.72f), 0.55f to Night.copy(alpha = 0.12f), 1f to Night.copy(alpha = 0.2f))))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Night.copy(alpha = 0.35f), 0.25f to Color.Transparent, 0.5f to Night.copy(alpha = 0.15f), 1f to Night.copy(alpha = 0.92f))))
            // Where covers or names stand on it, the picture steps back.
            if (layout == GameLayout.ROWS) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 0.62f to Night.copy(alpha = 0.72f), 1f to Night.copy(alpha = 0.85f))))
            if (layout == GameLayout.LIST) Box(Modifier.fillMaxSize().background(side(0.26f to Night.copy(alpha = 0.85f), 0.44f to Night.copy(alpha = 0.5f), 0.66f to Color.Transparent)))
        } else Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Night.copy(alpha = 0.4f), 0.14f to Color.Transparent, 0.4f to Color.Transparent, 0.62f to Night.copy(alpha = 0.55f))))
    }
}

/** What was played once is kept, so it does not download again. */
@OptIn(UnstableApi::class)
private object ClipStore {
    private var cache: SimpleCache? = null
    @Synchronized fun get(c: android.content.Context): SimpleCache = cache ?: SimpleCache(File(c.cacheDir, "clips"), LeastRecentlyUsedCacheEvictor(150L shl 20), StandaloneDatabaseProvider(c.applicationContext)).also { cache = it }
}

private fun online(c: android.content.Context): Boolean {
    val m = c.getSystemService(ConnectivityManager::class.java)
    val n = m.getNetworkCapabilities(m.activeNetwork) ?: return false
    return !Settings.previewWifi || n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || n.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
}

/** The game's trailer, starting a second after the game is chosen, fading in with its first picture. */
@OptIn(UnstableApi::class)
@Composable
internal fun Preview(game: GameEntry, modifier: Modifier) {
    val context = LocalContext.current
    val sound = Settings.previewSound
    var ready by remember(game.id, game.clip) { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(16f / 9f) }
    val player = remember {
        val store = CacheDataSource.Factory().setCache(ClipStore.get(context)).setUpstreamDataSourceFactory(DefaultDataSource.Factory(context)).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(store)).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            trackSelectionParameters = trackSelectionParameters.buildUpon().setMaxVideoSize(1280, 720).build()
        }
    }
    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() { ready = true }
            override fun onVideoSizeChanged(v: VideoSize) { if (v.height > 0) ratio = v.width * v.pixelWidthHeightRatio / v.height }
            override fun onPlayerError(e: PlaybackException) { ready = false; android.util.Log.w("DirectGames", "preview", e) }
        })
        onDispose { player.release() }
    }
    LaunchedEffect(sound) {
        player.volume = if (sound) 1f else 0f
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), sound)
    }
    LaunchedEffect(game.id, game.clip, game.steam) {
        player.stop(); player.clearMediaItems()
        delay(1000)
        val url = withContext(Dispatchers.IO) { runCatching { Artwork.clip(game) }.getOrNull() } ?: return@LaunchedEffect
        val web = url.startsWith("http")
        if (web && !online(context)) return@LaunchedEffect
        // Trailers open with logos: they start a little later.
        player.setMediaItem(if (web) MediaItem.fromUri(url) else MediaItem.fromUri(Uri.fromFile(File(url))), if (web) 8_000 else 0)
        player.prepare()
        player.playWhenReady = true
    }
    val life = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(life, player) {
        val o = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) player.pause() else if (e == Lifecycle.Event.ON_RESUME && player.mediaItemCount > 0) player.play()
        }
        life.addObserver(o)
        onDispose { life.removeObserver(o) }
    }
    val alpha by animateFloatAsState(if (ready) 1f else 0f, tween(600), label = "clip")
    BoxWithConstraints(modifier.clipToBounds().graphicsLayer { this.alpha = alpha }, contentAlignment = Alignment.Center) {
        val tall = maxWidth / maxHeight < ratio
        AndroidView({ TextureView(it).also(player::setVideoTextureView) }, Modifier.requiredSize(if (tall) maxHeight * ratio else maxWidth, if (tall) maxHeight else maxWidth / ratio))
    }
}

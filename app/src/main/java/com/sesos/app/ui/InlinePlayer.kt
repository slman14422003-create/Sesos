package com.sesos.app.ui

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.sesos.app.AppSettings
import com.sesos.app.DLog
import com.sesos.app.MediaInfo
import com.sesos.app.PreviewPolicy
import com.sesos.app.PreviewSelector
import com.sesos.app.R
import com.sesos.app.StreamSource

private const val UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

/**
 * One player for the whole app. Opening the same video again finds it already loaded and starts at once; leaving
 * the page only pauses it. Nothing is re-prepared unless the page, the generation or the stream actually changes.
 */
@OptIn(UnstableApi::class)
internal object SharedPreviewPlayer {
    private val http = DefaultHttpDataSource.Factory()
        .setUserAgent(UA)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(8_000)
        .setReadTimeoutMs(10_000)

    private var player: ExoPlayer? = null

    /** Page, generation and stream of what the player holds: the same key is never prepared twice. */
    var loadedKey: String? = null
        private set

    /** Clock value when the current load started, for the timing log. */
    var loadStartedAt: Long = 0L
        private set

    @Synchronized
    fun get(ctx: Context): ExoPlayer {
        player?.let { return it }
        val app = ctx.applicationContext
        // a small first buffer: playback starts as soon as the first seconds have arrived
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(3_000, 30_000, 250, 1_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val p = ExoPlayer.Builder(app)
            .setBandwidthMeter(DefaultBandwidthMeter.getSingletonInstance(app))
            .setLoadControl(load)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build()
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setViewportSizeToPhysicalDisplaySize(app, true)
            .setMaxVideoSize(Int.MAX_VALUE, PreviewPolicy.DEFAULT_HEIGHT)
            .build()
        player = p
        return p
    }

    fun sourceFor(st: StreamSource): MediaSource {
        if (st.audio != null) {
            val f = ProgressiveMediaSource.Factory(http)
            return MergingMediaSource(
                f.createMediaSource(MediaItem.fromUri(st.video)),
                f.createMediaSource(MediaItem.fromUri(st.audio))
            )
        }
        val b = MediaItem.Builder().setUri(st.video)
        if (st.hls) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        else if (st.dash) b.setMimeType(MimeTypes.APPLICATION_MPD)
        return DefaultMediaSourceFactory(http).createMediaSource(b.build())
    }

    /**
     * Loads [st] unless [key] is already loaded and ready. Returns true when a load started,
     * false when the loaded video can simply be played again.
     */
    fun load(exo: ExoPlayer, key: String, st: StreamSource, cap: Int): Boolean {
        val usable = exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_ENDED
        if (loadedKey == key && usable) return false
        loadedKey = key
        loadStartedAt = SystemClock.elapsedRealtime()
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, cap)
            .build()
        exo.setMediaSource(sourceFor(st))
        exo.prepare()
        exo.playWhenReady = true
        return true
    }

    /** Forgets what is loaded, so the next visit loads it again (after an error or a quality change). */
    fun forget() {
        loadedKey = null
    }
}

/** Player that lives inside the song page: plays as soon as the analysis delivers a stream sized for this screen. */
@OptIn(UnstableApi::class)
@Composable
internal fun InlinePlayer(
    info: MediaInfo,
    gen: Int,
    failed: Boolean,
    onError: () -> Unit,
    onRetry: () -> Unit
) {
    val ctx = LocalContext.current
    val exo = remember { SharedPreviewPlayer.get(ctx) }
    var ready by remember { mutableStateOf(false) }
    var playingHeight by remember { mutableStateOf(0) }
    var current by remember { mutableStateOf<StreamSource?>(null) }
    val onErrorNow by rememberUpdatedState(onError)
    val dataSaver by AppSettings.dataSaver.collectAsState()
    var cap by remember(info.pageUrl) { mutableStateOf(PreviewPolicy.DEFAULT_HEIGHT) }
    var menu by remember { mutableStateOf(false) }
    val heights = remember(info.previews) { info.previews.map { it.height }.filter { it > 0 }.distinct().sorted() }

    DisposableEffect(exo) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    ready = true
                    DLog.i("preview ready in ${SystemClock.elapsedRealtime() - SharedPreviewPlayer.loadStartedAt} ms")
                }
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) playingHeight = size.height
            }

            override fun onPlayerError(error: PlaybackException) {
                SharedPreviewPlayer.forget()
                onErrorNow()
            }
        }
        exo.addListener(l)
        // the player is shared: leaving the page pauses it, it is not released
        onDispose {
            exo.removeListener(l)
            exo.pause()
        }
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, exo) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE) exo.pause() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }

    LaunchedEffect(info.pageUrl, info.stream, gen) {
        val st = PreviewSelector.choose(info.previews, cap)?.stream ?: info.stream ?: return@LaunchedEffect
        current = st
        val key = "${info.pageUrl}|$gen|${st.video}|${st.audio.orEmpty()}"
        if (SharedPreviewPlayer.load(exo, key, st, cap)) {
            ready = false
        } else {
            // already loaded and ready: no preparation, just play (from the start when it had finished)
            if (exo.playbackState == Player.STATE_ENDED) exo.seekToDefaultPosition()
            playingHeight = exo.videoSize.height.takeIf { it > 0 } ?: playingHeight
            ready = true
            exo.play()
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(Corners.md))
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    useController = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    keepScreenOn = true
                }
            },
            update = { view -> if (view.player !== exo) view.player = exo },
            onRelease = { view -> view.player = null }
        )
        if (ready && !failed && playingHeight > 0) {
            Box(Modifier.align(Alignment.TopStart).padding(Spacing.sm)) {
                Text(
                    "${playingHeight}p " + if (dataSaver) "  Data Saver" else "",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Corners.sm))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable { menu = true }
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm)
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    heights.forEach { h ->
                        DropdownMenuItem(
                            text = { Text(if (h == cap) "${h}p " else "${h}p") },
                            onClick = {
                                menu = false
                                cap = h
                                applyCap(exo, info, current, h, SharedPreviewPlayer::sourceFor) {
                                    current = it
                                    SharedPreviewPlayer.forget()
                                }
                            }
                        )
                    }
                }
            }
        }
        if (!ready || failed) {
            AsyncImage(
                model = info.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.55f,
                modifier = Modifier.fillMaxSize()
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                modifier = Modifier.padding(Spacing.md).semantics { liveRegion = LiveRegionMode.Polite }
            ) {
                if (failed) {
                    Text(
                        stringResource(R.string.preview_failed),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = MinTouch)) {
                        Text(stringResource(R.string.retry))
                    }
                } else {
                    CircularProgressIndicator(Modifier.size(32.dp), color = Color.White, strokeWidth = 3.dp)
                    Text(
                        stringResource(R.string.preview_loading),
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

/**
 * Applies a new quality ceiling without a new analysis. Manifests keep adapting under the new ceiling; for a plain
 * file the best candidate under it is loaded and playback continues from the same second.
 */
@OptIn(UnstableApi::class)
private fun applyCap(
    exo: ExoPlayer,
    info: MediaInfo,
    current: StreamSource?,
    cap: Int,
    build: (StreamSource) -> MediaSource,
    onSwitched: (StreamSource) -> Unit
) {
    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setMaxVideoSize(Int.MAX_VALUE, cap).build()
    if (current == null || current.hls || current.dash) return
    val next = PreviewSelector.choose(info.previews, cap)?.takeIf { !it.adaptive }?.stream ?: return
    if (next == current) return
    val pos = exo.currentPosition
    val play = exo.playWhenReady
    exo.setMediaSource(build(next), pos)
    exo.prepare()
    exo.playWhenReady = play
    onSwitched(next)
}

package com.sesos.app.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.heightIn
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.clickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.sesos.app.AppSettings
import com.sesos.app.NetworkMonitor
import com.sesos.app.PreviewSelector
import com.sesos.app.PreviewPolicy
import com.sesos.app.StreamSource
import com.sesos.app.Engine
import com.sesos.app.MediaInfo
import com.sesos.app.R

private const val UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

/** Player that lives inside the song page: starts as soon as the one analysis delivers a stream sized for this screen. */
@OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun InlinePlayer(
    info: MediaInfo,
    gen: Int,
    failed: Boolean,
    onError: () -> Unit,
    onRetry: () -> Unit
) {
    val ctx = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    var playingHeight by remember { mutableStateOf(0) }
    var current by remember { mutableStateOf<StreamSource?>(null) }
    val onErrorNow by rememberUpdatedState(onError)
    val dataSaver by AppSettings.dataSaver.collectAsState()
    val everReady = remember { BooleanArray(1) }

    // one meter for the whole app: the player feeds it, and Engine.targetHeight() reads it
    val meter = remember { DefaultBandwidthMeter.getSingletonInstance(ctx) }
    val http = remember {
        DefaultHttpDataSource.Factory()
            .setUserAgent(UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(10_000)
    }
    val exo = remember {
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(5_000, 30_000, 500, 1_000).build()
        ExoPlayer.Builder(ctx)
            .setBandwidthMeter(meter)
            .setLoadControl(load)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build()
            .apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setViewportSizeToPhysicalDisplaySize(ctx, true)
                    .setMaxVideoSize(Int.MAX_VALUE, PreviewPolicy.DEFAULT_HEIGHT)
                    .build()
                playWhenReady = true
            }
    }

    DisposableEffect(exo) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { ready = true; everReady[0] = true }
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) playingHeight = size.height
            }

            override fun onPlayerError(error: PlaybackException) {
                onErrorNow()
            }
        }
        exo.addListener(l)
        onDispose { exo.removeListener(l); exo.release() }
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, exo) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE) exo.pause() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }

    fun sourceFor(st: StreamSource): androidx.media3.exoplayer.source.MediaSource {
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

    var cap by remember(info.pageUrl) { mutableStateOf(PreviewPolicy.DEFAULT_HEIGHT) }
    var menu by remember { mutableStateOf(false) }
    val heights = remember(info.previews) { info.previews.map { it.height }.filter { it > 0 }.distinct().sorted() }

    LaunchedEffect(info.stream, gen) {
        val st = PreviewSelector.choose(info.previews, cap)?.stream ?: info.stream ?: return@LaunchedEffect
        ready = false
        everReady[0] = false
        current = st
        exo.setMediaSource(sourceFor(st))
        exo.prepare()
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
                    this.player = exo
                    useController = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    keepScreenOn = true
                }
            }
        )
        if (ready && !failed && playingHeight > 0) {
            Box(Modifier.align(Alignment.TopStart).padding(Spacing.sm)) {
                Text(
                    "${playingHeight}p ▾" + if (dataSaver) " · Data Saver" else "",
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
                            text = { Text(if (h == cap) "${h}p ✓" else "${h}p") },
                            onClick = {
                                menu = false
                                cap = h
                                applyCap(exo, info, current, h, ::sourceFor) { current = it }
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
                    TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = MinTouch)) { Text(stringResource(R.string.retry)) }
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
@OptIn(androidx.media3.common.util.UnstableApi::class)
private fun applyCap(
    exo: ExoPlayer,
    info: MediaInfo,
    current: StreamSource?,
    cap: Int,
    build: (StreamSource) -> androidx.media3.exoplayer.source.MediaSource,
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

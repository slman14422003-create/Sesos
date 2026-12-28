package com.sesos.app.ui

import android.content.Context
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
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.delay
import com.sesos.app.AppSettings
import com.sesos.app.DLog
import com.sesos.app.MediaInfo
import com.sesos.app.PreviewPolicy
import com.sesos.app.PreviewSelector
import com.sesos.app.R
import com.sesos.app.StreamSource

private const val UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

private const val STALL_MS = 15_000L

/** A fresh player for one video. It is released as soon as that video leaves the screen. */
@OptIn(UnstableApi::class)
private fun newPlayer(ctx: Context): ExoPlayer {
    val app = ctx.applicationContext
    val load = DefaultLoadControl.Builder()
        .setBufferDurationsMs(3_000, 30_000, 250, 1_000)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()
    return ExoPlayer.Builder(app)
        .setBandwidthMeter(DefaultBandwidthMeter.getSingletonInstance(app))
        .setLoadControl(load)
        .build()
}

@OptIn(UnstableApi::class)
private fun sourceFor(st: StreamSource): MediaSource {
    val http = DefaultHttpDataSource.Factory()
        .setUserAgent(UA)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(8_000)
        .setReadTimeoutMs(10_000)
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

private fun ExoPlayer.capHeight(cap: Int) {
    trackSelectionParameters = trackSelectionParameters.buildUpon().setMaxVideoSize(Int.MAX_VALUE, cap).build()
}

/** Player that lives inside the video page. Each video (and each retry) gets its own player. */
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
    val exo = remember(info.pageUrl, gen) { newPlayer(ctx) }
    var ready by remember(exo) { mutableStateOf(false) }
    var playing by remember(exo) { mutableStateOf(false) }
    var buffering by remember(exo) { mutableStateOf(false) }
    var ended by remember(exo) { mutableStateOf(false) }
    var height by remember(exo) { mutableStateOf(0) }
    var current by remember(exo) { mutableStateOf<StreamSource?>(null) }
    var controls by remember(exo) { mutableStateOf(true) }
    var menu by remember(exo) { mutableStateOf(false) }
    var position by remember(exo) { mutableLongStateOf(0L) }
    var duration by remember(exo) { mutableLongStateOf(0L) }
    var dragging by remember(exo) { mutableStateOf<Float?>(null) }
    // survives scrolling out of the list and a retry of the same video, nothing else
    var resumeAt by rememberSaveable(info.pageUrl) { mutableStateOf(0L) }
    var cap by rememberSaveable(info.pageUrl) { mutableStateOf(PreviewPolicy.DEFAULT_HEIGHT) }
    val onErrorNow by rememberUpdatedState(onError)
    val dataSaver by AppSettings.dataSaver.collectAsState()
    val heights = remember(info.previews) { info.previews.map { it.height }.filter { it > 0 }.distinct().sorted() }

    DisposableEffect(exo) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                ended = state == Player.STATE_ENDED
                if (ended) controls = true
                if (state == Player.STATE_READY) ready = true
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) height = size.height
            }

            override fun onPlayerError(error: PlaybackException) {
                DLog.i("preview error ${error.errorCodeName}")
                ready = false
                onErrorNow()
            }
        }
        exo.addListener(l)
        onDispose {
            if (exo.currentPosition > 0) resumeAt = if (exo.playbackState == Player.STATE_ENDED) 0L else exo.currentPosition
            exo.removeListener(l)
            exo.release()
        }
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, exo) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE) exo.pause() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }

    // a newer link for the same video only replaces one that has not started yet, so playback never restarts
    LaunchedEffect(exo, info.stream) {
        if (ready) return@LaunchedEffect
        val st = PreviewSelector.choose(info.previews, cap)?.stream ?: info.stream ?: return@LaunchedEffect
        current = st
        exo.capHeight(cap)
        exo.setMediaSource(sourceFor(st), resumeAt)
        exo.prepare()
        exo.playWhenReady = true
    }

    // a load that hangs without reporting an error is treated as one
    LaunchedEffect(exo, current) {
        if (current == null) return@LaunchedEffect
        delay(STALL_MS)
        if (!ready && exo.playerError == null) {
            exo.stop()
            onErrorNow()
        }
    }

    LaunchedEffect(exo, playing) {
        while (true) {
            position = exo.currentPosition
            duration = exo.duration.coerceAtLeast(0L)
            if (!playing) break
            delay(500)
        }
    }

    LaunchedEffect(controls, playing, menu, dragging) {
        if (controls && playing && !menu && dragging == null) {
            delay(3_000)
            controls = false
        }
    }

    fun seek(to: Long) {
        exo.seekTo(to.coerceIn(0L, duration))
        position = exo.currentPosition
    }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(Corners.md))
            .background(Color.Black)
            .clickable { controls = !controls },
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c -> PlayerView(c).apply { useController = false } },
            update = { view ->
                if (view.player !== exo) view.player = exo
                view.keepScreenOn = playing
            },
            onRelease = { view -> view.player = null }
        )
        if (!ready || failed) {
            AsyncImage(
                model = info.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.45f,
                modifier = Modifier.fillMaxSize()
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                modifier = Modifier.padding(Spacing.md).semantics { liveRegion = LiveRegionMode.Polite }
            ) {
                if (failed) {
                    Text(stringResource(R.string.preview_failed), color = Color.White)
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
        } else {
            if (buffering) CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp)
            if (controls) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
                    if (height > 0) Box(Modifier.align(Alignment.TopEnd)) {
                        TextButton(onClick = { menu = true }) {
                            Text("${height}p" + if (dataSaver) " • Data Saver" else "", color = Color.White)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            heights.forEach { h ->
                                DropdownMenuItem(
                                    text = { Text(if (h == cap) "${h}p ✓" else "${h}p") },
                                    onClick = {
                                        menu = false
                                        cap = h
                                        exo.capHeight(h)
                                        val old = current
                                        val next = PreviewSelector.choose(info.previews, h)?.takeIf { !it.adaptive }?.stream
                                        if (old != null && !old.hls && !old.dash && next != null && next != old) {
                                            val at = exo.currentPosition
                                            resumeAt = at
                                            ready = false
                                            current = next
                                            exo.setMediaSource(sourceFor(next), at)
                                            exo.prepare()
                                        }
                                    }
                                )
                            }
                        }
                    }
                    Row(
                        Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { seek(exo.currentPosition - 10_000) }) { Text("−10", color = Color.White) }
                        Box(
                            Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(Corners.pill))
                                .background(Color.Black.copy(alpha = 0.6f))
                                .clickable {
                                    if (ended) exo.seekTo(0L)
                                    if (playing) exo.pause() else exo.play()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painterResource(if (playing) R.drawable.ic_player_pause else R.drawable.ic_player_play),
                                contentDescription = stringResource(if (playing) R.string.preview_pause else R.string.preview_play),
                                tint = Color.White,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        TextButton(onClick = { seek(exo.currentPosition + 10_000) }) { Text("+10", color = Color.White) }
                    }
                    if (duration > 0) Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = Spacing.md)) {
                        Text(
                            fmtDuration((position / 1000).toInt()) + " / " + fmtDuration((duration / 1000).toInt()),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = dragging ?: (position.toFloat() / duration).coerceIn(0f, 1f),
                            onValueChange = { dragging = it },
                            onValueChangeFinished = {
                                dragging?.let { seek((it * duration).toLong()) }
                                dragging = null
                            },
                            modifier = Modifier.heightIn(max = 32.dp)
                        )
                    }
                }
            }
        }
    }
}

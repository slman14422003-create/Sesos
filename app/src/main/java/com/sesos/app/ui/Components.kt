package com.sesos.app.ui

import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.layout.aspectRatio
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.sesos.app.DownloadCenter
import com.sesos.app.DownloadItem
import com.sesos.app.DownloadService
import com.sesos.app.Kind
import com.sesos.app.MainViewModel
import com.sesos.app.MediaInfo
import com.sesos.app.R
import com.sesos.app.Status

/** Space the screens leave at the bottom so the floating bar never covers content. */
val LocalBarInset = compositionLocalOf { 96.dp }

internal fun fmtDuration(sec: Int): String =
    if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60)
    else "%d:%02d".format(sec / 60, sec % 60)

@Composable
internal fun SesosCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth().animateContentSize(),
        shape = RoundedCornerShape(Corners.card),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        content = content
    )
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = modifier.padding(top = Spacing.sm))
}

@Composable
internal fun Thumb(model: Any?, size: Dp, placeholder: Int, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(Corners.sm))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                painterResource(placeholder),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size / 2)
            )
        }
    }
}

/** Round download button that turns into a progress ring, then a check mark. */
@Composable
internal fun DownloadAction(state: DownloadItem?, onDownload: () -> Unit) {
    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
        if (state != null && state.status == Status.RUNNING) {
            val smooth by animateFloatAsState(state.progress, tween(350, easing = LinearEasing), label = "ring")
            if (state.progress > 0f) CircularProgressIndicator(
                progress = { smooth },
                modifier = Modifier.size(30.dp),
                strokeWidth = 3.dp
            ) else CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
        } else if (state != null && state.status == Status.DONE) {
            Icon(
                Icons.Filled.Check,
                contentDescription = stringResource(R.string.download_done),
                tint = MaterialTheme.colorScheme.tertiary
            )
        } else {
            CircleButton(
                onClick = onDownload,
                size = 40.dp,
                background = MaterialTheme.colorScheme.primaryContainer
            ) {
                Icon(
                    painterResource(R.drawable.ic_download),
                    contentDescription = stringResource(R.string.download_mp3),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

internal fun startTrackDownload(ctx: Context, t: com.sesos.app.Yt.Track) {
    DownloadService.start(
        ctx,
        MediaInfo(t.url, t.title, t.thumb, t.channel, t.duration, emptyList(), false, true, null),
        Kind.AUDIO, null, false
    )
}

/** 16:9 thumbnail with a duration badge (bottom corner) and an optional centred play button. */
@Composable
internal fun VideoThumb(model: Any?, durationSec: Int, modifier: Modifier = Modifier, onPlay: (() -> Unit)? = null) {
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(Corners.md))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
        if (model != null) AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        if (onPlay != null) Box(
            Modifier
                .align(Alignment.Center)
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f))
                .bounceClick(onPlay),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.preview), tint = Color.White, modifier = Modifier.size(30.dp))
        }
        if (durationSec > 0) Text(
            fmtDuration(durationSec),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(Spacing.sm)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.75f))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

/** One download choice: icon, title (e.g. "MP4 • 720p"), small note, download arrow on the end. */
@Composable
internal fun FormatRow(title: String, sub: String?, icon: Int, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(Corners.md),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().bounceClick(onClick)
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.md, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(painterResource(R.drawable.ic_download), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        }
    }
}

private fun qualityName(h: Int): String = when {
    h >= 2160 -> "4K"
    h >= 1440 -> "2K"
    h >= 1080 -> "Full HD"
    h >= 720 -> "HD"
    else -> "SD"
}

/** The list of choices shared by the home options card and the share pop-up. */
@Composable
internal fun FormatList(
    info: MediaInfo,
    refining: Boolean,
    downloadAll: Boolean,
    onDownloadAll: (Boolean) -> Unit,
    onVideo: (Int?) -> Unit,
    onAudio: () -> Unit,
    onImage: () -> Unit,
    maxVideo: Int = 5
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        if (info.hasVideo) {
            if (info.heights.isEmpty()) {
                FormatRow("MP4", stringResource(R.string.best_quality), R.drawable.ic_video) { onVideo(null) }
            }
            info.heights.take(maxVideo).forEach { h ->
                FormatRow("MP4 • ${h}p", qualityName(h), R.drawable.ic_video) { onVideo(h) }
            }
        }
        if (info.hasAudio) {
            FormatRow("MP3", stringResource(R.string.download_audio), R.drawable.ic_music_note) { onAudio() }
        }
        if (info.imageUrl != null) {
            FormatRow(stringResource(R.string.download_image), null, R.drawable.ic_image) { onImage() }
        }
        if (refining) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(
                    stringResource(R.string.refining_formats),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (info.hasVideo || info.hasAudio) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = downloadAll, onCheckedChange = onDownloadAll)
                Spacer(Modifier.width(Spacing.md))
                Text(
                    stringResource(R.string.download_all),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun InfoCard(info: MediaInfo, vm: MainViewModel) {
    SesosCard {
        Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            if (info.hasVideo && (info.stream != null || vm.refining)) {
                InlinePlayer(info, vm.playerGen, vm.playerFailed, { vm.onPlayerError() }, { vm.retryPlayer() })
            } else {
                VideoThumb(info.thumbnail, info.duration)
            }
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(info.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (!info.uploader.isNullOrBlank()) Text(
                    info.uploader,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FormatList(
                info = info,
                refining = vm.refining,
                downloadAll = vm.downloadAll,
                onDownloadAll = { vm.downloadAll = it },
                onVideo = { h -> vm.download(Kind.VIDEO, h) },
                onAudio = { vm.download(Kind.AUDIO) },
                onImage = { vm.download(Kind.IMAGE) }
            )
        }
    }
}

@Composable
internal fun DownloadRow(d: DownloadItem, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val smooth by animateFloatAsState(d.progress, tween(350, easing = LinearEasing), label = "bar")
    SesosCard(modifier) {
        Row(Modifier.padding(Spacing.md), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            if (d.thumbnail != null) Thumb(d.thumbnail, 56.dp, R.drawable.ic_music_note)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(d.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                when (d.status) {
                    Status.RUNNING -> {
                        if (d.progress > 0f) LinearProgressIndicator(
                            progress = { smooth },
                            modifier = Modifier.fillMaxWidth().clip(CircleShape),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        ) else LinearProgressIndicator(
                            Modifier.fillMaxWidth().clip(CircleShape),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val pct = (d.progress * 100).toInt()
                            Text(
                                if (d.eta > 0) "$pct% · " + stringResource(R.string.eta_left, "%d:%02d".format(d.eta / 60, d.eta % 60)) else "$pct%",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = { DownloadService.cancel(d.id) }) {
                                Text(stringResource(R.string.cancel), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    Status.DONE -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                        Spacer(Modifier.width(Spacing.sm))
                        Text(stringResource(R.string.download_done), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { DownloadCenter.remove(d.id) }) {
                            Text(stringResource(R.string.hide), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Status.ERROR -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        val m = d.message.orEmpty()
                        Text(
                            stringResource(R.string.download_failed, m),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (m.contains("403") || m.contains("forbidden", true)) Text(
                            stringResource(R.string.err_hint_403),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            if (d.url != null) TextButton(onClick = {
                                DownloadCenter.remove(d.id)
                                DownloadService.start(
                                    ctx,
                                    MediaInfo(d.url, d.title, d.thumbnail, null, 0, emptyList(), false, true, null),
                                    d.kind, null, false
                                )
                            }) { Text(stringResource(R.string.retry)) }
                            TextButton(onClick = { DownloadCenter.remove(d.id) }) {
                                Text(stringResource(R.string.hide), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Status.CANCELED -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.download_canceled),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { DownloadCenter.remove(d.id) }) {
                            Text(stringResource(R.string.hide), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

internal fun Context.openUri(uri: Uri, mime: String?) {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try { startActivity(i) } catch (_: Exception) {}
}

internal fun Context.shareUri(uri: Uri, mime: String?) {
    val send = Intent(Intent.ACTION_SEND).setType(mime ?: "*/*")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
}

internal fun Context.open(d: DownloadItem) {
    val uri = d.uri ?: return
    openUri(Uri.parse(uri), d.mime)
}

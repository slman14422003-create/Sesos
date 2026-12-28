package com.sesos.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.sesos.app.CodecLabel
import com.sesos.app.CodecPolicy
import com.sesos.app.ConvertEstimate
import com.sesos.app.DownloadCenter
import com.sesos.app.DownloadItem
import com.sesos.app.DownloadService
import com.sesos.app.Engine
import com.sesos.app.ErrorReport
import com.sesos.app.ErrorType
import com.sesos.app.FileAccess
import com.sesos.app.Kind
import com.sesos.app.LocalizedFormat
import com.sesos.app.MainViewModel
import com.sesos.app.MediaInfo
import com.sesos.app.Phase
import com.sesos.app.QualityCandidate
import com.sesos.app.QualitySummaries
import com.sesos.app.R
import com.sesos.app.RecommendedPicker
import com.sesos.app.Resolution
import com.sesos.app.Status
import java.util.Locale

/** Space the screens leave at the bottom so the navigation bar never covers content. */
val LocalBarInset = compositionLocalOf { 96.dp }

// ---------- locale-aware text ----------

/** The locale the UI is shown in (the in-app language choice wraps the Context, so this follows it). */
@Composable
internal fun rememberLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

@Composable
private fun rememberSizeUnits(): LocalizedFormat.Units {
    val b = stringResource(R.string.unit_bytes)
    val kb = stringResource(R.string.unit_kb)
    val mb = stringResource(R.string.unit_mb)
    val gb = stringResource(R.string.unit_gb)
    return remember(b, kb, mb, gb) { LocalizedFormat.Units(b, kb, mb, gb) }
}

@Composable
internal fun sizeLabel(bytes: Long): String = LocalizedFormat.size(bytes, rememberLocale(), rememberSizeUnits())

@Composable
internal fun durationText(sec: Int): String = LocalizedFormat.duration(sec, rememberLocale())

@Composable
internal fun percentText(fraction: Float): String = LocalizedFormat.percent(fraction, rememberLocale())

internal fun fmtDuration(sec: Int, locale: Locale = Locale.getDefault()): String = LocalizedFormat.duration(sec, locale)

/** "≈ 12.3 MB" for an estimate, "12.3 MB" for a size the site reported as a byte count. */
@Composable
internal fun sizeText(bytes: Long?, exact: Boolean): String = when {
    bytes == null || bytes <= 0L -> stringResource(R.string.size_unknown)
    exact -> stringResource(R.string.size_exact, sizeLabel(bytes))
    else -> stringResource(R.string.size_estimated, sizeLabel(bytes))
}

// ---------- basic building blocks ----------

@Composable
internal fun SesosCard(
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
    border: Color = MaterialTheme.colorScheme.outlineVariant,
    content: @Composable () -> Unit
) {
    val policy = LocalMotionPolicy.current
    val size = if (policy.reduce) Modifier else Modifier.animateContentSize(policy.spec(Motion.Fast))
    Surface(
        modifier = modifier.fillMaxWidth().then(size),
        shape = RoundedCornerShape(Corners.card),
        color = container,
        border = BorderStroke(1.dp, border),
        content = content
    )
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = modifier.padding(top = Spacing.sm).semantics { heading() }
    )
}

/** Small rounded label. Colours come from the caller so each badge kind keeps one meaning. */
@Composable
internal fun Pill(
    text: String,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null
) {
    Row(
        modifier
            .clip(RoundedCornerShape(Corners.pill))
            .background(container)
            .padding(horizontal = Spacing.md, vertical = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = content)
    }
}

/** An image request with an explicit pixel size, so a full-resolution bitmap is never decoded for a thumbnail. */
@Composable
private fun rememberThumbRequest(model: Any?, widthPx: Int, heightPx: Int): ImageRequest {
    val ctx = LocalContext.current
    val fade = LocalMotionPolicy.current.decorative
    return remember(model, widthPx, heightPx, fade) {
        ImageRequest.Builder(ctx).data(model).size(widthPx, heightPx).crossfade(fade).build()
    }
}

@Composable
internal fun Thumb(model: Any?, size: Dp, placeholder: Int, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(Corners.sm))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        if (model != null) {
            AsyncImage(
                model = rememberThumbRequest(model, px, px),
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
    val progressLabel = stringResource(R.string.a11y_download_progress)
    Box(
        Modifier.size(MinTouch).semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center
    ) {
        if (state != null && state.status == Status.RUNNING) {
            val smooth by animateFloatAsState(state.progress, LocalMotionPolicy.current.spec(350, easing = LinearEasing), label = "ring")
            if (state.progress > 0f) CircularProgressIndicator(
                progress = { smooth },
                modifier = Modifier.size(30.dp).semantics {
                    contentDescription = progressLabel
                    progressBarRangeInfo = ProgressBarRangeInfo(state.progress.coerceIn(0f, 1f), 0f..1f)
                },
                strokeWidth = 3.dp
            ) else CircularProgressIndicator(
                modifier = Modifier.size(30.dp).semantics { contentDescription = progressLabel },
                strokeWidth = 3.dp
            )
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
    // decode no more than the screen needs (capped for low-RAM phones), in 16:9
    val density = LocalDensity.current
    val widthPx = minOf(with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }, 960)
    val heightPx = widthPx * 9 / 16
    val locale = rememberLocale()
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(Corners.md))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
        if (model != null) AsyncImage(
            model = rememberThumbRequest(model, widthPx, heightPx),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        if (onPlay != null) Box(
            Modifier
                .align(Alignment.Center)
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.6f))
                .bounceClick(Role.Button, null, true, onPlay),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.preview), tint = Color.White, modifier = Modifier.size(30.dp))
        }
        if (durationSec > 0) Text(
            fmtDuration(durationSec, locale),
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

// ---------- empty states ----------

/** Illustration (vector, tinted) + one line of guidance + at most one action. */
@Composable
internal fun EmptyState(
    illustration: Int,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = Spacing.xxl, horizontal = Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.lg)
    ) {
        Icon(
            painterResource(illustration),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(width = 160.dp, height = 120.dp)
        )
        Text(
            message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null && onAction != null) Button(onClick = onAction, modifier = Modifier.heightIn(min = MinTouch)) {
            Text(actionLabel)
        }
    }
}

// ---------- download options ----------

internal enum class MediaType { VIDEO, AUDIO, IMAGE }

/** One download choice. [extra] holds the badge row (recommended, codec, size, conversion hint). */
@Composable
internal fun FormatRow(
    title: String,
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sub: String? = null,
    extra: (@Composable () -> Unit)? = null
) {
    val label = stringResource(R.string.a11y_start_download)
    Surface(
        shape = RoundedCornerShape(Corners.md),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().bounceClick(Role.Button, label, true, onClick)
    ) {
        Row(
            Modifier.heightIn(min = MinTouch).padding(horizontal = Spacing.md, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                extra?.invoke()
            }
            Icon(painterResource(R.drawable.ic_download), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun typeIcon(t: MediaType): Int = when (t) {
    MediaType.VIDEO -> R.drawable.ic_video
    MediaType.AUDIO -> R.drawable.ic_music_note
    MediaType.IMAGE -> R.drawable.ic_image
}

/** The choices shared by the home options card and the share pop-up: a type selector, then the qualities for that type. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    val types = remember(info.hasVideo, info.hasAudio, info.imageUrl) {
        buildList {
            if (info.hasVideo) add(MediaType.VIDEO)
            if (info.hasAudio) add(MediaType.AUDIO)
            if (info.imageUrl != null) add(MediaType.IMAGE)
        }
    }
    var selIndex by rememberSaveable { mutableIntStateOf(0) }
    val current = MediaType.entries.getOrNull(selIndex)?.takeIf { it in types } ?: types.firstOrNull()
    val locale = rememberLocale()

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        if (types.size > 1) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                types.forEachIndexed { i, t ->
                    SegmentedButton(
                        selected = t == current,
                        onClick = { selIndex = t.ordinal },
                        shape = SegmentedButtonDefaults.itemShape(index = i, count = types.size),
                        modifier = Modifier.heightIn(min = MinTouch),
                        icon = { Icon(painterResource(typeIcon(t)), contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = {
                            Text(
                                when (t) {
                                    MediaType.VIDEO -> "MP4"
                                    MediaType.AUDIO -> "MP3"
                                    MediaType.IMAGE -> stringResource(R.string.download_image)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
        }

        when (current) {
            MediaType.VIDEO -> {
                if (info.heights.isEmpty()) {
                    FormatRow("MP4", R.drawable.ic_video, { onVideo(null) }, sub = stringResource(R.string.best_quality))
                }
                val shown = remember(info.heights, maxVideo) { info.heights.take(maxVideo) }
                // Engine.targetHeight() reads the bandwidth meter: ask once per card, not per recomposition
                val target = remember(info.pageUrl) { Engine.targetHeight() }
                val legacy = remember { CodecPolicy.isLegacyDevice() }
                val recommended = remember(shown, info.options, target) {
                    RecommendedPicker.pick(
                        shown.map { h -> QualityCandidate(h, info.options.firstOrNull { it.height == h }?.needsConversion == true) },
                        target
                    )
                }
                shown.forEach { h ->
                    val opt = info.options.firstOrNull { it.height == h }
                    // while the full analysis is still running the size is simply not known yet: show nothing instead of a guess
                    val size = if (opt == null && refining) null else sizeText(opt?.sizeBytes, opt?.sizeExact == true)
                    val codec = CodecLabel.of(opt?.vcodec)
                    val needsConv = opt?.needsConversion == true
                    val minutes = if (needsConv) ConvertEstimate.minutes(info.duration, legacy) else 0
                    val cs = MaterialTheme.colorScheme
                    FormatRow(
                        title = Resolution.label(opt?.width ?: 0, h),
                        icon = R.drawable.ic_video,
                        onClick = { onVideo(h) },
                        extra = {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                            ) {
                                if (h == recommended) Pill(
                                    stringResource(R.string.badge_recommended), cs.tertiaryContainer, cs.onTertiaryContainer,
                                    icon = Icons.Filled.Star
                                )
                                if (codec != null) Pill(codec, cs.surfaceContainerHighest, cs.onSurfaceVariant)
                                if (size != null) Pill(size, cs.surfaceContainerHighest, cs.onSurfaceVariant)
                                if (needsConv) Pill(
                                    if (minutes > 0) stringResource(R.string.badge_convert_time, LocalizedFormat.integer(minutes.toLong(), locale))
                                    else stringResource(R.string.badge_convert),
                                    cs.secondaryContainer, cs.onSecondaryContainer,
                                    icon = Icons.Filled.Warning
                                )
                            }
                        }
                    )
                }
                if (info.compatHidden) Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Text(
                        stringResource(R.string.compat_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (refining) {
                    FormatRowsSkeleton(rows = 2)
                    Text(
                        stringResource(R.string.refining_formats),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            MediaType.AUDIO -> FormatRow("MP3", R.drawable.ic_music_note, onAudio, sub = stringResource(R.string.download_audio))
            MediaType.IMAGE -> FormatRow(stringResource(R.string.download_image), R.drawable.ic_image, onImage)
            null -> {}
        }

        if (info.hasVideo || info.hasAudio) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = MinTouch)
                    .toggleable(value = downloadAll, role = Role.Switch, onValueChange = onDownloadAll),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Switch(checked = downloadAll, onCheckedChange = null)
                Spacer(Modifier.width(Spacing.md))
                Text(
                    stringResource(R.string.download_all),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InfoCard(info: MediaInfo, vm: MainViewModel) {
    // YouTube-style video page: the video on top, then title + channel, then the download buttons, then every quality.
    val locale = rememberLocale()
    val cs = MaterialTheme.colorScheme
    val summary = remember(info) { QualitySummaries.of(info) }
    val showPlayer = info.hasVideo && (info.stream != null || vm.refining)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
        // the 16:9 box is always reserved, so the page does not jump when the player replaces the thumbnail
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).mediaEnter()) {
            Crossfade(targetState = showPlayer, animationSpec = LocalMotionPolicy.current.spec(Motion.Fast), label = "media") { player ->
                if (player) InlinePlayer(info, vm.playerGen, vm.playerFailed, { vm.onPlayerError() }, { vm.retryPlayer() })
                else VideoThumb(info.thumbnail, info.duration)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(horizontal = Spacing.xs)) {
            Text(
                info.title,
                style = MaterialTheme.typography.titleLarge.content(),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (!info.uploader.isNullOrBlank()) Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                ChannelAvatar(info.uploader, 32.dp)
                Text(
                    info.uploader,
                    style = MaterialTheme.typography.titleSmall.content(),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (summary != null) {
                val codec = CodecLabel.of(summary.vcodec)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    Pill(
                        stringResource(R.string.badge_best, Resolution.label(summary.width, summary.height)),
                        cs.primaryContainer, cs.onPrimaryContainer
                    )
                    if (codec != null) Pill(codec, cs.surfaceContainerHighest, cs.onSurfaceVariant)
                    if (summary.sizeBytes != null) Pill(sizeText(summary.sizeBytes, summary.sizeExact), cs.surfaceContainerHighest, cs.onSurfaceVariant)
                    if (info.duration > 0) Pill(fmtDuration(info.duration, locale), cs.surfaceContainerHighest, cs.onSurfaceVariant)
                }
            }
        }

        // the download buttons, directly under the video
        if (info.hasVideo || info.hasAudio) Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            if (info.hasVideo) Button(
                onClick = { vm.download(Kind.VIDEO, summary?.height) },
                shape = RoundedCornerShape(Corners.pill),
                modifier = Modifier.weight(1f).heightIn(min = 54.dp)
            ) {
                Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Spacing.sm))
                Text(stringResource(R.string.download_video_best), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (info.hasAudio) FilledTonalButton(
                onClick = { vm.download(Kind.AUDIO) },
                shape = RoundedCornerShape(Corners.pill),
                modifier = Modifier.weight(1f).heightIn(min = 54.dp)
            ) {
                Icon(painterResource(R.drawable.ic_music_note), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Spacing.sm))
                Text("MP3", maxLines = 1)
            }
        }

        SesosCard {
            Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                Text(stringResource(R.string.download_options), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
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
}

/** Round avatar with the first letter of a channel name (the search results carry no channel pictures). */
@Composable
internal fun ChannelAvatar(name: String?, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val initial = remember(name) { name?.trim()?.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "•" }
    Box(
        modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Text(initial, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

// ---------- downloads ----------

/**
 * One row of the download queue. While RUNNING it shows one of two phases with their own icon, label and bar:
 * Downloading (primary colour, ordinary bar) and Converting (secondary colour, thicker bar), so the bar restarting
 * from zero during re-encoding is explained instead of looking like a failure.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadRow(d: DownloadItem, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val policy = LocalMotionPolicy.current
    val smooth by animateFloatAsState(d.progress, policy.spec(350, easing = LinearEasing), label = "bar")
    // canceled (and expired failed) rows fade out over 600 ms before they leave the list
    val fade by animateFloatAsState(
        if (d.removing) 0f else 1f,
        if (policy.reduce) tween(0) else tween(DownloadCenter.FADE_MS.toInt(), easing = LinearEasing),
        label = "fade"
    )
    val cs = MaterialTheme.colorScheme
    val isError = d.status == Status.ERROR
    SesosCard(
        modifier.graphicsLayer { alpha = fade },
        container = if (isError) cs.errorContainer else cs.surfaceContainer,
        border = if (isError) cs.error.copy(alpha = 0.4f) else cs.outlineVariant
    ) {
        Row(Modifier.padding(Spacing.md), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            if (d.thumbnail != null && !isError) Thumb(d.thumbnail, 56.dp, R.drawable.ic_music_note)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    d.title,
                    style = MaterialTheme.typography.titleMedium.content(),
                    color = if (isError) cs.onErrorContainer else Color.Unspecified,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                when (d.status) {
                    Status.RUNNING -> {
                        val converting = d.phase == Phase.CONVERTING
                        val accent = if (converting) cs.secondary else cs.primary
                        val phaseLabel = stringResource(if (converting) R.string.phase_converting else R.string.phase_downloading)
                        val pctText = percentText(d.progress)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Icon(
                                painterResource(if (converting) R.drawable.ic_convert else R.drawable.ic_download),
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                if (!d.started && !converting) stringResource(R.string.download_starting) else phaseLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = accent
                            )
                            if (d.started && !converting && d.attempt > 0) Text(
                                stringResource(R.string.download_retrying, d.attempt),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                        }
                        val barMod = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .semantics {
                                stateDescription = "$phaseLabel $pctText"
                                progressBarRangeInfo = ProgressBarRangeInfo(d.progress.coerceIn(0f, 1f), 0f..1f)
                            }
                        if (d.progress > 0f) LinearProgressIndicator(
                            progress = { smooth },
                            modifier = if (converting) barMod.heightIn(min = 8.dp) else barMod,
                            color = accent,
                            trackColor = if (converting) cs.secondaryContainer else cs.surfaceContainerHighest
                        ) else LinearProgressIndicator(
                            modifier = if (converting) barMod.heightIn(min = 8.dp) else barMod,
                            color = accent,
                            trackColor = if (converting) cs.secondaryContainer else cs.surfaceContainerHighest
                        )
                        if (converting) Text(
                            stringResource(R.string.phase_converting_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                        val eta = if (!converting && d.eta > 0) stringResource(R.string.eta_left, durationText(d.eta.toInt())) else null
                        val sizePart = if (d.sizeBytes > 0L) sizeText(d.sizeBytes, d.sizeExact) else null
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                listOfNotNull(pctText, eta, sizePart).joinToString(" · "),
                                style = MaterialTheme.typography.labelLarge,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                            Row {
                                // pausing keeps the partial file; only offered when the server accepts range requests, never mid-conversion
                                if (!converting && d.resumable && d.kind != Kind.IMAGE) TextButton(onClick = { DownloadService.pause(d.id) }) {
                                    Text(stringResource(R.string.pause))
                                }
                                TextButton(onClick = { DownloadService.cancel(d.id) }) {
                                    Text(stringResource(R.string.cancel), color = cs.error)
                                }
                            }
                        }
                    }
                    Status.DONE -> Row(
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = cs.tertiary)
                        Spacer(Modifier.width(Spacing.sm))
                        Text(stringResource(R.string.download_done), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    }
                    Status.ERROR -> ErrorCard(d)
                    Status.QUEUED, Status.PAUSED -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(
                                if (d.status == Status.PAUSED) R.string.paused else if (d.waitingWifi) R.string.waiting_wifi else R.string.queued
                            ),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                        if (d.status == Status.PAUSED) TextButton(onClick = { DownloadService.resume(d.id) }) { Text(stringResource(R.string.resume)) }
                        TextButton(onClick = { DownloadService.cancel(d.id) }) {
                            Text(stringResource(R.string.cancel), color = cs.error)
                        }
                    }
                    Status.CANCELED -> Text(
                        stringResource(R.string.download_canceled),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant
                    )
                }
                if (d.status == Status.DONE) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { ctx.open(d) }) { Text(stringResource(R.string.open)) }
                    TextButton(onClick = { DownloadCenter.dismissWithUndo(d.id) }) {
                        Text(stringResource(R.string.hide), color = cs.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/**
 * Failure content for a row of the queue: a short human sentence (not the raw engine text), the technical detail in small
 * print, and the two actions people need, visible in the card itself.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ErrorCard(d: DownloadItem, modifier: Modifier = Modifier, showHide: Boolean = true) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val summary = errorSummary(d)
    Column(
        modifier.semantics {
            error(summary)
            liveRegion = LiveRegionMode.Assertive
        },
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = cs.error, modifier = Modifier.size(20.dp))
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = cs.onErrorContainer, modifier = Modifier.weight(1f))
        }
        val detail = d.message.orEmpty()
        if (detail.isNotBlank()) Text(
            detail,
            style = MaterialTheme.typography.bodySmall.content(),
            color = cs.onErrorContainer.copy(alpha = 0.8f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            if (d.url != null) Button(
                onClick = { DownloadService.retry(ctx, d) },
                modifier = Modifier.heightIn(min = MinTouch)
            ) { Text(stringResource(R.string.retry)) }
            OutlinedButton(
                onClick = { ErrorReport.copy(ctx, d.id, d.errorType, d.message, d.url) },
                modifier = Modifier.heightIn(min = MinTouch)
            ) {
                Icon(painterResource(R.drawable.ic_copy), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.sm))
                Text(stringResource(R.string.copy_report))
            }
            if (showHide) TextButton(onClick = { DownloadCenter.dismissWithUndo(d.id) }) { Text(stringResource(R.string.hide)) }
        }
    }
}

/** Short plain-language reason for a failure; the raw engine message is shown separately in small print. */
@Composable
internal fun errorSummary(d: DownloadItem): String {
    val hint = when (d.errorType) {
        ErrorType.NETWORK -> R.string.err_hint_network
        ErrorType.HTTP_403 -> R.string.err_hint_forbidden
        ErrorType.AUTH -> R.string.err_hint_auth
        ErrorType.EXPIRED_URL -> R.string.err_hint_expired
        ErrorType.UNSUPPORTED -> R.string.err_hint_unsupported
        ErrorType.CODEC_UNSUPPORTED -> R.string.err_hint_codec
        ErrorType.CONVERT_FAILED -> R.string.err_hint_convert
        ErrorType.STORAGE -> R.string.err_hint_storage
        ErrorType.SERVICE_START -> R.string.err_hint_service
        ErrorType.STARTUP_TIMEOUT -> R.string.err_hint_timeout
        ErrorType.INTERRUPTED -> R.string.err_hint_interrupted
        else -> R.string.err_hint_unknown
    }
    return stringResource(hint)
}

internal fun Context.openUri(uri: Uri, mime: String?) {
    try { startActivity(FileAccess.viewIntent(this, uri, mime)) } catch (_: Exception) {}
}

internal fun Context.shareUri(uri: Uri, mime: String?) {
    try { startActivity(FileAccess.shareChooser(this, uri, mime)) } catch (_: Exception) {}
}

internal fun Context.open(d: DownloadItem) {
    val uri = d.uri ?: return
    openUri(Uri.parse(uri), d.mime)
}

/** Asks before a large or batch download on mobile data: download now, wait for Wi-Fi, or cancel. */
@Composable
internal fun MobileDataDialog(vm: MainViewModel) {
    val p = vm.pendingMobile ?: return
    AlertDialog(
        onDismissRequest = { vm.dismissMobile() },
        title = { Text(stringResource(R.string.mobile_warn_title)) },
        text = {
            Text(
                when {
                    p.sizeBytes > 0L -> stringResource(R.string.mobile_warn_size, sizeText(p.sizeBytes, p.sizeExact))
                    p.count > 1 -> stringResource(R.string.mobile_warn_batch, p.count)
                    else -> stringResource(R.string.mobile_warn_generic)
                }
            )
        },
        confirmButton = {
            TextButton(onClick = { vm.confirmMobile(1) }) { Text(stringResource(R.string.mobile_download_now)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { vm.confirmMobile(2) }) { Text(stringResource(R.string.mobile_wait_wifi)) }
                TextButton(onClick = { vm.dismissMobile() }) { Text(stringResource(R.string.cancel)) }
            }
        }
    )
}

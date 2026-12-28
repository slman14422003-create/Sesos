package com.sesos.app.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.sesos.app.DownloadCenter
import com.sesos.app.DownloadItem
import com.sesos.app.DownloadService
import com.sesos.app.ErrorReport
import com.sesos.app.Kind
import com.sesos.app.MainActivity
import com.sesos.app.MainViewModel
import com.sesos.app.MediaInfo
import com.sesos.app.Phase
import com.sesos.app.R
import com.sesos.app.Status

@Composable
fun SharePopup(vm: MainViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val items by DownloadCenter.items.collectAsStateWithLifecycle()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val scrimSource = remember { MutableInteractionSource() }
    val sheetSource = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    val dragY = remember { Animatable(0f) }
    var sheetH by remember { mutableStateOf(0) }
    var closing by remember { mutableStateOf(false) }
    fun dismiss() {
        if (closing) return
        closing = true
        scope.launch {
            dragY.animateTo(if (sheetH > 0) sheetH.toFloat() else 2000f, tween(if (animationsOff(ctx)) 0 else 170))
            onClose()
        }
    }
    BackHandler { dismiss() }
    val dragState = rememberDraggableState { d ->
        if (!closing) scope.launch { dragY.snapTo((dragY.value + d).coerceAtLeast(0f)) }
    }
    val scrimAlpha = 0.6f * (1f - (if (sheetH > 0) (dragY.value / sheetH).coerceIn(0f, 1f) else 0f))

    val downloadId = vm.currentDownloadId
    val item = if (downloadId != null) items.firstOrNull { it.id == downloadId } else null
    val info = vm.info
    val err = vm.error

    SesosTheme {
        MobileDataDialog(vm)
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clickable(interactionSource = scrimSource, indication = null) { dismiss() },
            contentAlignment = Alignment.BottomCenter
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically(LocalMotionPolicy.current.spec(Motion.Normal)) { it } + fadeIn(LocalMotionPolicy.current.spec(Motion.Normal))
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { sheetH = it.height }
                        .offset { IntOffset(0, dragY.value.roundToInt()) }
                        .draggable(
                            state = dragState,
                            orientation = Orientation.Vertical,
                            onDragStopped = { v ->
                                if (dragY.value > sheetH * 0.25f || v > 1000f) dismiss()
                                else dragY.animateTo(0f, if (animationsOff(ctx)) tween(0) else spring(dampingRatio = 0.8f, stiffness = 500f))
                            }
                        )
                        .clickable(interactionSource = sheetSource, indication = null) {},
                    shape = RoundedCornerShape(topStart = Corners.pill, topEnd = Corners.pill),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        Modifier.navigationBarsPadding().padding(Spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(Spacing.md)
                    ) {
                        Box(
                            Modifier
                                .align(Alignment.CenterHorizontally)
                                .size(width = 40.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outline)
                                .clearAndSetSemantics { }
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Sesos", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                            CircleButton(onClick = { dismiss() }, size = 36.dp) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.close),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        when {
                            downloadId != null -> ProgressBlock(item, { dismiss() }, { vm.retryCurrent() }) { d -> ctx.open(d) }
                            err != null -> ErrorBlock(err, { dismiss() }) {
                                ctx.startActivity(Intent(ctx, MainActivity::class.java))
                                dismiss()
                            }
                            else -> {
                                Button(
                                    onClick = { vm.quickDownload(vm.url) },
                                    shape = RoundedCornerShape(Corners.pill),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)
                                ) { Text(stringResource(R.string.quick_download)) }
                                if (info != null && !vm.loading) OptionsBlock(info, vm)
                                else Busy(stringResource(R.string.analyzing))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Busy(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        FormatRowsSkeleton(rows = 3)
        Spacer(Modifier.height(Spacing.sm))
    }
}

@Composable
private fun ErrorBlock(message: String, onClose: () -> Unit, onOpenApp: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Corners.md))
            .background(cs.errorContainer)
            .padding(Spacing.md)
            .semantics { error(message); liveRegion = LiveRegionMode.Assertive },
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Text(message, style = MaterialTheme.typography.bodyMedium.content(), color = cs.onErrorContainer)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Button(onClick = onOpenApp, shape = RoundedCornerShape(Corners.pill), modifier = Modifier.heightIn(min = MinTouch)) {
                Text(stringResource(R.string.open_app))
            }
            TextButton(onClick = onClose, modifier = Modifier.heightIn(min = MinTouch)) { Text(stringResource(R.string.close)) }
        }
    }
}

@Composable
private fun OptionsBlock(info: MediaInfo, vm: MainViewModel) {
    fun start(kind: Kind, h: Int? = null) {
        vm.download(kind, h)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            info.thumbnail?.let {
                Box(Modifier.width(120.dp)) { VideoThumb(it, info.duration) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(info.title, style = MaterialTheme.typography.titleMedium.content(), maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (!info.uploader.isNullOrBlank()) Text(
                    info.uploader,
                    style = MaterialTheme.typography.bodySmall.content(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        FormatList(
            info = info,
            refining = vm.refining,
            downloadAll = vm.downloadAll,
            onDownloadAll = { vm.downloadAll = it },
            onVideo = { h -> start(Kind.VIDEO, h) },
            onAudio = { start(Kind.AUDIO) },
            onImage = { start(Kind.IMAGE) },
            maxVideo = 3
        )
    }
}

@Composable
private fun ProgressBlock(item: DownloadItem?, onClose: () -> Unit, onRetry: () -> Unit, onOpen: (DownloadItem) -> Unit) {
    if (item == null) {
        // the item is registered before the service starts, so a missing one means it was canceled and removed
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.download_canceled),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
        }
        return
    }
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(item.title, style = MaterialTheme.typography.titleMedium.content(), maxLines = 2, overflow = TextOverflow.Ellipsis)
        when (item.status) {
            Status.RUNNING -> {
                val converting = item.phase == Phase.CONVERTING
                val accent = if (converting) cs.secondary else cs.primary
                val phaseLabel = stringResource(if (converting) R.string.phase_converting else R.string.phase_downloading)
                val pct = percentText(item.progress)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Icon(
                        painterResource(if (converting) R.drawable.ic_convert else R.drawable.ic_download),
                        contentDescription = null, tint = accent, modifier = Modifier.size(18.dp)
                    )
                    Text(
                        if (!item.started && !converting) stringResource(R.string.download_starting) else phaseLabel,
                        style = MaterialTheme.typography.labelLarge, color = accent,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                    if (item.started && !converting && item.attempt > 0) Text(
                        stringResource(R.string.download_retrying, item.attempt),
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                    )
                }
                val barMod = Modifier.fillMaxWidth().clip(CircleShape).semantics {
                    stateDescription = "$phaseLabel $pct"
                    progressBarRangeInfo = ProgressBarRangeInfo(item.progress.coerceIn(0f, 1f), 0f..1f)
                }.let { if (converting) it.heightIn(min = 8.dp) else it }
                val track = if (converting) cs.secondaryContainer else cs.surfaceContainerHighest
                if (item.progress > 0f) LinearProgressIndicator(progress = { item.progress }, modifier = barMod, color = accent, trackColor = track)
                else LinearProgressIndicator(modifier = barMod, color = accent, trackColor = track)
                if (converting) Text(
                    stringResource(R.string.phase_converting_note),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onClose,
                    shape = RoundedCornerShape(Corners.pill),
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)
                ) { Text(stringResource(R.string.hide_background)) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(pct, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                    TextButton(onClick = { DownloadService.cancel(item.id) }, modifier = Modifier.heightIn(min = MinTouch)) {
                        Text(stringResource(R.string.cancel), color = cs.error)
                    }
                }
            }
            Status.DONE -> Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(24.dp).clip(CircleShape).background(cs.tertiary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = cs.onTertiary, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(Spacing.sm))
                Text(stringResource(R.string.download_done), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { onOpen(item) }, modifier = Modifier.heightIn(min = MinTouch)) { Text(stringResource(R.string.open)) }
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = MinTouch)) {
                    Text(stringResource(R.string.close), color = cs.onSurfaceVariant)
                }
            }
            Status.ERROR -> {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(Corners.md)).background(cs.errorContainer).padding(Spacing.md)) {
                    ErrorCard(item, showHide = false)
                }
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = MinTouch)) { Text(stringResource(R.string.close)) }
            }
            Status.QUEUED, Status.PAUSED -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (item.status == Status.PAUSED) R.string.paused else if (item.waitingWifi) R.string.waiting_wifi else R.string.queued),
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium
                )
                if (item.status == Status.PAUSED) TextButton(onClick = { DownloadService.resume(item.id) }, modifier = Modifier.heightIn(min = MinTouch)) { Text(stringResource(R.string.resume)) }
                TextButton(onClick = { DownloadService.cancel(item.id) }, modifier = Modifier.heightIn(min = MinTouch)) { Text(stringResource(R.string.cancel)) }
            }
            Status.CANCELED -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.download_canceled),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant
                )
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = MinTouch)) { Text(stringResource(R.string.close)) }
            }
        }
    }
}

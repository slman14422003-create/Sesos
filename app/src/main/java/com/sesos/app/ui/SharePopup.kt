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
import androidx.compose.ui.res.stringResource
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
            dragY.animateTo(if (sheetH > 0) sheetH.toFloat() else 2000f, tween(170))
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
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clickable(interactionSource = scrimSource, indication = null) { dismiss() },
            contentAlignment = Alignment.BottomCenter
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically(tween(Motion.Normal)) { it } + fadeIn(tween(Motion.Normal))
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
                                else dragY.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f))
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
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Sesos", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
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
                            info != null && !vm.loading -> OptionsBlock(info, vm)
                            else -> Busy(stringResource(R.string.analyzing))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Busy(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LinearProgressIndicator(
            Modifier.fillMaxWidth().clip(CircleShape),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
        Spacer(Modifier.height(Spacing.sm))
    }
}

@Composable
private fun ErrorBlock(message: String, onClose: () -> Unit, onOpenApp: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Button(onClick = onOpenApp, shape = RoundedCornerShape(Corners.pill)) {
                Text(stringResource(R.string.open_app))
            }
            TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
        }
    }
}

@Composable
private fun OptionsBlock(info: MediaInfo, vm: MainViewModel) {
    MobileDataDialog(vm)
    fun start(kind: Kind, h: Int? = null) {
        vm.download(kind, h)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            info.thumbnail?.let {
                Box(Modifier.width(120.dp)) { VideoThumb(it, info.duration) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(info.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (!info.uploader.isNullOrBlank()) Text(
                    info.uploader,
                    style = MaterialTheme.typography.bodySmall,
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
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        when (item.status) {
            Status.RUNNING -> {
                if (!item.started) Text(
                    stringResource(R.string.download_starting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                ) else if (item.attempt > 0) Text(
                    stringResource(R.string.download_retrying, item.attempt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (item.progress > 0f) LinearProgressIndicator(
                    progress = { item.progress },
                    modifier = Modifier.fillMaxWidth().clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                ) else LinearProgressIndicator(
                    Modifier.fillMaxWidth().clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${(item.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { DownloadService.cancel(item.id) }) {
                        Text(stringResource(R.string.cancel), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            Status.DONE -> Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.tertiary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(Spacing.sm))
                Text(stringResource(R.string.download_done), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { onOpen(item) }) { Text(stringResource(R.string.open)) }
                TextButton(onClick = onClose) {
                    Text(stringResource(R.string.close), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Status.ERROR -> {
                Text(
                    errorText(item),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    if (item.url != null) Button(onClick = onRetry, shape = RoundedCornerShape(Corners.pill)) {
                        Text(stringResource(R.string.retry))
                    }
                    TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
                }
                val ctx = LocalContext.current
                TextButton(onClick = { ErrorReport.copy(ctx, item.id, item.errorType, item.message, item.url) }) {
                    Text(stringResource(R.string.copy_report))
                }
            }
            Status.QUEUED, Status.PAUSED -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (item.status == Status.PAUSED) R.string.paused else if (item.waitingWifi) R.string.waiting_wifi else R.string.queued),
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium
                )
                if (item.status == Status.PAUSED) TextButton(onClick = { DownloadService.resume(item.id) }) { Text(stringResource(R.string.resume)) }
                TextButton(onClick = { DownloadService.cancel(item.id) }) { Text(stringResource(R.string.cancel)) }
            }
            Status.CANCELED -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.download_canceled),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
            }
        }
    }
}

package com.sesos.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.matchParentSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sesos.app.DownloadCenter
import com.sesos.app.DownloadItem
import com.sesos.app.DownloadService
import com.sesos.app.Kind
import com.sesos.app.MainActivity
import com.sesos.app.MainViewModel
import com.sesos.app.MediaInfo
import com.sesos.app.Phase
import com.sesos.app.R
import com.sesos.app.Status
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------------------------
// Share sheet: the popup that opens when the user shares a link from any app.
//
// One story, four states, one button that morphs between them:
//   ANALYZING -> READY -> RUNNING -> DONE            (FAILED can come from any state)
//   pill "Quick download" -> ring in a circle -> pill "Open file" with a one-shot burst.
//
// Smoothness rules used here:
//   * per-frame values (drag offset, entrance, scrim, shake) live in Animatable / MutableFloatState
//     and are read only in the layout or draw phase, so moving the sheet never recomposes it;
//   * the drag handler updates state synchronously (no coroutine per touch delta);
//   * only the top section is draggable, so the quality list can scroll without fighting the gesture;
//   * every animation goes through LocalMotionPolicy, so reduce-motion and Performance mode both work.
// ---------------------------------------------------------------------------------------------

private enum class Stage { ANALYZING, READY, RUNNING, DONE, FAILED }

private enum class CtaMode { IDLE, BUSY, DONE }

private const val SCRIM_MAX = 0.55f
private val BusyWidth = 56.dp
private val SheetRadius = Corners.pill

/** Spring for physical motion; a plain 0 ms tween when motion is reduced. */
private fun <T> motionSpring(policy: MotionPolicy, stiffness: Float = Spring.StiffnessMediumLow): FiniteAnimationSpec<T> =
    if (policy.reduce) tween<T>(durationMillis = 0)
    else spring<T>(dampingRatio = 0.86f, stiffness = stiffness)

/** Moves a float state to [target] with [spec], starting at [velocity] (px/s), writing every frame. */
private suspend fun glide(state: MutableFloatState, target: Float, velocity: Float, spec: AnimationSpec<Float>) {
    animate(
        initialValue = state.floatValue,
        targetValue = target,
        initialVelocity = velocity,
        animationSpec = spec
    ) { value, _ -> state.floatValue = value }
}

/** Picks a site icon from the shared link's host (the share intent does not tell us the sending app). */
private fun siteIconRes(host: String?): Int {
    val h = host.orEmpty()
    return when {
        "instagram" in h -> R.drawable.ic_site_camera
        "facebook" in h || "fb." in h || "tiktok" in h || "twitter" in h || "x.com" in h -> R.drawable.ic_site_social
        else -> R.drawable.ic_site_video
    }
}

@Composable
fun SharePopup(vm: MainViewModel, onClose: () -> Unit) {
    SesosTheme { SharePopupContent(vm, onClose) }
}

@Composable
private fun SharePopupContent(vm: MainViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val policy = LocalMotionPolicy.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val items by DownloadCenter.items.collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    val scrimSource = remember { MutableInteractionSource() }
    val sheetSource = remember { MutableInteractionSource() }

    val enter = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    val drag = remember { mutableFloatStateOf(0f) }
    var sheetH by remember { mutableIntStateOf(0) }
    var closing by remember { mutableStateOf(false) }

    val maxSheet = LocalConfiguration.current.screenHeightDp.dp * 0.9f
    val sizeMod = if (policy.reduce) Modifier else Modifier.animateContentSize(policy.spec<IntSize>(Motion.Normal))

    val downloadId = vm.currentDownloadId
    val item = downloadId?.let { id -> items.firstOrNull { it.id == id } }
    val info = vm.info
    val err = vm.error
    val stage = when {
        downloadId != null && item == null -> Stage.FAILED // canceled and already removed
        item?.status == Status.DONE -> Stage.DONE
        item?.status == Status.ERROR || item?.status == Status.CANCELED -> Stage.FAILED
        item != null -> Stage.RUNNING
        err != null -> Stage.FAILED
        info != null && !vm.loading -> Stage.READY
        else -> Stage.ANALYZING
    }
    val host = remember(vm.url) {
        runCatching { Uri.parse(vm.url).host }.getOrNull()?.removePrefix("www.")
    }

    fun dismiss() {
        if (closing) return
        closing = true
        scope.launch {
            glide(drag, sheetH.toFloat().coerceAtLeast(1f), 0f, tween(policy.ms(Motion.Fast)))
            onClose()
        }
    }

    BackHandler { dismiss() }

    // entrance: the sheet rises on a soft spring while the scrim fades in
    LaunchedEffect(Unit) { enter.animateTo(1f, motionSpring<Float>(policy)) }

    // failure: a short horizontal shake so the eye lands on the error
    LaunchedEffect(stage) {
        if (stage == Stage.FAILED && !policy.reduce) {
            shake.animateTo(
                0f,
                keyframes<Float> {
                    durationMillis = 420
                    0f at 0
                    -12f at 70
                    10f at 150
                    -7f at 230
                    4f at 320
                    0f at 420
                }
            )
        }
    }

    val dragState = rememberDraggableState { delta ->
        if (!closing) {
            drag.floatValue = (drag.floatValue + delta).coerceAtLeast(0f)
        }
    }

    MobileDataDialog(vm)

    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                val h = sheetH.toFloat().coerceAtLeast(1f)
                val openness = 1f - (drag.floatValue / h).coerceIn(0f, 1f)
                drawRect(Color.Black, alpha = SCRIM_MAX * enter.value * openness)
            }
            .clickable(interactionSource = scrimSource, indication = null) { dismiss() },
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheet)
                .onSizeChanged { sheetH = it.height }
                .offset {
                    val y = if (sheetH == 0) 100_000f
                    else (1f - enter.value) * sheetH + drag.floatValue
                    IntOffset(0, y.roundToInt())
                }
                .clickable(interactionSource = sheetSource, indication = null) { },
            shape = RoundedCornerShape(topStart = SheetRadius, topEnd = SheetRadius),
            color = cs.surfaceContainerLow,
            border = BorderStroke(1.dp, cs.outlineVariant)
        ) {
            Column(
                Modifier
                    .navigationBarsPadding()
                    .then(sizeMod)
                    .padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                // Top section: the only drag target, so the scrolling body below never fights the sheet.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .staggerIn(0)
                        .draggable(
                            state = dragState,
                            orientation = Orientation.Vertical,
                            onDragStopped = { velocity ->
                                val h = sheetH.toFloat().coerceAtLeast(1f)
                                if (drag.floatValue > h * 0.25f || velocity > 1500f) {
                                    if (!closing) {
                                        closing = true
                                        glide(drag, h, velocity, tween(policy.ms(Motion.Fast)))
                                        onClose()
                                    }
                                } else {
                                    glide(drag, 0f, velocity, motionSpring<Float>(policy, Spring.StiffnessMedium))
                                }
                            }
                        )
                        .padding(top = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(width = 40.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(cs.outline)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                    ) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(cs.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painterResource(siteIconRes(host)),
                                contentDescription = null,
                                tint = cs.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Sesos",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { heading() }
                            )
                            if (host != null) Text(
                                host,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        CircleButton(onClick = { dismiss() }, size = 36.dp) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.close),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // The preview stays on screen through every state; it dims while the file is being saved.
                PreviewCard(
                    thumb = info?.thumbnail,
                    duration = info?.duration ?: 0,
                    title = info?.title,
                    uploader = info?.uploader,
                    dimmed = stage == Stage.RUNNING || stage == Stage.DONE,
                    modifier = Modifier.staggerIn(1)
                )

                // The one button that morphs: pill -> ring in a circle -> pill with a check.
                MorphButton(
                    mode = when (stage) {
                        Stage.RUNNING -> CtaMode.BUSY
                        Stage.DONE -> CtaMode.DONE
                        else -> CtaMode.IDLE
                    },
                    enabled = stage != Stage.ANALYZING,
                    progress = item?.progress ?: 0f,
                    idleLabel = stringResource(if (stage == Stage.FAILED) R.string.retry else R.string.quick_download),
                    doneLabel = stringResource(R.string.share_open_file),
                    busyLabel = stringResource(R.string.a11y_download_progress),
                    onClick = {
                        when (stage) {
                            Stage.READY -> vm.quickDownload(vm.url)
                            Stage.RUNNING -> dismiss()
                            Stage.DONE -> item?.let { ctx.open(it) }
                            Stage.FAILED ->
                                if (item?.status == Status.ERROR) vm.retryCurrent() else vm.quickDownload(vm.url)
                            Stage.ANALYZING -> Unit
                        }
                    },
                    modifier = Modifier.staggerIn(2)
                )

                // Details for the current state. Only this part scrolls, so long quality lists stay usable.
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(scroll)
                        .padding(bottom = Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md)
                ) {
                    AnimatedContent(
                        targetState = stage,
                        transitionSpec = {
                            (fadeIn(tween(policy.ms(Motion.Fast), delayMillis = policy.ms(60))) +
                                slideInVertically { it / 8 }) togetherWith
                                fadeOut(tween(policy.ms(90)))
                        },
                        label = "stageBody"
                    ) { s ->
                        when (s) {
                            Stage.ANALYZING -> AnalyzingBody()
                            Stage.READY -> info?.let { ReadyBody(it, vm) }
                            Stage.RUNNING -> item?.let { RunningBody(it, onHide = { dismiss() }) }
                            Stage.DONE -> DoneBody(onClose = { dismiss() })
                            Stage.FAILED -> FailedBody(
                                item = item,
                                err = err,
                                shake = shake,
                                onClose = { dismiss() },
                                onOpenApp = {
                                    ctx.startActivity(Intent(ctx, MainActivity::class.java))
                                    dismiss()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Pieces
// ---------------------------------------------------------------------------------------------

@Composable
private fun PreviewCard(
    thumb: String?,
    duration: Int,
    title: String?,
    uploader: String?,
    dimmed: Boolean,
    modifier: Modifier = Modifier
) {
    val policy = LocalMotionPolicy.current
    val dim by animateFloatAsState(
        targetValue = if (dimmed) 1f else 0f,
        animationSpec = tween(policy.ms(Motion.Normal)),
        label = "thumbDim"
    )
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Box(
            Modifier.graphicsLayer {
                // read in the layer block (draw phase): the thumbnail eases down without recomposing
                val s = 1f - 0.03f * dim
                scaleX = s
                scaleY = s
            }
        ) {
            VideoThumb(thumb, duration, Modifier.mediaEnter())
            Box(
                Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(Corners.md))
                    .drawBehind { drawRect(Color.Black, alpha = 0.5f * dim) }
            )
        }
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium.content(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            SkeletonBox(Modifier.fillMaxWidth(0.8f).height(18.dp))
        }
        if (!uploader.isNullOrBlank()) {
            Text(
                uploader,
                style = MaterialTheme.typography.bodySmall.content(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * The main action. Width morphs between full width (pill) and [BusyWidth] (circle), the colour
 * eases between states, the label cross-fades, and finishing fires one ring burst plus a haptic tick.
 */
@Composable
private fun MorphButton(
    mode: CtaMode,
    enabled: Boolean,
    progress: Float,
    idleLabel: String,
    doneLabel: String,
    busyLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val policy = LocalMotionPolicy.current
    val haptic = LocalHapticFeedback.current
    // 1 = resting; runs 0 -> 1 once when the download finishes
    val burst = remember { Animatable(1f) }
    LaunchedEffect(mode) {
        if (mode == CtaMode.DONE) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (policy.decorative) {
                burst.snapTo(0f)
                burst.animateTo(1f, tween(policy.ms(650), easing = LinearOutSlowInEasing))
            }
        }
    }
    val ringColor = cs.tertiary

    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val fullWidth = maxWidth
        val width by animateDpAsState(
            targetValue = if (mode == CtaMode.BUSY) BusyWidth else fullWidth,
            animationSpec = motionSpring<Dp>(policy),
            label = "ctaWidth"
        )
        val container by animateColorAsState(
            targetValue = when (mode) {
                CtaMode.IDLE -> cs.primary
                CtaMode.BUSY -> cs.surfaceContainerHighest
                CtaMode.DONE -> cs.tertiary
            },
            animationSpec = tween(policy.ms(Motion.Fast)),
            label = "ctaColor"
        )
        val contentColor by animateColorAsState(
            targetValue = if (mode == CtaMode.DONE) cs.onTertiary else cs.onPrimary,
            animationSpec = tween(policy.ms(Motion.Fast)),
            label = "ctaText"
        )
        val opacity by animateFloatAsState(
            targetValue = if (enabled) 1f else 0.5f,
            animationSpec = tween(policy.ms(Motion.Fast)),
            label = "ctaOpacity"
        )

        Box(
            Modifier
                .width(width)
                .height(56.dp)
                .drawBehind {
                    // drawn before clip, so the ring can spread past the button edge
                    val p = burst.value
                    if (p < 1f) {
                        drawCircle(
                            color = ringColor.copy(alpha = 0.45f * (1f - p)),
                            radius = size.height / 2f * (1f + 0.9f * p)
                        )
                    }
                }
                .graphicsLayer { alpha = opacity }
                .clip(RoundedCornerShape(percent = 50))
                .background(container)
                .bounceClick(Role.Button, idleLabel, enabled) { onClick() },
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = mode,
                transitionSpec = {
                    fadeIn(tween(policy.ms(160), delayMillis = policy.ms(60))) togetherWith
                        fadeOut(tween(policy.ms(100)))
                },
                label = "ctaSwap"
            ) { m ->
                when (m) {
                    CtaMode.IDLE -> Text(
                        idleLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = Spacing.lg)
                    )
                    CtaMode.BUSY -> {
                        val ring by animateFloatAsState(
                            targetValue = progress.coerceIn(0f, 1f),
                            animationSpec = policy.spec<Float>(300, easing = LinearEasing),
                            label = "ring"
                        )
                        Box(
                            Modifier.semantics { contentDescription = busyLabel },
                            contentAlignment = Alignment.Center
                        ) {
                            if (progress > 0f) {
                                CircularProgressIndicator(
                                    progress = { ring },
                                    modifier = Modifier.size(26.dp),
                                    color = cs.primary,
                                    strokeWidth = 3.dp
                                )
                            } else {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(26.dp),
                                    color = cs.primary,
                                    strokeWidth = 3.dp
                                )
                            }
                        }
                    }
                    CtaMode.DONE -> Row(
                        Modifier.padding(horizontal = Spacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            doneLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalyzingBody() {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Text(
            stringResource(R.string.analyzing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        FormatRowsSkeleton(rows = 3)
    }
}

@Composable
private fun ReadyBody(info: MediaInfo, vm: MainViewModel) {
    val policy = LocalMotionPolicy.current
    val cs = MaterialTheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            stringResource(R.string.share_ready_hint),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant
        )
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = MinTouch)) {
            Text(
                stringResource(if (expanded) R.string.share_fewer_options else R.string.share_more_options),
                style = MaterialTheme.typography.labelLarge
            )
            Spacer(Modifier.width(Spacing.xs))
            Icon(
                painterResource(if (expanded) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down),
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = motionSpring<IntSize>(policy)) +
                fadeIn(tween(policy.ms(Motion.Fast))),
            exit = shrinkVertically(animationSpec = motionSpring<IntSize>(policy)) +
                fadeOut(tween(policy.ms(Motion.Fast)))
        ) {
            FormatList(
                info = info,
                refining = vm.refining,
                downloadAll = vm.downloadAll,
                onDownloadAll = { vm.downloadAll = it },
                onVideo = { h -> vm.download(Kind.VIDEO, h) },
                onAudio = { vm.download(Kind.AUDIO) },
                onImage = { vm.download(Kind.IMAGE) },
                maxVideo = 3
            )
        }
    }
}

@Composable
private fun RunningBody(item: DownloadItem, onHide: () -> Unit) {
    if (item.status == Status.QUEUED || item.status == Status.PAUSED) {
        WaitingRow(item)
        return
    }
    val cs = MaterialTheme.colorScheme
    val policy = LocalMotionPolicy.current
    val converting = item.phase == Phase.CONVERTING
    val starting = !item.started && !converting
    val accent = if (converting) cs.secondary else cs.primary
    val track = if (converting) cs.secondaryContainer else cs.surfaceContainerHighest
    val phaseLabel = stringResource(if (converting) R.string.phase_converting else R.string.phase_downloading)
    val pct = percentText(item.progress)
    // the bar eases toward each new value instead of jumping in 1% steps
    val smooth by animateFloatAsState(
        targetValue = item.progress.coerceIn(0f, 1f),
        animationSpec = policy.spec<Float>(350, easing = LinearEasing),
        label = "barProgress"
    )
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (starting) stringResource(R.string.download_starting) else phaseLabel,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelLarge,
                color = accent
            )
            Text(pct, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        }
        val barMod = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(CircleShape)
            .semantics { stateDescription = "$phaseLabel $pct" }
        if (starting || item.progress <= 0f) {
            LinearProgressIndicator(modifier = barMod, color = accent, trackColor = track)
        } else {
            LinearProgressIndicator(progress = { smooth }, modifier = barMod, color = accent, trackColor = track)
        }
        if (converting) {
            Text(
                stringResource(R.string.phase_converting_note),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant
            )
        } else if (item.attempt > 0) {
            Text(
                stringResource(R.string.download_retrying, item.attempt),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onHide,
                shape = RoundedCornerShape(Corners.pill),
                modifier = Modifier.weight(1f).heightIn(min = MinTouch)
            ) {
                Text(stringResource(R.string.hide_background), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { DownloadService.cancel(item.id) }, modifier = Modifier.heightIn(min = MinTouch)) {
                Text(stringResource(R.string.cancel), color = cs.error)
            }
        }
    }
}

@Composable
private fun WaitingRow(item: DownloadItem) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(
                when {
                    item.status == Status.PAUSED -> R.string.paused
                    item.waitingWifi -> R.string.waiting_wifi
                    else -> R.string.queued
                }
            ),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium
        )
        if (item.status == Status.PAUSED) {
            TextButton(onClick = { DownloadService.resume(item.id) }, modifier = Modifier.heightIn(min = MinTouch)) {
                Text(stringResource(R.string.resume))
            }
        }
        TextButton(onClick = { DownloadService.cancel(item.id) }, modifier = Modifier.heightIn(min = MinTouch)) {
            Text(stringResource(R.string.cancel), color = cs.error)
        }
    }
}

@Composable
private fun DoneBody(onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(R.string.share_saved_in),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = onClose, modifier = Modifier.heightIn(min = MinTouch)) {
            Text(stringResource(R.string.close))
        }
    }
}

@Composable
private fun FailedBody(
    item: DownloadItem?,
    err: String?,
    shake: Animatable<Float, AnimationVector1D>,
    onClose: () -> Unit,
    onOpenApp: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val failed = item?.status == Status.ERROR || (item == null && err != null)
    Column(
        Modifier.fillMaxWidth().graphicsLayer { translationX = shake.value },
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        if (failed) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Corners.md))
                    .background(cs.errorContainer)
                    .padding(Spacing.md)
                    .semantics { liveRegion = LiveRegionMode.Assertive },
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                if (item != null) {
                    ErrorCard(item, showHide = false)
                } else {
                    Text(
                        err.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onErrorContainer
                    )
                }
            }
        } else {
            Text(
                stringResource(R.string.download_canceled),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            TextButton(onClick = onOpenApp, modifier = Modifier.heightIn(min = MinTouch)) {
                Text(stringResource(R.string.open_app))
            }
            TextButton(onClick = onClose, modifier = Modifier.heightIn(min = MinTouch)) {
                Text(stringResource(R.string.close))
            }
        }
    }
}

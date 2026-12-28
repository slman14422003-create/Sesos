package com.sesos.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sesos.app.R

/** Pulse 0.35..0.8. Static (no running animation at all) under reduce-motion or Performance mode. */
@Composable
private fun rememberPulse(): State<Float> {
    val policy = LocalMotionPolicy.current
    if (!policy.decorative) return remember { mutableFloatStateOf(0.6f) }
    val transition = rememberInfiniteTransition(label = "skeleton")
    return transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "skeletonAlpha"
    )
}

/** One grey bar/box. The pulse is applied by the parent in the draw phase. */
@Composable
internal fun SkeletonBox(modifier: Modifier = Modifier, radius: Dp = Corners.md) {
    Box(modifier.clip(RoundedCornerShape(radius)).background(MaterialTheme.colorScheme.surfaceContainerHighest))
}

/** Wraps skeleton content: pulses it and announces a single "Loading" to screen readers instead of reading every box. */
@Composable
private fun SkeletonScope(modifier: Modifier, content: @Composable () -> Unit) {
    val pulse by rememberPulse()
    val label = stringResource(R.string.a11y_loading)
    Column(
        modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = pulse }
            .clearAndSetSemantics { contentDescription = label },
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) { content() }
}

/** Placeholder rows shown while search results load. */
@Composable
internal fun SearchSkeleton(rows: Int = 4, modifier: Modifier = Modifier) {
    SkeletonScope(modifier) {
        // same shape as a result card: 16:9 thumbnail, then avatar + two text bars
        repeat(rows) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                SkeletonBox(Modifier.fillMaxWidth().aspectRatio(16f / 9f), Corners.md)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    SkeletonBox(Modifier.size(40.dp), 20.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        SkeletonBox(Modifier.fillMaxWidth().height(14.dp))
                        SkeletonBox(Modifier.fillMaxWidth(0.55f).height(12.dp))
                    }
                }
            }
        }
    }
}

/** Stands in for the result card (16:9 media + title + badges) while a link is being analysed. */
@Composable
internal fun InfoCardSkeleton(modifier: Modifier = Modifier) {
    SkeletonScope(modifier) {
        SkeletonBox(Modifier.fillMaxWidth().aspectRatio(16f / 9f), Corners.lg)
        SkeletonBox(Modifier.fillMaxWidth(0.85f).height(18.dp))
        SkeletonBox(Modifier.fillMaxWidth(0.5f).height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            SkeletonBox(Modifier.size(width = 84.dp, height = 28.dp), Corners.pill)
            SkeletonBox(Modifier.size(width = 72.dp, height = 28.dp), Corners.pill)
        }
    }
}

/** Placeholder quality rows for the options list while the exact sizes are still being fetched. */
@Composable
internal fun FormatRowsSkeleton(rows: Int = 3, modifier: Modifier = Modifier) {
    SkeletonScope(modifier) {
        repeat(rows) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                SkeletonBox(Modifier.size(40.dp), Corners.sm)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    SkeletonBox(Modifier.fillMaxWidth(0.6f).height(14.dp))
                    SkeletonBox(Modifier.fillMaxWidth(0.35f).height(12.dp))
                }
            }
        }
    }
}

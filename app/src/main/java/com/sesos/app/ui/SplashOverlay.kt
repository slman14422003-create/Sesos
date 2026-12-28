package com.sesos.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sesos.app.R
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Continues the system splash seamlessly: pure black background and the same icon on the same 288dp canvas
 * (res/drawable-nodpi/splash_icon.png, also used by the system splash). The icon takes a soft spring "pop",
 * the name "Sesos" rises in underneath, then the whole thing eases out while the app fades in.
 * The icon stays exactly at the screen centre so the hand-over from the system splash does not jump.
 */
@Composable
fun SplashOverlay(onRevealStart: () -> Unit, onDone: () -> Unit) {
    val iconScale = remember { Animatable(0.94f) }
    val textAlpha = remember { Animatable(0f) }
    val textRise = remember { Animatable(1f) }   // 1 = lowered, 0 = in place
    val exit = remember { Animatable(0f) }

    val reduce = LocalMotionPolicy.current.reduce
    LaunchedEffect(Unit) {
        if (reduce) {
            // reduced motion: no splash animation at all, the app is simply shown
            onRevealStart()
            onDone()
            return@LaunchedEffect
        }
        coroutineScope {
            launch {
                iconScale.animateTo(1.05f, tween(220, easing = FastOutSlowInEasing))
                iconScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
            }
            launch {
                delay(170)
                launch { textRise.animateTo(0f, tween(420, easing = FastOutSlowInEasing)) }
                textAlpha.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
            }
        }
        delay(420)
        onRevealStart()
        exit.animateTo(1f, tween(400, easing = FastOutSlowInEasing))
        onDone()
    }

    Box(
        Modifier
            .fillMaxSize()
            .clearAndSetSemantics { }
            .alpha(1f - exit.value)
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val z = 1f + exit.value * 0.08f
                    scaleX = z
                    scaleY = z
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                painterResource(R.drawable.splash_icon),
                contentDescription = null,
                modifier = Modifier
                    .size(288.dp)
                    .graphicsLayer {
                        scaleX = iconScale.value
                        scaleY = iconScale.value
                    }
            )
            Text(
                "Sesos",
                color = Color.White,
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                modifier = Modifier
                    .offset(y = 118.dp + (textRise.value * 14f).dp)
                    .alpha(textAlpha.value)
            )
        }
    }
}

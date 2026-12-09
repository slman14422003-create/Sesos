package com.sesos.app.ui

import android.content.Context
import android.database.ContentObserver
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import com.sesos.app.AppSettings
import com.sesos.app.ColorMode
import com.sesos.app.DarkStyle

/*
 * Colour roles (see Palette.kt for the numbers and the contrast checks):
 *  primary    = the main action and the "downloading" state
 *  secondary  = conversion / attention that is not an error: the "Converting" phase and "may need conversion" hints
 *  tertiary   = success (finished downloads, "Recommended")
 *  error      = failures only
 */

@Volatile private var appFontFamilyCache: FontFamily? = null

private val fontFiles = listOf(
    "sesos_sans_regular" to FontWeight.Normal,
    "sesos_sans_medium" to FontWeight.Medium,
    "sesos_sans_bold" to FontWeight.Bold
)

/**
 * Looks for res/font/sesos_sans_regular|medium|bold (.ttf or .otf; an Arabic-capable OFL family such as Cairo or IBM Plex Sans
 * Arabic). The files are found by name so the app builds and runs without them; any file that is missing or cannot be
 * loaded is skipped, and with none usable the system font is used.
 */
fun loadAppFontFamily(ctx: Context): FontFamily {
    appFontFamilyCache?.let { return it }
    val fonts = ArrayList<Font>()
    try {
        for ((name, weight) in fontFiles) {
            val id = ctx.resources.getIdentifier(name, "font", ctx.packageName)
            if (id == 0) continue
            val ok = try { ResourcesCompat.getFont(ctx, id) is Typeface } catch (_: Throwable) { false }
            if (ok) fonts += Font(id, weight)
        }
    } catch (_: Throwable) {
        fonts.clear()
    }
    val family = if (fonts.isEmpty()) FontFamily.Default else FontFamily(fonts)
    appFontFamilyCache = family
    return family
}

private fun appTypography(f: FontFamily) = Typography(
    displaySmall = TextStyle(fontFamily = f, fontSize = 28.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontFamily = f, fontSize = 24.sp, lineHeight = 34.sp, fontWeight = FontWeight.Normal),
    titleLarge = TextStyle(fontFamily = f, fontSize = 20.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontFamily = f, fontSize = 16.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontFamily = f, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontFamily = f, fontSize = 16.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontFamily = f, fontSize = 14.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontFamily = f, fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = f, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontFamily = f, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontFamily = f, fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

/** Titles and uploader names mix Arabic and Latin: let the text itself decide the base direction so punctuation and numbers stay put. */
fun TextStyle.content(): TextStyle = copy(textDirection = TextDirection.Content)

private fun ColorScheme.trueBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF080808),
    surfaceContainer = Color(0xFF101010),
    surfaceContainerHigh = Color(0xFF181818),
    surfaceContainerHighest = Color(0xFF242424)
)

/** True when the device can use wallpaper colours (Android 12+); the Settings option is hidden otherwise. */
val deviceColorsSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

private fun resolveScheme(ctx: Context, dark: Boolean, mode: ColorMode, style: DarkStyle): ColorScheme {
    if (mode == ColorMode.DEVICE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val base = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        // "Dark gray" keeps the wallpaper-tinted surfaces; "True black" flattens them to the OLED ladder
        return if (dark && style == DarkStyle.TRUE_BLACK) base.trueBlack() else base
    }
    return when {
        !dark -> SesosPalette.Light.toLight()
        style == DarkStyle.DARK_GRAY -> SesosPalette.DarkGray.toDark()
        else -> SesosPalette.TrueBlack.toDark()
    }
}

object Motion {
    const val Fast = 180
    const val Normal = 280
    const val Slow = 520
}

/**
 * One place that decides how much animation runs.
 *  - [reduce]: the system "remove animations" setting (ANIMATOR_DURATION_SCALE == 0): every animation is instant.
 *  - [lite]: Performance mode: durations are capped at Motion.Fast and decorative effects (stagger, zoom, parallax, shadows) are off.
 */
@Immutable
class MotionPolicy(val reduce: Boolean, val lite: Boolean) {
    fun ms(base: Int): Int = if (reduce) 0 else if (lite) minOf(base, Motion.Fast) else base

    /** Decorative motion (stagger, scale reveals, bounce) only runs when neither switch is on. */
    val decorative: Boolean get() = !reduce && !lite

    fun <T> spec(base: Int = Motion.Normal, delay: Int = 0, easing: Easing = FastOutSlowInEasing): FiniteAnimationSpec<T> =
        tween(durationMillis = ms(base), delayMillis = if (reduce) 0 else delay, easing = easing)
}

val LocalMotionPolicy = staticCompositionLocalOf { MotionPolicy(reduce = false, lite = false) }

internal fun animationsOff(ctx: Context): Boolean = try {
    Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
} catch (_: Throwable) {
    false
}

/** Follows "Remove animations" / animator scale 0 live, not just at launch. */
@Composable
internal fun rememberReduceMotion(): Boolean {
    val ctx = LocalContext.current
    var off by remember { mutableStateOf(animationsOff(ctx)) }
    DisposableEffect(ctx) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                off = animationsOff(ctx)
            }
        }
        try {
            ctx.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        } catch (_: Throwable) {
        }
        off = animationsOff(ctx)
        onDispose {
            try { ctx.contentResolver.unregisterContentObserver(observer) } catch (_: Throwable) {}
        }
    }
    return off
}

@Composable
fun SesosTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colorMode by AppSettings.colorMode.collectAsState()
    val darkStyle by AppSettings.darkStyle.collectAsState()
    val perf by AppSettings.performanceMode.collectAsState()
    val reduce = rememberReduceMotion()
    val scheme = remember(dark, colorMode, darkStyle) { resolveScheme(ctx, dark, colorMode, darkStyle) }
    val typography = remember(ctx) { appTypography(loadAppFontFamily(ctx)) }
    val policy = remember(reduce, perf) { MotionPolicy(reduce, perf) }
    MaterialTheme(colorScheme = scheme, typography = typography, shapes = AppShapes) {
        // Text outside a Surface used the default BLACK content colour -> invisible on the black
        // dark background (titles, "Browse", recent searches). Always provide the theme's colour.
        CompositionLocalProvider(
            LocalContentColor provides scheme.onBackground,
            LocalMotionPolicy provides policy,
            content = content
        )
    }
}

object Spacing {
    val xxs = 4.dp
    val xs = 6.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
}

object Corners {
    val sm = 12.dp
    val md = 16.dp
    val lg = 20.dp
    val card = 24.dp
    val pill = 28.dp
}

/** Smallest touch target (dp) the app promises for anything tappable. */
val MinTouch = 48.dp

fun Modifier.bounceClick(onClick: () -> Unit): Modifier = bounceClick(Role.Button, null, true, onClick)

/**
 * Press-scale click with accessibility semantics. The bounce is skipped under reduce-motion and Performance mode.
 * Callers inside a larger clickable container should not add their own role.
 */
fun Modifier.bounceClick(role: Role?, onClickLabel: String?, enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val policy = LocalMotionPolicy.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val animate = policy.decorative
    val s = animateFloatAsState(
        targetValue = if (pressed && animate) 0.92f else 1f,
        animationSpec = if (animate) spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
        else tween(0),
        label = "press"
    )
    this
        .graphicsLayer {
            scaleX = s.value
            scaleY = s.value
        }
        .clickable(
            interactionSource = src,
            indication = null,
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onClick = onClick
        )
}

/**
 * Round icon button. The visible circle is [size]; the touch target is never below 48dp (the layout grows, the circle does not).
 * The icon inside must carry its own localized contentDescription.
 */
@Composable
fun CircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    background: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: @Composable () -> Unit
) {
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(size)
            .clip(CircleShape)
            .background(background)
            .bounceClick(onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

/** Soft fade + rise on first appearance, staggered by [index]. Off under reduce-motion and Performance mode. */
fun Modifier.staggerIn(index: Int, stepMs: Int = 45): Modifier = composed {
    val policy = LocalMotionPolicy.current
    if (!policy.decorative) return@composed this
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        a.animateTo(1f, tween(Motion.Slow, delayMillis = index.coerceAtMost(10) * stepMs, easing = FastOutSlowInEasing))
    }
    graphicsLayer {
        alpha = a.value
        translationY = (1f - a.value) * 22.dp.toPx()
    }
}

/**
 * Crossfade + small scale-up when a media box first appears (thumbnail of a result card -> options page / player).
 * Compose 1.7 shared-element transitions are experimental, so this is the "simple crossfade + scale" fallback.
 */
fun Modifier.mediaEnter(): Modifier = composed {
    val policy = LocalMotionPolicy.current
    if (policy.reduce) return@composed this
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(policy.ms(Motion.Normal), easing = FastOutSlowInEasing)) }
    val scaled = policy.decorative
    graphicsLayer {
        alpha = a.value
        if (scaled) {
            val sc = 0.94f + 0.06f * a.value
            scaleX = sc
            scaleY = sc
        }
    }
}

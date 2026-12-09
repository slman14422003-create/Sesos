package com.sesos.app.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.pow

/** WCAG 2.x contrast math on 24-bit RGB ints; no Android or Compose types so tests can run on the JVM. */
object Contrast {
    private fun channel(c: Int): Double {
        val v = c / 255.0
        return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    fun luminance(rgb: Int): Double =
        0.2126 * channel(rgb shr 16 and 0xFF) + 0.7152 * channel(rgb shr 8 and 0xFF) + 0.0722 * channel(rgb and 0xFF)

    fun ratio(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }
}

/** A foreground/background pair that must reach [min] (4.5 for text, 3.0 for a UI boundary such as `outline`). */
internal class ContrastCheck(val label: String, val fg: Int, val bg: Int, val min: Double)

/** Every colour of one Sesos theme variant as 24-bit RGB, so the same numbers feed the ColorScheme and the contrast tests. */
internal class SesosColors(
    val name: String,
    val background: Int, val onBackground: Int,
    val surface: Int, val onSurface: Int,
    val primary: Int, val onPrimary: Int, val primaryContainer: Int, val onPrimaryContainer: Int,
    val secondary: Int, val onSecondary: Int, val secondaryContainer: Int, val onSecondaryContainer: Int,
    val tertiary: Int, val onTertiary: Int, val tertiaryContainer: Int, val onTertiaryContainer: Int,
    val surfaceVariant: Int, val onSurfaceVariant: Int,
    val surfaceContainerLowest: Int, val surfaceContainerLow: Int, val surfaceContainer: Int,
    val surfaceContainerHigh: Int, val surfaceContainerHighest: Int,
    val outline: Int, val outlineVariant: Int,
    val error: Int, val onError: Int, val errorContainer: Int, val onErrorContainer: Int,
    val inverseSurface: Int, val inverseOnSurface: Int
) {
    private fun c(rgb: Int) = Color(0xFF000000.toInt() or rgb)

    fun toLight(): ColorScheme = lightColorScheme(
        primary = c(primary), onPrimary = c(onPrimary), primaryContainer = c(primaryContainer), onPrimaryContainer = c(onPrimaryContainer),
        secondary = c(secondary), onSecondary = c(onSecondary), secondaryContainer = c(secondaryContainer), onSecondaryContainer = c(onSecondaryContainer),
        tertiary = c(tertiary), onTertiary = c(onTertiary), tertiaryContainer = c(tertiaryContainer), onTertiaryContainer = c(onTertiaryContainer),
        background = c(background), onBackground = c(onBackground), surface = c(surface), onSurface = c(onSurface),
        surfaceVariant = c(surfaceVariant), onSurfaceVariant = c(onSurfaceVariant),
        outline = c(outline), outlineVariant = c(outlineVariant),
        surfaceContainerLowest = c(surfaceContainerLowest), surfaceContainerLow = c(surfaceContainerLow),
        surfaceContainer = c(surfaceContainer), surfaceContainerHigh = c(surfaceContainerHigh),
        surfaceContainerHighest = c(surfaceContainerHighest),
        error = c(error), onError = c(onError), errorContainer = c(errorContainer), onErrorContainer = c(onErrorContainer),
        inverseSurface = c(inverseSurface), inverseOnSurface = c(inverseOnSurface)
    )

    fun toDark(): ColorScheme = darkColorScheme(
        primary = c(primary), onPrimary = c(onPrimary), primaryContainer = c(primaryContainer), onPrimaryContainer = c(onPrimaryContainer),
        secondary = c(secondary), onSecondary = c(onSecondary), secondaryContainer = c(secondaryContainer), onSecondaryContainer = c(onSecondaryContainer),
        tertiary = c(tertiary), onTertiary = c(onTertiary), tertiaryContainer = c(tertiaryContainer), onTertiaryContainer = c(onTertiaryContainer),
        background = c(background), onBackground = c(onBackground), surface = c(surface), onSurface = c(onSurface),
        surfaceVariant = c(surfaceVariant), onSurfaceVariant = c(onSurfaceVariant),
        outline = c(outline), outlineVariant = c(outlineVariant),
        surfaceContainerLowest = c(surfaceContainerLowest), surfaceContainerLow = c(surfaceContainerLow),
        surfaceContainer = c(surfaceContainer), surfaceContainerHigh = c(surfaceContainerHigh),
        surfaceContainerHighest = c(surfaceContainerHighest),
        error = c(error), onError = c(onError), errorContainer = c(errorContainer), onErrorContainer = c(onErrorContainer),
        inverseSurface = c(inverseSurface), inverseOnSurface = c(inverseOnSurface)
    )

    /**
     * All text/background pairs the UI really draws. Text needs 4.5:1 (WCAG AA, normal size); `outline` is a component
     * boundary and needs 3:1. `outlineVariant` is only the hairline around cards (decorative) and is not checked.
     */
    fun checks(): List<ContrastCheck> {
        val surfaces = listOf(
            "surface" to surface, "surfaceContainer" to surfaceContainer,
            "surfaceContainerHigh" to surfaceContainerHigh, "surfaceContainerHighest" to surfaceContainerHighest
        )
        val out = ArrayList<ContrastCheck>()
        out += ContrastCheck("$name onBackground/background", onBackground, background, 4.5)
        for ((n, bg) in surfaces) {
            out += ContrastCheck("$name onSurface/$n", onSurface, bg, 4.5)
            out += ContrastCheck("$name onSurfaceVariant/$n", onSurfaceVariant, bg, 4.5)
            out += ContrastCheck("$name primary/$n", primary, bg, 4.5)
            out += ContrastCheck("$name secondary/$n", secondary, bg, 4.5)
            out += ContrastCheck("$name tertiary/$n", tertiary, bg, 4.5)
            out += ContrastCheck("$name error/$n", error, bg, 4.5)
            out += ContrastCheck("$name outline/$n", outline, bg, 3.0)
        }
        out += ContrastCheck("$name onSurfaceVariant/surfaceVariant", onSurfaceVariant, surfaceVariant, 4.5)
        out += ContrastCheck("$name onPrimary/primary", onPrimary, primary, 4.5)
        out += ContrastCheck("$name onPrimaryContainer/primaryContainer", onPrimaryContainer, primaryContainer, 4.5)
        out += ContrastCheck("$name primary/primaryContainer", primary, primaryContainer, 4.5)
        out += ContrastCheck("$name onSecondary/secondary", onSecondary, secondary, 4.5)
        out += ContrastCheck("$name onSecondaryContainer/secondaryContainer", onSecondaryContainer, secondaryContainer, 4.5)
        out += ContrastCheck("$name secondary/secondaryContainer", secondary, secondaryContainer, 4.5)
        out += ContrastCheck("$name onTertiary/tertiary", onTertiary, tertiary, 4.5)
        out += ContrastCheck("$name onTertiaryContainer/tertiaryContainer", onTertiaryContainer, tertiaryContainer, 4.5)
        out += ContrastCheck("$name onError/error", onError, error, 4.5)
        out += ContrastCheck("$name onErrorContainer/errorContainer", onErrorContainer, errorContainer, 4.5)
        out += ContrastCheck("$name error/errorContainer", error, errorContainer, 4.5)
        out += ContrastCheck("$name inverseOnSurface/inverseSurface", inverseOnSurface, inverseSurface, 4.5)
        return out
    }
}

internal object SesosPalette {
    /** White background. `outline` was #D9D9D9 (1.4:1); #767676 is 4.5:1, so field borders and dividers are visible. */
    val Light = SesosColors(
        name = "light",
        background = 0xFFFFFF, onBackground = 0x0D0D0D, surface = 0xFFFFFF, onSurface = 0x0D0D0D,
        primary = 0x1F5FD6, onPrimary = 0xFFFFFF, primaryContainer = 0xDCE8FF, onPrimaryContainer = 0x0B2A66,
        secondary = 0xB23A0A, onSecondary = 0xFFFFFF, secondaryContainer = 0xFFE3D4, onSecondaryContainer = 0x4A1700,
        tertiary = 0x146B47, onTertiary = 0xFFFFFF, tertiaryContainer = 0xD5F5E6, onTertiaryContainer = 0x00391F,
        surfaceVariant = 0xF4F4F4, onSurfaceVariant = 0x5D5D5D,
        surfaceContainerLowest = 0xFFFFFF, surfaceContainerLow = 0xF9F9F9, surfaceContainer = 0xF4F4F4,
        surfaceContainerHigh = 0xEFEFEF, surfaceContainerHighest = 0xE8E8E8,
        outline = 0x767676, outlineVariant = 0xE0E0E0,
        error = 0xB3261E, onError = 0xFFFFFF, errorContainer = 0xFCE4E1, onErrorContainer = 0x5C0A07,
        inverseSurface = 0x202020, inverseOnSurface = 0xF2F2F2
    )

    /** Pure black background (OLED): the original Sesos dark look, with a lifted outline. */
    val TrueBlack = SesosColors(
        name = "trueBlack",
        background = 0x000000, onBackground = 0xEDEDED, surface = 0x000000, onSurface = 0xEDEDED,
        primary = 0x6EA2FF, onPrimary = 0x00214F, primaryContainer = 0x12294F, onPrimaryContainer = 0xCFE0FF,
        secondary = 0xF0B070, onSecondary = 0x2B1A00, secondaryContainer = 0x4A2A08, onSecondaryContainer = 0xFFDDB8,
        tertiary = 0x3DC98A, onTertiary = 0x00210F, tertiaryContainer = 0x0B3D26, onTertiaryContainer = 0xB8F2D4,
        surfaceVariant = 0x101010, onSurfaceVariant = 0xB4B4B4,
        surfaceContainerLowest = 0x000000, surfaceContainerLow = 0x080808, surfaceContainer = 0x101010,
        surfaceContainerHigh = 0x181818, surfaceContainerHighest = 0x242424,
        outline = 0x8A8A8A, outlineVariant = 0x2A2A2A,
        error = 0xFF8A80, onError = 0x3B0A07, errorContainer = 0x5C1410, onErrorContainer = 0xFFDAD6,
        inverseSurface = 0xEDEDED, inverseOnSurface = 0x000000
    )

    /** #121212 background with a five-step surface ladder (each step about +6 in lightness) so cards stay distinguishable. */
    val DarkGray = SesosColors(
        name = "darkGray",
        background = 0x121212, onBackground = 0xEDEDED, surface = 0x121212, onSurface = 0xEDEDED,
        primary = 0x6EA2FF, onPrimary = 0x00214F, primaryContainer = 0x12294F, onPrimaryContainer = 0xCFE0FF,
        secondary = 0xF0B070, onSecondary = 0x2B1A00, secondaryContainer = 0x4A2A08, onSecondaryContainer = 0xFFDDB8,
        tertiary = 0x3DC98A, onTertiary = 0x00210F, tertiaryContainer = 0x0B3D26, onTertiaryContainer = 0xB8F2D4,
        surfaceVariant = 0x1C1C1C, onSurfaceVariant = 0xB4B4B4,
        surfaceContainerLowest = 0x0E0E0E, surfaceContainerLow = 0x171717, surfaceContainer = 0x1C1C1C,
        surfaceContainerHigh = 0x242424, surfaceContainerHighest = 0x2E2E2E,
        outline = 0x8A8A8A, outlineVariant = 0x333333,
        error = 0xFF8A80, onError = 0x3B0A07, errorContainer = 0x5C1410, onErrorContainer = 0xFFDAD6,
        inverseSurface = 0xEDEDED, inverseOnSurface = 0x121212
    )

    val all = listOf(Light, TrueBlack, DarkGray)
}

package com.sesos.app

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Names a video resolution from its real pixel dimensions, so 1920x1080 is Full HD and "2K" is never guessed from a height alone. */
object Resolution {
    enum class Tier { SD, HD, FULL_HD, QHD, UHD }

    /** [width] <= 0 means unknown; the height is then taken as the short side of a landscape video. */
    fun tier(width: Int, height: Int): Tier {
        if (height <= 0 && width <= 0) return Tier.SD
        val long = if (width > 0) max(width, height) else height
        val short = if (width > 0 && height > 0) min(width, height) else height
        return when {
            short >= 2160 || long >= 3840 -> Tier.UHD
            short >= 1440 || long >= 2560 -> Tier.QHD
            short >= 1080 || long >= 1920 -> Tier.FULL_HD
            short >= 720 || long >= 1280 -> Tier.HD
            else -> Tier.SD
        }
    }

    fun label(width: Int, height: Int): String {
        val short = if (width > 0 && height > 0) min(width, height) else height
        return when (tier(width, height)) {
            Tier.UHD -> "4K UHD (2160p)"
            Tier.QHD -> "2K QHD (1440p)"
            Tier.FULL_HD -> "Full HD (1080p)"
            Tier.HD -> "HD (720p)"
            Tier.SD -> if (short > 0) "SD (${short}p)" else "SD"
        }
    }
}

/** Human readable byte counts; base 1024, one decimal from MB up. */
object SizeText {
    fun bytes(n: Long): String {
        if (n < 1024L) return "$n B"
        val kb = n / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }
}

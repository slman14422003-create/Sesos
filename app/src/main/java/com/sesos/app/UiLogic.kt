package com.sesos.app

import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Pure UI decisions (no Android types) so they can be unit tested on the JVM. */

/** One quality row the recommender may choose. [needsConversion] = the device cannot decode the codec that row would download. */
data class QualityCandidate(val height: Int, val needsConversion: Boolean)

object RecommendedPicker {
    /**
     * The height to mark as "Recommended": the best quality at or under [targetHeight] (Engine.targetHeight(): screen,
     * link speed, data saver) among rows that play on this device without conversion. When every row needs conversion
     * the same rule runs over all rows. When nothing is at or under the target, the lowest row above it wins.
     */
    fun pick(candidates: List<QualityCandidate>, targetHeight: Int): Int? {
        if (candidates.isEmpty()) return null
        val pool = candidates.filter { !it.needsConversion }.ifEmpty { candidates }
        val within = pool.filter { it.height <= targetHeight }
        return within.maxOfOrNull { it.height } ?: pool.minOf { it.height }
    }
}

object CodecLabel {
    /** Short badge text for a yt-dlp vcodec string ("avc1.640028" -> "H.264"); null when unknown. */
    fun of(vcodec: String?): String? {
        val v = vcodec?.lowercase()?.trim() ?: return null
        return when {
            v.startsWith("avc") || v.startsWith("h264") -> "H.264"
            v.startsWith("hev") || v.startsWith("hvc") || v.startsWith("h265") || v.startsWith("hevc") -> "HEVC"
            v.startsWith("vp09") || v.startsWith("vp9") -> "VP9"
            v.startsWith("vp08") || v.startsWith("vp8") -> "VP8"
            v.startsWith("av01") || v.startsWith("av1") -> "AV1"
            else -> null
        }
    }
}

object ConvertEstimate {
    /**
     * Rough conversion time. These are rules of thumb, not measurements: re-encoding to H.264 on a 32-bit phone runs at
     * about 0.4x real time, on a 64-bit phone about 2x real time. The UI always shows the result with "≈".
     */
    private const val LEGACY_FACTOR = 2.5
    private const val MODERN_FACTOR = 0.5

    fun seconds(durationSec: Int, legacy: Boolean): Int =
        if (durationSec <= 0) 0 else (durationSec * (if (legacy) LEGACY_FACTOR else MODERN_FACTOR)).roundToInt()

    /** Whole minutes, at least 1 when there is anything to convert; 0 when the duration is unknown. */
    fun minutes(durationSec: Int, legacy: Boolean): Int {
        val s = seconds(durationSec, legacy)
        return if (s <= 0) 0 else max(1, ceil(s / 60.0).toInt())
    }
}

/** What the result card shows without opening the options page: the highest available quality and its size. */
data class QualitySummary(val height: Int, val width: Int, val sizeBytes: Long?, val sizeExact: Boolean, val vcodec: String?)

object QualitySummaries {
    fun of(info: MediaInfo): QualitySummary? {
        val h = info.heights.maxOrNull() ?: return null
        val opt = info.options.firstOrNull { it.height == h }
        return QualitySummary(h, opt?.width ?: 0, opt?.sizeBytes?.takeIf { it > 0L }, opt?.sizeExact == true, opt?.vcodec)
    }
}

enum class DateBucket { TODAY, YESTERDAY, EARLIER }

object DateGrouping {
    /** [addedSec] is MediaStore DATE_ADDED (seconds). Future timestamps count as today. */
    fun bucket(addedSec: Long, nowMs: Long, zone: ZoneId): DateBucket {
        val day = Instant.ofEpochSecond(addedSec).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when {
            !day.isBefore(today) -> DateBucket.TODAY
            day == today.minusDays(1) -> DateBucket.YESTERDAY
            else -> DateBucket.EARLIER
        }
    }

    /** Keeps the incoming order inside each bucket; empty buckets are dropped; buckets come out Today, Yesterday, Earlier. */
    fun <T> group(items: List<T>, addedSec: (T) -> Long, nowMs: Long, zone: ZoneId): List<Pair<DateBucket, List<T>>> {
        val map = HashMap<DateBucket, MutableList<T>>()
        for (item in items) map.getOrPut(bucket(addedSec(item), nowMs, zone)) { ArrayList() }.add(item)
        return DateBucket.entries.mapNotNull { b -> map[b]?.let { b to it } }
    }
}

enum class SortOrder { DATE, NAME, SIZE }

object LibraryQuery {
    private val marks = Regex("[\\u064B-\\u065F\\u0670\\u0640]")

    /** Lower-case, no Arabic diacritics or tatweel, alef variants folded to plain alef, ya/alef-maqsura folded. */
    fun normalize(s: String): String =
        s.lowercase(Locale.ROOT)
            .replace(marks, "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace('ى', 'ي')
            .trim()

    fun matches(name: String, query: String): Boolean {
        val q = normalize(query)
        return q.isEmpty() || normalize(name).contains(q)
    }

    /** Date: newest first. Name: A to Z ignoring case/diacritics. Size: largest first. Ties keep the newest first. */
    fun <T> sorted(items: List<T>, order: SortOrder, name: (T) -> String, size: (T) -> Long, addedSec: (T) -> Long): List<T> =
        when (order) {
            SortOrder.DATE -> items.sortedByDescending(addedSec)
            SortOrder.NAME -> items.sortedWith(compareBy<T> { normalize(name(it)) }.thenByDescending(addedSec))
            SortOrder.SIZE -> items.sortedWith(compareByDescending<T> { size(it) }.thenByDescending(addedSec))
        }
}

/** Which quick-site shortcuts the Home screen shows and in what order; persisted as "order|hidden". */
data class QuickSiteLayout(val order: List<String>, val hidden: Set<String>) {
    val visible: List<String> get() = order.filter { it !in hidden }

    fun toggle(id: String): QuickSiteLayout =
        if (id !in order) this else copy(hidden = if (id in hidden) hidden - id else hidden + id)

    /** Moves [id] by [delta] places inside the full order (hidden ones included), clamped to the ends. */
    fun move(id: String, delta: Int): QuickSiteLayout {
        val i = order.indexOf(id)
        if (i < 0) return this
        val j = (i + delta).coerceIn(0, order.lastIndex)
        if (i == j) return this
        val list = order.toMutableList()
        list.removeAt(i)
        list.add(j, id)
        return copy(order = list)
    }

    fun encode(): String = order.joinToString(",") + "|" + order.filter { it in hidden }.joinToString(",")

    companion object {
        fun default(known: List<String>) = QuickSiteLayout(known.distinct(), emptySet())

        /** Unknown ids are dropped, ids added by a newer app version are appended, garbage falls back to the default. */
        fun decode(raw: String?, known: List<String>): QuickSiteLayout {
            if (raw.isNullOrBlank()) return default(known)
            val parts = raw.split('|')
            val order = parts[0].split(',').map { it.trim() }.filter { it in known }.distinct()
            val full = order + known.filter { it !in order }
            val hidden = parts.getOrNull(1).orEmpty().split(',').map { it.trim() }.filter { it in known }.toSet()
            return QuickSiteLayout(full, hidden)
        }
    }
}

/** Number, size, duration and percent text in the user's locale (digits follow the locale; units come from string resources). */
object LocalizedFormat {
    data class Units(val bytes: String, val kb: String, val mb: String, val gb: String)

    private fun nf(locale: Locale, digits: Int, minInt: Int = 1): NumberFormat =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = digits
            maximumFractionDigits = digits
            minimumIntegerDigits = minInt
            isGroupingUsed = false
        }

    fun integer(n: Long, locale: Locale): String = nf(locale, 0).format(n)

    /** Base 1024, same rule as SizeText.bytes: no decimals up to KB, one from MB, two for GB. */
    fun size(n: Long, locale: Locale, u: Units): String {
        if (n < 1024L) return nf(locale, 0).format(n) + " " + u.bytes
        val kb = n / 1024.0
        if (kb < 1024.0) return nf(locale, 0).format(kb) + " " + u.kb
        val mb = kb / 1024.0
        if (mb < 1024.0) return nf(locale, 1).format(mb) + " " + u.mb
        return nf(locale, 2).format(mb / 1024.0) + " " + u.gb
    }

    fun duration(sec: Int, locale: Locale): String {
        val s = max(sec, 0)
        val two = nf(locale, 0, 2)
        val one = nf(locale, 0, 1)
        val colon = ":"
        return if (s >= 3600) one.format(s / 3600) + colon + two.format(s % 3600 / 60) + colon + two.format(s % 60)
        else one.format(s / 60) + colon + two.format(s % 60)
    }

    fun percent(fraction: Float, locale: Locale): String =
        NumberFormat.getPercentInstance(locale).apply { maximumFractionDigits = 0 }.format(fraction.coerceIn(0f, 1f).toDouble())
}

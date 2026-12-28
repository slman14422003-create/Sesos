package com.sesos.app

import kotlin.math.max
import kotlin.math.min

/** Raw facts about one yt-dlp format, with no JSON or Android types so the choice logic can be tested alone. */
data class PFmt(
    val url: String,
    val height: Int,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val protocol: String,
    val ext: String,
    val vcodec: String,
    val manifestUrl: String?,
    val tbr: Double
)

object PreviewSelector {
    private fun plain(f: PFmt) = f.protocol == "https" || f.protocol == "http"
    private fun isHls(f: PFmt) = f.protocol.startsWith("m3u8")
    private fun isDash(f: PFmt) = f.protocol.startsWith("http_dash_segments") || f.protocol.startsWith("dash")

    private val byQuality = compareBy<PFmt>({ it.height }, { if (it.ext == "mp4") 1 else 0 }, { it.tbr })

    /** Every stream the preview could play, so a later quality change never needs a new analysis. */
    fun candidates(all: List<PFmt>): List<PreviewCandidate> {
        val out = ArrayList<PreviewCandidate>()

        // HLS / DASH manifests adapt by themselves: one candidate per distinct manifest
        val seen = HashSet<String>()
        for (f in all) {
            if (!f.hasVideo) continue
            val manifest = f.manifestUrl
            if (isHls(f) && manifest != null && seen.add(manifest)) {
                val h = all.filter { it.hasVideo && isHls(it) && it.manifestUrl == manifest }.maxOf { it.height }
                out.add(PreviewCandidate(h, StreamSource(manifest, null, hls = true), adaptive = true))
            } else if (isDash(f) && manifest != null && seen.add(manifest)) {
                val h = all.filter { it.hasVideo && isDash(it) && it.manifestUrl == manifest }.maxOf { it.height }
                out.add(PreviewCandidate(h, StreamSource(manifest, null, dash = true), adaptive = true))
            }
        }

        // single HLS variants without a master manifest: fixed quality, not adaptive
        all.filter { it.hasVideo && it.hasAudio && isHls(it) && it.manifestUrl == null }
            .groupBy { it.height }
            .forEach { (h, list) ->
                out.add(PreviewCandidate(h, StreamSource(list.maxWith(byQuality).url, null, hls = true), adaptive = false))
            }

        // progressive files (plain mp4 etc): one per height, best first
        all.filter { it.hasVideo && it.hasAudio && plain(it) }
            .groupBy { it.height }
            .forEach { (h, list) -> out.add(PreviewCandidate(h, StreamSource(list.maxWith(byQuality).url), adaptive = false)) }

        // separate video + audio files played together
        val audios = all.filter { it.hasAudio && !it.hasVideo && plain(it) }
        val lightAudio = audios.filter { it.tbr <= 200.0 }.ifEmpty { audios }
            .maxWithOrNull(compareBy<PFmt>({ if (it.ext == "m4a") 1 else 0 }, { it.tbr }))
        if (lightAudio != null) {
            all.filter { it.hasVideo && !it.hasAudio && plain(it) && it.height > 0 }
                .groupBy { it.height }
                .forEach { (h, list) ->
                    val v = list.maxWith(compareBy<PFmt>({ if (it.vcodec.startsWith("avc1")) 1 else 0 }, { it.tbr }))
                    out.add(PreviewCandidate(h, StreamSource(v.url, lightAudio.url), adaptive = false))
                }
        }
        return out
    }

    /**
     * Picks what to play under [cap] pixels of height: an exact-fit progressive file first (cheapest to start),
     * then an adaptive manifest, then merged files, then whatever is closest.
     */
    fun choose(cands: List<PreviewCandidate>, cap: Int): PreviewCandidate? {
        if (cands.isEmpty()) return null
        fun isProgressive(c: PreviewCandidate) = !c.adaptive && c.stream.audio == null
        val progressive = cands.filter { isProgressive(it) }
        val under = progressive.filter { it.height in 1..cap }.maxByOrNull { it.height }
        if (under != null && under.height >= cap) return under
        cands.firstOrNull { it.adaptive }?.let { return it }
        val merged = cands.filter { it.stream.audio != null && it.height in 1..cap }.maxByOrNull { it.height }
        if (merged != null && merged.height > (under?.height ?: 0)) return merged
        return under
            ?: progressive.filter { it.height > cap }.minByOrNull { it.height }
            ?: progressive.firstOrNull()
            ?: cands.first()
    }
}

/** How much preview quality the screen, the connection and the Data Saver setting allow. */
object PreviewPolicy {
    val LADDER = intArrayOf(240, 360, 480, 720, 1080)
    const val SMALL_SCREEN_DP = 600
    const val DEFAULT_HEIGHT = 360
    const val SMALL_SCREEN_CAP = 480
    const val MOBILE_CAP = 480
    const val DATA_SAVER_CAP = 360

    /** Smallest bitrate (bits/s) that plays a rung without stalling, typical for H.264 web video. */
    fun needBps(height: Int): Long = when {
        height <= 240 -> 400_000L
        height <= 360 -> 800_000L
        height <= 480 -> 1_300_000L
        height <= 720 -> 2_800_000L
        else -> 5_500_000L
    }

    fun screenCap(playerHeightPx: Int): Int = LADDER.firstOrNull { it >= playerHeightPx } ?: 1080

    fun policyCap(byScreen: Int, smallScreen: Boolean, dataSaver: Boolean, mobile: Boolean): Int {
        var cap = byScreen
        if (smallScreen) cap = min(cap, SMALL_SCREEN_CAP)
        if (mobile) cap = min(cap, MOBILE_CAP)
        if (dataSaver) cap = min(cap, DATA_SAVER_CAP)
        return max(cap, LADDER.first())
    }

    /** Highest rung the measured speed can carry with 25% headroom; null when nothing has been measured. */
    fun bandwidthCap(bps: Long): Int? {
        if (bps <= 0L) return null
        return LADDER.lastOrNull { needBps(it) <= bps * 3 / 4 } ?: LADDER.first()
    }

    fun nextUp(cap: Int): Int = LADDER.firstOrNull { it > cap } ?: cap
    fun nextDown(cap: Int): Int = LADDER.lastOrNull { it < cap } ?: cap
}

/**
 * Watches the measured bandwidth once per second and says when the preview cap should change.
 * Drops are quick (one bad sample in the first seconds, two later), rises are slow (six good samples, one rung).
 */
class QualityGovernor(private val policyCap: Int, startCap: Int) {
    var cap: Int = startCap
        private set
    private var samples = 0
    private var low = 0
    private var high = 0

    /** Returns the new cap when it changed, else null. */
    fun onSample(bps: Long, rebuffering: Boolean): Int? {
        samples++
        val before = cap
        val bwCap = PreviewPolicy.bandwidthCap(bps)
        val target = if (bwCap == null) policyCap else min(policyCap, bwCap)
        if (rebuffering && cap > PreviewPolicy.LADDER.first()) {
            cap = min(PreviewPolicy.nextDown(cap), target)
            low = 0; high = 0
        } else if (target < cap) {
            low++; high = 0
            val need = if (samples <= 5) 1 else 2
            if (low >= need) { cap = target; low = 0 }
        } else if (target > cap) {
            high++; low = 0
            if (high >= 6) { cap = min(PreviewPolicy.nextUp(cap), target); high = 0 }
        } else {
            low = 0; high = 0
        }
        return if (cap != before) cap else null
    }
}

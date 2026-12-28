package com.sesos.app

enum class Kind { VIDEO, AUDIO, IMAGE }
enum class Status { RUNNING, DONE, ERROR, CANCELED, QUEUED, PAUSED }

/** What a RUNNING download is doing right now. Kept in memory only: after a restart every item resumes as DOWNLOADING. */
enum class Phase { DOWNLOADING, CONVERTING }

enum class ErrorType {
    NONE, NETWORK, HTTP_403, AUTH, EXPIRED_URL, UNSUPPORTED, CODEC_UNSUPPORTED, CONVERT_FAILED, STORAGE, SERVICE_START, STARTUP_TIMEOUT, INTERRUPTED, UNKNOWN
}

data class StreamSource(val video: String, val audio: String? = null, val hls: Boolean = false, val dash: Boolean = false)

/** One stream the preview player can use. [adaptive] is true only for HLS/DASH manifests, which switch quality by themselves. */
data class PreviewCandidate(val height: Int, val stream: StreamSource, val adaptive: Boolean)

/**
 * One downloadable video quality. [sizeBytes] is null when the site reports nothing to compute a size from;
 * [sizeExact] is true only when every part comes from a reported byte count (not from a bitrate-based estimate).
 */
data class VideoOption(
    val height: Int,
    val width: Int,
    val sizeBytes: Long?,
    val sizeExact: Boolean,
    /** yt-dlp vcodec of the format that would be downloaded for this row; null when unknown. */
    val vcodec: String? = null,
    /** True when this device has no decoder for [vcodec], so the saved file would be re-encoded first. */
    val needsConversion: Boolean = false
)

data class MediaInfo(
    val pageUrl: String,
    val title: String,
    val thumbnail: String?,
    val uploader: String?,
    val duration: Int,
    val heights: List<Int>,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val imageUrl: String?,
    val stream: StreamSource? = null,
    val directUrl: String? = null,
    val options: List<VideoOption> = emptyList(),
    val previews: List<PreviewCandidate> = emptyList(),
    /** True when "high compatibility" hid some qualities (anything but H.264) from [heights]. */
    val compatHidden: Boolean = false
)

data class DownloadItem(
    val id: String,
    val title: String,
    val kind: Kind,
    val progress: Float = 0f,
    val eta: Long = -1L,
    val status: Status = Status.RUNNING,
    val message: String? = null,
    val uri: String? = null,
    val mime: String? = null,
    val url: String? = null,
    val thumbnail: String? = null,
    val height: Int? = null,
    val all: Boolean = false,
    val imageUrl: String? = null,
    val directUrl: String? = null,
    val errorType: ErrorType = ErrorType.NONE,
    val attempt: Int = 0,
    val started: Boolean = false,
    val resumable: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val finishedAt: Long = 0L,
    val hidden: Boolean = false,
    val removing: Boolean = false,
    /** Size of the chosen quality as reported by the site; 0 = unknown. */
    val sizeBytes: Long = 0L,
    val sizeExact: Boolean = false,
    /** 0 = follow the global Wi-Fi-only setting, 1 = mobile data allowed for this item, 2 = wait for Wi-Fi. */
    val netPolicy: Int = 0,
    val waitingWifi: Boolean = false,
    /** Downloading or converting; only meaningful while [status] is RUNNING. Not stored in the database. */
    val phase: Phase = Phase.DOWNLOADING
)

package com.sesos.app

enum class Kind { VIDEO, AUDIO, IMAGE }
enum class Status { RUNNING, DONE, ERROR, CANCELED }

data class StreamSource(val video: String, val audio: String? = null, val hls: Boolean = false)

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
    val directUrl: String? = null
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
    val thumbnail: String? = null
)

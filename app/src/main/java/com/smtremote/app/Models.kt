package com.smtremote.app

/** Mot ket qua tim kiem YouTube */
data class SearchItem(
    val id: String,
    val title: String,
    val uploader: String,
    val durationSec: Long,
    val thumbUrl: String
)

/** Mot bai trong hang doi */
data class Track(
    val id: String,
    val title: String,
    val uploader: String,
    val thumbUrl: String,
    val durationSec: Long
)

/** Luong audio da phan giai tu YouTube */
data class Resolved(
    val streamUrl: String,
    val mime: String,
    val title: String,
    val uploader: String,
    val uploaderUrl: String?,
    val thumbUrl: String,
    val durationSec: Long,
    val related: List<Track> = emptyList()
) {
    val relatedId: String? get() = related.firstOrNull()?.id
}

/** Mot kenh YouTube (de theo doi) */
data class Channel(
    val name: String,
    val url: String
)

/** Mot bo phat DLNA/UPnP tim thay tren mang */
data class Renderer(
    val name: String,
    val avControlUrl: String,
    val rcControlUrl: String?
)

/** Trang thai phat lay tu renderer */
data class PlayState(
    val state: String,   // PLAYING / PAUSED_PLAYBACK / STOPPED / ...
    val relSec: Int,
    val durSec: Int
)

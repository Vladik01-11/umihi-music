package ca.ilianokokoro.umihi.music.models

import androidx.compose.runtime.Immutable

/**
 * A YouTube video (music video / user channel upload) returned by search and channel pages.
 * Playback reuses the regular [Song] pipeline, so a video can be converted to a [Song] via [toSong].
 */
@Immutable
data class VideoResult(
    val videoId: String,
    val title: String = "",
    val channelName: String = "",
    val channelId: String? = null,
    val thumbnailHref: String = "",
    val duration: String = "",
    val viewsText: String = "",
) {
    fun toSong(): Song = Song(
        youtubeId = videoId,
        title = title,
        artists = channelName,
        duration = duration,
        thumbnailHref = thumbnailHref,
        artistId = channelId,
        artistLinks = ArtistLinksCodec.single(channelName, channelId),
    )
}

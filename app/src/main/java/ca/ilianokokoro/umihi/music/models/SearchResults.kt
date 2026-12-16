package ca.ilianokokoro.umihi.music.models

import androidx.compose.runtime.Immutable

enum class SearchFilter {
    ALL,
    VIDEOS,
}

sealed interface SearchEntry {
    val key: String

    data class SongEntry(val song: Song) : SearchEntry {
        override val key: String get() = "song:${song.youtubeId}"
    }

    data class VideoEntry(val video: VideoResult) : SearchEntry {
        override val key: String get() = "video:${video.videoId}"
    }

    data class AlbumEntry(val album: SearchAlbumResult) : SearchEntry {
        override val key: String get() = "album:${album.id}"
    }

    data class ArtistEntry(val artist: SearchArtistResult) : SearchEntry {
        override val key: String get() = "artist:${artist.id}"
    }
}

@Immutable
data class SearchResults(
    val items: List<SearchEntry> = emptyList(),
) {
    val isEmpty: Boolean
        get() = items.isEmpty()

    val songs: List<Song>
        get() = items.filterIsInstance<SearchEntry.SongEntry>().map { it.song }

    val videos: List<VideoResult>
        get() = items.filterIsInstance<SearchEntry.VideoEntry>().map { it.video }
}

@Immutable
data class SearchAlbumResult(
    val id: String,
    val title: String = "",
    val subtitle: String = "",
    val thumbnailHref: String = "",
    val isSingle: Boolean = false,
)

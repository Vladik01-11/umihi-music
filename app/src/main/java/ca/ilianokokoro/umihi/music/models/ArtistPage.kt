package ca.ilianokokoro.umihi.music.models

import androidx.compose.runtime.Immutable

@Immutable
data class ArtistPage(
    val id: String,
    val name: String = "",
    val thumbnailHref: String = "",
    val songs: List<Song> = emptyList(),
    val albums: List<PlaylistInfo> = emptyList(),
    val singles: List<PlaylistInfo> = emptyList(),
    val playlists: List<PlaylistInfo> = emptyList(),
    val videos: List<VideoResult> = emptyList(),
    val isProfile: Boolean = false,
)

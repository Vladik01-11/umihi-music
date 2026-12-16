package ca.ilianokokoro.umihi.music.ui.screens.artist

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ca.ilianokokoro.umihi.music.core.ApiResult
import ca.ilianokokoro.umihi.music.core.managers.PlayerManager
import ca.ilianokokoro.umihi.music.data.repositories.ArtistRepository
import ca.ilianokokoro.umihi.music.data.repositories.DatastoreRepository
import ca.ilianokokoro.umihi.music.models.Playlist
import ca.ilianokokoro.umihi.music.models.PlaylistInfo
import ca.ilianokokoro.umihi.music.models.Song
import ca.ilianokokoro.umihi.music.models.VideoResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ArtistViewModel(
    private val artistId: String,
    private val initialName: String,
    private val initialThumbnailHref: String?,
    application: Application,
) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(ArtistState())
    val uiState = _uiState.asStateFlow()

    private val artistRepository = ArtistRepository()
    private val datastoreRepository = DatastoreRepository(application)

    init {
        load()
    }

    fun reload() {
        load(isRefresh = true)
    }

    private fun load(isRefresh: Boolean = false) {
        viewModelScope.launch {
            if (isRefresh) {
                _uiState.update { it.copy(isRefreshing = true) }
            } else {
                _uiState.update { it.copy(screenState = ArtistScreenState.Loading) }
            }

            val settings = datastoreRepository.getSettings()
            artistRepository.getArtistPage(artistId, settings).collect { result ->
                when (result) {
                    is ApiResult.Error -> {
                        Log.e("ArtistViewModel", "Error loading artist", result.exception)
                        _uiState.update {
                            it.copy(
                                isRefreshing = false,
                                screenState = ArtistScreenState.Error(result.exception)
                            )
                        }
                    }

                    ApiResult.Loading -> {
                        if (!isRefresh) {
                            _uiState.update { it.copy(screenState = ArtistScreenState.Loading) }
                        }
                    }

                    is ApiResult.Success -> {
                        val page = result.data.copy(
                            name = result.data.name.ifBlank { initialName },
                            thumbnailHref = result.data.thumbnailHref.ifBlank {
                                initialThumbnailHref.orEmpty()
                            }
                        )
                        _uiState.update {
                            it.copy(
                                isRefreshing = false,
                                screenState = ArtistScreenState.Success(page)
                            )
                        }
                    }
                }
            }
        }
    }

    fun playSong(song: Song) {
        val page = (uiState.value.screenState as? ArtistScreenState.Success)?.artistPage ?: return
        val songs = page.songs
        val index = songs.indexOfFirst { it.youtubeId == song.youtubeId }.coerceAtLeast(0)
        PlayerManager.playPlaylist(
            Playlist(
                info = PlaylistInfo(
                    id = page.id,
                    title = page.name,
                    coverHref = page.thumbnailHref
                ),
                songs = songs
            ),
            index
        )
    }

    fun playVideo(video: VideoResult) {
        val page = (uiState.value.screenState as? ArtistScreenState.Success)?.artistPage ?: return
        val videos = page.videos
        if (videos.isEmpty()) return
        val index = videos.indexOfFirst { it.videoId == video.videoId }.coerceAtLeast(0)
        PlayerManager.playQueue(
            mediaItems = videos.map { it.toSong().mediaItem },
            startIndex = index
        )
    }

    fun playAll() {
        val page = (uiState.value.screenState as? ArtistScreenState.Success)?.artistPage ?: return
        if (page.songs.isEmpty()) return
        PlayerManager.playPlaylist(
            Playlist(
                info = PlaylistInfo(
                    id = page.id,
                    title = page.name,
                    coverHref = page.thumbnailHref
                ),
                songs = page.songs
            ),
            0
        )
    }

    fun shuffle() {
        val page = (uiState.value.screenState as? ArtistScreenState.Success)?.artistPage ?: return
        if (page.songs.isEmpty()) return
        PlayerManager.shufflePlaylist(
            Playlist(
                info = PlaylistInfo(
                    id = page.id,
                    title = page.name,
                    coverHref = page.thumbnailHref
                ),
                songs = page.songs
            )
        )
    }

    companion object {
        fun Factory(
            artistId: String,
            initialName: String,
            initialThumbnailHref: String?,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val application = (this[APPLICATION_KEY] as Application)
                ArtistViewModel(
                    artistId = artistId,
                    initialName = initialName,
                    initialThumbnailHref = initialThumbnailHref,
                    application = application
                )
            }
        }
    }
}

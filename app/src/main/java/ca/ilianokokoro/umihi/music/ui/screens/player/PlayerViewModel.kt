package ca.ilianokokoro.umihi.music.ui.screens.player


import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import ca.ilianokokoro.umihi.music.R
import ca.ilianokokoro.umihi.music.core.ApiResult
import ca.ilianokokoro.umihi.music.core.Constants
import ca.ilianokokoro.umihi.music.core.helpers.LogHelper.printe
import ca.ilianokokoro.umihi.music.core.managers.PlayerManager
import ca.ilianokokoro.umihi.music.core.youtube.YoutubeApiClient
import ca.ilianokokoro.umihi.music.data.repositories.ArtistRepository
import ca.ilianokokoro.umihi.music.data.repositories.DatastoreRepository
import ca.ilianokokoro.umihi.music.data.repositories.LyricsRepository
import ca.ilianokokoro.umihi.music.data.repositories.PlaylistRepository
import ca.ilianokokoro.umihi.music.extensions.resolvedArtistLinks
import ca.ilianokokoro.umihi.music.models.Playlist
import ca.ilianokokoro.umihi.music.models.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds


class PlayerViewModel(application: Application) :
    AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(PlayerState())
    val uiState = _uiState.asStateFlow()

    private val _playbackProgress = MutableStateFlow(PlaybackProgress())
    val playbackProgress = _playbackProgress.asStateFlow()

    private val datastoreRepository = DatastoreRepository(application)
    private val lyricsRepository = LyricsRepository()
    private val artistRepository = ArtistRepository()
    private val attemptedAlbumLookups = mutableSetOf<String>()
    private val resolvedAlbumLinks = mutableMapOf<String, Pair<String, String>>()

    private var lastUuid: String? = null

    private var listenerController: MediaController? = null

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            updateCurrentSong()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updateIsPlayingState()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            updateIsLoadingState()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            updateQueue()
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            val artworkUri = mediaMetadata.artworkUri ?: return
            val currentSong = PlayerManager.getCurrentSong()
            val currentUid = currentSong?.uid

            if (currentUid == lastUuid) {
                return
            }

            lastUuid = currentUid
            updateThumbnail(artworkUri)
        }
    }

    init {
        viewModelScope.launch {
            PlayerManager.controllerState.collect { controller ->
                attachListener(controller)
                updateCurrentSong()
                updateIsLoadingState()
                updateIsPlayingState()
            }
        }

        startProgressUpdate()

        viewModelScope.launch {
            PlayerManager.sleepTimerRemainingSeconds.collect { seconds ->
                _uiState.update { it.copy(sleepTimerRemainingSeconds = seconds) }
            }
        }

        viewModelScope.launch {
            PlayerManager.playbackSpeed.collect { speed ->
                _uiState.update { it.copy(playbackSpeed = speed) }
            }
        }

        viewModelScope.launch {
            PlayerManager.appVolume.collect { volume ->
                _uiState.update { it.copy(appVolume = volume) }
            }
        }

        viewModelScope.launch {
            PlayerManager.isMixActive.collect { active ->
                _uiState.update { it.copy(isMixActive = active) }
            }
        }

        viewModelScope.launch {
            PlayerManager.isMixLoading.collect { loading ->
                _uiState.update { it.copy(isMixLoading = loading) }
            }
        }

        viewModelScope.launch {
            val settings = datastoreRepository.getSettings()
            _uiState.update { it.copy(isLoggedIn = !settings.cookies.isEmpty()) }
        }
    }


    fun toggleLike() {
        val currentSong = _uiState.value.queue.getOrNull(_uiState.value.currentIndex) ?: return
        if (_uiState.value.isLiking) {
            return
        }

        viewModelScope.launch {
            val settings = datastoreRepository.getSettings()
            if (settings.cookies.isEmpty()) {
                return@launch
            }

            val isCurrentlyLiked = _uiState.value.isLiked
            val newLiked = !isCurrentlyLiked

            _uiState.update { it.copy(isLiked = newLiked, isLiking = true) }

            try {
                YoutubeApiClient.setLike(
                    currentSong.youtubeId,
                    liked = newLiked,
                    settings
                )

                _uiState.update { state ->
                    val updatedQueue = state.queue.toMutableList().apply {
                        val index = state.currentIndex
                        if (index in indices) {
                            set(index, this[index].copy(isLiked = newLiked))
                        }
                    }
                    state.copy(isLiked = newLiked, isLiking = false, queue = updatedQueue)
                }
            } catch (e: Exception) {
                // Revert on failure
                _uiState.update { it.copy(isLiked = isCurrentlyLiked, isLiking = false) }
                printe(message = "Failed to toggle like: ${e.message}", exception = e)
            }
        }
    }

    fun setSleepTimerSheetVisibility(show: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSleepTimerModalShown = show) }
        }
    }

    fun startSleepTimer(minutes: Int) {
        PlayerManager.startSleepTimer(minutes)
    }

    fun startSleepTimerEndOfSong() {
        PlayerManager.startSleepTimerEndOfSong()
    }

    fun cancelSleepTimer() {
        PlayerManager.cancelSleepTimer()
    }

    fun setSpeedSelectorVisibility(show: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSpeedSelectorShown = show) }
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        PlayerManager.setPlaybackSpeed(speed)
    }

    fun seekPlayer() {
        PlayerManager.currentController?.seekTo(_playbackProgress.value.position.toLong())
    }

    fun seek(location: Float) {
        viewModelScope.launch {
            _playbackProgress.update {
                it.copy(position = location)
            }
        }
    }

    fun updateSeekBarHeldState(isHeld: Boolean) {
        viewModelScope.launch {
            if (_uiState.value.isSeekBarHeld == isHeld) {
                return@launch
            }


            _uiState.update {
                _uiState.value.copy(
                    isSeekBarHeld = isHeld,
                )
            }
        }
    }

    fun setQueueVisibility(show: Boolean) {
        viewModelScope.launch {
            _uiState.update {
                _uiState.value.copy(
                    isQueueModalShown = show
                )
            }
        }
    }

    fun toggleMix() {
        PlayerManager.toggleMix()
    }

    fun shareSong(context: Context, song: Song) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "${song.title} - ${song.artists}")
            putExtra(Intent.EXTRA_TEXT, song.youtubeUrl)
        }
        context.startActivity(
            Intent.createChooser(shareIntent, context.getString(R.string.share))
        )
    }

    private fun updateCurrentSong() {
        val index = PlayerManager.getCurrentIndex()
        val freshQueue = PlayerManager.getQueue()

        val currentSong = freshQueue.getOrNull(index)

        val songChanged = lastUuid != currentSong?.uid

        if (songChanged) {
            _playbackProgress.value = PlaybackProgress()
        }

        _uiState.update { state ->
            val mergedQueue = freshQueue.map { freshSong ->
                state.queue.find { it.youtubeId == freshSong.youtubeId }
                    ?.let { existing ->
                        freshSong.copy(
                            isLiked = existing.isLiked ?: freshSong.isLiked,
                            albumId = freshSong.albumId?.takeIf { it.isNotBlank() } ?: existing.albumId,
                            albumTitle = freshSong.albumTitle?.takeIf { it.isNotBlank() } ?: existing.albumTitle,
                        )
                    } ?: freshSong
            }

            state.copy(
                currentIndex = index,
                queue = mergedQueue,
                lyrics = LyricsState.Unloaded,
                isLiked = mergedQueue.getOrNull(index)?.isLiked ?: false
            )
        }

        if (uiState.value.lyricsShown) {
            getLyrics()
        }

        lastUuid = currentSong?.uid
        if (currentSong != null && currentSong.albumId.isNullOrBlank()) {
            resolveCurrentSongAlbum(currentSong)
        }
    }

    private fun resolveCurrentSongAlbum(song: Song) {
        resolvedAlbumLinks[song.youtubeId]?.let { (albumId, albumTitle) ->
            attachAlbumLinkToQueue(song.youtubeId, albumId, albumTitle)
            return
        }
        if (!attemptedAlbumLookups.add(song.youtubeId)) return

        val artistId = song.artistId?.takeIf { it.isNotBlank() }
            ?: song.resolvedArtistLinks().firstOrNull()?.id?.takeIf { it.isNotBlank() }
            ?: return

        viewModelScope.launch {
            try {
                val settings = datastoreRepository.getSettings()
                artistRepository.getArtistPage(artistId, settings).collect { result ->
                    if (result !is ApiResult.Success) return@collect

                    val page = result.data
                    val directSource = page.songs.firstOrNull {
                        it.youtubeId == song.youtubeId && !it.albumId.isNullOrBlank()
                    }
                    var albumLink = directSource?.albumId?.let { id ->
                        id to (directSource.albumTitle?.takeIf { it.isNotBlank() } ?: "")
                    }

                    // Search-result songs often have no album browse ID. In that case inspect
                    // the artist's album/single releases and match the exact track ID.
                    if (albumLink == null) {
                        val playlistRepository = PlaylistRepository(getApplication())
                        for (album in (page.albums + page.singles).distinctBy { it.id }.take(12)) {
                            var containsTrack = false
                            var albumTitle = album.title
                            playlistRepository.retrieveOne(Playlist(album), settings).collect { albumResult ->
                                if (albumResult is ApiResult.Success) {
                                    albumTitle = albumResult.data.info.title.ifBlank { album.title }
                                    containsTrack = albumResult.data.songs.any {
                                        it.youtubeId == song.youtubeId
                                    }
                                }
                            }
                            if (containsTrack) {
                                albumLink = album.id to albumTitle
                                break
                            }
                        }
                    }

                    albumLink?.let { (albumId, albumTitle) ->
                        resolvedAlbumLinks[song.youtubeId] = albumId to albumTitle
                        attachAlbumLinkToQueue(song.youtubeId, albumId, albumTitle)
                    }
                }
            } catch (ex: Exception) {
                printe(message = "Failed to resolve source album for ${song.youtubeId}: ${ex.message}")
            }
        }
    }

    private fun attachAlbumLinkToQueue(songId: String, albumId: String, albumTitle: String) {
        _uiState.update { state ->
            state.copy(
                queue = state.queue.map { queuedSong ->
                    if (queuedSong.youtubeId == songId && queuedSong.albumId.isNullOrBlank()) {
                        queuedSong.copy(albumId = albumId, albumTitle = albumTitle)
                    } else {
                        queuedSong
                    }
                }
            )
        }
    }

    private fun updateQueue() {
        _uiState.update { state ->
            val mergedQueue = PlayerManager.getQueue().map { freshSong ->
                state.queue.find { it.youtubeId == freshSong.youtubeId }
                    ?.let { existing ->
                        freshSong.copy(
                            isLiked = existing.isLiked ?: freshSong.isLiked,
                            albumId = freshSong.albumId?.takeIf { it.isNotBlank() } ?: existing.albumId,
                            albumTitle = freshSong.albumTitle?.takeIf { it.isNotBlank() } ?: existing.albumTitle,
                        )
                    } ?: freshSong
            }

            state.copy(
                currentIndex = PlayerManager.getCurrentIndex(),
                queue = mergedQueue
            )
        }
    }

    private fun startProgressUpdate() {
        viewModelScope.launch {
            while (true) {
                val state = _uiState.value

                if (!state.isSeekBarHeld && !state.isLoading && state.isPlaying) {
                    val controller = PlayerManager.currentController

                    val rawPosition = controller?.currentPosition
                    val rawDuration = controller?.duration

                    val current = _playbackProgress.value

                    val safeDuration = when {
                        rawDuration == null -> current.duration
                        rawDuration == C.TIME_UNSET -> 0f
                        rawDuration <= 0 -> 0f
                        else -> rawDuration.toFloat()
                    }

                    val safePosition = when {
                        rawPosition == null -> current.position
                        rawPosition < 0 -> 0f
                        rawDuration == null || rawDuration == C.TIME_UNSET -> 0f
                        else -> rawPosition
                            .coerceAtMost(rawDuration)
                            .toFloat()
                    }.coerceIn(0f, safeDuration)

                    if (
                        safePosition != current.position ||
                        safeDuration != current.duration
                    ) {
                        _playbackProgress.update {
                            PlaybackProgress(
                                position = safePosition,
                                duration = safeDuration
                            )
                        }
                    }
                }

                delay(Constants.Player.PROGRESS_UPDATE_DELAY.milliseconds)
            }
        }
    }

    private fun attachListener(controller: MediaController?) {
        if (listenerController === controller) {
            return
        }

        listenerController?.removeListener(playerListener)
        listenerController = controller
        controller?.addListener(playerListener)
    }

    private fun updateIsLoadingState() {
        val isLoading = PlayerManager.playbackState == Player.STATE_BUFFERING
        _uiState.update { it.copy(isLoading = isLoading) }
    }

    private fun updateIsPlayingState() {
        val isPlaying = PlayerManager.isPlaying
        _uiState.update { it.copy(isPlaying = isPlaying) }
    }


    private fun updateThumbnail(newUri: Uri) {
        _uiState.update { state ->
            val index = state.currentIndex
            val queue = state.queue

            if (index !in queue.indices) {
                return@update state
            }

            val currentSong = queue[index]
            if (currentSong.thumbnailHref == newUri.toString()) {
                return@update state
            }

            val updatedQueue = queue.toMutableList().apply {
                set(index, currentSong.copy(thumbnailHref = newUri.toString()))
            }

            state.copy(queue = updatedQueue)
        }
    }

    fun updateShowVolumeDialog(value: Boolean) {
        _uiState.update { it.copy(showVolumeDialog = value) }
    }

    fun setAppVolume(volume: Int) {
        PlayerManager.setAppVolume(volume)
    }

    fun toggleLyrics() {
        _uiState.update { it.copy(lyricsShown = !uiState.value.lyricsShown) }
        if (uiState.value.lyricsShown && uiState.value.lyrics == LyricsState.Unloaded) {
            getLyrics()
        }
    }

    private fun getLyrics() {
        val song = PlayerManager.getCurrentSong() ?: return
        viewModelScope.launch {
            try {
                val lyrics = lyricsRepository.getLyrics(song)
                _uiState.update { it.copy(lyrics = LyricsState.Loaded(lyrics)) }
            } catch (e: Exception) {
                printe(e.message.toString())
            }
        }
    }

    override fun onCleared() {
        listenerController?.removeListener(playerListener)
        listenerController = null
    }

    companion object {
        fun Factory(
            application: Application,
        ): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    PlayerViewModel(application)
                }
            }
    }
}
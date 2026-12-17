package ca.ilianokokoro.umihi.music.ui.components.playlist

import android.app.Application
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import ca.ilianokokoro.umihi.music.R
import ca.ilianokokoro.umihi.music.core.ApiResult
import ca.ilianokokoro.umihi.music.core.managers.PlayerManager
import ca.ilianokokoro.umihi.music.data.repositories.DatastoreRepository
import ca.ilianokokoro.umihi.music.data.repositories.DownloadRepository
import ca.ilianokokoro.umihi.music.data.repositories.PlaylistRepository
import ca.ilianokokoro.umihi.music.models.Playlist
import ca.ilianokokoro.umihi.music.models.PlaylistInfo
import ca.ilianokokoro.umihi.music.models.Song
import ca.ilianokokoro.umihi.music.ui.components.materialu.dropdown.DropdownItem
import ca.ilianokokoro.umihi.music.ui.components.materialu.dropdown.MaterialUDropdown
import ca.ilianokokoro.umihi.music.ui.icons.file_download_off
import ca.ilianokokoro.umihi.music.ui.icons.more_vert
import ca.ilianokokoro.umihi.music.ui.icons.play_circle_outline
import ca.ilianokokoro.umihi.music.ui.icons.playlist_add
import ca.ilianokokoro.umihi.music.ui.icons.playlist_play
import ca.ilianokokoro.umihi.music.ui.icons.radio
import ca.ilianokokoro.umihi.music.ui.icons.download as downloadIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Song-style actions applied to every track in an album or single. */
@Composable
fun AlbumActionsMenu(
    playlistInfo: PlaylistInfo,
    application: Application,
) {
    var expanded by remember { mutableStateOf(false) }
    var showPlaylistPicker by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var loadedPlaylist by remember(playlistInfo.id) { mutableStateOf<Playlist?>(null) }
    var playlistOptions by remember { mutableStateOf<List<ca.ilianokokoro.umihi.music.models.AddToPlaylistOption>>(emptyList()) }
    var optionsBySongId by remember { mutableStateOf<Map<String, List<ca.ilianokokoro.umihi.music.models.AddToPlaylistOption>>>(emptyMap()) }
    var selectedPlaylistIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val scope = rememberCoroutineScope()
    val repository = remember(application) { PlaylistRepository(application) }
    val datastore = remember(application) { DatastoreRepository(application) }
    val downloads = remember(application) { DownloadRepository(application) }

    fun loadAlbum(onReady: (Playlist) -> Unit) {
        loadedPlaylist?.let(onReady) ?: scope.launch {
            loading = true
            errorText = null
            try {
                val settings = datastore.getSettings()
                var loaded: Playlist? = null
                repository.retrieveOne(Playlist(playlistInfo), settings).collect { result ->
                    when (result) {
                        is ApiResult.Success -> loaded = result.data
                        is ApiResult.Error -> throw result.exception
                        ApiResult.Loading -> Unit
                    }
                }
                val album = loaded ?: error("Unable to load album tracks")
                loadedPlaylist = album
                loading = false
                onReady(album)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loading = false
                errorText = e.localizedMessage ?: e.toString()
            }
        }
    }

    IconButton(onClick = { expanded = true }) {
        Icon(more_vert, contentDescription = stringResource(R.string.more))
    }
    MaterialUDropdown(
        expanded = expanded,
        onDismissRequest = { expanded = false },
        items = listOf(
            DropdownItem(text = stringResource(R.string.play_next), icon = play_circle_outline, onClick = {
                expanded = false
                loadAlbum { album -> album.songs.asReversed().forEach(PlayerManager::addNext) }
            }),
            DropdownItem(text = stringResource(R.string.add_to_queue), icon = playlist_play, onClick = {
                expanded = false
                loadAlbum { album -> album.songs.forEach(PlayerManager::addToQueue) }
            }),
            DropdownItem(text = stringResource(R.string.mix_start), icon = radio, onClick = {
                expanded = false
                loadAlbum { album -> album.songs.firstOrNull()?.let(PlayerManager::playMix) }
            }),
            DropdownItem(text = stringResource(R.string.add_to_playlist), icon = playlist_add, onClick = {
                expanded = false
                loadAlbum { album ->
                    val firstTrack = album.songs.firstOrNull()
                    if (firstTrack == null) {
                        errorText = "No tracks found in this album"
                    } else scope.launch {
                        loading = true
                        try {
                            val settings = datastore.getSettings()
                            if (settings.cookies.isEmpty()) error(application.getString(R.string.failed_get_to_login_cookies))
                            val perSong = linkedMapOf<String, List<ca.ilianokokoro.umihi.music.models.AddToPlaylistOption>>()
                            album.songs.forEach { song ->
                                repository.retrieveAddToPlaylistOptions(song.youtubeId, settings).collect { result ->
                                    when (result) {
                                        is ApiResult.Success -> perSong[song.youtubeId] = result.data
                                        is ApiResult.Error -> throw result.exception
                                        ApiResult.Loading -> Unit
                                    }
                                }
                            }
                            optionsBySongId = perSong
                            val allOptions = perSong.values.flatten().distinctBy { it.playlistId }
                            playlistOptions = allOptions.map { option ->
                                option.copy(containsSong = album.songs.all { song ->
                                    perSong[song.youtubeId].orEmpty().any { it.playlistId == option.playlistId && it.containsSong }
                                })
                            }
                            selectedPlaylistIds = playlistOptions.filter { it.containsSong }.map { it.playlistId }.toSet()
                            loading = false
                            showPlaylistPicker = true
                        } catch (e: Exception) {
                            loading = false
                            errorText = e.localizedMessage ?: e.toString()
                        }
                    }
                }
            }),
            DropdownItem(text = stringResource(R.string.download), icon = downloadIcon, onClick = {
                expanded = false
                loadAlbum { album -> scope.launch { downloads.downloadPlaylist(album) } }
            }, visible = loadedPlaylist?.songs?.any { !it.downloaded }
                ?: (playlistInfo.downloadState != ca.ilianokokoro.umihi.music.models.PlaylistDownloadState.DOWNLOADED)),
            DropdownItem(text = stringResource(R.string.remove_download), icon = file_download_off, onClick = {
                expanded = false
                loadAlbum { album -> scope.launch { downloads.deletePlaylist(application, album) } }
            }, visible = loadedPlaylist?.songs?.any { it.downloaded }
                ?: (playlistInfo.downloadState == ca.ilianokokoro.umihi.music.models.PlaylistDownloadState.DOWNLOADED
                    || playlistInfo.downloadState == ca.ilianokokoro.umihi.music.models.PlaylistDownloadState.PARTIALLY_DOWNLOADED)),
        )
    )

    if (showPlaylistPicker) {
        AlertDialog(
            onDismissRequest = { if (!loading) showPlaylistPicker = false },
            title = { Text(stringResource(R.string.add_to_playlist)) },
            text = {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(playlistOptions.size) { index ->
                        val option = playlistOptions[index]
                        androidx.compose.foundation.layout.Row(
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = option.playlistId in selectedPlaylistIds,
                                onCheckedChange = { checked ->
                                    selectedPlaylistIds = if (checked) selectedPlaylistIds + option.playlistId
                                    else selectedPlaylistIds - option.playlistId
                                }
                            )
                            Text(option.title)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !loading, onClick = {
                    scope.launch {
                        loading = true
                        try {
                            val album = loadedPlaylist ?: error("Album tracks were not loaded")
                            val settings = datastore.getSettings()
                            playlistOptions.forEach { destination ->
                                val shouldContain = destination.playlistId in selectedPlaylistIds
                                album.songs.forEach { song ->
                                    val currentlyContains = optionsBySongId[song.youtubeId].orEmpty()
                                        .firstOrNull { it.playlistId == destination.playlistId }?.containsSong ?: false
                                    if (currentlyContains != shouldContain) {
                                        repository.toggleSongInPlaylist(
                                            playlistId = destination.playlistId,
                                            song = song,
                                            settings = settings,
                                            currentlyContains = currentlyContains,
                                        ).collect { result -> if (result is ApiResult.Error) throw result.exception }
                                    }
                                }
                            }
                            loading = false
                            showPlaylistPicker = false
                        } catch (e: Exception) {
                            loading = false
                            errorText = e.localizedMessage ?: e.toString()
                            showPlaylistPicker = false
                        }
                    }
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showPlaylistPicker = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
    errorText?.let { message ->
        AlertDialog(
            onDismissRequest = { errorText = null },
            title = { Text(stringResource(R.string.error)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { errorText = null }) { Text(stringResource(R.string.ok)) } }
        )
    }
}

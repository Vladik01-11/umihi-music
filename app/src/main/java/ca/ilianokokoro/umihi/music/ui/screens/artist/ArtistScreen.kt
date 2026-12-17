package ca.ilianokokoro.umihi.music.ui.screens.artist

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ca.ilianokokoro.umihi.music.R
import ca.ilianokokoro.umihi.music.core.Constants
import ca.ilianokokoro.umihi.music.core.managers.PlayerManager
import ca.ilianokokoro.umihi.music.extensions.resolvedArtistLinks
import ca.ilianokokoro.umihi.music.models.ArtistLink
import ca.ilianokokoro.umihi.music.ui.components.BackButton
import ca.ilianokokoro.umihi.music.ui.components.ErrorMessage
import ca.ilianokokoro.umihi.music.ui.components.LoadingAnimation
import ca.ilianokokoro.umihi.music.ui.components.SquareImage
import ca.ilianokokoro.umihi.music.ui.components.playlist.AlbumActionsMenu
import ca.ilianokokoro.umihi.music.ui.components.playlist.PlaylistListItem
import ca.ilianokokoro.umihi.music.ui.components.song.SongListItem
import ca.ilianokokoro.umihi.music.ui.components.song.VideoListItem
import ca.ilianokokoro.umihi.music.ui.screens.playlist.components.ActionButtons

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ArtistScreen(
    artistId: String,
    artistName: String,
    artistThumbnailHref: String?,
    onBack: () -> Unit,
    onOpenAlbum: (albumId: String, albumTitle: String, albumThumbnailHref: String?) -> Unit,
    onOpenArtist: (artistId: String, artistName: String, artistThumbnailHref: String?) -> Unit = { _, _, _ -> },
    application: Application,
    modifier: Modifier = Modifier,
    artistViewModel: ArtistViewModel = viewModel(
        factory = ArtistViewModel.Factory(
            artistId = artistId,
            initialName = artistName,
            initialThumbnailHref = artistThumbnailHref,
        )
    )
) {
    val uiState by artistViewModel.uiState.collectAsStateWithLifecycle()
    val currentSongId by PlayerManager.currentSongId.collectAsStateWithLifecycle()

    val title = when (val state = uiState.screenState) {
        is ArtistScreenState.Success -> state.artistPage.name.ifBlank { artistName }
        else -> artistName
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    BackButton(onBack = onBack)
                }
            )
        }
    ) { paddingValues ->
        when (val state = uiState.screenState) {
            is ArtistScreenState.Error -> {
                ErrorMessage(
                    ex = state.exception,
                    onRetry = artistViewModel::reload,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                )
            }

            ArtistScreenState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    LoadingAnimation()
                }
            }

            is ArtistScreenState.Success -> {
                val page = state.artistPage
                val pullToRefreshState = rememberPullToRefreshState()

                PullToRefreshBox(
                    isRefreshing = uiState.isRefreshing,
                    state = pullToRefreshState,
                    onRefresh = artistViewModel::reload,
                    indicator = {
                        PullToRefreshDefaults.LoadingIndicator(
                            state = pullToRefreshState,
                            isRefreshing = uiState.isRefreshing,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    },
                    modifier = modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            bottom = Constants.Ui.SCROLLABLE_BOTTOM_PADDING
                        )
                    ) {
                        item {
                            Surface(
                                modifier = Modifier
                                    .padding(horizontal = 6.dp)
                                    .padding(bottom = 12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.large,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp, horizontal = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(180.dp)
                                            .clip(CircleShape)
                                    ) {
                                        SquareImage(
                                            uri = page.thumbnailHref,
                                            contentDescription = page.name,
                                            modifier = Modifier.matchParentSize()
                                        )
                                    }

                                    Text(
                                        text = page.name,
                                        style = MaterialTheme.typography.headlineSmall.copy(
                                            fontWeight = FontWeight.Bold
                                        ),
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    ActionButtons(
                                        buttonEnabled = page.songs.isNotEmpty(),
                                        onPlayClicked = {
                                            PlayerManager.requestPlayerOpen()
                                            artistViewModel.playAll()
                                        },
                                        onShuffleClicked = {
                                            PlayerManager.requestPlayerOpen()
                                            artistViewModel.shuffle()
                                        }
                                    )
                                }
                            }
                        }

                        if (page.songs.isNotEmpty()) {
                            item {
                                SectionTitle(
                                    title = stringResource(R.string.songs_label),
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }

                            items(
                                items = page.songs,
                                key = { song -> "artist_song_${song.youtubeId}" }
                            ) { song ->
                                SongListItem(
                                    song = song,
                                    isCurrentSong = song.youtubeId == currentSongId,
                                    onPress = {
                                        PlayerManager.requestPlayerOpen()
                                        artistViewModel.playSong(song)
                                    },
                                    playNext = {
                                        PlayerManager.addNext(song)
                                    },
                                    addToQueue = {
                                        PlayerManager.addToQueue(song)
                                    },
                                    startMix = {
                                        PlayerManager.requestPlayerOpen()
                                        PlayerManager.playMix(song)
                                    },
                                    onOpenAlbum = song.albumId?.takeIf { it.isNotBlank() }?.let { albumId ->
                                        {
                                            onOpenAlbum(
                                                albumId,
                                                song.albumTitle?.takeIf { it.isNotBlank() } ?: song.title,
                                                null
                                            )
                                        }
                                    },
                                    artistLinksOverride = song.resolvedArtistLinks()
                                        .filter { link -> link.id.isNotBlank() && link.id != artistId },
                                    onArtistLinkClick = song.resolvedArtistLinks()
                                        .filter { link -> link.id.isNotBlank() && link.id != artistId }
                                        .takeIf { it.isNotEmpty() }
                                        ?.let {
                                            { link: ArtistLink ->
                                                onOpenArtist(link.id, link.name, null)
                                            }
                                        }
                                )
                            }
                        }

                        if (page.albums.isNotEmpty()) {
                            item {
                                SectionTitle(
                                    title = stringResource(R.string.albums_label),
                                    modifier = Modifier.padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 20.dp,
                                        bottom = 8.dp
                                    )
                                )
                            }

                            items(
                                items = page.albums,
                                key = { album -> "artist_album_${album.id}" }
                            ) { album ->
                                PlaylistListItem(
                                    playlistInfo = album,
                                    onClick = {
                                        onOpenAlbum(album.id, album.title, album.coverHref)
                                    },
                                    trailingContent = { AlbumActionsMenu(album, application) },
                                    colors = ListItemDefaults.colors()
                                )
                            }
                        }

                        if (page.singles.isNotEmpty()) {
                            item {
                                SectionTitle(
                                    title = stringResource(R.string.singles_label),
                                    modifier = Modifier.padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 20.dp,
                                        bottom = 8.dp
                                    )
                                )
                            }

                            items(
                                items = page.singles,
                                key = { single -> "artist_single_${single.id}" }
                            ) { single ->
                                PlaylistListItem(
                                    playlistInfo = single,
                                    onClick = {
                                        onOpenAlbum(single.id, single.title, single.coverHref)
                                    },
                                    trailingContent = { AlbumActionsMenu(single, application) },
                                    colors = ListItemDefaults.colors()
                                )
                            }
                        }

                        if (page.playlists.isNotEmpty()) {
                            item {
                                SectionTitle(
                                    title = stringResource(R.string.playlists),
                                    modifier = Modifier.padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 20.dp,
                                        bottom = 8.dp
                                    )
                                )
                            }

                            items(
                                items = page.playlists,
                                key = { playlist -> "artist_playlist_${playlist.id}" }
                            ) { playlist ->
                                PlaylistListItem(
                                    playlistInfo = playlist,
                                    onClick = {
                                        onOpenAlbum(playlist.id, playlist.title, playlist.coverHref)
                                    },
                                    colors = ListItemDefaults.colors()
                                )
                            }
                        }

                        if (page.videos.isNotEmpty()) {
                            item {
                                SectionTitle(
                                    title = stringResource(R.string.videos_label),
                                    modifier = Modifier.padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 20.dp,
                                        bottom = 8.dp
                                    )
                                )
                            }

                            items(
                                items = page.videos,
                                key = { video -> "artist_video_${video.videoId}" }
                            ) { video ->
                                VideoListItem(
                                    video = video,
                                    onPress = {
                                        PlayerManager.requestPlayerOpen()
                                        artistViewModel.playVideo(video)
                                    },
                                    onChannelClick = video.channelId
                                        ?.takeIf { it.isNotBlank() && it != artistId }
                                        ?.let { id ->
                                            {
                                                onOpenArtist(
                                                    id,
                                                    video.channelName,
                                                    null
                                                )
                                            }
                                        }
                                )
                            }
                        }

                        if (page.songs.isEmpty() && page.albums.isEmpty() && page.singles.isEmpty() && page.videos.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.no_results),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(32.dp),
                                    textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        modifier = modifier,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onSurface
    )
}

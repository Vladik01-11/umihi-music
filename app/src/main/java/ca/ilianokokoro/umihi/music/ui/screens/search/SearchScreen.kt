package ca.ilianokokoro.umihi.music.ui.screens.search

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AppBarWithSearch
import androidx.compose.material3.ExpandedDockedSearchBarWithGap
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSearchBarWithGapState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ca.ilianokokoro.umihi.music.R
import ca.ilianokokoro.umihi.music.core.Constants
import ca.ilianokokoro.umihi.music.core.managers.PlayerManager
import ca.ilianokokoro.umihi.music.extensions.resolvedArtistLinks
import ca.ilianokokoro.umihi.music.models.ArtistLink
import ca.ilianokokoro.umihi.music.models.PlaylistInfo
import ca.ilianokokoro.umihi.music.models.SearchAlbumResult
import ca.ilianokokoro.umihi.music.models.SearchEntry
import ca.ilianokokoro.umihi.music.models.SearchFilter
import ca.ilianokokoro.umihi.music.models.SearchResults
import ca.ilianokokoro.umihi.music.models.Song
import ca.ilianokokoro.umihi.music.ui.components.ErrorMessage
import ca.ilianokokoro.umihi.music.ui.components.LoadingAnimation
import ca.ilianokokoro.umihi.music.ui.components.SquareImage
import ca.ilianokokoro.umihi.music.ui.components.bottomsheet.addtoplaylist.AddToPlaylistBottomSheet
import ca.ilianokokoro.umihi.music.ui.components.playlist.AlbumActionsMenu
import ca.ilianokokoro.umihi.music.ui.components.playlist.PlaylistListItem
import ca.ilianokokoro.umihi.music.ui.components.song.SongListItem
import ca.ilianokokoro.umihi.music.ui.components.song.VideoListItem
import ca.ilianokokoro.umihi.music.ui.icons.close
import ca.ilianokokoro.umihi.music.ui.icons.search
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    application: Application,
    onOpenArtist: (artistId: String, artistName: String) -> Unit = { _, _ -> },
    onOpenAlbum: (albumId: String, albumTitle: String, albumThumbnailHref: String?) -> Unit = { _, _, _ -> },
    searchViewModel: SearchViewModel = viewModel(
        factory = SearchViewModel.Factory(application = application)
    )
) {
    val uiState = searchViewModel.uiState.collectAsStateWithLifecycle().value
    val currentSongId = PlayerManager.currentSongId.collectAsStateWithLifecycle().value
    val isLoggedIn = uiState.isLoggedIn

    var addToPlaylistSong by remember { mutableStateOf<Song?>(null) }

    val textFieldState = remember { TextFieldState(uiState.search) }
    val searchBarState = rememberSearchBarWithGapState()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    val searchBarColors = SearchBarDefaults.appBarWithSearchColors(
        appBarContainerColor = MaterialTheme.colorScheme.background,
        scrolledAppBarContainerColor = MaterialTheme.colorScheme.background,
        scrolledSearchBarContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )

    LaunchedEffect(textFieldState.text) {
        searchViewModel.onSearchFieldChange(textFieldState.text.toString())
    }

    val inputField: @Composable () -> Unit = {
        SearchBarDefaults.InputField(
            textFieldState = textFieldState,
            searchBarState = searchBarState,
            colors = searchBarColors.searchBarColors.inputFieldColors,
            onSearch = {
                focusManager.clearFocus()
                searchViewModel.search()
                scope.launch {
                    searchBarState.animateToCollapsed()
                }
            },
            placeholder = {
                Text(
                    modifier = Modifier.clearAndSetSemantics {},
                    text = stringResource(R.string.search),
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = search,
                    contentDescription = null,
                )
            },
            trailingIcon = {
                if (textFieldState.text.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            textFieldState.setTextAndPlaceCursorAtEnd("")
                            searchViewModel.onSearchFieldChange("")
                            focusManager.clearFocus()
                            scope.launch {
                                searchBarState.animateToCollapsed()
                            }
                        },
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = close,
                            contentDescription = stringResource(R.string.close),
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
    Scaffold(
        topBar = {
            AppBarWithSearch(
                state = searchBarState,
                colors = searchBarColors,
                inputField = inputField,
            )

            ExpandedDockedSearchBarWithGap(
                state = searchBarState,
                inputField = inputField,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    uiState.suggestions.forEach { suggestion ->
                        ListItem(
                            content = { Text(suggestion) },
                            leadingContent = { Icon(search, contentDescription = null) },
                            shapes = ListItemDefaults.shapes(),
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier =
                                Modifier
                                    .clickable {
                                        textFieldState.setTextAndPlaceCursorAtEnd(suggestion)
                                        searchViewModel.onSearchFieldChange(suggestion)

                                        focusManager.clearFocus()

                                        scope.launch {
                                            searchBarState.animateToCollapsed()
                                        }

                                        searchViewModel.search()
                                    }
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        },
    ) { paddingValues ->
        SearchScreenContent(
            searchViewModel = searchViewModel,
            application = application,
            uiState = uiState,
            isLoggedIn = isLoggedIn,
            currentSongId = currentSongId,
            onAddToPlaylist = { addToPlaylistSong = it },
            onOpenArtist = onOpenArtist,
            onOpenAlbum = onOpenAlbum,
            modifier = Modifier.padding(paddingValues),
        )
    }

    addToPlaylistSong?.let { song ->
        AddToPlaylistBottomSheet(
            song = song,
            application = application,
            onClose = { addToPlaylistSong = null },
        )
    }
}

@Composable
fun SearchScreenContent(
    application: Application,
    searchViewModel: SearchViewModel,
    uiState: SearchState,
    isLoggedIn: Boolean,
    modifier: Modifier = Modifier,
    onAddToPlaylist: (Song) -> Unit = {},
    currentSongId: String? = null,
    onOpenArtist: (artistId: String, artistName: String) -> Unit = { _, _ -> },
    onOpenAlbum: (albumId: String, albumTitle: String, albumThumbnailHref: String?) -> Unit = { _, _, _ -> },
) {
    Column(
        modifier = modifier
            .fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top
    ) {
        SearchFiltersRow(
            selected = uiState.filter,
            onSelect = searchViewModel::setFilter
        )

        when (val screenState = uiState.screenState) {
            is ScreenState.Error -> {
                ErrorMessage(
                    ex = screenState.exception,
                    onRetry = {
                        searchViewModel.search()
                    })
            }

            ScreenState.Loading -> {
                LoadingAnimation()
            }

            is ScreenState.Success -> {
                val results = screenState.results
                val entries = results.items
                if (entries.isNotEmpty()) {
                    val playableSongs = results.songs
                    LazyColumn(
                        verticalArrangement = Arrangement.Top,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        contentPadding = PaddingValues(bottom = Constants.Ui.SCROLLABLE_BOTTOM_PADDING),
                        modifier = Modifier
                            .fillMaxSize()
                    ) {
                        items(
                            items = entries,
                            key = { entry -> entry.key }
                        ) { entry ->
                            when (entry) {
                                is SearchEntry.SongEntry -> {
                                    val song = entry.song
                                    val songIndex = playableSongs.indexOfFirst {
                                        it.youtubeId == song.youtubeId
                                    }.coerceAtLeast(0)
                                    SongListItem(
                                        song = song,
                                        isCurrentSong = song.youtubeId == currentSongId,
                                        onPress = {
                                            PlayerManager.requestPlayerOpen()
                                            PlayerManager.playQueue(
                                                mediaItems = playableSongs.map { it.mediaItem },
                                                startIndex = songIndex
                                            )
                                        },
                                        playNext = {
                                            PlayerManager.addNext(song)
                                        },
                                        addToQueue = {
                                            PlayerManager.addToQueue(song)
                                        },
                                        download = {
                                            searchViewModel.downloadSong(song)
                                        },
                                        deleteDownload = {
                                            searchViewModel.deleteSongDownload(song)
                                        },
                                        addToPlaylist = if (isLoggedIn) {
                                            { onAddToPlaylist(song) }
                                        } else {
                                            null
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
                                        onArtistLinkClick = song.resolvedArtistLinks()
                                            .takeIf { it.isNotEmpty() }
                                            ?.let { links ->
                                                { link: ArtistLink ->
                                                    onOpenArtist(link.id, link.name)
                                                }
                                            }
                                    )
                                }

                                is SearchEntry.VideoEntry -> {
                                    val video = entry.video
                                    VideoListItem(
                                        video = video,
                                        onPress = {
                                            PlayerManager.requestPlayerOpen()
                                            PlayerManager.playQueue(
                                                mediaItems = results.videos.map { it.toSong().mediaItem },
                                                startIndex = results.videos.indexOfFirst {
                                                    it.videoId == video.videoId
                                                }.coerceAtLeast(0)
                                            )
                                        },
                                        onChannelClick = video.channelId
                                            ?.takeIf { it.isNotBlank() }
                                            ?.let { id ->
                                                {
                                                    onOpenArtist(id, video.channelName)
                                                }
                                            }
                                    )
                                }

                                is SearchEntry.AlbumEntry -> {
                                    val album = entry.album
                                    PlaylistListItem(
                                        playlistInfo = album.toPlaylistInfo(),
                                        onClick = {
                                            onOpenAlbum(album.id, album.title, album.thumbnailHref)
                                        },
                                        trailingContent = {
                                            AlbumActionsMenu(album.toPlaylistInfo(), application)
                                        },
                                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    )
                                }

                                is SearchEntry.ArtistEntry -> {
                                    val artist = entry.artist
                                    ChannelListItem(
                                        name = artist.name,
                                        subtitle = artist.subtitle,
                                        thumbnailHref = artist.thumbnailHref,
                                        onClick = {
                                            onOpenArtist(artist.id, artist.name)
                                        }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center

                    ) {
                        Text(stringResource(R.string.no_results))
                    }
                }
            }
        }
    }

}

@Composable
private fun SearchFiltersRow(
    selected: SearchFilter,
    onSelect: (SearchFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selected == SearchFilter.ALL,
            onClick = { onSelect(SearchFilter.ALL) },
            label = { Text(stringResource(R.string.search_filter_all)) },
        )
        FilterChip(
            selected = selected == SearchFilter.VIDEOS,
            onClick = { onSelect(SearchFilter.VIDEOS) },
            label = { Text(stringResource(R.string.search_filter_videos)) },
        )
    }
}

@Composable
private fun ChannelListItem(
    name: String,
    subtitle: String,
    thumbnailHref: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        onClick = onClick,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.fillMaxWidth(),
        leadingContent = {
            SquareImage(
                uri = thumbnailHref,
                contentDescription = name,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape),
                cornerRadius = 24.dp,
            )
        },
        content = {
            Text(
                text = name,
                maxLines = 1,
                style = MaterialTheme.typography.titleMedium,
            )
        },
        supportingContent = {
            Text(
                text = subtitle,
                maxLines = 1,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

private fun SearchAlbumResult.toPlaylistInfo(): PlaylistInfo =
    PlaylistInfo(
        id = id,
        title = title,
        coverHref = thumbnailHref,
    )

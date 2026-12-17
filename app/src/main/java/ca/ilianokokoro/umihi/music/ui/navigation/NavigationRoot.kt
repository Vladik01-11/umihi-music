package ca.ilianokokoro.umihi.music.ui.navigation

import android.app.Application
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import ca.ilianokokoro.umihi.music.R
import ca.ilianokokoro.umihi.music.core.Constants
import ca.ilianokokoro.umihi.music.core.helpers.LogHelper.printe
import ca.ilianokokoro.umihi.music.core.managers.PlayerManager
import ca.ilianokokoro.umihi.music.models.PlaylistInfo
import ca.ilianokokoro.umihi.music.ui.components.miniplayer.ExpandablePlayer
import ca.ilianokokoro.umihi.music.ui.navigation.viewmodels.SharedViewModel
import ca.ilianokokoro.umihi.music.ui.screens.artist.ArtistScreen
import ca.ilianokokoro.umihi.music.ui.screens.auth.AuthScreen
import ca.ilianokokoro.umihi.music.ui.screens.home.HomeScreen
import ca.ilianokokoro.umihi.music.ui.screens.playlist.PlaylistScreen
import ca.ilianokokoro.umihi.music.ui.screens.search.SearchScreen
import ca.ilianokokoro.umihi.music.ui.screens.settings.SettingsScreen


@Composable
fun NavigationRoot(modifier: Modifier = Modifier) {
    val sharedViewModel: SharedViewModel = viewModel()
    val backStack = rememberNavBackStack(HomeScreenKey)
    val app = LocalContext.current.applicationContext as Application
    val currentScreen = backStack.last()
    val screenConfig = rememberScreenUiConfig(currentScreen)

    var bottomBarHeightPixels by remember { mutableIntStateOf(0) }
    val bottomBarHeightDp = with(LocalDensity.current) { bottomBarHeightPixels.toDp() }

    val openArtist: (artistId: String, artistName: String, artistThumbnailHref: String?) -> Unit =
        { id, name, thumb ->
            if (id.isNotBlank()) {
                val last = backStack.lastOrNull()
                val alreadyOpen = last is ArtistScreenKey && last.artistId == id
                if (!alreadyOpen) {
                    backStack.add(
                        ArtistScreenKey(
                            artistId = id,
                            artistName = name,
                            artistThumbnailHref = thumb
                        )
                    )
                }
            }
        }

    val openAlbum: (albumId: String, albumTitle: String, albumThumbnailHref: String?) -> Unit =
        { id, title, thumb ->
            if (id.isNotBlank()) {
                val last = backStack.lastOrNull()
                val alreadyOpen = last is PlaylistScreenKey && last.playlistInfo.id == id
                if (!alreadyOpen) {
                    backStack.add(
                        PlaylistScreenKey(
                            playlistInfo = PlaylistInfo(
                                id = id,
                                title = title,
                                coverHref = thumb.orEmpty()
                            )
                        )
                    )
                }
            }
        }

    LaunchedEffect(Unit) {
        ExternalNavigation.events.collect { key ->
            val last = backStack.lastOrNull()
            val duplicate = when {
                key is ArtistScreenKey && last is ArtistScreenKey -> last.artistId == key.artistId
                key is PlaylistScreenKey && last is PlaylistScreenKey ->
                    last.playlistInfo.id == key.playlistInfo.id

                else -> false
            }
            if (!duplicate) {
                backStack.add(key)
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0),
    ) { paddingValues ->

        val miniPlayerBottomPadding by animateDpAsState(
            targetValue = if (!screenConfig.showBottomBar) {
                WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            } else {
                bottomBarHeightDp
            },
            animationSpec = tween(Constants.Animation.NAVIGATION_DURATION)
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                // TEMP fix for horizontal insets for accessibility. Is a bit ugly but its easy for now
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                )
                .padding(paddingValues)
        ) {

            NavDisplay(
                modifier = Modifier
                    .fillMaxSize(),
                backStack = backStack,
                onBack = backStack::safePop,
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
                transitionSpec = {
                    (scaleIn(
                        animationSpec = tween(Constants.Animation.NAVIGATION_DURATION),
                        initialScale = 0.85f
                    ) +
                            fadeIn(animationSpec = tween(Constants.Animation.NAVIGATION_DURATION))) togetherWith
                            (scaleOut(
                                animationSpec = tween(Constants.Animation.NAVIGATION_DURATION),
                                targetScale = 1.1f
                            ) +
                                    fadeOut(animationSpec = tween(Constants.Animation.NAVIGATION_DURATION)))
                },
                popTransitionSpec = {
                    (scaleIn(
                        animationSpec = tween(Constants.Animation.NAVIGATION_DURATION),
                        initialScale = 1.1f
                    ) +
                            fadeIn(animationSpec = tween(Constants.Animation.NAVIGATION_DURATION))) togetherWith
                            (scaleOut(
                                animationSpec = tween(Constants.Animation.NAVIGATION_DURATION),
                                targetScale = 0.85f
                            ) +
                                    fadeOut(animationSpec = tween(Constants.Animation.NAVIGATION_DURATION)))
                },
                predictivePopTransitionSpec = {
                    (scaleIn(
                        animationSpec = tween(Constants.Animation.NAVIGATION_DURATION),
                        initialScale = 1.1f
                    ) +
                            fadeIn(animationSpec = tween(Constants.Animation.NAVIGATION_DURATION))) togetherWith
                            (scaleOut(
                                animationSpec = tween(Constants.Animation.NAVIGATION_DURATION),
                                targetScale = 0.85f
                            ) +
                                    fadeOut(animationSpec = tween(Constants.Animation.NAVIGATION_DURATION)))
                },
                entryProvider = { key ->
                    when (key) {

                        is HomeScreenKey -> NavEntry(key) {
                            HomeScreen(
                                sharedViewModel = sharedViewModel,
                                onPlaylistPressed = { playlist ->
                                    backStack.add(PlaylistScreenKey(playlistInfo = playlist))
                                },
                                openSettings = { backStack.add(SettingsScreenKey) },
                                onLoginPressed = { backStack.add(AuthScreenKey) },
                                miniPlayerBottomPadding = miniPlayerBottomPadding,
                                application = app
                            )
                        }

                        is SettingsScreenKey -> NavEntry(key) {
                            SettingsScreen(
                                sharedViewModel = sharedViewModel,
                                openAuthScreen = { backStack.add(AuthScreenKey) },
                                application = app,
                                onBack = backStack::safePop,

                                )
                        }

                        is PlaylistScreenKey -> NavEntry(key) {
                            PlaylistScreen(
                                sharedViewModel = sharedViewModel,
                                playlistInfo = key.playlistInfo,
                                fallbackArtistId = key.artistId,
                                fallbackArtistName = key.artistName,
                                onBack = backStack::safePop,
                                onOpenArtist = { artistId, artistName ->
                                    openArtist(artistId, artistName, null)
                                },
                                onOpenAlbum = { albumId, albumTitle, albumThumbnailHref ->
                                    if (albumId.isNotBlank()) {
                                        val last = backStack.lastOrNull()
                                        if (last !is PlaylistScreenKey || last.playlistInfo.id != albumId) {
                                            backStack.add(
                                                PlaylistScreenKey(
                                                    playlistInfo = PlaylistInfo(
                                                        id = albumId,
                                                        title = albumTitle,
                                                        coverHref = albumThumbnailHref.orEmpty()
                                                    )
                                                )
                                            )
                                        }
                                    }
                                },
                                application = app
                            )
                        }

                        is ArtistScreenKey -> NavEntry(key) {
                            ArtistScreen(
                                artistId = key.artistId,
                                artistName = key.artistName,
                                artistThumbnailHref = key.artistThumbnailHref,
                                onBack = backStack::safePop,
                                onOpenAlbum = { albumId, albumTitle, albumThumbnailHref ->
                                    if (albumId.isNotBlank()) {
                                        val last = backStack.lastOrNull()
                                        val alreadyOpen =
                                            last is PlaylistScreenKey && last.playlistInfo.id == albumId
                                        if (!alreadyOpen) {
                                            backStack.add(
                                                PlaylistScreenKey(
                                                    playlistInfo = PlaylistInfo(
                                                        id = albumId,
                                                        title = albumTitle,
                                                        coverHref = albumThumbnailHref.orEmpty()
                                                    ),
                                                    artistId = key.artistId,
                                                    artistName = key.artistName,
                                                )
                                            )
                                        }
                                    }
                                },
                                onOpenArtist = { artistId, artistName, thumb ->
                                    openArtist(artistId, artistName, thumb)
                                },
                                application = app
                            )
                        }

                        is AuthScreenKey -> NavEntry(key) {
                            AuthScreen(
                                onBack = backStack::safePop,
                                sharedViewModel = sharedViewModel,
                                application = app
                            )
                        }

                        is SearchScreenKey -> NavEntry(key) {
                            SearchScreen(
                                application = app,
                                onOpenArtist = { artistId, artistName ->
                                    openArtist(artistId, artistName, null)
                                },
                                onOpenAlbum = { albumId, albumTitle, albumThumbnailHref ->
                                    openAlbum(albumId, albumTitle, albumThumbnailHref)
                                },
                            )
                        }

                        else -> throw RuntimeException(
                            app.getString(
                                R.string.invalid_navkey,
                                key
                            )
                        )
                    }
                }
            )

            ExpandablePlayer(
                onClose = PlayerManager::clearQueue,
                bottomPadding = miniPlayerBottomPadding,
                application = app,
                onOpenArtist = { artistId, artistName ->
                    openArtist(artistId, artistName, null)
                },
                onOpenAlbum = { albumId, albumTitle, albumThumbnailHref ->
                    openAlbum(albumId, albumTitle, albumThumbnailHref)
                },
            ) {
                AnimatedVisibility(
                    visible = screenConfig.showBottomBar,
                    enter = slideInVertically(
                        animationSpec = tween(Constants.Animation.NAVIGATION_DURATION),
                        initialOffsetY = { it }
                    ),
                    exit = slideOutVertically(
                        animationSpec = tween(Constants.Animation.NAVIGATION_DURATION),
                        targetOffsetY = { it }
                    ),
                ) {
                    BottomNavigationBar(
                        currentTab = screenConfig.selectedTab,
                        onTabSelected = { key ->
                            if (backStack.last() != key) {
                                backStack.add(key)
                            }
                        },
                        modifier = Modifier.onSizeChanged { bottomBarHeightPixels = it.height }
                    )
                }
            }
        }

    }
}


fun NavBackStack<NavKey>.safePop() {
    if (this.size > 1) {
        this.removeLastOrNull()
    } else {
        printe("Backstack Pop was called unsafely")
    }
}
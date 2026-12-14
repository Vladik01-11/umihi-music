package ca.ilianokokoro.umihi.music.ui.screens.artist

import ca.ilianokokoro.umihi.music.models.ArtistPage

data class ArtistState(
    val screenState: ArtistScreenState = ArtistScreenState.Loading,
    val isRefreshing: Boolean = false,
)

sealed class ArtistScreenState {
    data object Loading : ArtistScreenState()
    data class Success(val artistPage: ArtistPage) : ArtistScreenState()
    data class Error(val exception: Exception) : ArtistScreenState()
}

package ca.ilianokokoro.umihi.music.ui.screens.search

import ca.ilianokokoro.umihi.music.models.SearchFilter
import ca.ilianokokoro.umihi.music.models.SearchResults


data class SearchState(
    val search: String = String(),
    val suggestions: List<String> = listOf(),
    val screenState: ScreenState = ScreenState.Success(),
    val isLoggedIn: Boolean = false,
    val filter: SearchFilter = SearchFilter.ALL,
)


sealed class ScreenState {
    data class Success(
        val results: SearchResults = SearchResults()
    ) : ScreenState()

    data object Loading : ScreenState()
    data class Error(val exception: Exception) : ScreenState()
}

package ca.ilianokokoro.umihi.music.ui.screens.search


import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ca.ilianokokoro.umihi.music.core.ApiResult
import ca.ilianokokoro.umihi.music.data.repositories.DatastoreRepository
import ca.ilianokokoro.umihi.music.data.repositories.DownloadRepository
import ca.ilianokokoro.umihi.music.data.repositories.SongRepository
import ca.ilianokokoro.umihi.music.models.SearchFilter
import ca.ilianokokoro.umihi.music.models.SearchResults
import ca.ilianokokoro.umihi.music.models.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SearchViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(SearchState())
    val uiState = _uiState.asStateFlow()

    private val datastoreRepository = DatastoreRepository(application)
    val songRepository = SongRepository(application)
    private val downloadRepository = DownloadRepository(application)

    private var searchJob: Job? = null
    private var currentQuery: String = ""

    init {
        observeLoginState()
    }

    private fun observeLoginState() {
        viewModelScope.launch {
            datastoreRepository.cookies.collect { cookies ->
                _uiState.update { it.copy(isLoggedIn = cookies.isNotEmpty()) }
            }
        }
    }

    fun search() {
        currentQuery = _uiState.value.search
        executeSearch()
    }

    /** Switches between the unfiltered ("All") results and the videos-only filter. */
    fun setFilter(filter: SearchFilter) {
        if (_uiState.value.filter == filter) {
            return
        }
        _uiState.update { it.copy(filter = filter) }
        if (currentQuery.isNotBlank() || _uiState.value.search.isNotBlank()) {
            currentQuery = _uiState.value.search
            executeSearch()
        }
    }

    private fun executeSearch() {
        searchJob?.cancel()
        val query = currentQuery

        if (query.isBlank()) {
            _uiState.update {
                it.copy(screenState = ScreenState.Success(results = SearchResults()))
            }
            return
        }

        searchJob = viewModelScope.launch {
            val videosOnly = _uiState.value.filter == SearchFilter.VIDEOS
            songRepository.searchAll(query, videosOnly = videosOnly).collect { apiResult ->
                _uiState.update { currentState ->
                    currentState.copy(
                        screenState = when (apiResult) {
                            ApiResult.Loading -> ScreenState.Loading
                            is ApiResult.Error -> ScreenState.Error(apiResult.exception)
                            is ApiResult.Success -> ScreenState.Success(results = apiResult.data)
                        }
                    )
                }
            }
        }
    }

    fun downloadSong(song: Song) {
        viewModelScope.launch {
            val settings = datastoreRepository.getSettings()
            downloadRepository.downloadSong(song, settings.downloadOnMetered)
        }
    }

    fun deleteSongDownload(song: Song) {
        if (!song.downloaded) {
            return
        }
        viewModelScope.launch {
            downloadRepository.deleteSong(song)
        }
    }

    fun onSearchFieldChange(newValue: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(search = newValue)
            }

            songRepository.searchAutocomplete(newValue).collect { apiResult ->
                _uiState.update {
                    _uiState.value.copy(
                        suggestions = when (apiResult) {
                            is ApiResult.Success -> {
                                apiResult.data
                            }

                            is ApiResult.Error -> listOf()
                            ApiResult.Loading -> _uiState.value.suggestions
                        }
                    )
                }
            }
        }
    }


    companion object {
        fun Factory(application: Application): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SearchViewModel(application)
            }
        }
    }
}

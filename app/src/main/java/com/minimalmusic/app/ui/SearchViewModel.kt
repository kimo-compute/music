package com.minimalmusic.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.minimalmusic.app.data.youtube.YouTubeRepository
import com.minimalmusic.app.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val isOpen: Boolean = false,
    val query: String = "",
    val suggestions: List<String> = emptyList(),
    val results: List<Track> = emptyList(),
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val errorMessage: String? = null,
)

class SearchViewModel(
    private val repository: YouTubeRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private val queryFlow = MutableStateFlow("")
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            queryFlow
                .debounce(250L)
                .map { it.trim() }
                .distinctUntilChanged()
                .collectLatest { query ->
                    if (query.length < 2) {
                        _state.update { it.copy(suggestions = emptyList()) }
                        return@collectLatest
                    }
                    val suggestions =
                        runCatching { repository.suggestions(query) }
                            .getOrDefault(emptyList())
                    if (_state.value.isOpen &&
                        _state.value.query.trim() == query &&
                        !_state.value.isSearching &&
                        !_state.value.hasSearched
                    ) {
                        _state.update { it.copy(suggestions = suggestions) }
                    }
                }
        }
    }

    fun open() {
        _state.update { it.copy(isOpen = true) }
    }

    fun close() {
        searchJob?.cancel()
        searchJob = null
        queryFlow.value = ""
        _state.value = SearchUiState()
    }

    fun onQueryChange(value: String) {
        searchJob?.cancel()
        searchJob = null
        _state.update {
            it.copy(
                query = value,
                suggestions = if (value.trim().length < 2) emptyList() else it.suggestions,
                results = emptyList(),
                isSearching = false,
                hasSearched = false,
                errorMessage = null,
            )
        }
        queryFlow.value = value
    }

    fun submit(query: String = _state.value.query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        searchJob?.cancel()
        queryFlow.value = ""
        _state.update {
            it.copy(
                query = trimmed,
                suggestions = emptyList(),
                results = emptyList(),
                isSearching = true,
                hasSearched = true,
                errorMessage = null,
            )
        }
        searchJob =
            viewModelScope.launch {
                try {
                    val results = repository.search(trimmed)
                    _state.update { it.copy(results = results, isSearching = false, hasSearched = true) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    _state.update {
                        it.copy(
                            isSearching = false,
                            errorMessage = "Couldn't search right now. Check your connection.",
                        )
                    }
                }
            }
    }

    fun onSuggestionSelected(suggestion: String) {
        submit(suggestion)
    }
}

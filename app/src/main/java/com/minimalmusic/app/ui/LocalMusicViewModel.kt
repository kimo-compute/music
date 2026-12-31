package com.minimalmusic.app.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.minimalmusic.app.data.SettingsRepository
import com.minimalmusic.app.data.local.LocalMusicRepository
import com.minimalmusic.app.data.local.ScanOutcome
import com.minimalmusic.app.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LocalScanState(
    val isScanning: Boolean = false,
    val discovered: Int = 0,
    val permissionRevoked: Boolean = false,
    val errorMessage: String? = null,
)

class LocalMusicViewModel(
    private val repository: LocalMusicRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    val tracks: StateFlow<List<Track>> =
        repository.tracks.flowOn(Dispatchers.Default).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    private val _scanState = MutableStateFlow(LocalScanState())
    val scanState: StateFlow<LocalScanState> = _scanState.asStateFlow()

    private var scanJob: Job? = null

    init {
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.localFolderUri }
                .distinctUntilChanged()
                .collect { uri ->
                    val revoked = uri != null && !repository.hasPermission(uri)
                    _scanState.update { current ->
                        if (current.isScanning) {
                            current
                        } else {
                            current.copy(
                                permissionRevoked = revoked,
                                errorMessage =
                                    when {
                                        revoked -> "Folder access was revoked. Select the folder again."
                                        current.permissionRevoked -> null
                                        else -> current.errorMessage
                                    },
                            )
                        }
                    }
                }
        }
    }

    fun scan() {
        if (_scanState.value.isScanning) return
        scanJob?.cancel()
        scanJob =
            viewModelScope.launch {
                val folderUri = settingsRepository.currentSettings().localFolderUri
                if (folderUri == null) {
                    _scanState.value = LocalScanState(errorMessage = "Select a music folder first.")
                    return@launch
                }
                _scanState.value = LocalScanState(isScanning = true)
                val outcome =
                    repository.scan(Uri.parse(folderUri)) { count ->
                        _scanState.update { current ->
                            if (current.isScanning) current.copy(discovered = count) else current
                        }
                    }
                _scanState.value =
                    when (outcome) {
                        is ScanOutcome.Success -> LocalScanState()
                        ScanOutcome.PermissionRevoked -> {
                            LocalScanState(
                                permissionRevoked = true,
                                errorMessage = "Folder access was revoked. Select the folder again.",
                            )
                        }

                        is ScanOutcome.Failure -> {
                            LocalScanState(errorMessage = "Couldn't scan this folder. Try again.")
                        }
                    }
            }
    }

    fun clearError() {
        _scanState.update { it.copy(errorMessage = null) }
    }
}

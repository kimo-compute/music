package com.minimalmusic.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class AppSettings(
    val localFolderUri: String? = null,
    val localFolderName: String? = null,
    val downloadFolderUri: String? = null,
    val downloadFolderName: String? = null,
) {
    val downloadLabel: String
        get() = downloadFolderName?.takeIf { it.isNotBlank() } ?: DEFAULT_DOWNLOAD_LABEL

    companion object {
        const val DEFAULT_DOWNLOAD_LABEL = "Music/MinimalMusic"
    }
}

class SettingsRepository(
    private val context: Context,
) {
    private object Keys {
        val LOCAL_FOLDER_URI = stringPreferencesKey("local_folder_uri")
        val LOCAL_FOLDER_NAME = stringPreferencesKey("local_folder_name")
        val DOWNLOAD_FOLDER_URI = stringPreferencesKey("download_folder_uri")
        val DOWNLOAD_FOLDER_NAME = stringPreferencesKey("download_folder_name")
    }

    val settings: Flow<AppSettings> =
        context.settingsDataStore.data
            .catch { error ->
                if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw error
            }.map { preferences ->
                AppSettings(
                    localFolderUri = preferences[Keys.LOCAL_FOLDER_URI],
                    localFolderName = preferences[Keys.LOCAL_FOLDER_NAME],
                    downloadFolderUri = preferences[Keys.DOWNLOAD_FOLDER_URI],
                    downloadFolderName = preferences[Keys.DOWNLOAD_FOLDER_NAME],
                )
            }

    suspend fun currentSettings(): AppSettings = settings.first()

    suspend fun setLocalFolder(uri: String, name: String) {
        context.settingsDataStore.edit { preferences ->
            preferences[Keys.LOCAL_FOLDER_URI] = uri
            preferences[Keys.LOCAL_FOLDER_NAME] = name
        }
    }

    suspend fun clearLocalFolder() {
        context.settingsDataStore.edit { preferences ->
            preferences.remove(Keys.LOCAL_FOLDER_URI)
            preferences.remove(Keys.LOCAL_FOLDER_NAME)
        }
    }

    suspend fun setDownloadFolder(uri: String, name: String) {
        context.settingsDataStore.edit { preferences ->
            preferences[Keys.DOWNLOAD_FOLDER_URI] = uri
            preferences[Keys.DOWNLOAD_FOLDER_NAME] = name
        }
    }

    suspend fun clearDownloadFolder() {
        context.settingsDataStore.edit { preferences ->
            preferences.remove(Keys.DOWNLOAD_FOLDER_URI)
            preferences.remove(Keys.DOWNLOAD_FOLDER_NAME)
        }
    }
}

package de.memoryscan.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class Resolution(val label: String) { MAX("Maximal"), MEDIUM("Mittel"), SMALL("Klein") }

enum class PhotoType(val label: String) { COLOR("Farbe"), BLACK_WHITE("S/W") }

enum class LightMode(val label: String) { OFF("Aus"), FLASH("Blitz"), TORCH("Dauerlicht") }

data class CameraSettings(
    val resolution: Resolution = Resolution.MAX,
    val photoType: PhotoType = PhotoType.COLOR,
    val light: LightMode = LightMode.OFF,
)

data class AppSettings(
    val camera: CameraSettings = CameraSettings(),
    /** Selbst gewählter Ordner oder null für Pictures/MemoryScan. */
    val folderUri: String? = null,
    /** Der gewählte Ordner war beim letzten Speichern nicht erreichbar. */
    val folderUnavailable: Boolean = false,
)

private val Context.dataStore by preferencesDataStore("settings")

class SettingsStore(private val context: Context) {
    private val resolution = stringPreferencesKey("resolution")
    private val photoType = stringPreferencesKey("photoType")
    private val light = stringPreferencesKey("light")
    private val folder = stringPreferencesKey("folder")
    private val unavailable = booleanPreferencesKey("folderUnavailable")

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            camera = CameraSettings(
                resolution = Resolution.entries.find { it.name == p[resolution] } ?: Resolution.MAX,
                photoType = PhotoType.entries.find { it.name == p[photoType] } ?: PhotoType.COLOR,
                light = LightMode.entries.find { it.name == p[light] } ?: LightMode.OFF,
            ),
            folderUri = p[folder],
            folderUnavailable = p[unavailable] ?: false,
        )
    }

    suspend fun setCamera(camera: CameraSettings) {
        context.dataStore.edit {
            it[resolution] = camera.resolution.name
            it[photoType] = camera.photoType.name
            it[light] = camera.light.name
        }
    }

    suspend fun setFolder(uri: String?) {
        context.dataStore.edit {
            if (uri == null) it.remove(folder) else it[folder] = uri
            it[unavailable] = false
        }
    }

    suspend fun setFolderUnavailable(value: Boolean) {
        context.dataStore.edit { it[unavailable] = value }
    }
}

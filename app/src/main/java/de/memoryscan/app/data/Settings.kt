package de.memoryscan.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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
    /** Farbstiche im Massenscan und bei neuen Aufnahmen im Editor von selbst entfernen. */
    val autoColor: Boolean = true,
    /** Ton, wenn "Auto" ausgelöst hat. */
    val sound: Boolean = true,
    val label: PhotoLabel = PhotoLabel(),
)

private val Context.dataStore by preferencesDataStore("settings")

class SettingsStore(private val context: Context) {
    private val resolution = stringPreferencesKey("resolution")
    private val photoType = stringPreferencesKey("photoType")
    private val light = stringPreferencesKey("light")
    private val folder = stringPreferencesKey("folder")
    private val unavailable = booleanPreferencesKey("folderUnavailable")
    private val autoColor = booleanPreferencesKey("autoColor")
    private val sound = booleanPreferencesKey("sound")
    private val album = stringPreferencesKey("album")
    private val year = intPreferencesKey("year")
    private val month = intPreferencesKey("month")

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            camera = CameraSettings(
                resolution = Resolution.entries.find { it.name == p[resolution] } ?: Resolution.MAX,
                photoType = PhotoType.entries.find { it.name == p[photoType] } ?: PhotoType.COLOR,
                light = LightMode.entries.find { it.name == p[light] } ?: LightMode.OFF,
            ),
            folderUri = p[folder],
            folderUnavailable = p[unavailable] ?: false,
            autoColor = p[autoColor] ?: true,
            sound = p[sound] ?: true,
            label = PhotoLabel(p[album], p[year], p[month]),
        )
    }

    suspend fun setCamera(camera: CameraSettings) {
        context.dataStore.edit {
            it[resolution] = camera.resolution.name
            it[photoType] = camera.photoType.name
            it[light] = camera.light.name
        }
    }

    suspend fun setAutoColor(value: Boolean) {
        context.dataStore.edit { it[autoColor] = value }
    }

    suspend fun setSound(value: Boolean) {
        context.dataStore.edit { it[sound] = value }
    }

    suspend fun setLabel(label: PhotoLabel) {
        context.dataStore.edit {
            if (label.album == null) it.remove(album) else it[album] = label.album
            if (label.year == null) it.remove(year) else it[year] = label.year
            // Ein Monat ohne Jahr ergibt kein Datum.
            if (label.year == null || label.month == null) it.remove(month) else it[month] = label.month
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

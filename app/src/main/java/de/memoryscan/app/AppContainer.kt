package de.memoryscan.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import de.memoryscan.app.data.ImageStore
import de.memoryscan.app.data.ScanDatabase
import de.memoryscan.app.data.ScanRepository
import de.memoryscan.app.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.opencv.android.OpenCVLoader

class AppContainer(context: Context) {
    val settings = SettingsStore(context)
    val images = ImageStore(context, settings)
    private val database = Room.databaseBuilder(context, ScanDatabase::class.java, "scans.db").build()
    val scans = ScanRepository(context, database.scans(), images)
}

class MemoryScanApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        check(OpenCVLoader.initLocal()) { "OpenCV konnte nicht geladen werden" }
        container = AppContainer(this)
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            container.images.createDefaultFolder()
            container.scans.cleanDrafts()
            container.scans.resumePending()
        }
    }
}

val Context.container: AppContainer get() = (applicationContext as MemoryScanApp).container

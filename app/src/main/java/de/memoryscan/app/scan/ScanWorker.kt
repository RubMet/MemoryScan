package de.memoryscan.app.scan

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import de.memoryscan.app.container
import kotlinx.coroutines.CancellationException

/** Arbeitet alle wartenden Massenscans nacheinander ab. */
class ScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        while (applicationContext.container.scans.processNext()) { /* nächster Scan */ }
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Zum Beispiel Speicher voll: Die Aufnahme bleibt erhalten und wird später erneut versucht.
        Log.w("ScanWorker", "Scan konnte nicht gespeichert werden", e)
        Result.retry()
    }
}

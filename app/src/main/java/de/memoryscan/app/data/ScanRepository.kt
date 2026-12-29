package de.memoryscan.app.data

import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import de.memoryscan.app.scan.ColorAdjust
import de.memoryscan.app.scan.PhotoProcessor
import de.memoryscan.app.scan.Quad
import de.memoryscan.app.scan.ScanWorker
import de.memoryscan.app.scan.UnreadableImageException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.opencv.core.CvException
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Fertig verarbeiteter Massenscan. [scanId] ist gesetzt, wenn der Zuschnitt geprüft werden soll. */
data class ScanResult(val uri: Uri, val takenAt: Long, val scanId: Long?)

/** Weg eines Scans von der Aufnahme bis zum fertigen Bild. */
class ScanRepository(
    private val context: Context,
    private val dao: ScanDao,
    private val images: ImageStore,
) {
    private val processing = Mutex()

    val pendingCount: Flow<Int> = dao.pendingCount()
    val toReview: Flow<List<Scan>> = dao.toReview()

    private val _lastResult = MutableStateFlow<ScanResult?>(null)

    /** Zuletzt fertig gewordener Massenscan seit dem App-Start. */
    val lastResult = _lastResult.asStateFlow()

    /** Massenscan-Aufnahmen: bleiben liegen, bis sie verarbeitet sind. */
    private val originals = File(context.filesDir, "originals").apply { mkdirs() }

    /** Aufnahmen und Kopien für den Editor. */
    private val drafts = File(context.cacheDir, "drafts").apply { mkdirs() }

    fun newOriginal(takenAt: Long) = File(originals, "$takenAt.jpg")

    fun newDraft(takenAt: Long) = File(drafts, "$takenAt.jpg")

    fun hasFreeSpace(): Boolean = context.filesDir.usableSpace > MIN_FREE_BYTES

    suspend fun enqueue(
        original: File, photoType: PhotoType, takenAt: Long, label: PhotoLabel = PhotoLabel(), autoColor: Boolean = false,
    ) {
        dao.insert(
            Scan(
                status = ScanStatus.PENDING, originalPath = original.path, photoType = photoType, takenAt = takenAt,
                album = label.album, photoDate = label.exifDate(takenAt), autoColor = autoColor,
            )
        )
        startProcessing()
    }

    /** Nach dem App-Start: Liegengebliebenes sofort versuchen statt auf die Wartezeit nach Fehlern zu warten. */
    suspend fun resumePending() {
        if (pendingCount.first() > 0) startProcessing(ExistingWorkPolicy.REPLACE)
    }

    private fun startProcessing(policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE) {
        val request = OneTimeWorkRequestBuilder<ScanWorker>()
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("scans", policy, request)
    }

    /** Verarbeitet den ältesten wartenden Scan. Liefert false, wenn nichts mehr wartet. */
    suspend fun processNext(): Boolean = processing.withLock { processOldest() }

    private suspend fun processOldest(): Boolean = withContext(Dispatchers.Default) {
        val scan = dao.nextPending() ?: return@withContext false
        val original = File(scan.originalPath)
        if (!original.exists()) {
            dao.delete(scan.id)
            return@withContext true
        }
        val output = tempOutput()
        try {
            val cropped = try {
                val color = ColorAdjust(blackWhite = scan.photoType == PhotoType.BLACK_WHITE)
                PhotoProcessor.processAutomatically(
                    original, output, color, scan.takenAt, scan.photoDate, scan.autoColor,
                )
            } catch (e: Exception) {
                if (e !is UnreadableImageException && e !is CvException) throw e
                // Nicht verarbeitbar: die Aufnahme trotzdem unverändert ablegen statt sie zu verlieren.
                original.copyTo(output, overwrite = true)
                false
            }
            // Speichern und Vermerken gehören zusammen, sonst entstünde nach einem Abbruch ein Duplikat.
            withContext(NonCancellable) {
                val uri = images.save(output, scan.takenAt, scan.album)
                if (cropped) {
                    dao.delete(scan.id)
                    original.delete()
                } else {
                    dao.update(scan.copy(status = ScanStatus.REVIEW, outputUri = uri.toString()))
                }
                _lastResult.value = ScanResult(uri, scan.takenAt, scan.id.takeUnless { cropped })
            }
        } finally {
            output.delete()
        }
        true
    }

    suspend fun scan(id: Long): Scan? = dao.byId(id)

    /** Kopiert ein gespeichertes Bild für den Editor. */
    suspend fun draftOf(uri: Uri): File = withContext(Dispatchers.IO) {
        val file = newDraft(System.currentTimeMillis())
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Bild nicht lesbar")
        input.use { source -> file.outputStream().use { source.copyTo(it) } }
        file
    }

    /** Speichert das Ergebnis des Editors. [replaces] ist das Bild, das dabei ersetzt wird. */
    suspend fun saveEdited(
        source: File, quarterTurns: Int, quad: Quad, color: ColorAdjust,
        takenAt: Long, replaces: Uri?, scanId: Long?, album: String?, photoDate: String?,
    ) = withContext(Dispatchers.Default + NonCancellable) {
        val output = tempOutput()
        try {
            PhotoProcessor.process(source, output, quarterTurns, quad, color, takenAt, photoDate)
            if (replaces != null) images.replace(replaces, output, takenAt, album)
            else images.save(output, takenAt, album)
            if (scanId != null) finishReview(scanId)
            source.delete()
        } finally {
            output.delete()
        }
        Unit
    }

    /** Zuschnitt ist in Ordnung oder erledigt: Original und Markierung werden nicht mehr gebraucht. */
    suspend fun finishReview(id: Long) {
        val scan = dao.byId(id) ?: return
        dao.delete(id)
        File(scan.originalPath).delete()
    }

    /** Wirft einen Massenscan samt Originalaufnahme weg. */
    suspend fun discard(result: ScanResult) {
        images.delete(result.uri)
        result.scanId?.let { finishReview(it) }
        _lastResult.compareAndSet(result, null)
    }

    suspend fun albumOf(uri: Uri): String? = images.albumOf(uri)

    suspend fun rotateImage(uri: Uri): PendingIntent? = images.rotate(uri)

    suspend fun deleteImage(uri: Uri): PendingIntent? = images.delete(uri)

    /** Räumt Editor-Aufnahmen weg, die nach einem Absturz oder Abbruch liegen geblieben sind. */
    suspend fun cleanDrafts() = withContext(Dispatchers.IO) {
        val limit = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        drafts.listFiles()?.filter { it.lastModified() < limit }?.forEach { it.delete() }
        Unit
    }

    /** Aufnahmezeit aus der Bilddatei, damit sie beim Nachbearbeiten erhalten bleibt. */
    suspend fun takenAt(file: File): Long = withContext(Dispatchers.IO) {
        runCatching {
            val date = ExifInterface(file).getAttribute(ExifInterface.TAG_DATETIME)
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(date!!)!!.time
        }.getOrDefault(System.currentTimeMillis())
    }

    /** Aufnahmedatum des Papierfotos, falls es beim Scannen angegeben wurde. */
    suspend fun photoDate(file: File): String? = withContext(Dispatchers.IO) {
        runCatching { ExifInterface(file).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) }.getOrNull()
    }

    private fun tempOutput() = File.createTempFile("out", ".jpg", context.cacheDir)

    private companion object {
        const val MIN_FREE_BYTES = 150L * 1024 * 1024
    }
}

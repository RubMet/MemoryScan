package de.memoryscan.app

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.memoryscan.app.data.PhotoLabel
import de.memoryscan.app.data.PhotoType
import de.memoryscan.app.data.Scan
import de.memoryscan.app.data.ScanDatabase
import de.memoryscan.app.data.ScanStatus
import de.memoryscan.app.scan.ColorAdjust
import de.memoryscan.app.scan.FrameAnalysis
import de.memoryscan.app.scan.PhotoProcessor
import de.memoryscan.app.scan.Quad
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Prüft auf dem Gerät, was auf dem PC nicht testbar ist: OpenCV für Android, Exif und Speicherzugriff. */
@RunWith(AndroidJUnit4::class)
class ScanPipelineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val input = File(context.cacheDir, "test-in.jpg")
    private val output = File(context.cacheDir, "test-out.jpg")

    /** Dunkler Tisch 1500x2000, optional mit einem 1100x800 großen "Foto". */
    private fun writeScene(withPhoto: Boolean) {
        val bitmap = Bitmap.createBitmap(1500, 2000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(45, 42, 40))
        if (withPhoto) {
            val paint = Paint().apply { color = Color.rgb(230, 225, 210) }
            canvas.drawRect(200f, 600f, 1300f, 1400f, paint)
            paint.color = Color.rgb(60, 120, 180)
            canvas.drawRect(280f, 680f, 1220f, 1000f, paint)
        }
        input.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    }

    private fun outputSize() = BitmapFactory.Options().apply { inJustDecodeBounds = true }.let {
        BitmapFactory.decodeFile(output.path, it)
        it.outWidth to it.outHeight
    }

    @Test
    fun cropsPhotoAutomatically() {
        writeScene(withPhoto = true)
        assertTrue(PhotoProcessor.processAutomatically(input, output, ColorAdjust(), 0))
        val (w, h) = outputSize()
        assertEquals(1100f, w.toFloat(), 25f)
        assertEquals(800f, h.toFloat(), 25f)
    }

    @Test
    fun keepsWholeImageWithoutPhoto() {
        writeScene(withPhoto = false)
        assertFalse(PhotoProcessor.processAutomatically(input, output, ColorAdjust(), 0))
        assertEquals(1500 to 2000, outputSize())
    }

    /** Die Live-Vorschau braucht mehrere Auswertungen pro Sekunde, sonst reagiert der Rahmen träge. */
    @Test
    fun analyzesPreviewFramesFastEnough() {
        writeScene(withPhoto = true)
        val full = Imgcodecs.imread(input.path)
        val frame = Mat()
        Imgproc.resize(full, frame, Size(768.0, 1024.0))
        repeat(5) { FrameAnalysis.describe(frame, 0) }
        val start = System.nanoTime()
        repeat(20) { FrameAnalysis.describe(frame, 0) }
        val millis = (System.nanoTime() - start) / 20 / 1_000_000
        Log.i("ScanPipelineTest", "Auswertung pro Vorschaubild: $millis ms")
        assertTrue("$millis ms", millis < 200)
    }

    @Test
    fun rotatesInEditorPath() {
        writeScene(withPhoto = true)
        PhotoProcessor.process(input, output, 1, Quad.full(), ColorAdjust(blackWhite = true), 0)
        assertEquals(2000 to 1500, outputSize())
    }

    @Test
    fun savesListsReplacesAndDeletesInDefaultFolder() = runBlocking {
        val images = context.container.images
        assumeTrue(context.container.settings.settings.first().folderUri == null)
        images.createDefaultFolder()
        @Suppress("DEPRECATION")
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "MemoryScan")
        assertTrue(folder.isDirectory)

        writeScene(withPhoto = true)
        val takenAt = System.currentTimeMillis()
        val uri = images.save(input, takenAt)
        try {
            assertTrue(images.list().any { it.uri == uri })
            assertEquals(uri, images.replace(uri, input, takenAt))
        } finally {
            images.delete(uri)
        }
        assertFalse(images.list().any { it.uri == uri })
    }

    private fun exif(uri: Uri) = context.contentResolver.openInputStream(uri)!!.use { ExifInterface(it) }

    private fun dateTaken(uri: Uri): Long? =
        context.contentResolver.query(uri, arrayOf(MediaStore.Images.Media.DATE_TAKEN), null, null, null)!!.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
        }

    /** Album, Aufnahmedatum und Drehen am gespeicherten Bild, auch für Fotos von vor 1970. */
    @Test
    fun savesAlbumDateAndRotation() = runBlocking {
        val images = context.container.images
        val scans = context.container.scans
        assumeTrue(context.container.settings.settings.first().folderUri == null)
        writeScene(withPhoto = true)
        val album = "Test ${System.nanoTime()}"
        val takenAt = System.currentTimeMillis()
        for (year in listOf(1998, 1955)) {
            val date = PhotoLabel(year = year, month = 7).exifDate(takenAt)!!
            PhotoProcessor.process(input, output, 0, Quad.full(), ColorAdjust(), takenAt, date)
            val uri = images.save(output, takenAt, album)
            try {
                val stored = images.list().first { it.uri == uri }
                assertEquals(album, stored.album)
                assertEquals(album, images.albumOf(uri))
                assertEquals(date, exif(uri).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
                // Android liest das Datum erst kurz nach dem Speichern aus der Datei.
                var tries = 0
                while (dateTaken(uri) == null && tries++ < 25) delay(200)
                Log.i("ScanPipelineTest", "Wartezeit: ${tries * 200} ms, Rohwert ${dateTaken(uri)}")
                val shown = dateTaken(uri)?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).year }
                Log.i("ScanPipelineTest", "Jahr $year erscheint in Foto-Apps unter $shown")
                if (year == 1998) assertEquals(1998, shown)

                assertNull(images.rotate(uri))
                assertEquals(90, exif(uri).rotationDegrees)
                assertEquals(date, exif(uri).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
                assertNull(images.rotate(uri))
                assertEquals(180, exif(uri).rotationDegrees)
                assertNull(images.rotate(uri))

                // Nachbearbeiten: Das Bild ist wirklich gedreht, Datum und Album bleiben.
                val draft = scans.draftOf(uri)
                scans.saveEdited(
                    draft, 0, Quad.full(), ColorAdjust(), takenAt, uri, null, images.albumOf(uri), scans.photoDate(draft),
                )
                assertEquals(0, exif(uri).rotationDegrees)
                assertEquals(2000, width(uri))
                assertEquals(date, exif(uri).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            } finally {
                images.delete(uri)
                deleteAlbumFolder(album)
            }
        }
    }

    /** Löscht nur den eigenen Testordner, und nur wenn er leer ist. */
    private fun deleteAlbumFolder(album: String) {
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "MemoryScan/$album").delete()
    }

    private fun width(uri: Uri) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.let { options ->
        context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options) }
        options.outWidth
    }

    /** Offene Scans aus Version 1.0 müssen das Update überstehen. */
    @Test
    fun keepsOpenScansFromVersion1() = runBlocking {
        val name = "migration-test.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use {
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `scans` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`status` TEXT NOT NULL, `originalPath` TEXT NOT NULL, `photoType` TEXT NOT NULL, " +
                    "`takenAt` INTEGER NOT NULL, `outputUri` TEXT)"
            )
            it.execSQL("INSERT INTO scans VALUES (7, 'PENDING', '/a.jpg', 'BLACK_WHITE', 42, NULL)")
            it.execSQL("INSERT INTO scans VALUES (8, 'REVIEW', '/b.jpg', 'COLOR', 43, 'content://x/1')")
            it.version = 1
        }
        val database = ScanDatabase.open(context, name)
        try {
            val dao = database.scans()
            assertEquals(Scan(7, ScanStatus.PENDING, "/a.jpg", PhotoType.BLACK_WHITE, 42), dao.nextPending())
            assertEquals(Scan(8, ScanStatus.REVIEW, "/b.jpg", PhotoType.COLOR, 43, "content://x/1"), dao.byId(8))
            val id = dao.insert(Scan(0, ScanStatus.PENDING, "/c.jpg", PhotoType.COLOR, 44, null, "Kreta", "1998:01:01 12:00:00", true))
            assertEquals("Kreta", dao.byId(id)?.album)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
        Unit
    }

    /** Ganzer Weg eines Massenscans mit Album, Datum und Farbautomatik, samt Verwerfen. */
    @Test
    fun massScanUsesLabelAndCanBeDiscarded() = runBlocking {
        val scans = context.container.scans
        assumeTrue(context.container.settings.settings.first().folderUri == null)
        writeScene(withPhoto = true)
        val takenAt = System.currentTimeMillis()
        val original = scans.newOriginal(takenAt)
        input.copyTo(original)
        val album = "Test ${System.nanoTime()}"
        scans.enqueue(original, PhotoType.COLOR, takenAt, PhotoLabel(album, 1998), autoColor = true)
        val result = withTimeout(30_000) { scans.lastResult.first { it?.takenAt == takenAt } }!!
        try {
            assertNull(result.scanId)
            assertEquals(album, context.container.images.albumOf(result.uri))
            assertTrue(exif(result.uri).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)!!.startsWith("1998:01:01"))
        } finally {
            scans.discard(result)
            deleteAlbumFolder(album)
        }
        assertNull(scans.lastResult.value)
        assertFalse(context.container.images.list().any { it.uri == result.uri })
        assertFalse(original.exists())
    }
}

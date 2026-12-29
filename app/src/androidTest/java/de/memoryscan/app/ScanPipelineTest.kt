package de.memoryscan.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Environment
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.memoryscan.app.scan.ColorAdjust
import de.memoryscan.app.scan.FrameAnalysis
import de.memoryscan.app.scan.PhotoProcessor
import de.memoryscan.app.scan.Quad
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File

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
}

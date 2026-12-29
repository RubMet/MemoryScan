package de.memoryscan.app.scan

import java.io.File
import java.io.RandomAccessFile

/** Lädt OpenCV für die Tests auf dem PC. */
object DesktopOpenCv {
    /**
     * Der Lader löscht beim Start die entpackten Bibliotheken anderer Prozesse. Da die Testklassen
     * parallel laufen, darf immer nur ein Prozess gleichzeitig entpacken und laden.
     */
    fun load() {
        val lockFile = File(System.getProperty("java.io.tmpdir"), "memoryscan-opencv.lock")
        RandomAccessFile(lockFile, "rw").use { file ->
            file.channel.lock().use { nu.pattern.OpenCV.loadLocally() }
        }
    }
}

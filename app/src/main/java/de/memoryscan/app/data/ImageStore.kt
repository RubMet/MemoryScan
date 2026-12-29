package de.memoryscan.app.data

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.MediaStore.Images.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StoredImage(val uri: Uri, val name: String, val modified: Long)

/** Schreibt und liest die fertigen Bilder, im Standardordner oder im selbst gewählten Ordner. */
class ImageStore(private val context: Context, private val settings: SettingsStore) {
    private val resolver = context.contentResolver

    /** Legt Pictures/MemoryScan an. Ab Android 11 darf die App das ohne zusätzliche Berechtigung. */
    suspend fun createDefaultFolder() = withContext(Dispatchers.IO) {
        @Suppress("DEPRECATION")
        val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        File(pictures, FOLDER).mkdirs()
        Unit
    }

    /**
     * Speichert [jpg] im eingestellten Ordner. Ist der gewählte Ordner nicht mehr erreichbar,
     * landet das Bild im Standardordner, damit kein Scan verloren geht.
     */
    suspend fun save(jpg: File, takenAt: Long): Uri = withContext(Dispatchers.IO) {
        val name = fileName(takenAt)
        val folder = settings.settings.first().folderUri?.let(Uri::parse)
        if (folder != null) {
            if (isWritable(folder)) return@withContext saveToFolder(jpg, name, folder)
            settings.setFolderUnavailable(true)
        }
        saveToPictures(jpg, name, takenAt)
    }

    /** Überschreibt ein vorhandenes Bild. Gehört es der App nicht mehr, entsteht ein neues. */
    suspend fun replace(uri: Uri, jpg: File, takenAt: Long): Uri = withContext(Dispatchers.IO) {
        requireSpace(jpg.length())
        val output = try {
            resolver.openOutputStream(uri, "wt")
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: java.io.FileNotFoundException) {
            null
        }
        if (output == null) return@withContext save(jpg, takenAt)
        output.use { out -> jpg.inputStream().use { it.copyTo(out) } }
        uri
    }

    suspend fun list(): List<StoredImage> = withContext(Dispatchers.IO) {
        val current = settings.settings.first()
        val folder = current.folderUri?.let(Uri::parse)
        when {
            folder == null -> listPictures()
            isWritable(folder) -> listFolder(folder)
            else -> {
                settings.setFolderUnavailable(true)
                listPictures()
            }
        }
    }

    /** Löscht das Bild. Braucht Android dafür eine Bestätigung, wird die passende Anfrage zurückgegeben. */
    suspend fun delete(uri: Uri): PendingIntent? = withContext(Dispatchers.IO) {
        if (DocumentsContract.isDocumentUri(context, uri)) {
            DocumentsContract.deleteDocument(resolver, uri)
            return@withContext null
        }
        try {
            resolver.delete(uri, null, null)
            null
        } catch (_: SecurityException) {
            MediaStore.createDeleteRequest(resolver, listOf(uri))
        }
    }

    /** Lesbarer Name des gewählten Ordners für die Einstellungen. */
    fun folderLabel(folderUri: String?): String {
        if (folderUri == null) return "Pictures/$FOLDER"
        val id = DocumentsContract.getTreeDocumentId(Uri.parse(folderUri))
        return id.substringAfter(':').ifEmpty { id }
    }

    private fun isWritable(folder: Uri): Boolean {
        val granted = resolver.persistedUriPermissions.any { it.uri == folder && it.isWritePermission }
        if (!granted) return false
        return try {
            resolver.query(documentUri(folder), arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)
                ?.use { it.moveToFirst() } ?: false
        } catch (_: Exception) {
            // Je nach Anbieter kommen für gelöschte Ordner unterschiedliche Ausnahmen.
            false
        }
    }

    private fun documentUri(folder: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))

    private fun saveToFolder(jpg: File, name: String, folder: Uri): Uri {
        val uri = DocumentsContract.createDocument(resolver, documentUri(folder), MIME, name)
            ?: throw IOException("Datei konnte im gewählten Ordner nicht angelegt werden")
        try {
            copy(jpg, uri)
        } catch (e: IOException) {
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw e
        }
        return uri
    }

    private fun saveToPictures(jpg: File, name: String, takenAt: Long): Uri {
        val values = ContentValues().apply {
            put(Media.DISPLAY_NAME, name)
            put(Media.MIME_TYPE, MIME)
            put(Media.RELATIVE_PATH, RELATIVE_PATH)
            put(Media.DATE_TAKEN, takenAt)
            put(Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Datei konnte in Pictures/$FOLDER nicht angelegt werden")
        try {
            copy(jpg, uri)
            resolver.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    private fun copy(jpg: File, uri: Uri) {
        val output = resolver.openOutputStream(uri, "w") ?: throw IOException("Datei nicht beschreibbar")
        output.use { out -> jpg.inputStream().use { it.copyTo(out) } }
    }

    /** Beim Überschreiben würde ein voller Speicher sonst das alte Bild zerstören. */
    private fun requireSpace(bytes: Long) {
        @Suppress("DEPRECATION")
        val free = Environment.getExternalStorageDirectory().usableSpace
        if (free < bytes * 2) throw IOException("Zu wenig freier Speicher")
    }

    private fun listPictures(): List<StoredImage> {
        val result = mutableListOf<StoredImage>()
        resolver.query(
            Media.EXTERNAL_CONTENT_URI,
            arrayOf(Media._ID, Media.DISPLAY_NAME, Media.DATE_MODIFIED),
            "${Media.RELATIVE_PATH} = ?", arrayOf(RELATIVE_PATH),
            "${Media.DATE_ADDED} DESC, ${Media._ID} DESC",
        )?.use {
            while (it.moveToNext()) {
                val uri = ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, it.getLong(0))
                result += StoredImage(uri, it.getString(1).orEmpty(), it.getLong(2) * 1000)
            }
        }
        return result
    }

    private fun listFolder(folder: Uri): List<StoredImage> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            folder, DocumentsContract.getTreeDocumentId(folder)
        )
        val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_MIME_TYPE,
        )
        val result = mutableListOf<StoredImage>()
        resolver.query(children, columns, null, null, null)?.use {
            while (it.moveToNext()) {
                if (it.getString(3) != MIME) continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(folder, it.getString(0))
                result += StoredImage(uri, it.getString(1).orEmpty(), it.getLong(2))
            }
        }
        // Der Dateiname enthält den Aufnahmezeitpunkt und bleibt beim Bearbeiten gleich.
        return result.sortedByDescending { it.name }
    }

    companion object {
        const val FOLDER = "MemoryScan"
        private const val MIME = "image/jpeg"
        private val RELATIVE_PATH = "${Environment.DIRECTORY_PICTURES}/$FOLDER/"

        fun fileName(takenAt: Long): String =
            "MemoryScan_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(takenAt)) + ".jpg"
    }
}

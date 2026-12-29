package de.memoryscan.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.TextStyle
import java.util.Locale

/** Angaben zu einem Stapel alter Fotos. Sie gelten für alle Scans, bis man sie ändert. */
data class PhotoLabel(val album: String? = null, val year: Int? = null, val month: Int? = null) {
    val isEmpty: Boolean get() = album == null && year == null

    /** Zum Beispiel "Kreta, Juli 1998". Steht das Jahr schon im Albumnamen, wird es nicht wiederholt. */
    val text: String
        get() {
            val date = year?.let { y -> listOfNotNull(month?.let(::monthName), y.toString()).joinToString(" ") }
            val repeated = month == null && year != null && album?.contains(year.toString()) == true
            return listOfNotNull(album, date.takeUnless { repeated }).joinToString(", ")
        }

    /**
     * Aufnahmedatum in der Schreibweise für Bilddateien, `null` ohne Jahr. Die Uhrzeit ist die des Scans,
     * damit Foto-Apps die Reihenfolge des Stapels beibehalten.
     */
    fun exifDate(takenAt: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
        val y = year ?: return null
        val time = Instant.ofEpochMilli(takenAt).atZone(zone).toLocalTime()
        return LocalDate.of(y, month ?: 1, 1).atTime(time).format(EXIF)
    }

    companion object {
        /** Die ersten Fotos entstanden 1826. */
        const val FIRST_YEAR = 1826
        private const val MAX_ALBUM_LENGTH = 60
        private val EXIF = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.US)
        private val OFFSET = DateTimeFormatter.ofPattern("xxx", Locale.US)
        private val FORBIDDEN = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

        /** Zeitzone zu einem Datum aus [exifDate], zum Beispiel "+01:00". */
        fun exifOffset(exifDate: String, zone: ZoneId = ZoneId.systemDefault()): String? = try {
            LocalDateTime.parse(exifDate, EXIF).atZone(zone).format(OFFSET)
        } catch (_: DateTimeParseException) {
            null
        }

        fun isValidYear(year: Int, today: LocalDate = LocalDate.now()) = year in FIRST_YEAR..today.year

        fun monthName(month: Int): String = Month.of(month).getDisplayName(TextStyle.FULL_STANDALONE, Locale.GERMAN)

        /** Macht aus der Eingabe einen erlaubten Ordnernamen, `null` wenn nichts übrig bleibt. */
        fun cleanAlbum(input: String): String? = input
            .replace(FORBIDDEN, " ")
            .replace(Regex("""\s+"""), " ")
            // Ordner mit Punkt am Anfang sind auf Android unsichtbar.
            .trim { it == ' ' || it == '.' }
            .let { if (it.length > MAX_ALBUM_LENGTH) it.take(MAX_ALBUM_LENGTH).trimEnd(' ', '.') else it }
            // Kein halbes Emoji am Ende stehen lassen.
            .let { if (it.isNotEmpty() && it.last().isHighSurrogate()) it.dropLast(1) else it }
            .ifEmpty { null }
    }
}

package de.memoryscan.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class PhotoLabelTest {
    private val scannedAt = LocalDateTime.of(2026, 12, 29, 14, 5, 9).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun albumNamesBecomeValidFolders() {
        assertEquals("Kreta 1998", PhotoLabel.cleanAlbum("  Kreta   1998 "))
        assertEquals("Oma & Opa's Äcker", PhotoLabel.cleanAlbum("Oma & Opa's Äcker"))
        assertEquals("a b c", PhotoLabel.cleanAlbum("a/b\\c"))
        assertEquals("geheim", PhotoLabel.cleanAlbum("../.geheim"))
        assertEquals("Was war das", PhotoLabel.cleanAlbum("Was: war <das>?"))
        for (empty in listOf("", "   ", "...", "/", "?*")) assertNull(empty, PhotoLabel.cleanAlbum(empty))
    }

    @Test
    fun longAlbumNamesAreCut() {
        assertEquals(60, PhotoLabel.cleanAlbum("x".repeat(300))!!.length)
        // Das 60. Zeichen ist hier die erste Hälfte eines Emojis.
        assertEquals("x".repeat(59), PhotoLabel.cleanAlbum("x".repeat(59) + "😀😀"))
        assertEquals("x".repeat(58), PhotoLabel.cleanAlbum("x".repeat(58) + ". y"))
    }

    @Test
    fun dateUsesTimeOfScan() {
        assertNull(PhotoLabel(album = "Kreta").exifDate(scannedAt, ZoneOffset.UTC))
        assertEquals("1998:01:01 14:05:09", PhotoLabel(year = 1998).exifDate(scannedAt, ZoneOffset.UTC))
        assertEquals("1955:07:01 14:05:09", PhotoLabel(year = 1955, month = 7).exifDate(scannedAt, ZoneOffset.UTC))
    }

    @Test
    fun offsetFollowsZoneOfThatTime() {
        val berlin = ZoneId.of("Europe/Berlin")
        assertEquals("+01:00", PhotoLabel.exifOffset("1998:01:01 14:05:09", berlin))
        assertEquals("+02:00", PhotoLabel.exifOffset("1998:07:01 14:05:09", berlin))
        // Vor der Einführung der Zeitzonen galt Ortszeit mit Sekunden, in Bilddateien sind nur Minuten erlaubt.
        assertEquals("+00:53", PhotoLabel.exifOffset("1880:01:01 14:05:09", berlin))
        assertNull(PhotoLabel.exifOffset("kaputt", berlin))
    }

    @Test
    fun textDoesNotRepeatYear() {
        assertEquals("", PhotoLabel().text)
        assertEquals("Kreta", PhotoLabel("Kreta").text)
        assertEquals("1998", PhotoLabel(year = 1998).text)
        assertEquals("Kreta, 1998", PhotoLabel("Kreta", 1998).text)
        assertEquals("Kreta 1998", PhotoLabel("Kreta 1998", 1998).text)
        assertEquals("Kreta, Juli 1998", PhotoLabel("Kreta", 1998, 7).text)
    }

    @Test
    fun yearMustBePossible() {
        val today = LocalDate.of(2026, 12, 29)
        assertTrue(PhotoLabel.isValidYear(1826, today) && PhotoLabel.isValidYear(2026, today))
        assertFalse(PhotoLabel.isValidYear(1825, today) || PhotoLabel.isValidYear(2027, today))
    }
}

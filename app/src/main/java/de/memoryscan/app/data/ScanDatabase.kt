package de.memoryscan.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

enum class ScanStatus {
    /** Aufgenommen, wartet auf die Verarbeitung im Hintergrund. */
    PENDING,

    /** Unbeschnitten gespeichert, der Zuschnitt soll geprüft werden. */
    REVIEW,
}

/** Offene Scans. Sobald ein Bild fertig ist, verschwindet der Eintrag samt Originalaufnahme. */
@Entity(tableName = "scans")
data class Scan(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val status: ScanStatus,
    val originalPath: String,
    val photoType: PhotoType,
    val takenAt: Long,
    val outputUri: String? = null,
)

@Dao
interface ScanDao {
    @Insert
    suspend fun insert(scan: Scan): Long

    @Update
    suspend fun update(scan: Scan)

    @Query("DELETE FROM scans WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM scans WHERE id = :id")
    suspend fun byId(id: Long): Scan?

    @Query("SELECT * FROM scans WHERE status = 'PENDING' ORDER BY id LIMIT 1")
    suspend fun nextPending(): Scan?

    @Query("SELECT COUNT(*) FROM scans WHERE status = 'PENDING'")
    fun pendingCount(): Flow<Int>

    @Query("SELECT * FROM scans WHERE status = 'REVIEW'")
    fun toReview(): Flow<List<Scan>>
}

@Database(entities = [Scan::class], version = 1, exportSchema = false)
abstract class ScanDatabase : RoomDatabase() {
    abstract fun scans(): ScanDao
}

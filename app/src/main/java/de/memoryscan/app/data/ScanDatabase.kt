package de.memoryscan.app.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    val album: String? = null,
    /** Aufnahmedatum des Papierfotos in Exif-Schreibweise, falls angegeben. */
    val photoDate: String? = null,
    @ColumnInfo(defaultValue = "0") val autoColor: Boolean = false,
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

@Database(entities = [Scan::class], version = 2, exportSchema = false)
abstract class ScanDatabase : RoomDatabase() {
    abstract fun scans(): ScanDao

    companion object {
        /** Ab Version 1.1 der App: Album, Aufnahmedatum und Farbautomatik. */
        private val FROM_1_TO_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE scans ADD COLUMN album TEXT")
                db.execSQL("ALTER TABLE scans ADD COLUMN photoDate TEXT")
                db.execSQL("ALTER TABLE scans ADD COLUMN autoColor INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun open(context: Context, name: String = "scans.db"): ScanDatabase =
            Room.databaseBuilder(context, ScanDatabase::class.java, name).addMigrations(FROM_1_TO_2).build()
    }
}

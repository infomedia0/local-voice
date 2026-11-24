package com.localvoice.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity data class Clip(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMs: Long,
    val path: String,
    val endMs: Long? = null,
    val summary: String? = null,
    /** Display name, default DDMMYY-HH:MM:SS of the start time; user can rename. */
    @ColumnInfo(defaultValue = "") val name: String = "",
    /** [RunStats] JSON: timings, models and speeds for this recording's processing. */
    val stats: String? = null,
)

@Entity(indices = [Index("clipId")]) data class Segment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val clipId: Long,
    val absStartMs: Long,
    val text: String,
)

@Entity data class DaySummary(@PrimaryKey val day: String, val text: String, val createdMs: Long)

@Dao interface VoiceDao {
    @Insert suspend fun insert(c: Clip): Long
    @Insert suspend fun insert(s: Segment)
    @Query("UPDATE Clip SET endMs=:end WHERE id=:id") suspend fun closeClip(id: Long, end: Long)
    @Query("UPDATE Clip SET summary=:s WHERE id=:id") suspend fun setSummary(id: Long, s: String)
    @Query("UPDATE Clip SET name=:name WHERE id=:id") suspend fun rename(id: Long, name: String)
    @Query("UPDATE Clip SET stats=:json WHERE id=:id") suspend fun setStats(id: Long, json: String)
    @Query("DELETE FROM Segment WHERE clipId=:id") suspend fun deleteSegments(id: Long)
    @Query("DELETE FROM Clip WHERE id=:id") suspend fun deleteClip(id: Long)
    @Query("SELECT * FROM Clip ORDER BY startMs DESC") fun clips(): Flow<List<Clip>>
    @Query("SELECT * FROM Clip WHERE id=:id") suspend fun clip(id: Long): Clip?
    @Query("SELECT * FROM Clip WHERE endMs IS NULL") suspend fun openClips(): List<Clip>
    @Query("SELECT * FROM Clip WHERE startMs BETWEEN :from AND :to ORDER BY startMs") suspend fun clipsBetween(from: Long, to: Long): List<Clip>
    @Query("SELECT * FROM Segment WHERE clipId=:id ORDER BY absStartMs") suspend fun segments(id: Long): List<Segment>
    @Query("SELECT * FROM Segment WHERE clipId=:id ORDER BY absStartMs") fun segmentsFlow(id: Long): Flow<List<Segment>>
    @Query("SELECT COUNT(*) FROM Segment WHERE clipId=:id") fun segmentCount(id: Long): Flow<Int>
    @Query("SELECT MAX(absStartMs) FROM Segment WHERE clipId=:id") suspend fun lastSegmentMs(id: Long): Long?
    @Query("SELECT * FROM Clip WHERE endMs IS NOT NULL AND summary IS NULL ORDER BY startMs") suspend fun unsummarized(): List<Clip>
    @Query("SELECT * FROM DaySummary ORDER BY createdMs DESC") fun daySummaries(): Flow<List<DaySummary>>
    @Upsert suspend fun upsert(d: DaySummary)
    @Query("DELETE FROM DaySummary WHERE day=:name") suspend fun deleteDaySummary(name: String)
    @Query("DELETE FROM Segment WHERE clipId IN (SELECT id FROM Clip WHERE startMs < :before)") suspend fun deleteOldSegments(before: Long)
    @Query("SELECT * FROM Clip WHERE startMs < :before") suspend fun oldClips(before: Long): List<Clip>
    @Query("DELETE FROM Clip WHERE startMs < :before") suspend fun deleteOldClips(before: Long)
}

@Database(entities = [Clip::class, Segment::class, DaySummary::class], version = 3, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): VoiceDao
    companion object {
        private val M1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Clip ADD COLUMN name TEXT NOT NULL DEFAULT ''")
            }
        }
        private val M2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) { db.execSQL("ALTER TABLE Clip ADD COLUMN stats TEXT") }
        }
        @Volatile private var inst: AppDb? = null
        fun get(c: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c.applicationContext, AppDb::class.java, "voice.db")
                .addMigrations(M1_2, M2_3).build().also { inst = it }
        }
    }
}

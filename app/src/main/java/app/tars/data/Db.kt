package app.tars.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "notes")
data class Note(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val tab: String = "inbox",
    val createdAt: Long = System.currentTimeMillis(),
    val audioPath: String? = null,
)

/** type: "water" (value = ml), "coffee" (value = 1), "mood" (value = 1..5). */
@Entity(tableName = "health")
data class HealthLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val value: Int,
    val at: Long = System.currentTimeMillis(),
)

@Dao
interface TarsDao {
    @Insert suspend fun insert(note: Note): Long
    @Insert suspend fun insert(log: HealthLog): Long

    @Query("SELECT * FROM notes ORDER BY createdAt DESC") fun notes(): Flow<List<Note>>
    @Query("SELECT * FROM notes WHERE createdAt >= :since ORDER BY createdAt DESC LIMIT :n")
    suspend fun notesSince(since: Long, n: Int): List<Note>
    @Query("DELETE FROM notes WHERE id = :id") suspend fun deleteNote(id: Long)

    @Query("SELECT COALESCE(SUM(value),0) FROM health WHERE type = :type AND at >= :since")
    fun sumSince(type: String, since: Long): Flow<Int>
    @Query("SELECT COALESCE(SUM(value),0) FROM health WHERE type = :type AND at >= :since")
    suspend fun sumSinceNow(type: String, since: Long): Int
    @Query("SELECT value FROM health WHERE type = 'mood' AND at >= :since ORDER BY at DESC LIMIT 1")
    suspend fun lastMoodSince(since: Long): Int?
}

@Database(entities = [Note::class, HealthLog::class], version = 1, exportSchema = false)
abstract class TarsDb : RoomDatabase() {
    abstract fun dao(): TarsDao

    companion object {
        @Volatile private var inst: TarsDb? = null
        fun get(ctx: Context): TarsDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, TarsDb::class.java, "tars.db")
                .build().also { inst = it }
        }
    }
}

fun startOfToday(): Long = java.util.Calendar.getInstance().apply {
    set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
    set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
}.timeInMillis

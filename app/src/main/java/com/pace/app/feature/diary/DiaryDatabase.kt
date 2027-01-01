package com.pace.app.feature.diary

import androidx.room.*
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "entries")
internal data class DiaryEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val day: LocalDate,
    val time: LocalTime,
    val title: String = "",
    val body: String = "",
) {
    val empty get() = title.isBlank() && body.isBlank()
}

internal data class DiarySummary(
    val id: Long,
    val day: LocalDate,
    val time: LocalTime,
    val title: String,
    val preview: String,
)

@Entity(tableName = "drafts", primaryKeys = ["day", "entryId"])
internal data class Draft(
    val day: LocalDate,
    val entryId: Long,
    val time: LocalTime,
    val title: String,
    val body: String,
) {
    fun entry() = DiaryEntry(entryId, day, time, title, body)
}

internal data class DraftKey(val day: LocalDate, val entryId: Long)

@Entity(tableName = "greeting")
internal data class Greeting(val day: LocalDate, val line: String, @PrimaryKey val slot: Int = 1)

@Dao
internal abstract class DiaryDao {
    @Query("""
        SELECT id, day, time, substr(title, 1, 128) AS title, substr(body, 1, 512) AS preview
        FROM entries ORDER BY day DESC, time DESC, id DESC
    """)
    abstract fun summaries(): Flow<List<DiarySummary>>

    @Query("SELECT * FROM entries WHERE id = :id")
    abstract suspend fun read(id: Long): DiaryEntry?

    @Query("SELECT day, entryId FROM drafts ORDER BY day DESC, time DESC")
    abstract fun drafts(): Flow<List<DraftKey>>

    @Query("SELECT * FROM drafts WHERE day = :day AND entryId = :id")
    abstract suspend fun draft(day: LocalDate, id: Long): Draft?

    @Upsert
    protected abstract suspend fun writeDraft(draft: Draft)

    @Query("DELETE FROM drafts WHERE day = :day AND entryId = :id")
    abstract suspend fun discard(day: LocalDate, id: Long)

    suspend fun stash(entry: DiaryEntry) {
        with(entry) {
            if (empty) discard(day, id) else writeDraft(Draft(day, id, time, title, body))
        }
    }

    @Insert
    protected abstract suspend fun insert(entry: DiaryEntry): Long

    @Update
    protected abstract suspend fun update(entry: DiaryEntry)

    @Transaction
    open suspend fun save(entry: DiaryEntry): Long {
        require(entry.body.isNotBlank())
        val record = entry.copy(title = entry.title.trim())
        val id = if (entry.id == 0L) insert(record) else {
            update(record)
            record.id
        }
        discard(entry.day, entry.id)
        return id
    }

    @Delete
    protected abstract suspend fun remove(entry: DiaryEntry)

    @Transaction
    open suspend fun delete(entry: DiaryEntry) {
        remove(entry)
        discard(entry.day, entry.id)
    }

    @Query("SELECT * FROM greeting LIMIT 1")
    abstract fun greeting(): Flow<Greeting?>

    @Upsert
    abstract suspend fun remember(greeting: Greeting)
}

internal class DiaryDates {
    @TypeConverter fun day(value: Long): LocalDate = LocalDate.ofEpochDay(value)
    @TypeConverter fun day(value: LocalDate): Long = value.toEpochDay()
    @TypeConverter fun time(value: Long): LocalTime = LocalTime.ofNanoOfDay(value)
    @TypeConverter fun time(value: LocalTime): Long = value.toNanoOfDay()
}

@Database(entities = [DiaryEntry::class, Draft::class, Greeting::class], version = 1, exportSchema = false)
@TypeConverters(DiaryDates::class)
internal abstract class DiaryDatabase : RoomDatabase() {
    abstract fun diary(): DiaryDao
}

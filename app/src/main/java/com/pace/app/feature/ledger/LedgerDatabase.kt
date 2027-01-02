package com.pace.app.feature.ledger

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

@Entity(tableName = "turns")
internal data class Turn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val session: String,
    val sent: String,
    val question: String,
    val answer: String,
    val undo: String? = null,
    val undone: Boolean = false,
)

internal class TagIds {
    @TypeConverter fun decode(value: String): Set<String> = Json.decodeFromString(value)
    @TypeConverter fun encode(value: Set<String>) = Json.encodeToString(value)
}

@Dao
internal abstract class LedgerDao {
    @Query("SELECT * FROM items ORDER BY rowid DESC")
    protected abstract suspend fun items(): List<Item>

    @Query("SELECT * FROM labels ORDER BY rowid")
    protected abstract suspend fun labels(): List<Label>

    @Query("SELECT * FROM calibration LIMIT 1")
    protected abstract suspend fun calibration(): Calibration?

    @Upsert
    abstract suspend fun calibrate(value: Calibration)

    @Upsert
    protected abstract suspend fun putItems(rows: List<Item>)

    @Upsert
    protected abstract suspend fun putLabels(rows: List<Label>)

    @Delete
    protected abstract suspend fun deleteItems(rows: List<Item>)

    @Delete
    protected abstract suspend fun deleteLabels(rows: List<Label>)

    @Query("SELECT * FROM turns ORDER BY id")
    abstract fun conversations(): Flow<List<Turn>>

    @Query("SELECT * FROM turns WHERE id = :id")
    protected abstract suspend fun turn(id: Long): Turn?

    @Insert
    protected abstract suspend fun insert(value: Turn)

    @Update
    protected abstract suspend fun update(value: Turn)

    @Transaction
    open suspend fun read(): Ledger {
        val catalog = labels().ifEmpty { defaults.also { putLabels(it) } }
        return Ledger(items().associateBy { it.id }, catalog.associateBy { it.id }, calibration())
    }

    private suspend fun apply(change: Change) {
        with(change.items) {
            deleteItems((before - after.keys).values.toList())
            putItems(after.values.toList())
        }
        with(change.labels) {
            deleteLabels((before - after.keys).values.toList())
            putLabels(after.values.toList())
        }
    }

    @Transaction
    open suspend fun commit(base: Ledger, next: Ledger, reply: Turn? = null) {
        require(read() == base) { conflict }
        val change = base.changesTo(next)
        val undo = if (next == base) null else {
            apply(change)
            if (reply != null) Json.encodeToString(change) else null
        }
        if (reply != null) insert(reply.copy(undo = undo))
    }

    @Transaction
    open suspend fun undo(id: Long) {
        val reply = turn(id) ?: errorMissing()
        val change = Json.decodeFromString<Change>(requireNotNull(reply.undo) { "此操作已撤销" })
        val current = read()
        apply(current.changesTo(current.restore(change)))
        update(reply.copy(undo = null, undone = true))
    }
}

@Database(entities = [Item::class, Label::class, Calibration::class, Turn::class], version = 1, exportSchema = false)
@TypeConverters(TagIds::class)
internal abstract class LedgerDatabase : RoomDatabase() {
    abstract fun ledger(): LedgerDao

    fun observe() = invalidationTracker.createFlow("items", "labels", "calibration").map { ledger().read() }
}

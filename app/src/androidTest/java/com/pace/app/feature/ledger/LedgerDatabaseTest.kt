package com.pace.app.feature.ledger

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.viewModelScope
import com.pace.app.PaceApplication
import com.pace.app.core.model.ModelSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class LedgerDatabaseTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val row = Item(amount = 2800, happened = "2027-01-17T18:42+08:00", category = defaults[1].id)
    private val turn = Turn(session = newId(), sent = row.happened, question = "打车 28", answer = "已记支出")

    @Test fun missingModelKeepsInputAndManualSaveStillWorks() = runBlocking<Unit> {
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        val name = "test-${newId()}"
        val models = ModelSettingsStore(context.getSharedPreferences(name, 0))
        val model = LedgerViewModel(db, (context.applicationContext as PaceApplication).calendar, models)
        try {
            withContext(Dispatchers.Main) {
                withTimeout(5000) { while (model.ledger == null) delay(20) }
                model.draft = "打车 28"
                repeat(2) {
                    model.send()
                    withTimeout(5000) { while (model.pending != null) delay(20) }
                    assertTrue(model.chatError.orEmpty().contains("配置模型"))
                    assertEquals("打车 28", model.draft)
                    assertTrue(model.ledger!!.items.isEmpty())
                    assertTrue(model.turns.isEmpty())
                }
                model.edit(model.ledger!!, {}) { save(row) }
                withTimeout(5000) { while (model.ledger!!.items.isEmpty()) delay(20) }
                assertEquals(row, model.ledger!!.items.values.single())
            }
        } finally {
            model.viewModelScope.cancel()
            db.close()
            context.deleteSharedPreferences(name)
        }
    }

    @Test fun reopenAndUndoWholeTurn() = runBlocking {
        val name = "test-${newId()}.db"
        fun open() = Room.databaseBuilder(context, LedgerDatabase::class.java, name).build()
        var db = open()
        try {
            val dao = db.ledger()
            val start = db.observe().first()
            val tag = Label(name = "旅行", kind = Kind.Tag)
            val two = start.save(tag).save(row.copy(tags = setOf(tag.id))).save(row.copy(id = newId()))
            dao.commit(start, two, turn)
            dao.calibrate(Calibration(500000, "2027-01-17T16:00+08:00"))
            db.close()
            db = open()
            val reopened = db.ledger()
            assertEquals(two.items, reopened.read().items)
            assertEquals(494400L, reopened.read().balance())
            val reply = reopened.conversations().first().single()
            reopened.undo(reply.id)
            assertTrue(reopened.read().items.isEmpty())
            assertEquals(start.labels, reopened.read().labels)
            assertEquals(500000L, reopened.read().balance())
            assertTrue(reopened.conversations().first().single().undone)
            assertTrue(runCatching { reopened.undo(reply.id) }.isFailure)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun failedMessageOrOutdatedBaseCannotCommit() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        try {
            val dao = db.ledger()
            val base = dao.read()
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER rejectTurn BEFORE INSERT ON turns BEGIN SELECT RAISE(ABORT, 'full'); END"
            )
            assertTrue(runCatching { dao.commit(base, base.save(row), turn) }.isFailure)
            assertEquals(base, dao.read())
            dao.commit(base, base.save(row))
            assertTrue(runCatching { dao.commit(base, base.save(row.copy(amount = 100))) }.isFailure)
            assertEquals(base.save(row), dao.read())
            assertTrue(dao.conversations().first().isEmpty())
        } finally {
            db.close()
        }
    }
}

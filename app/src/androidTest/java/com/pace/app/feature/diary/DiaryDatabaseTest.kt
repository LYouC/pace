package com.pace.app.feature.diary

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DiaryDatabaseTest {
    @Test fun draftsAndCommittedDatesStaySeparateAcrossReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "sample-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, DiaryDatabase::class.java, name).build()
        val day = LocalDate.of(2026, 12, 29)
        val morning = DiaryEntry(day = day, time = LocalTime.of(8, 16), body = "煮了一碗面。")
        val evening = morning.copy(time = LocalTime.of(22, 55), body = "回家。\n\n" + "海风".repeat(800))
        val other = morning.copy(day = day.minusDays(1), title = "窗台", body = "")
        var db = open()
        try {
            val first = db.diary()
            first.stash(other)
            first.stash(morning)
            assertTrue(first.summaries().first().isEmpty())
            val a = first.save(morning)
            val b = first.save(evening)
            val c = first.save(morning.copy(day = day.plusDays(3)))
            val edit = evening.copy(id = b, title = "另一个标题")
            first.stash(edit)
            first.remember(Greeting(day, "晴天。"))
            db.close()
            db = open()
            val dao = db.diary()
            assertEquals(other, dao.draft(other.day, 0)?.entry())
            assertEquals(edit, dao.draft(day, b)?.entry())
            assertEquals("晴天。", dao.greeting().first()?.line)
            assertNull(dao.draft(day, 0))
            assertEquals(listOf(c, b, a), dao.summaries().first().map { it.id })
            assertEquals(512, dao.summaries().first()[1].preview.length)
            assertEquals(evening.copy(id = b), dao.read(b))
            assertEquals(b, dao.save(edit))
            assertEquals(edit, dao.read(b))
            assertNull(dao.draft(day, b))
            dao.delete(edit)
            assertTrue(dao.summaries().first().any { it.day == day })
            dao.stash(morning.copy(id = a))
            dao.delete(dao.read(a))
            assertFalse(dao.summaries().first().any { it.day == day })
            assertEquals(listOf(DraftKey(other.day, 0)), dao.drafts().first())
            dao.stash(other.copy(title = "  "))
            assertTrue(dao.drafts().first().isEmpty())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}

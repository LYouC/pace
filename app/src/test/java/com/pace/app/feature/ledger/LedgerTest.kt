package com.pace.app.feature.ledger

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class LedgerTest {
    private val book = Ledger()
    private val lunch = Item(amount = 2800, happened = "2027-01-17T12:16+08:00", category = defaults[0].id)
    private val cab = Item(amount = 2800, happened = "2027-01-17T18:42+08:00", category = defaults[1].id)

    @Test fun yuanUsesExactPositiveCents() {
        assertEquals(201L, cents("2.01"))
        assertEquals("0.10", 10L.yuan())
        assertEquals(-100L, cents("-1", balance = true))
        listOf("1.111", "0", "-1", "1e3", "1000000000000", "").forEach { assertNull(cents(it)) }
    }

    @Test fun refundAndPurchasesStayInTheirOwnMonths() {
        val march = YearMonth.of(2027, 3)
        val jan = YearMonth.of(2027, 1)
        val feb = jan.plusMonths(1)
        val refund = Item(amount = 3000, happened = "2027-02-02T10:00+08:00", category = defaults.last().id)
        val ledger = book.save(cab.copy(amount = 10000)).save(refund)
            .save(lunch.copy(amount = 1000, happened = refund.happened))
        assertEquals(Totals(10000, 0), ledger.totals(ledger.month(jan)))
        assertEquals(Totals(1000, 3000), ledger.totals(ledger.month(feb)))
        assertEquals(2000, ledger.totals(ledger.month(feb)).net)
        assertEquals(defaults.first() to 1000L, ledger.expenses(ledger.month(feb)).single())
        assertTrue(ledger.expenses(ledger.month(march)).isEmpty())
    }

    @Test fun onlyEventsStrictlyAfterCorrectionAffectBalance() {
        val start = book.copy(calibration = Calibration(500000, "2027-01-17T16:00+08:00"))
        val ledger = start.save(cab).save(lunch)
        assertEquals(497200L, ledger.balance())
        assertEquals(5600, ledger.totals(ledger.items.values).expense)
        assertEquals(500000L, ledger.save(cab.copy(happened = "2027-01-17T08:00Z")).balance())
        assertEquals(500000L, ledger.delete(cab.id).balance())
        assertEquals(500000L, ledger.restore(start.changesTo(ledger)).balance())
        assertNull(book.balance())
    }

    @Test fun groupedUndoChecksConflictsAndPreservesUnrelatedEntries() {
        val two = book.save(cab).save(lunch)
        val edit = two.save(cab.copy(amount = 3600))
        assertEquals(two, edit.restore(two.changesTo(edit)))
        assertTrue(runCatching { edit.restore(book.changesTo(two)) }.isFailure)
        val merged = two.merge(linkedSetOf(cab.id, lunch.id), "出差")
        assertEquals(5600, merged.items.values.single().amount)
        val third = lunch.copy(id = newId())
        assertEquals(two.save(third), merged.save(third).restore(two.changesTo(merged)))
        assertEquals(book, two.restore(book.changesTo(two)))
    }

    @Test fun mergingCannotMoveMoneyAcrossTheCalibrationInstant() {
        val ledger = book.save(cab).save(lunch).copy(calibration = Calibration(500000, "2027-01-17T16:00+08:00"))
        assertTrue(runCatching { ledger.merge(linkedSetOf(cab.id, lunch.id), null) }.isFailure)
        assertTrue(runCatching { ledger.merge(linkedSetOf(lunch.id, cab.id), null) }.isFailure)
        val earlier = ledger.save(lunch.copy(happened = "2027-01-17T16:00+08:00"))
        assertTrue(runCatching { earlier.merge(setOf(cab.id, lunch.id), null) }.isFailure)
        val sameSide = ledger.save(lunch.copy(happened = "2027-01-17T16:01+08:00"))
        assertEquals(sameSide.balance(), sameSide.merge(setOf(cab.id, lunch.id), null).balance())
    }

    @Test fun editorAcceptsOnlyCatalogSideEffectsOnItsOriginalRow() {
        val tag = Label(name = "测试", kind = Kind.Tag)
        val original = cab.copy(tags = setOf(tag.id))
        val ledger = book.save(tag).save(original)
        val moved = ledger.remove(tag.id).remove(cab.category, lunch.category)
        moved.requireUnchanged(original)
        val amountChanged = moved.save(moved.items.getValue(cab.id).copy(amount = 1200))
        assertTrue(runCatching { amountChanged.requireUnchanged(original) }.isFailure)
        assertTrue(runCatching { ledger.save(cab).requireUnchanged(original) }.isFailure)
        assertTrue(runCatching { moved.delete(cab.id).requireUnchanged(original) }.isFailure)
    }

    @Test fun organizingDoesNotLoseMoneyOrCreateDanglingReferences() {
        val tag = Label(name = "杭州", kind = Kind.Tag)
        val tagged = book.save(tag)
        val ledger = tagged.save(cab.copy(tags = setOf(tag.id))).save(tag.copy(name = "旅行"))
        assertEquals(setOf(tag.id), ledger.items.getValue(cab.id).tags)
        assertTrue(runCatching { tagged.save(cab.copy(tags = setOf(tag.id))).restore(book.changesTo(tagged)) }.isFailure)
        assertTrue(runCatching { ledger.remove(cab.category, defaults.last().id) }.isFailure)
        val moved = ledger.remove(tag.id).remove(cab.category, lunch.category)
        assertEquals(cab.copy(tags = emptySet(), category = lunch.category), moved.items.getValue(cab.id))
        assertEquals(ledger, moved.restore(ledger.changesTo(moved)))
    }

    @Test fun sevenDaysIncludeChoiceAcrossYears() {
        val today = LocalDate.of(2027, 1, 17)
        assertEquals(today, week(today, null).last())
        assertEquals(today.minusDays(6), week(today, today.minusDays(5)).first())
        val past = week(today, LocalDate.of(2026, 12, 29))
        assertEquals(LocalDate.of(2026, 12, 28), past.first())
        assertEquals(LocalDate.of(2027, 1, 3), past.last())
    }
}

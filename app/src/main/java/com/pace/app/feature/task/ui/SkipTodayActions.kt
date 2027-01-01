package com.pace.app.feature.task.ui

import android.os.SystemClock
import androidx.compose.runtime.mutableStateListOf
import com.pace.app.feature.task.domain.SkipTodayResult
import com.pace.app.feature.task.domain.TaskReference
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal data class SkipLocation(val entryId: String, val date: LocalDate)

internal sealed interface SkipFeedback {
    val location: SkipLocation

    class Skipped(
        override val location: SkipLocation,
        val result: SkipTodayResult,
    ) : SkipFeedback {
        private var timeout: Long? = null
        private var shownAt = 0L

        fun remainingTime(recommendedTimeout: Long? = null): Long? {
            val now = SystemClock.elapsedRealtime()
            if (timeout == null && recommendedTimeout != null) {
                timeout = recommendedTimeout
                shownAt = now
            }
            return timeout?.let { (it - (now - shownAt)).coerceAtLeast(0L) }
        }
    }

    class UndoFailed(
        override val location: SkipLocation,
        val failures: Int,
    ) : SkipFeedback
}

internal class SkipTodayActions(
    private val scope: CoroutineScope,
    private val write: suspend (List<TaskReference>, LocalDate, Boolean) -> SkipTodayResult,
) {
    private val receipts = mutableStateListOf<SkipFeedback>()
    val feedback: List<SkipFeedback> = receipts
    private var location: SkipLocation? = null
    private var visit = 0L

    fun updateLocation(current: SkipLocation) {
        if (location != current) {
            location = current
            visit++
            receipts.clear()
        }
    }

    fun skip(current: SkipLocation, tasks: List<TaskReference>) {
        updateLocation(current)
        val requestedOnVisit = visit
        scope.launch {
            val result = write(tasks, current.date, true)
            if (visit == requestedOnVisit) receipts.add(SkipFeedback.Skipped(current, result))
        }
    }

    fun undo(feedback: SkipFeedback.Skipped) {
        if (!acknowledge(feedback)) return
        val requestedOnVisit = visit
        val applied = feedback.result.applied
        scope.launch {
            val restored = write(applied, feedback.location.date, false).applied
            val failures = applied.size - restored.size
            if (visit == requestedOnVisit && failures > 0) {
                receipts.add(SkipFeedback.UndoFailed(feedback.location, failures))
            }
        }
    }

    fun acknowledge(feedback: SkipFeedback): Boolean = receipts.remove(feedback)
}

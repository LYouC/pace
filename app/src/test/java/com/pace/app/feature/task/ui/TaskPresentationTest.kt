package com.pace.app.feature.task.ui

import androidx.compose.ui.graphics.Color
import com.pace.app.feature.task.domain.Task
import com.pace.app.feature.task.domain.TaskTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TaskPresentationTest {
    private val tasks = listOf(
        Task("a", "晨间计划"),
        Task("b", "阅读", parentId = "a", progress = 4, weight = 40),
        Task("c", "做笔记", parentId = "b"),
        Task("d", "整理", parentId = "a"),
        Task("e", "散步"),
    )
    private val tree = TaskTree(tasks)

    @Test
    fun foldingHidesTheWholeBranchAndEndsTheConnectorWithoutChangingProgress() {
        val ids = tasks.mapTo(hashSetOf(), Task::id)
        val folded = taskCardRows(tasks, ids, tree, setOf("a"))
        assertEquals(listOf("a", "e"), folded.map { it.task.id })
        assertFalse(folded.first().hasVisibleChildren)
        assertEquals(40, tree.percent(folded.first().task))
        assertEquals(tasks, taskCardRows(tasks, ids, tree).map { it.task })
    }

    @Test
    fun standaloneSearchHitIsVisibleEvenIfItsParentWasFolded() {
        val rows = taskCardRows(listOf(tasks[1]), setOf("b"), tree, setOf("a"))
        assertEquals("b", rows.single().task.id)
        assertEquals(0, rows.single().indentation)
    }

    @Test
    fun titleKeepsItsTextAndHighlightsLiteralMatchesIgnoringCase() {
        val title = "Plan A. Plan a. Plan AB"
        val result = highlightedTitle(title, "a.", Color.Green)
        assertEquals(title, result.text)
        assertEquals(listOf(5 to 7, 13 to 15), result.spanStyles.map { it.start to it.end })
        assertEquals(0, highlightedTitle(title, "", Color.Green).spanStyles.size)
    }
}

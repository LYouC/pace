package com.pace.app.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.pace.app.domain.Task
import com.pace.app.domain.TaskTree

internal const val MaxStepIndentation = 3
internal val TaskStatusTargetSize = 48.dp
internal val TaskStatusMarkSize = 18.dp

internal data class TaskListRow(
    val task: Task,
    val groupId: String,
    val indentation: Int,
    val continuingLanes: List<Int>,
    val hasVisibleChildren: Boolean,
) {
    val depth get() = indentation.coerceAtMost(MaxStepIndentation)
    val startPadding get() = taskIndent(depth)
}

private data class TaskPath(val task: Task, val parents: List<String>, val indentation: Int) {
    val groupId get() = parents.firstOrNull() ?: task.id
}

internal fun taskListRows(visible: List<Task>, visibleIds: Set<String>, tree: TaskTree): List<TaskListRow> {
    val paths = visible.map { task ->
        val ancestors = tree.ancestorsOf(task).takeWhile { it.id in visibleIds }.toList()
        TaskPath(task, ancestors.takeLast(MaxStepIndentation).asReversed().map(Task::id), ancestors.size)
    }
    val lastChild = paths.mapNotNull { path -> path.parents.lastOrNull()?.let { it to path.task.id } }.toMap()
    // A step whose parent was filtered out has its own card. Keep each remaining tree together.
    return paths.groupBy(TaskPath::groupId).values.flatMap { group ->
        group.map { path ->
            val ids = path.parents + path.task.id
            val continuingLanes = path.parents.indices.filter { index -> lastChild[ids[index]] != ids[index + 1] }
            TaskListRow(path.task, path.groupId, path.indentation, continuingLanes, path.task.id in lastChild)
        }
    }
}

private fun taskIndent(depth: Int) = if (depth == 0) 0.dp else (4 + depth * 16).dp

private fun DrawScope.branchX(depth: Int): Float {
    val inset = (taskIndent(depth) + TaskStatusTargetSize / 2).toPx()
    return if (layoutDirection == LayoutDirection.Ltr) inset else size.width - inset
}

internal fun Modifier.taskListBranch(row: TaskListRow, color: Color): Modifier = drawBehind {
    val stroke = 1.dp.toPx()
    val nodeX = branchX(row.depth)
    val markerGap = (TaskStatusMarkSize / 2 + 3.dp).toPx()
    val direction = if (layoutDirection == LayoutDirection.Ltr) 1f else -1f

    row.continuingLanes.forEach { lane ->
        val x = branchX(lane)
        drawLine(color, Offset(x, 0f), Offset(x, size.height), stroke)
    }
    if (row.depth > 0) {
        val parentLane = row.depth - 1
        val parentX = branchX(parentLane)
        val endX = nodeX - direction * markerGap
        if (parentLane in row.continuingLanes) {
            drawLine(color, Offset(parentX, center.y), Offset(endX, center.y), stroke)
        } else {
            val radius = 4.dp.toPx()
            val elbow = Path().apply {
                moveTo(parentX, 0f)
                lineTo(parentX, center.y - radius)
                quadraticTo(parentX, center.y, parentX + direction * radius, center.y)
                lineTo(endX, center.y)
            }
            drawPath(elbow, color, style = Stroke(stroke))
        }
    }
    if (row.hasVisibleChildren) {
        drawLine(color, Offset(nodeX, center.y + markerGap), Offset(nodeX, size.height), stroke)
    }
}

internal fun Modifier.taskListBranchBelowRoot(color: Color): Modifier = drawBehind {
    val x = branchX(0)
    drawLine(color, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
}

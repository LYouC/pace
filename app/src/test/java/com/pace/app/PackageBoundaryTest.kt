package com.pace.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageBoundaryTest {
    @Test
    fun productionPackagesFollowDirectoryAndDependencyBoundaries() {
        val root = File("src/main/java/com/pace/app")
        val sources = root.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue("Missing production sources at ${root.absolutePath}", sources.isNotEmpty())
        for (file in sources) {
            val lines = file.readLines()
            val path = file.relativeTo(root).invariantSeparatorsPath
            val folder = path.substringBeforeLast('/', "").replace('/', '.')
            val expected = listOf("com.pace.app", folder).filter { it.isNotEmpty() }.joinToString(".")
            assertEquals(path, "package $expected", lines.first { it.startsWith("package ") })
            for (line in lines.filter { it.startsWith("import ") }) {
                val dependency = line.removePrefix("import ")
                val local = dependency.removePrefix("com.pace.app.")
                val allowed = when {
                    folder.startsWith("feature.task.domain") ->
                        !dependency.startsWith("android.") && !dependency.startsWith("androidx.") &&
                            (local == dependency || local.startsWith("feature.task.domain.") || local.startsWith("core.time."))
                    local == dependency -> true
                    folder.startsWith("core.") -> local.startsWith("core.")
                    folder.startsWith("feature.") ->
                        local.startsWith("core.") || local.startsWith(folder.split('.').take(2).joinToString(".") + ".") ||
                            local in setOf("R", "BuildConfig", "MainActivity", "ReminderReceiver")
                    else -> true
                }
                assertTrue("$path cannot depend on $dependency", allowed)
            }
        }
    }
}

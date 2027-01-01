package com.pace.app.shell.settings

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.core.preferences.AppPreferences
import com.pace.app.core.preferences.ThemeMode
import com.pace.app.feature.task.data.WorkbenchPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferencesTest {
    @Test
    fun notificationPromptUsesExistingFlagAndIsConsumedOnlyOnce() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-notification-prompt"
        val file = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            file.edit().putBoolean("askedForNotifications", true).commit()
            assertFalse(WorkbenchPreferences(file).consumeNotificationPrompt())
            file.edit().remove("askedForNotifications").commit()
            assertTrue(WorkbenchPreferences(file).consumeNotificationPrompt())
            assertFalse(WorkbenchPreferences(file).consumeNotificationPrompt())
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    @Test
    fun globalAndTaskSettingsReuseExistingKeysWithoutOverwritingEachOther() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-global-task-preferences"
        val file = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            file.edit().putString("theme", "Dark").putBoolean("hiddenScene", true)
                .putString("preference", "morning").commit()
            val applied = mutableListOf<ThemeMode>()
            val app = AppPreferences(file) { applied.add(it) }
            val task = WorkbenchPreferences(file)
            assertEquals(ThemeMode.Dark, app.theme.value)
            assertTrue(app.hiddenScene.value)
            assertEquals("morning", task.preference.value)
            task.savePreference("afternoon")
            app.setTheme(ThemeMode.Light)
            app.setHiddenScene(false)
            assertEquals(listOf(ThemeMode.Light), applied)
            assertEquals("afternoon", WorkbenchPreferences(file).preference.value)
            assertEquals("Light", file.getString("theme", null))
            assertEquals(false, file.getBoolean("hiddenScene", true))
        } finally {
            context.deleteSharedPreferences(name)
        }
    }
}

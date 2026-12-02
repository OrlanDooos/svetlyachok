package ua.svetlo.monitor

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.svetlo.monitor.data.Stats

/** Анонимный счётчик: не больше двух пингов в сутки и ничего лишнего в теле. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StatsTest {
    @Test fun oncePerDay() {
        assertTrue(Stats.due(null, null, "2026-12-02", fg = false))
        assertFalse(Stats.due("2026-12-02", null, "2026-12-02", fg = false))
        assertTrue(Stats.due("2026-12-02", null, "2026-12-02", fg = true))      // фон был, открытия ещё нет
        assertFalse(Stats.due("2026-12-02", "2026-12-02", "2026-12-02", fg = true))
        assertTrue(Stats.due("2026-12-01", "2026-12-01", "2026-12-02", fg = false))
    }
    @Test fun bodyHasOnlyAnonymousFields() {
        val j = JSONObject(Stats.body("0f8fad5b-d9cb-469f-a165-70867728950e", "zaporizhia", fg = true))
        assertEquals(setOf("install", "app", "code", "build", "region", "fg"), j.keys().asSequence().toSet())
        assertEquals("main", j.getString("build"))
    }
}

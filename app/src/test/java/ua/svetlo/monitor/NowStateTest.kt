package ua.svetlo.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.svetlo.monitor.data.LiveRepository
import ua.svetlo.monitor.data.OutageType
import ua.svetlo.monitor.data.ScheduleStore
import ua.svetlo.monitor.notify.Reminders
import java.time.LocalDate

/** Главный экран и напоминания: «можливо», отключение через полночь без графика на завтра, аварийные. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class NowStateTest {
    private val d0 = LocalDate.of(2026, 12, 2)

    /** Сутки по часам: '+' свет, '-' нет, '?' можливо → 48 символов '1'/'0'/'2'. */
    private fun h(s: String) = s.map { when (it) { '-' -> "00"; '?' -> "22"; else -> "11" } }.joinToString("")

    private fun repo(today: String, tomorrow: String? = null, mode: String = "schedule"): LiveRepository {
        val dir = kotlin.io.path.createTempDirectory("now").toFile()
        val store = ScheduleStore(dir)
        store.put("regions.json", """{"regions":[{"id":"r","name":"R","mode":"$mode","ok":true,"hash":"h1","queues":["1.1"]}]}""")
        val days = buildString {
            append("\"$d0\":{\"1.1\":\"${h(today)}\"}")
            if (tomorrow != null) append(",\"${d0.plusDays(1)}\":{\"1.1\":\"${h(tomorrow)}\"}")
        }
        store.put("r.json", """{"id":"r","name":"R","mode":"$mode","hash":"h1","days":{$days}}""")
        return LiveRepository(store)
    }

    @Test fun maybeCountsAsUpcomingOutage() {
        val r = repo("++++++++++??----++++++++")
        val st = r.now("r", "1.1", d0.atTime(8, 0))
        assertEquals(true, st.lightOn)
        assertEquals(d0.atTime(10, 0), st.nextChange)
        assertTrue(st.nextMaybe)
        assertEquals(d0.atTime(10, 0) to d0.atTime(16, 0), st.nextWindow)
        assertFalse(st.windowMaybe)
    }

    @Test fun outageThroughMidnightWithoutTomorrowIsOpenEnded() {
        val st = repo("++++++++++++++++++++++--").now("r", "1.1", d0.atTime(22, 30))
        assertEquals(false, st.lightOn)
        assertNull(st.nextChange)
        assertFalse(st.tomorrowKnown)
    }

    @Test fun outageThroughMidnightWithTomorrow() {
        val st = repo("++++++++++++++++++++++--", "--++++++++++++++++++++++").now("r", "1.1", d0.atTime(22, 30))
        assertEquals(d0.plusDays(1).atTime(2, 0), st.nextChange)
    }

    @Test fun noMoreOutagesTodayTomorrowUnknown() {
        val st = repo("----++++++++++++++++++++").now("r", "1.1", d0.atTime(12, 0))
        assertEquals(OutageType.None, st.type)
        assertNull(st.nextChange)
        assertFalse(st.tomorrowKnown)
    }

    @Test fun remindersIncludeMaybeWindowsAndMergeAcrossMidnight() {
        val r = repo("++++++++++??++++++++++--", "--++++++++++++++++++++++")
        val w = Reminders.offWindows(r, "r", "1.1", d0.atTime(8, 0))
        assertEquals(2, w.size)
        assertTrue(w[0].maybe)
        assertEquals(d0.atTime(22, 0), w[1].start)
        assertEquals(d0.plusDays(1).atTime(2, 0), w[1].end)
        assertFalse(w[1].maybe)
    }

    @Test fun areaMarksQueuesWithoutScheduleAsNoData() {
        val r = repo("++++++++++++++++++++++++")
        // 1.1 есть в графике; других очередей нет — они не должны считаться «без світла».
        assertEquals(OutageType.NoData, r.queueOffNow("r", "9.9", d0.atTime(8, 0)))
    }
}

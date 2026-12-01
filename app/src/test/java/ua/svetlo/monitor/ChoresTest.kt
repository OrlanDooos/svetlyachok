package ua.svetlo.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ua.svetlo.monitor.data.ChoreFit
import ua.svetlo.monitor.data.DaySchedule
import ua.svetlo.monitor.data.Slot
import ua.svetlo.monitor.data.lightRuns
import ua.svetlo.monitor.data.planChore
import java.time.LocalDate
import java.time.LocalDateTime

class ChoresTest {
    private val d0 = LocalDate.of(2026, 12, 1)

    /** Слоты из строки по часам: '+' свет, '-' нет, '?' возможно (каждый символ = 1 час = 2 слота). */
    private fun day(date: LocalDate, hours: String, known: Boolean = true) =
        DaySchedule(date, hours.flatMap { ch -> List(2) { when (ch) { '-' -> Slot.Off; '?' -> Slot.Maybe; else -> Slot.On } } }, forecast = false, known = known)

    private fun at(h: Int, m: Int = 0, plus: Long = 0) = d0.plusDays(plus).atTime(h, m)

    @Test fun fitsNowWithDeadline() {
        //            0         1         2
        //            012345678901234567890123
        val today = day(d0, "++++++++----++++++++----")
        val runs = lightRuns(listOf(today, day(d0.plusDays(1), "", known = false)), at(5))
        val p = planChore(runs, 120, at(5))
        assertEquals(ChoreFit.Now, p.fit)
        assertEquals(at(8).minusMinutes(130), p.deadline) // 08:00 − 2 ч − 10 мин запаса
        assertEquals(at(8), p.windowEnd)
    }

    @Test fun tooLateNowSuggestsNextWindow() {
        val today = day(d0, "++++++++----++++++++----")
        val runs = lightRuns(listOf(today), at(7))
        val p = planChore(runs, 120, at(7))
        assertEquals(ChoreFit.Later, p.fit)
        assertEquals(at(12), p.start)
        assertEquals(at(20).minusMinutes(130), p.deadline)
    }

    @Test fun windowAcrossMidnightIsOne() {
        val today = day(d0, "--------------------++++")
        val tomorrow = day(d0.plusDays(1), "++----------------------")
        val runs = lightRuns(listOf(today, tomorrow), at(21))
        assertEquals(1, runs.size)
        assertEquals(at(2, plus = 1), runs[0].end)
        val p = planChore(runs, 150, at(21))
        assertEquals(ChoreFit.Now, p.fit)
    }

    @Test fun unknownTomorrow() {
        val today = day(d0, "--------------------++++")
        val runs = lightRuns(listOf(today, day(d0.plusDays(1), "", known = false)), at(22, 30))
        val p = planChore(runs, 120, at(22, 30))
        assertEquals(ChoreFit.Unknown, p.fit)
        // Короткое дело влезает и без завтрашнего графика.
        assertEquals(ChoreFit.Now, planChore(runs, 45, at(22, 30)).fit)
        assertNull(planChore(runs, 45, at(22, 30)).windowEnd)
    }

    @Test fun maybeIsRiskyWithReliableAlternative() {
        val today = day(d0, "++++?+++------++++++----")
        val runs = lightRuns(listOf(today), at(1))
        val p = planChore(runs, 300, at(1))
        assertEquals(ChoreFit.Risky, p.fit)
        assertEquals(at(4), p.risk)
        assertEquals(ChoreFit.Later, p.alt?.fit)
        assertEquals(at(14), p.alt?.start)
    }

    @Test fun noWindow() {
        val today = day(d0, "++--++--++--++--++--++--")
        val p = planChore(lightRuns(listOf(today), at(0)), 180, at(0))
        assertEquals(ChoreFit.NoWindow, p.fit)
    }
}

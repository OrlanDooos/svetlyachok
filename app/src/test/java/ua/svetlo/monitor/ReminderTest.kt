package ua.svetlo.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.svetlo.monitor.data.DaySchedule
import ua.svetlo.monitor.data.Lang
import ua.svetlo.monitor.data.Slot
import ua.svetlo.monitor.notify.Reminder
import java.time.LocalDateTime

/** Напоминание собирает текст в момент срабатывания: опоздавшее не пишет «через 15 хв». */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReminderTest {
    private val start = LocalDateTime.of(2026, 12, 3, 14, 30)
    private val r = Reminder(Reminder.BEFORE, "k", start, start.plusHours(5), false, "Дім · черга 3.1", "", Lang.Uk)

    @Test fun onTime() {
        val (title, text) = r.text(start.minusMinutes(15).plusSeconds(3))!!
        assertEquals("Через 15 хв відключать світло", title)
        assertEquals("Дім · черга 3.1. Відключення 14:30–19:30.", text)
    }

    @Test fun lateButBeforeStartSaysRealMinutes() {
        assertEquals("Через 6 хв відключать світло", r.text(start.minusMinutes(6))!!.first)
    }

    @Test fun afterStartSaysAlreadyOff() {
        val (title, text) = r.text(start.plusMinutes(9))!!
        assertEquals("Світло вже мали відключити", title)
        assertTrue(text, text.contains("почалося о 14:30"))
    }

    @Test fun afterEndShowsNothing() {
        assertNull(r.text(start.plusHours(6)))
    }

    @Test fun roundTripThroughIntent() {
        val i = android.content.Intent()
        r.put(i)
        assertEquals(r, Reminder.from(i))
    }

    private val back = r.copy(kind = Reminder.BACK, region = "zp", queue = "3.1")
    /** График на 3 декабря: отключения в указанные получасовые слоты. */
    private fun day(vararg off: IntRange, known: Boolean = true) = { d: java.time.LocalDate ->
        DaySchedule(d, List(48) { i -> if (off.any { i in it }) Slot.Off else Slot.On }, forecast = false, known = known && d == start.toLocalDate())
    }

    @Test fun backOnlyWhenScheduleSaysOn() {
        assertTrue(back.stillTrue(back.end.plusSeconds(3), day(29..38)))
        assertFalse("отключение продлили", back.stillTrue(back.end.plusSeconds(3), day(29..42)))
        assertFalse("слишком рано", back.stillTrue(back.end.minusMinutes(30), day(29..38)))
        assertFalse("опоздало до следующего отключения", back.stillTrue(back.end.plusHours(2), day(29..38, 43..46)))
        assertFalse("графика нет", back.stillTrue(back.end, day(29..38, known = false)))
    }

    @Test fun backAtMidnightNeedsTomorrow() {
        val midnight = back.copy(end = start.toLocalDate().plusDays(1).atStartOfDay())
        assertFalse(midnight.stillTrue(midnight.end.plusSeconds(3), day(29..47)))
    }

    @Test fun beforeSkippedWhenOutageCancelled() {
        assertTrue(r.stillTrue(start.minusMinutes(15), day(29..38)))
        assertFalse(r.stillTrue(start.minusMinutes(15), day()))
        assertTrue("графика нет — лучше предупредить", r.stillTrue(start.minusMinutes(15), day(known = false)))
    }
}

/** Проверка графика во сне: точный будильник каждые 15 минут, переживает перезагрузку. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CheckAlarmTest {
    @Test fun checkAlarmIsExactAndRepeats() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val am = ctx.getSystemService(android.app.AlarmManager::class.java)
        val sh = org.robolectric.Shadows.shadowOf(am)
        ua.svetlo.monitor.notify.Reliability.armCheck(ctx, force = false)
        val a = sh.peekNextScheduledAlarm()!!
        assertTrue(a.isAllowWhileIdle)
        assertEquals(android.app.AlarmManager.RTC_WAKEUP, a.type)
        val delta = a.triggerAtTime - System.currentTimeMillis()
        assertTrue("$delta", delta in 14 * 60_000L..15 * 60_000L + 1000)
        // Повторный вызов без force не сдвигает уже стоящую проверку.
        ua.svetlo.monitor.notify.Reliability.armCheck(ctx, force = false)
        assertEquals(1, sh.scheduledAlarms.size)
    }
}

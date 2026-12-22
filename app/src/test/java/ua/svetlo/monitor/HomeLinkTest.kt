package ua.svetlo.monitor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.svetlo.monitor.data.HomeLink
import ua.svetlo.monitor.data.I18n
import ua.svetlo.monitor.data.Lang
import ua.svetlo.monitor.notify.Notifications
import ua.svetlo.monitor.notify.Sensor
import ua.svetlo.monitor.notify.SensorService
import java.time.LocalDateTime

/** «Світло за фактом»: датчик не путает задетый провод с отключением, не теряет события и верно сообщает близким. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class HomeLinkTest {
    private val t0 = 1_798_000_000_000L
    private val s = Sensor.State("i", "k", "ABCDEFGHJK", "Дім", true, t0)
    private val now = LocalDateTime.of(2026, 12, 22, 16, 0)
    private fun at(h: Int, m: Int) = LocalDateTime.of(2026, 12, 22, h, m).toEpochSecond(java.time.ZoneOffset.ofHours(2))

    @Before fun uk() { I18n.lang = Lang.Uk }
    @After fun clear() { Sensor.setForTest(null); HomeLink.setForTest(null) }

    @Test fun shortUnplugIsNotAnOutage() {
        val a = Sensor.step(s, false, t0 + 1000)
        assertTrue(a.power); assertEquals(t0 + 1000, a.candidateAt)
        val b = Sensor.step(a, true, t0 + 20_000)
        assertNull(b.candidateAt); assertTrue(b.events.isEmpty())
    }

    @Test fun outageKeepsItsRealStart() {
        val a = Sensor.step(s, false, t0 + 1000)
        assertEquals(a, Sensor.step(a, false, t0 + 1000 + Sensor.DEBOUNCE_MS - 1))
        val b = Sensor.step(a, false, t0 + 1000 + Sensor.DEBOUNCE_MS)
        assertEquals(false, b.power); assertEquals(t0 + 1000, b.since)
        val c = Sensor.step(Sensor.step(b, true, t0 + 3_600_000), true, t0 + 3_700_000)
        assertEquals(listOf(false to t0 + 1000, true to t0 + 3_600_000), c.events)
        assertEquals(c, Sensor.decode(Sensor.encode(c)))
        val ev = Sensor.beatBody(c, t0 + 3_700_000).getJSONArray("ev")
        assertEquals(3699, ev.getJSONObject(0).getInt("ago")); assertEquals(100, ev.getJSONObject(1).getInt("ago"))
    }

    @Test fun clockMovedBack() {
        val a = Sensor.step(s, false, t0 + 9_000_000)
        assertEquals(t0, Sensor.step(a, false, t0).candidateAt)
    }

    @Test fun codes() {
        val code = "ABCDEFGHJK"
        listOf("ABCDE-FGHJK", " abcdefghjk ", HomeLink.botLink(code), HomeLink.groupLink(code), HomeLink.shareText("Дім", code)).forEach { assertEquals(it, code, HomeLink.parseCode(it)) }
        Lang.entries.forEach { I18n.lang = it; assertEquals(code, HomeLink.parseCode(HomeLink.shareText("Home", code))) }
        listOf("", "ABCDE", "ABCDE-FGH10", "привіт усім друзі").forEach { assertNull(it, HomeLink.parseCode(it)) }
    }

    @Test fun news() {
        val on = HomeLink.Home("c", "Дім", true, at(9, 0), at(15, 55), false)
        assertNull(HomeLink.news(null, on, now))
        assertNull(HomeLink.news(on, on.copy(seen = at(16, 0)), now))
        val off = on.copy(power = false, since = at(14, 3), log = listOf(false to at(14, 3)))
        assertEquals("Дім: світло зникло" to "З 14:03", HomeLink.news(on, off, now))
        val back = off.copy(power = true, since = at(15, 40), log = off.log + (true to at(15, 40)))
        assertEquals("Дім: світло є" to "З 15:40. До цього не було 1 год 37 хв", HomeLink.news(off, back, now))
        // Между проверками свет успел пропасть и вернуться — тоже сообщаем.
        assertEquals("Дім: світло є", HomeLink.news(on, back, now)!!.first)
        val lost = on.copy(lost = true)
        assertEquals("Дім: датчик мовчить", HomeLink.news(on, lost, now)!!.first)
        assertEquals("Дім: датчик знову на зв'язку", HomeLink.news(lost, on, now)!!.first)
        assertEquals("Дім: світло зникло", HomeLink.news(lost, off, now)!!.first)
        assertEquals(listOf(back), HomeLink.decode(HomeLink.encode(listOf(back))))
    }

    @Test fun serviceStartsWithNotification() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Notifications.createChannels(ctx)
        Sensor.setForTest(s.copy(since = System.currentTimeMillis()))
        val c = Robolectric.buildService(SensorService::class.java).create().startCommand(0, 1)
        val n = org.robolectric.Shadows.shadowOf(c.get()).lastForegroundNotification
        assertEquals(Notifications.SENSOR, n.channelId)
        c.destroy()
    }
}

package ua.svetlo.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.svetlo.monitor.data.Address
import ua.svetlo.monitor.data.FaultKind
import ua.svetlo.monitor.data.HouseFault
import ua.svetlo.monitor.data.I18n
import ua.svetlo.monitor.data.Lang
import ua.svetlo.monitor.data.LiveRepository
import ua.svetlo.monitor.data.OutageType
import ua.svetlo.monitor.data.ScheduleStore
import ua.svetlo.monitor.data.now
import ua.svetlo.monitor.notify.FaultAlerts
import java.time.LocalDateTime

internal fun faultItem(type: String, from: String?, to: String?, keys: String = "\"соборний\"", houses: String = "149|151|153а") =
    """{"type":"$type","from":${from?.let { "\"$it\"" }},"to":${to?.let { "\"$it\"" }},"streets":[{"k":[$keys],"h":"$houses"}]}"""
internal fun faultsJson(vararg items: String, checkedAt: String = "2026-11-26T14:35:00+02:00") =
    """{"region":"zaporizhia","source":"x","checkedAt":"$checkedAt","hash":"t","items":[${items.joinToString(",")}]}"""

/** Аварии по адресу: сопоставление с домом, статус и уведомления. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FaultsTest {
    private val at = LocalDateTime.of(2026, 11, 26, 14, 36)
    private val home = Address("h", "Дім", "Соборний проспект, 151", "Запоріжжя", "zaporizhia", "4.2")
    private val none = FaultAlerts.Seen(null, null)
    private lateinit var store: ScheduleStore
    private lateinit var repo: LiveRepository

    @Before fun setUp() {
        I18n.lang = Lang.Uk
        store = ScheduleStore(kotlin.io.path.createTempDirectory("svetlo").toFile())
        listOf("regions", "zaporizhia", "addr/zaporizhia").forEach { store.put("$it.json", javaClass.getResource("/fixtures/$it.json")!!.readText()) }
        repo = LiveRepository(store)
    }

    private fun put(vararg items: String, checkedAt: String = "2026-11-26T14:35:00+02:00") = store.put("faults-zaporizhia.json", faultsJson(*items, checkedAt = checkedAt))
    private fun find(address: String) = repo.houseFaults("zaporizhia", address, at)
    /** День 26.11, у черги 4.2 света нет в слотах [off]. */
    private fun schedule(off: IntRange) {
        val o = org.json.JSONObject(javaClass.getResource("/fixtures/zaporizhia.json")!!.readText())
        o.put("days", org.json.JSONObject().put("2026-11-26", org.json.JSONObject().put("4.2", (0 until 48).joinToString("") { if (it in off) "0" else "1" })))
        store.put("zaporizhia.json", o.toString())
    }

    @Test fun matchesExactHouseOnly() {
        put(faultItem("fault", "2026-11-26T11:20", "2026-11-26T19:00"))
        assertEquals(1, find("Соборний проспект, 151")!!.size)
        assertEquals(1, find("пр. Соборний, 153-А")!!.size)
        assertEquals(0, find("пр. Соборний, 153")!!.size)
        assertEquals(0, find("вул. Дальня, 151")!!.size)
        assertEquals(0, find("")!!.size)
    }

    @Test fun matchesOldStreetName() {
        put(faultItem("fault", null, null, "\"автомобільна\",\"цимлянська\"", "27"))
        assertEquals(1, find("вул. Цимлянська, 27")!!.size)
        assertEquals(1, find("вул. Автомобільна, 27")!!.size)
    }

    @Test fun staleListIsUnknown() {
        put(faultItem("fault", "2026-11-26T08:00", "2026-11-26T19:00"), checkedAt = "2026-11-26T11:00:00+02:00")
        assertNull(find("пр. Соборний, 151"))
        assertEquals(repo.now("zaporizhia", "4.2", at), repo.now(home, at))
    }

    @Test fun faultOverridesSchedule() {
        put(faultItem("fault", "2026-11-26T11:20", "2026-11-26T19:00"))
        val st = repo.now(home, at)
        assertEquals(OutageType.LocalFault, st.type)
        assertEquals(false, st.lightOn)
        assertEquals(LocalDateTime.of(2026, 11, 26, 19, 0), st.nextChange)
    }

    @Test fun activeRules() {
        val t = LocalDateTime.of(2026, 11, 26, 12, 0)
        assertTrue("авария в списке после срока ещё идёт", HouseFault(FaultKind.Fault, t.minusHours(9), t.minusHours(1)).activeAt(t))
        assertTrue(HouseFault(FaultKind.Fault, null, null).activeAt(t))
        assertFalse("ремонт после срока закончился", HouseFault(FaultKind.Planned, t.minusHours(9), t.minusHours(1)).activeAt(t))
        assertFalse(HouseFault(FaultKind.Planned, t.plusHours(1), t.plusHours(9)).activeAt(t))
    }

    @Test fun notifiesStartNewTimeAndEndOnce() {
        schedule(0..1)
        val f = HouseFault(FaultKind.Fault, at.minusHours(2), LocalDateTime.of(2026, 11, 26, 19, 0))
        val (a1, s1) = FaultAlerts.diff(repo, home, listOf(f), none, at)
        assertEquals("Аварія за вашою адресою", a1.single().title)
        assertEquals("Дім · Соборний проспект, 151. Світло обіцяють до 19:00.", a1.single().text)
        assertTrue(FaultAlerts.diff(repo, home, listOf(f), s1, at).first.isEmpty())
        val (a2, s2) = FaultAlerts.diff(repo, home, listOf(f.copy(to = LocalDateTime.of(2026, 11, 27, 20, 0))), s1, at)
        assertEquals("Новий строк увімкнення світла", a2.single().title)
        assertTrue(a2.single().text, a2.single().text.contains("до 20:00 завтра"))
        val (a3, s3) = FaultAlerts.diff(repo, home, emptyList(), s2, at)
        assertEquals("Аварію усунули", a3.single().title)
        assertTrue(a3.single().text, a3.single().text.endsWith("Світло мають увімкнути."))
        assertTrue(FaultAlerts.diff(repo, home, emptyList(), s3, at).first.isEmpty())
    }

    /** Аварию устранят, когда по графику света нет: не обещаем свет раньше. */
    @Test fun mentionsScheduleAfterFault() {
        schedule(36..41)  // 18:00–21:00
        val f = HouseFault(FaultKind.Fault, at.minusHours(2), LocalDateTime.of(2026, 11, 26, 19, 0))
        val text = FaultAlerts.diff(repo, home, listOf(f), none, at).first.single().text
        assertTrue(text, text.endsWith("Але тоді ще діятиме відключення за графіком до 21:00."))
        val evening = LocalDateTime.of(2026, 11, 26, 18, 30)
        val end = FaultAlerts.diff(repo, home, emptyList(), FaultAlerts.Seen(f.key, null), evening).first.single().text
        assertTrue(end, end.endsWith("Зараз відключення за графіком до 21:00."))
    }

    /** Будильник «Світло мають увімкнути» уже стоит, а в доме появилась авария. */
    @Test fun powerBackReminderChecksFault() {
        val r = ua.svetlo.monitor.notify.Reminder(ua.svetlo.monitor.notify.Reminder.BACK, "h|4.2|x", at.minusHours(2), at, false, "", "", Lang.Uk, "zaporizhia", "4.2")
        assertFalse(ua.svetlo.monitor.notify.Reminders.faultAt(repo, listOf(home), r, at))
        put(faultItem("fault", "2026-11-26T11:20", "2026-11-26T19:00"))
        assertTrue(ua.svetlo.monitor.notify.Reminders.faultAt(repo, listOf(home), r, at))
        assertFalse(ua.svetlo.monitor.notify.Reminders.faultAt(repo, listOf(home.copy(id = "other")), r, at))
    }

    @Test fun plannedRepairOnceAndQuietEnd() {
        val p = HouseFault(FaultKind.Planned, LocalDateTime.of(2026, 11, 28, 10, 0), LocalDateTime.of(2026, 11, 28, 16, 0))
        val (a, s) = FaultAlerts.diff(repo, home, listOf(p), none, at)
        assertTrue(a.single().plan)
        assertTrue(a.single().text, a.single().text.endsWith("Світла не буде 28 листопада 10:00–16:00."))
        assertTrue(FaultAlerts.diff(repo, home, listOf(p), s, at).first.isEmpty())
        // Закончился по времени — без уведомления.
        assertTrue(FaultAlerts.diff(repo, home, listOf(p), FaultAlerts.Seen(p.key, null), p.to!!.plusMinutes(5)).first.isEmpty())
    }
}

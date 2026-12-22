package ua.svetlo.monitor

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.geometry.Offset
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.svetlo.monitor.data.Lang
import ua.svetlo.monitor.data.AppUpdate
import ua.svetlo.monitor.data.Address
import ua.svetlo.monitor.data.LiveRepository
import ua.svetlo.monitor.data.ScheduleStore
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.ui.Routes
import ua.svetlo.monitor.ui.SvetloContent
import ua.svetlo.monitor.ui.theme.ThemeMode
import java.time.LocalDateTime

/**
 * Скриншоты всех экранов на разных размерах. Запуск: gradle testDebugUnitTest.
 * Картинки сохраняются в app/build/outputs/roborazzi.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class ScreenshotTest(private val device: String, private val qualifiers: String) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun devices() = listOf(
            arrayOf("phone", "w390dp-h844dp-port-xhdpi"),
            arrayOf("small", "w340dp-h700dp-port-xhdpi"),
            arrayOf("fold", "w673dp-h841dp-port-xhdpi"),
            arrayOf("tablet", "w1280dp-h800dp-land-mdpi"),
            arrayOf("landscape", "w844dp-h390dp-land-xhdpi"),
        )
    }

    @get:Rule val compose = createComposeRule()

    private val now = LocalDateTime.of(2026, 11, 26, 14, 36)

    private val addrs = listOf(
        Address("home", "Дім", "вулиця Лєскова, 9", "Київ", "kyiv-city", "3.1"),
        Address("parents", "Батьки", "Соборний проспект, 151", "Запоріжжя", "zaporizhia", "4.2"),
        Address("work", "Робота", "", "Дніпро", "dnipropetrovsk", "2.1"),
    )
    private val on = Settings(onboarded = true, addresses = addrs, selectedId = "home")

    private val repo by lazy {
        val dir = kotlin.io.path.createTempDirectory("svetlo").toFile()
        val store = ScheduleStore(dir)
        listOf("regions", "kyiv-city", "kyiv", "dnipropetrovsk", "odessa", "lviv", "zaporizhia").forEach { n ->
            store.put("$n.json", javaClass.getResource("/fixtures/$n.json")!!.readText())
        }
        store.put("addr/zaporizhia.json", javaClass.getResource("/fixtures/addr/zaporizhia.json")!!.readText())
        LiveRepository(store)
    }

    private val upd = AppUpdate.Info(99, "1.14", "https://example.invalid/a.apk", null, 0, "Кнопка «Оновити»: застосунок сам завантажує нову версію.", 0)
    private fun withUpdate(st: AppUpdate.State, block: () -> Unit) {
        AppUpdate.setStateForTest(st)
        try { block() } finally { AppUpdate.setStateForTest(AppUpdate.State.None) }
    }

    private fun shot(name: String, route: String, s: Settings = on, fontScale: Float? = null, waitNetMs: Long = 0, at: LocalDateTime = now) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        if (fontScale != null) RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { SvetloContent(repo, s, at, {}, route) }
        compose.mainClock.advanceTimeBy(1500)
        // Если экрану нужна сеть, ждём реальное время.
        var waited = 0L
        while (waited < waitNetMs) { Thread.sleep(500); compose.mainClock.advanceTimeBy(500); waited += 500 }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${device}_$name.png")
    }

    @Test fun home() = shot("home", Routes.Home)
    @Test fun homeEmergencyDark() = shot("home_emergency_dark", Routes.Home, on.copy(selectedId = "work", theme = ThemeMode.Dark))
    @Test fun homeZpDark() = shot("home_zp_dark", Routes.Home, on.copy(selectedId = "parents", theme = ThemeMode.Dark))
    /** Свет выключен, до включения меньше 30 минут: подсказка «можуть дати раніше». */
    @Test fun homeEarlyOn() = shot("home_early_on", Routes.Home, at = LocalDateTime.of(2026, 11, 26, 21, 40))
    /** Авария в доме: оранжевый статус, срок, ремонт впереди. Адрес «parents» — Соборний проспект, 151. */
    private fun withFault(vararg f: String, block: () -> Unit) {
        val regions = org.json.JSONObject(javaClass.getResource("/fixtures/regions.json")!!.readText())
        val arr = regions.getJSONArray("regions")
        for (i in 0 until arr.length()) arr.getJSONObject(i).let { if (it.getString("id") == "zaporizhia") it.put("faults", org.json.JSONObject("""{"hash":"t","checkedAt":"2026-11-26T14:35:00+02:00"}""")) }
        (repo as LiveRepository).store.put("regions.json", regions.toString())
        repo.store.put("faults-zaporizhia.json", faultsJson(*f))
        block()
    }
    private val atFault = on.copy(selectedId = "parents")
    @Test fun homeFault() = withFault(faultItem("fault", "2026-11-26T11:20", "2026-11-26T19:00"), faultItem("planned", "2026-11-28T10:00", "2026-11-28T16:00")) { shot("home_fault", Routes.Home, atFault) }
    @Test fun homeFaultDark() = withFault(faultItem("fault", "2026-11-25T20:12", null)) { shot("home_fault_dark", Routes.Home, atFault.copy(theme = ThemeMode.Dark, lang = Lang.Ru)) }
    @Test fun homeRepairLarge() = withFault(faultItem("planned", "2026-11-26T10:00", "2026-11-26T16:00")) { shot("home_repair_large", Routes.Home, atFault.copy(largeText = true)) }
    @Test fun addressesFault() = withFault(faultItem("fault", "2026-11-26T11:20", "2026-11-26T19:00")) { shot("addresses_fault", Routes.Addresses, atFault) }
    @Test fun homeLargeText() = shot("home_large", Routes.Home, on.copy(largeText = true))
    @Test fun homeSystemFont() = shot("home_font130", Routes.Home, fontScale = 1.3f)
    @Test fun map() = shot("map", Routes.Map)
    @Test fun city() = shot("city", Routes.city())
    @Test fun schedule() = shot("schedule", Routes.Schedule)
    @Test fun detail() = shot("detail", "detail")
    @Test fun detailZpDark() = shot("detail_zp_dark", "detail", on.copy(selectedId = "parents", theme = ThemeMode.Dark))
    @Test fun detailEmergency() = shot("detail_emergency", "detail", on.copy(selectedId = "work"))
    @Test fun area() = shot("area", Routes.Area)
    @Test fun windows() = shot("windows", Routes.Windows)
    @Test fun windowsRuZp() = shot("windows_ru_zp", Routes.Windows, on.copy(selectedId = "parents", lang = Lang.Ru))
    @Test fun more() = shot("more", Routes.More)
    /** Вышла новая версия: карточка «Оновити» на главной; скачивание; устаревшая версия (ниже min). */
    @Test fun homeUpdate() = withUpdate(AppUpdate.State.Available(upd)) { shot("home_update", Routes.Home) }
    @Test fun homeUpdateDownloading() = withUpdate(AppUpdate.State.Downloading(upd, 0.42f)) { shot("home_update_dl", Routes.Home, on.copy(theme = ThemeMode.Dark)) }
    @Test fun moreUpdateOutdated() = withUpdate(AppUpdate.State.Available(upd.copy(min = 999))) { shot("more_update_outdated", Routes.More) }
    @Test fun moreDark() = shot("more_dark", Routes.More, on.copy(theme = ThemeMode.Dark))
    @Test fun onboarding() = shot("onboarding", Routes.Onboarding, Settings())
    /** Первый запуск: область → поиск дома → очередь из списка облэнерго. */
    @Test fun onboardingFlow() {
        if (device != "phone") return
        RuntimeEnvironment.setQualifiers(qualifiers)
        compose.setContent { SvetloContent(repo, Settings(), now, {}, Routes.Onboarding) }
        val step = { name: String -> compose.mainClock.advanceTimeBy(1500); compose.onRoot().captureRoboImage("build/outputs/roborazzi/${device}_onboarding_$name.png") }
        compose.onNodeWithText("Почати").performClick(); step("region")
        compose.onNodeWithText("Запорізька").performClick(); step("house")
        compose.onNode(hasSetTextAction()).performTextInput("соборний 165"); step("search")
        compose.onNodeWithText("пр. Соборний, 165").performClick(); step("picked")
        compose.onNodeWithText("Вручну").assertDoesNotExist()
        compose.onNodeWithText("Черга", substring = true).assertExists()
    }
    @Test fun addresses() = shot("addresses", Routes.Addresses)
    @Test fun sources() = shot("sources", Routes.Sources)
    @Test fun notif() = shot("notif", Routes.Notif)
    @Test fun feedbackSchedule() = shot("feedback_schedule", Routes.feedback("schedule"))
    @Test fun feedbackReplies() {
        val now = 1_795_000_000L
        RuntimeEnvironment.getApplication().getSharedPreferences("feedback", android.content.Context.MODE_PRIVATE).edit()
            .putString("cache", """{"items":[
              {"id":12,"kind":"idea","text":"Додайте, будь ласка, віджет на 2 черги одразу","created":${now - 3600},"replies":[]},
              {"id":11,"kind":"schedule","text":"У нас світло вимкнули о 14:00, а в застосунку відключення з 16:00","created":${now - 86400},"replies":[{"t":"Дякую! Обленерго змінило графік о 13:40, ми підхопили його із запізненням. Виправив перевірку — тепер раз на хвилину.","at":${now - 80000}}]},
              {"id":13,"kind":"other","text":"Супер, тепер збігається","created":${now - 60000},"parent":11,"replies":[]}
            ]}""").putInt("seen", 0).apply()
        shot("feedback_replies", Routes.feedback())
    }
    @Test fun cityZaporizhzhia() = shot("city_zp", Routes.city(id = "zaporizhzhia"), on.copy(selectedId = "parents"))
    @Test fun cityZaporizhzhiaDark() = shot("city_zp_dark", Routes.city(id = "zaporizhzhia"), on.copy(selectedId = "parents", theme = ThemeMode.Dark))
    /** Жесты карты: двойной тап приближает к точке, щипок — вокруг пальцев; на близком масштабе видны номера домов. */
    @Test fun cityZoomGestures() {
        if (device != "phone") return
        RuntimeEnvironment.setQualifiers(qualifiers)
        val s = on.copy(selectedId = "parents", theme = ThemeMode.Dark)
        compose.setContent { SvetloContent(repo, s, now, {}, Routes.city(id = "zaporizhzhia")) }
        compose.mainClock.advanceTimeBy(1500)
        val map = compose.onNodeWithContentDescription("Мапа будинків міста")
        val snap = { name: String -> compose.mainClock.advanceTimeBy(1200); compose.onRoot().captureRoboImage("build/outputs/roborazzi/${device}_city_zoom_$name.png") }
        map.performTouchInput { pinch(center - Offset(150f, 0f), center - Offset(30f, 0f), center + Offset(150f, 0f), center + Offset(30f, 0f)) }
        snap("1_out")
        map.performTouchInput { doubleClick(center) }
        snap("2_double")
        map.performTouchInput { doubleClick(center) }
        snap("3_double2")
        map.performTouchInput { pinch(center + Offset(-100f, 300f), center + Offset(-250f, 300f), center + Offset(-20f, 300f), center + Offset(130f, 300f)) }
        snap("4_close")
    }
    @Test fun homeRussian() = shot("home_ru", Routes.Home, on.copy(lang = Lang.Ru))
    /** Английский: главная, график, «Успею?», «Ещё», карта Украины и Запорожья. */
    @Test fun homeEnglish() = shot("home_en", Routes.Home, on.copy(lang = Lang.En))
    @Test fun homeEnglishZp() = shot("home_en_zp", Routes.Home, on.copy(selectedId = "parents", lang = Lang.En))
    @Test fun scheduleEnglish() = shot("schedule_en", Routes.Schedule, on.copy(lang = Lang.En))
    @Test fun detailEnglish() = shot("detail_en", "detail", on.copy(lang = Lang.En))
    @Test fun windowsEnglish() = shot("windows_en", Routes.Windows, on.copy(lang = Lang.En))
    @Test fun moreEnglish() = shot("more_en", Routes.More, on.copy(lang = Lang.En))
    @Test fun mapEnglish() = shot("map_en", Routes.Map, on.copy(lang = Lang.En))
    @Test fun cityEnglish() = shot("city_zp_en", Routes.city(id = "zaporizhzhia"), on.copy(selectedId = "parents", lang = Lang.En))
    @Test fun onboardingEnglish() = shot("onboarding_en", Routes.Onboarding, Settings(lang = Lang.En))
}

package ua.svetlo.monitor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.svetlo.monitor.data.Address
import ua.svetlo.monitor.data.LiveRepository
import ua.svetlo.monitor.data.ScheduleStore
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.ui.Routes
import ua.svetlo.monitor.ui.SvetloContent
import java.time.LocalDateTime

/** Поле адреса не теряет фокус (клавиатура не закрывается), когда окно становится ниже из-за клавиатуры. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w390dp-h844dp-port-xhdpi")
class KeyboardFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun fieldKeepsFocusWhenWindowShrinks() {
        val dir = kotlin.io.path.createTempDirectory("kb").toFile()
        val store = ScheduleStore(dir)
        store.put("regions.json", javaClass.getResource("/fixtures/regions.json")!!.readText())
        val repo = LiveRepository(store)
        val s = Settings(onboarded = true, addresses = listOf(Address("home", "Дім", "", "Київ", "kyiv-city", "1.1")), selectedId = "home")
        var h by mutableStateOf(800.dp)
        compose.setContent { Box(Modifier.fillMaxWidth().height(h)) { SvetloContent(repo, s, LocalDateTime.of(2026, 11, 26, 14, 0), {}, Routes.Addresses) } }
        compose.onNodeWithText("+ Додати адресу").performClick()
        compose.onNodeWithText("Київ").performClick()
        compose.onAllNodes(hasSetTextAction())[0].performScrollTo().performClick()
        compose.onAllNodes(hasSetTextAction())[0].assertIsFocused()
        h = 420.dp // клавиатура «съела» половину экрана
        compose.waitForIdle()
        compose.onAllNodes(hasSetTextAction())[0].assertIsFocused()
    }
}

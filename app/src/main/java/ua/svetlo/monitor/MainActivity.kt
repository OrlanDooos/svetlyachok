package ua.svetlo.monitor

import android.content.Intent
import android.os.Bundle
import ua.svetlo.monitor.notify.Notifications
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import ua.svetlo.monitor.ui.SvetloRoot

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // Держим заставку, пока не прочитали настройки, чтобы не мигал онбординг.
        splash.setKeepOnScreenCondition { vm.settings.value == null }
        enableEdgeToEdge()
        vm.openRoute.value = intent?.getStringExtra(Notifications.OPEN)
        setContent { SvetloRoot(vm) }
    }

    override fun onStart() {
        super.onStart()
        vm.setForeground(true)
    }

    override fun onStop() {
        vm.setForeground(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // Вернулись из настроек «Разрешить установку» — продолжаем обновление; заодно проверяем новую версию.
        ua.svetlo.monitor.data.AppUpdate.resume(this)
        vm.checkUpdate()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(Notifications.OPEN)?.let { vm.openRoute.value = it }
    }
}

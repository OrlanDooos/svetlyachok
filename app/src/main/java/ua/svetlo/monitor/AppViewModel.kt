package ua.svetlo.monitor

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import ua.svetlo.monitor.data.DataSource
import ua.svetlo.monitor.data.LiveRepository
import ua.svetlo.monitor.data.ScheduleStore
import ua.svetlo.monitor.notify.Notifications
import ua.svetlo.monitor.notify.Reminders
import ua.svetlo.monitor.notify.RefreshWorker
import ua.svetlo.monitor.notify.Sync
import ua.svetlo.monitor.notify.Widget
import ua.svetlo.monitor.data.OutageRepository
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.data.SettingsStore
import java.time.LocalDateTime

open class SvetloApp : Application() {
    val schedules: ScheduleStore by lazy { ScheduleStore(this) }
    val repository: OutageRepository by lazy { LiveRepository(schedules) }
    val settings: SettingsStore by lazy { SettingsStore(this) }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        RefreshWorker.schedule(this)
        ua.svetlo.monitor.notify.Reliability.armCheck(this, force = false)
        ua.svetlo.monitor.notify.Sensor.ensure(this)
    }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val svetlo = app as SvetloApp
    val repo: OutageRepository = svetlo.repository
    private val store = svetlo.settings

    /** null — настройки ещё читаются с диска (держим заставку). */
    val settings: StateFlow<Settings?> = store.flow.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Экран из уведомления (Notifications.OPEN), его откроет навигация. */
    val openRoute = MutableStateFlow<String?>(null)

    private val _now = MutableStateFlow(LocalDateTime.now(DataSource.Kyiv))
    val now: StateFlow<LocalDateTime> = _now.asStateFlow()

    // Объявлено до init: init сразу вызывает refresh().
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private var loops: kotlinx.coroutines.Job? = null

    /**
     * Часы и проверка графиков работают, только пока приложение на экране. Свёрнутое приложение раньше продолжало
     * качать графики каждую минуту: тратило батарею и трафик.
     */
    fun setForeground(on: Boolean) {
        loops?.cancel(); loops = null
        if (!on) return
        loops = viewModelScope.launch {
            launch {
                while (true) {
                    _now.value = LocalDateTime.now(DataSource.Kyiv)
                    delay(15_000)
                }
            }
            // Пока приложение открыто, проверяем графики каждую минуту (сборщик тоже работает раз в минуту).
            while (true) {
                refresh()
                launch { runCatching { ua.svetlo.monitor.notify.HomeWatch.run(getApplication()) } }
                delay(60_000)
            }
        }
    }

    private var lastRefresh = 0L

    /** Проверка новой версии приложения при каждом открытии (не чаще раза в 2 минуты: раньше после свежего релиза приходилось ждать до 10 минут). */
    fun checkUpdate() {
        viewModelScope.launch { runCatching { ua.svetlo.monitor.data.AppUpdate.check(getApplication(), 2 * 60_000L) } }
        // Анонимный счётчик «открывали сегодня» (раз в сутки), см. Stats.
        viewModelScope.launch {
            runCatching {
                val s = store.flow.first()
                if (s.onboarded) ua.svetlo.monitor.data.Stats.ping(getApplication(), s.selected.region, fg = true)
            }
        }
    }

    /** Проверка новых графиков (с уведомлениями об изменениях, как в фоне). Не чаще раза в 30 секунд. */
    fun refresh() {
        if (_refreshing.value) return
        val t = System.currentTimeMillis()
        if (t - lastRefresh < 30_000) return
        lastRefresh = t
        viewModelScope.launch {
            _refreshing.value = true
            try {
                runCatching { Sync.run(getApplication()) }
                _now.value = LocalDateTime.now(DataSource.Kyiv)
            } finally { _refreshing.value = false }
        }
    }

    fun update(f: (Settings) -> Settings) {
        viewModelScope.launch {
            val before = store.flow.first()
            store.update(f)
            val after = store.flow.first()
            // Новая область — сразу скачиваем её график; изменились адреса или напоминания — перепланируем.
            if (after.addresses.map { it.region }.toSet() != before.addresses.map { it.region }.toSet()) refresh()
            else if (after.addresses != before.addresses || after.selectedId != before.selectedId || after.remindMinutes != before.remindMinutes || after.notifyPowerBack != before.notifyPowerBack || after.quietNight != before.quietNight)
                Reminders.reschedule(getApplication(), repo, after)
            // Виджет показывает выбранный адрес — перерисовываем сразу, а не при следующей фоновой проверке.
            if (after.selected != before.selected || after.lang != before.lang) Widget.updateAll(getApplication())
            // Названия каналов уведомлений в настройках телефона — тоже на языке приложения.
            if (after.lang != before.lang) { ua.svetlo.monitor.data.I18n.lang = after.lang; Notifications.createChannels(getApplication()) }
        }
    }
}

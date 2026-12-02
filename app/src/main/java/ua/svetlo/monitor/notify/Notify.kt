package ua.svetlo.monitor.notify

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import ua.svetlo.monitor.MainActivity
import ua.svetlo.monitor.R
import ua.svetlo.monitor.SvetloApp
import ua.svetlo.monitor.data.DataSource
import ua.svetlo.monitor.data.Feedback
import ua.svetlo.monitor.data.I18n
import ua.svetlo.monitor.data.OutageRepository
import ua.svetlo.monitor.data.RegionMode
import ua.svetlo.monitor.data.Settings
import ua.svetlo.monitor.data.Slot
import ua.svetlo.monitor.data.hm
import ua.svetlo.monitor.data.tr
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

object Notifications {
    const val REMIND = "remind"
    const val CHANGES = "changes"
    const val EMERGENCY = "emergency"
    const val UPDATES = "updates"
    const val FEEDBACK = "feedback"
    /** Extra интента: какой экран открыть по нажатию на уведомление (маршрут навигации). */
    const val OPEN = "open"
    /** Номера уведомлений: у каждого вида свой, чтобы одно не затирало другое. */
    const val ID_UPDATE = 300
    const val ID_FEEDBACK = 301

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(REMIND, tr("Нагадування про відключення", "Напоминания об отключениях", "Outage reminders"), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CHANGES, tr("Зміни графіка", "Изменения графика", "Schedule changes"), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(EMERGENCY, tr("Аварійні відключення", "Аварийные отключения", "Emergency outages"), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(UPDATES, tr("Оновлення застосунку", "Обновления приложения", "App updates"), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(FEEDBACK, tr("Відповіді на відгуки", "Ответы на отзывы", "Feedback replies"), NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun allowed(ctx: Context): Boolean =
        NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    fun show(ctx: Context, id: Int, channel: String, title: String, text: String, silent: Boolean = false, route: String? = null) {
        if (!allowed(ctx)) return
        val intent = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (route != null) intent.putExtra(OPEN, route)
        val open = PendingIntent.getActivity(ctx, if (route != null) 1 else 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_bolt)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true)
            .setSilent(silent)
            .setPriority(if (channel == CHANGES || channel == UPDATES) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (_: SecurityException) {}
    }
}

private fun quiet(s: Settings, t: LocalDateTime) = s.quietNight && (t.hour >= 23 || t.hour < 7)

/** Окно отключения по графику. [maybe] — окно только из «можливо». */
data class OffWindow(val start: LocalDateTime, val end: LocalDateTime, val maybe: Boolean)

/** Напоминания по графику: за N минут до отключения и когда свет должны вернуть; плюс обновление виджета на границах окон. */
object Reminders {
    private const val PREFS = "reminders"

    fun reschedule(ctx: Context, repo: OutageRepository, s: Settings) {
        I18n.lang = s.lang
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Снимаем старые будильники.
        prefs.getStringSet("ids", emptySet())!!.forEach { id ->
            am.cancel(PendingIntent.getBroadcast(ctx, id.toInt(), Intent(ctx, AlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE) ?: return@forEach)
        }
        val ids = mutableSetOf<String>()
        if (!s.onboarded) { prefs.edit().putStringSet("ids", ids).apply(); return }
        val now = LocalDateTime.now(DataSource.Kyiv)
        var code = 1000
        fun add(at: LocalDateTime, title: String?, text: String?, silent: Boolean) {
            set(ctx, am, code, at, title, text, silent); ids += code.toString(); code++
        }
        s.addresses.forEach { a ->
            val mode = repo.summary(a.region)?.mode ?: RegionMode.Unknown
            // При аварийных график показываем, значит и напоминаем по нему (с пометкой). При блэкауте графиков нет.
            if (mode != RegionMode.Schedule && mode != RegionMode.Emergency) return@forEach
            val note = if (mode == RegionMode.Emergency) " " + tr("Аварійні відключення: графік може не діяти.", "Аварийные отключения: график может не действовать.", "Emergency outages: the schedule may not apply.") else ""
            val windows = offWindows(repo, a.region, a.queue, now).take(4)
            windows.forEach { w ->
                val who = "${a.labelName} · ${tr("черга", "очередь", "queue")} ${a.queue}"
                if (s.remindMinutes > 0) {
                    val at = w.start.minusMinutes(s.remindMinutes.toLong())
                    if (at.isAfter(now)) {
                        val title = if (w.maybe) tr("Через ${s.remindMinutes} хв можливе відключення", "Через ${s.remindMinutes} мин возможно отключение", "Possible outage in ${s.remindMinutes} min")
                            else tr("Через ${s.remindMinutes} хв відключать світло", "Через ${s.remindMinutes} мин отключат свет", "Power goes off in ${s.remindMinutes} min")
                        add(at, title, "$who. ${if (w.maybe) tr("Можливе відключення", "Возможное отключение", "Possible outage") else tr("Відключення", "Отключение", "Outage")} ${w.start.hm()}–${w.end.hm()}.$note", quiet(s, at))
                    }
                }
                if (s.notifyPowerBack && !w.maybe && w.end.isAfter(now)) {
                    add(w.end, tr("Світло мають увімкнути", "Свет должны включить", "Power should be back"),
                        "$who. ${tr("За графіком відключення закінчилось о", "По графику отключение закончилось в", "Scheduled outage ended at")} ${w.end.hm()}.$note", quiet(s, w.end))
                }
            }
        }
        // Виджет перекрашиваем ровно на границах окон выбранного адреса (без уведомления).
        val sel = s.selected
        offWindows(repo, sel.region, sel.queue, now).take(4).forEach { w ->
            if (w.start.isAfter(now)) add(w.start, null, null, true)
            if (w.end.isAfter(now)) add(w.end, null, null, true)
        }
        // И в полночь: меняется «сьогодні».
        add(now.toLocalDate().plusDays(1).atStartOfDay().plusMinutes(1), null, null, true)
        prefs.edit().putStringSet("ids", ids).apply()
    }

    /** Окна отключений (и «можливо») по графику на сегодня и завтра, начиная с текущего. */
    fun offWindows(repo: OutageRepository, region: String, queue: String, now: LocalDateTime): List<OffWindow> {
        val d0 = now.toLocalDate()
        val days = listOf(d0, d0.plusDays(1)).map { repo.schedule(region, queue, it) }.takeWhile { it.known && !it.forecast }
        val out = mutableListOf<OffWindow>()
        days.forEach { d ->
            val ranges = d.windows(Slot.Off).map { it to false } + d.windows(Slot.Maybe).map { it to true }
            // Соседние «відключення» и «можливо» склеиваем в одно окно; «можливо» — только если всё окно «можливо».
            ranges.sortedBy { it.first.first }.forEach { (r, maybe) ->
                val a = d.date.atStartOfDay().plusMinutes(r.first * 30L)
                val b = d.date.atStartOfDay().plusMinutes((r.last + 1) * 30L)
                if (out.isNotEmpty() && out.last().end == a) out[out.lastIndex] = out.last().let { it.copy(end = b, maybe = it.maybe && maybe) }
                else out += OffWindow(a, b, maybe)
            }
        }
        return out.filter { it.end.isAfter(now) }
    }

    private fun set(ctx: Context, am: AlarmManager, code: Int, at: LocalDateTime, title: String?, text: String?, silent: Boolean) {
        val i = Intent(ctx, AlarmReceiver::class.java).putExtra("silent", silent).putExtra("id", code)
        if (title != null) i.putExtra("title", title).putExtra("text", text ?: "")
        val pi = PendingIntent.getBroadcast(ctx, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val t = at.atZone(DataSource.Kyiv).toInstant().toEpochMilli()
        // Окно в 2 минуты: точные будильники требуют особого разрешения, а точность до минуты здесь не нужна.
        am.setWindow(AlarmManager.RTC_WAKEUP, t - 60_000, 120_000, pi)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        intent.getStringExtra("title")?.let { title ->
            Notifications.show(ctx, intent.getIntExtra("id", 1), Notifications.REMIND, title, intent.getStringExtra("text") ?: "", intent.getBooleanExtra("silent", false))
        }
        Widget.updateAll(ctx)
    }
}

/** После перезагрузки телефона будильники пропадают — ставим заново. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        RefreshWorker.schedule(ctx)
        RefreshWorker.runOnce(ctx)
    }
}

/**
 * Проверка графиков с уведомлениями об изменениях. Одна на всё приложение: её зовут и фоновая проверка, и открытое
 * приложение. Раньше открытое приложение скачивало новый график само, и фоновая проверка уже не видела изменений —
 * уведомления «графік змінився» и «аварійні» не приходили.
 */
object Sync {
    private val lock = kotlinx.coroutines.sync.Mutex()

    /** false — сеть или сервер не ответили. */
    suspend fun run(ctx: Context): Boolean = lock.withLock {
        val app = ctx.applicationContext as SvetloApp
        val s = app.settings.flow.first()
        I18n.lang = s.lang
        val regions = s.addresses.map { it.region }.toSet()
        if (!s.onboarded) { app.schedules.refresh(regions); return@withLock app.schedules.lastError == null }
        val repo = app.repository
        val now = LocalDateTime.now(DataSource.Kyiv)
        val dates = listOf(now.toLocalDate(), now.toLocalDate().plusDays(1))
        fun snapshot() = s.addresses.associate { a -> a.id to dates.map { d -> repo.schedule(a.region, a.queue, d).let { if (it.known && !it.forecast) it.slots else null } } }
        val beforeSlots = snapshot()
        val beforeMode = s.addresses.associate { it.region to repo.summary(it.region)?.mode }
        val changed = app.schedules.refresh(regions)
        if (app.schedules.lastError != null) return@withLock false
        val afterSlots = snapshot()
        s.addresses.forEachIndexed { i, a ->
            val mode = repo.summary(a.region)?.mode ?: RegionMode.Unknown
            val was = beforeMode[a.region]
            if (s.notifyEmergency && was != null && was != mode && (mode == RegionMode.Emergency || mode == RegionMode.Blackout)) {
                Notifications.show(ctx, 200 + i, Notifications.EMERGENCY,
                    if (mode == RegionMode.Blackout) tr("Блекаут", "Блэкаут", "Blackout") else tr("Аварійні відключення", "Аварийные отключения", "Emergency outages"),
                    "${a.labelName}: " + (repo.region(a.region)?.attention?.take(220) ?: tr("аварійні відключення, графік може не діяти", "аварийные отключения, график может не действовать", "emergency outages, the schedule may not apply")))
            } else if (s.notifyChanges && a.region in changed && beforeSlots[a.id] != afterSlots[a.id] && afterSlots[a.id]?.any { it != null } == true) {
                val idx = dates.indices.firstOrNull { beforeSlots[a.id]?.getOrNull(it) != afterSlots[a.id]?.getOrNull(it) } ?: 0
                val day = if (idx == 0) tr("сьогодні", "сегодня", "today") else tr("завтра", "завтра", "tomorrow")
                val w = Reminders.offWindows(repo, a.region, a.queue, now).filter { it.start.toLocalDate() == dates[idx] || idx == 0 }.take(4)
                Notifications.show(ctx, 100 + i, Notifications.CHANGES, if (beforeSlots[a.id]?.getOrNull(idx) == null) tr("Опубліковано графік на $day", "Опубликован график на $day", "Schedule for $day published") else tr("Графік на $day змінився", "График на $day изменился", "Schedule for $day changed"),
                    "${a.labelName} · ${tr("черга", "очередь", "queue")} ${a.queue}: " + (if (w.isEmpty()) tr("відключень немає", "отключений нет", "no outages") else w.joinToString(", ") { "${it.start.hm()}–${it.end.hm()}" + if (it.maybe) tr(" (можливо)", " (возможно)", " (possible)") else "" }),
                    silent = quiet(s, now))
            }
        }
        Reminders.reschedule(ctx, repo, s)
        Widget.updateAll(ctx)
        true
    }
}

/** Фоновая проверка графиков примерно раз в 15 минут. */
class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as SvetloApp
        val s = app.settings.flow.first()
        I18n.lang = s.lang
        if (!s.onboarded) return Result.success()
        // Ответы автора на отзывы: отдельно от графиков, ошибка здесь не мешает остальному.
        runCatching {
            val fresh = Feedback.checkReplies(applicationContext)
            if (fresh.isNotEmpty()) {
                val (item, reply) = fresh.last()
                Notifications.show(applicationContext, Notifications.ID_FEEDBACK, Notifications.FEEDBACK,
                    if (fresh.size > 1) tr("Автор відповів на ваші відгуки (${fresh.size})", "Автор ответил на ваши отзывы (${fresh.size})", "The author replied to your feedback (${fresh.size})") else tr("Автор відповів на ваш відгук", "Автор ответил на ваш отзыв", "The author replied to your feedback"),
                    reply.text.take(300) + "\n\n" + tr("На: «${item.text.take(60)}»", "На: «${item.text.take(60)}»", "Re: «${item.text.take(60)}»"), route = "feedback")
            }
        }
        runCatching { ua.svetlo.monitor.data.Stats.ping(applicationContext, s.selected.region, fg = false) }
        if (!Sync.run(applicationContext)) return Result.retry()
        notifyUpdate(s)
        return Result.success()
    }

/** Новая версия приложения: одно уведомление на версию (проверка не чаще раза в 6 часов). */
    private suspend fun notifyUpdate(s: Settings) {
        val info = runCatching { ua.svetlo.monitor.data.AppUpdate.check(applicationContext, 6 * 3600_000L) }.getOrNull() ?: return
        val prefs = applicationContext.getSharedPreferences("update", Context.MODE_PRIVATE)
        if (prefs.getInt("notified", 0) >= info.code) return
        Notifications.show(applicationContext, Notifications.ID_UPDATE, Notifications.UPDATES,
            tr("Вийшов Світлячок ${info.name}", "Вышел Светлячок ${info.name}", "Svitlyachok ${info.name} is out"),
            info.notes ?: tr("Відкрийте застосунок і натисніть «Оновити».", "Откройте приложение и нажмите «Обновить».", "Open the app and tap «Update»."),
            silent = quiet(s, LocalDateTime.now(DataSource.Kyiv)))
        prefs.edit().putInt("notified", info.code).apply()
    }

    companion object {
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("refresh", ExistingPeriodicWorkPolicy.KEEP, req)
        }
        fun runOnce(ctx: Context) {
            WorkManager.getInstance(ctx).enqueue(androidx.work.OneTimeWorkRequestBuilder<RefreshWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }
    }
}

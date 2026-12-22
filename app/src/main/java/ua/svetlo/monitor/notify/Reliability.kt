package ua.svetlo.monitor.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import ua.svetlo.monitor.SvetloApp

/**
 * Всё, от чего зависит, придут ли напоминания вовремя: разрешение на точные будильники, исключение из экономии
 * батареи (Samsung «сплячі програми», Xiaomi и др. иначе убивают приложение), автозапуск у некоторых производителей.
 */
object Reliability {
    fun exactAllowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() != false

    fun batteryUnrestricted(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) != false

    /** Все системные условия выполнены (автозапуск у Xiaomi и др. проверить нельзя — он отдельно). */
    fun ok(ctx: Context) = Notifications.allowed(ctx) && exactAllowed(ctx) && batteryUnrestricted(ctx)

    /** Системный запрос «Не обмежувати роботу у фоні» (на Samsung — «Без обмежень»). */
    fun batteryIntent(ctx: Context): Intent =
        Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))

    fun exactIntent(ctx: Context): Intent? = if (Build.VERSION.SDK_INT >= 31)
        Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")) else null

    fun open(ctx: Context, i: Intent, fallback: Intent? = null) {
        val ok = runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (!ok) runCatching { ctx.startActivity((fallback ?: appDetails(ctx)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun openBattery(ctx: Context) = open(ctx, batteryIntent(ctx), Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))

    fun appDetails(ctx: Context) = Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))

    /** Экран автозапуска у производителей, которые без него не дают приложению просыпаться. null — такого нет. */
    fun autostartIntent(): Intent? {
        val m = Build.MANUFACTURER.lowercase()
        val c = when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            m.contains("huawei") || m.contains("honor") -> ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")
            m.contains("vivo") || m.contains("iqoo") -> ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
            m.contains("asus") -> ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity")
            else -> return null
        }
        return Intent().setComponent(c)
    }

    private const val CHECK_CODE = 999
    private const val CHECK_ACTION = "ua.svetlo.monitor.CHECK"
    /** Проверка графика во сне: раз в 15 минут точным будильником (WorkManager в режиме сна откладывается на часы). */
    const val CHECK_MINUTES = 15L

    private fun checkIntent(ctx: Context, flags: Int) =
        PendingIntent.getBroadcast(ctx, CHECK_CODE, Intent(ctx, CheckReceiver::class.java).setAction(CHECK_ACTION), PendingIntent.FLAG_IMMUTABLE or flags)

    /** Ставит следующую проверку. [force] = false — только если она ещё не стоит. */
    fun armCheck(ctx: Context, force: Boolean) {
        if (!force && checkIntent(ctx, PendingIntent.FLAG_NO_CREATE) != null) return
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = checkIntent(ctx, PendingIntent.FLAG_UPDATE_CURRENT)
        val t = System.currentTimeMillis() + CHECK_MINUTES * 60_000
        if (exactAllowed(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
    }

    /** Будильники напоминаний заново, из сохранённых на телефоне графиков: сеть не нужна. */
    suspend fun rescheduleLocal(ctx: Context) {
        val app = ctx.applicationContext as SvetloApp
        val s = app.settings.flow.first()
        Reminders.reschedule(ctx, app.repository, s)
        Widget.updateAll(ctx)
    }
}

/** Проверка графиков по будильнику: работает и когда телефон спит, и когда фоновые задачи отложены. */
class CheckReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        // Следующую ставим сразу: если сети нет и проверка упадёт, цепочка не должна прерваться.
        Reliability.armCheck(ctx, force = true)
        Sensor.ensure(ctx)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { withTimeoutOrNull(25_000) {
                launch { runCatching { HomeWatch.run(ctx) } }
                runCatching { Sync.run(ctx) }
            } } finally { pending.finish() }
        }
    }
}

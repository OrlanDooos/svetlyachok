package ua.svetlo.monitor.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import ua.svetlo.monitor.MainActivity
import ua.svetlo.monitor.R
import ua.svetlo.monitor.SvetloApp
import ua.svetlo.monitor.data.DataSource
import ua.svetlo.monitor.data.HomeLink
import ua.svetlo.monitor.data.I18n
import ua.svetlo.monitor.data.tr
import java.time.LocalDateTime

/**
 * Телефон-датчик: есть зарядка — дома есть свет. Изменение отправляем на сервер (data/HomeLink.kt) и раз в 5 минут
 * отмечаемся «я на связи»: если вместе со светом пропал и интернет, сервер заметит тишину и сам сообщит близким.
 */
object Sensor {
    /** Провод задели или свет моргнул: изменение считаем настоящим, если оно держится столько. */
    const val DEBOUNCE_MS = 30_000L
    private const val BEAT_ON_MIN = 5L
    /** На батарее бережём заряд: о возвращении света телефон узнаёт сразу и без отметок. */
    private const val BEAT_OFF_MIN = 15L
    private const val MAX_EVENTS = 50
    private const val ALARM_CODE = 998
    private const val PREFS = "sensor"

    /** [power] — подтверждённое состояние, [candidateAt] — когда зарядка стала другой (ещё не подтверждено), [events] — что не отправлено. */
    data class State(val id: String, val key: String, val code: String, val name: String, val power: Boolean, val since: Long,
                     val candidateAt: Long? = null, val events: List<Pair<Boolean, Long>> = emptyList(), val lastOk: Long = 0, val chats: Int = 0)

    /** Очередное наблюдение за зарядкой. Время — миллисекунды. */
    fun step(s: State, plugged: Boolean, now: Long): State {
        if (plugged == s.power) return if (s.candidateAt == null) s else s.copy(candidateAt = null)
        // Часы телефона перевели назад — начинаем отсчёт заново.
        val from = s.candidateAt?.takeIf { it <= now } ?: return s.copy(candidateAt = now)
        if (now - from < DEBOUNCE_MS) return s
        return s.copy(power = plugged, since = from, candidateAt = null, events = (s.events + (plugged to from)).takeLast(MAX_EVENTS))
    }

    fun beatBody(s: State, now: Long): JSONObject = JSONObject().put("id", s.id).put("key", s.key).put("power", if (s.power) 1 else 0)
        .put("ev", JSONArray(s.events.map { (p, at) -> JSONObject().put("p", if (p) 1 else 0).put("ago", ((now - at) / 1000).coerceAtLeast(0)) }))

    fun encode(s: State): String = JSONObject().put("id", s.id).put("key", s.key).put("code", s.code).put("name", s.name).put("power", s.power).put("since", s.since)
        .put("cand", s.candidateAt ?: -1L).put("ev", JSONArray(s.events.map { JSONArray(listOf(it.first, it.second)) })).put("ok", s.lastOk).put("chats", s.chats).toString()

    fun decode(raw: String): State = JSONObject(raw).let { o ->
        val ev = o.getJSONArray("ev")
        State(o.getString("id"), o.getString("key"), o.getString("code"), o.getString("name"), o.getBoolean("power"), o.getLong("since"),
            o.getLong("cand").takeIf { it >= 0 }, (0 until ev.length()).map { i -> ev.getJSONArray(i).let { it.getBoolean(0) to it.getLong(1) } }, o.getLong("ok"), o.getInt("chats"))
    }

    private val _state = MutableStateFlow<State?>(null)
    private var loaded = false
    /** Состояние меняем только под этим замком; сеть — под отдельным, чтобы медленный запрос не задерживал наблюдение. */
    private val stateLock = Any()
    private val net = Mutex()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** null — этот телефон не датчик. */
    fun state(ctx: Context): StateFlow<State?> = synchronized(stateLock) {
        if (!loaded) { _state.value = prefs(ctx).getString("state", null)?.let { runCatching { decode(it) }.getOrNull() }; loaded = true }
        _state
    }

    fun setForTest(s: State?) { loaded = true; _state.value = s }

    /** commit, а не apply: телефон может выключиться в любой момент, а событие терять нельзя. */
    private fun change(ctx: Context, f: (State) -> State?): State? = synchronized(stateLock) {
        val was = state(ctx).value ?: return null
        val next = f(was)
        if (next != was) {
            prefs(ctx).edit().apply { if (next == null) remove("state") else putString("state", encode(next)) }.commit()
            _state.value = next
        }
        next
    }

    fun plugged(ctx: Context): Boolean =
        (ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    fun observe(ctx: Context): State? {
        val p = plugged(ctx)
        return change(ctx) { step(it, p, System.currentTimeMillis()) }
    }

    suspend fun create(ctx: Context, name: String): HomeLink.Result {
        val now = System.currentTimeMillis()
        val r = HomeLink.call("home", JSONObject().put("name", name.trim().take(HomeLink.MAX_NAME)).put("lang", I18n.lang.name.lowercase()).put("power", 1))
        val b = r.body
        if (r.code != 200 || b == null) return when (r.code) { 429 -> HomeLink.Result.TooMany; 503 -> HomeLink.Result.Full; else -> HomeLink.Result.Failed }
        val s = State(b.getString("id"), b.getString("key"), b.getString("code"), name.trim().take(HomeLink.MAX_NAME), true, now, lastOk = now)
        synchronized(stateLock) { prefs(ctx).edit().putString("state", encode(s)).commit(); loaded = true; _state.value = s }
        ensure(ctx)
        return HomeLink.Result.Ok
    }

    /** Выключить датчик. false — сервер не ответил: оставляем датчик, иначе близкие получат ложное «датчик мовчить». */
    suspend fun remove(ctx: Context): Boolean {
        val s = state(ctx).value ?: return true
        val r = HomeLink.call("home/delete", JSONObject().put("id", s.id).put("key", s.key))
        if (r.code != 200 && !gone(r)) return false
        forget(ctx)
        return true
    }

    private fun gone(r: HomeLink.Reply) = r.code == 404 && r.body?.optString("error") == "not found"

    private fun forget(ctx: Context) {
        change(ctx) { null }
        ctx.getSystemService(AlarmManager::class.java)?.cancel(alarm(ctx))
        ctx.stopService(Intent(ctx, SensorService::class.java))
    }

    /** Отметка на сервере вместе со всем, что не удалось отправить раньше. */
    suspend fun beat(ctx: Context): Boolean = net.withLock {
        val s = observe(ctx) ?: return@withLock false
        val r = HomeLink.call("home/beat", beatBody(s, System.currentTimeMillis()))
        if (gone(r)) { forget(ctx); return@withLock false }
        if (r.code != 200) return@withLock false
        // Пока шёл запрос, могло случиться новое событие: убираем только отправленные.
        change(ctx) { it.copy(events = it.events.filter { e -> e !in s.events }, lastOk = System.currentTimeMillis(), chats = r.body?.optInt("chats") ?: it.chats) }
        true
    }

    private fun alarm(ctx: Context) = PendingIntent.getBroadcast(ctx, ALARM_CODE, Intent(ctx, SensorReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun arm(ctx: Context) {
        val s = state(ctx).value ?: return
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val t = System.currentTimeMillis() + (if (s.power) BEAT_ON_MIN else BEAT_OFF_MIN) * 60_000
        if (Reliability.exactAllowed(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, alarm(ctx))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, alarm(ctx))
    }

    /** Датчик включён — служба и отметки должны работать. Зовём при запуске, перезагрузке и каждой фоновой проверке. */
    fun ensure(ctx: Context) {
        if (state(ctx).value == null) return
        arm(ctx)
        // Android может не разрешить запуск службы из фона — отметки по будильнику всё равно идут.
        runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, SensorService::class.java)) }
    }
}

/** Отметка по будильнику: работает, даже если систему попросили убить службу. */
class SensorReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Sensor.observe(ctx) ?: return
        Sensor.ensure(ctx)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { withTimeoutOrNull(25_000) { runCatching { Sensor.beat(ctx) } } } finally { pending.finish() }
        }
    }
}

/** Служба с постоянным уведомлением: только ей Android сразу сообщает, что зарядка пропала или появилась. */
class SensorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var settle: Job? = null
    private var online: ConnectivityManager.NetworkCallback? = null
    private val wake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "svetlo:sensor").apply { setReferenceCounted(false) } }

    private val power = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) = settle()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val started = runCatching { ServiceCompat.startForeground(this, Notifications.ID_SENSOR, notification(), type) }.isSuccess
        if (!started) { stopSelf(); return }
        ContextCompat.registerReceiver(this, power, IntentFilter().apply { addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        // Пропал Wi-Fi, телефон перешёл на мобильный интернет (или сеть вернулась) — сразу отправляем, что накопилось.
        online = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { scope.launch { if (Sensor.state(applicationContext).value?.events?.isNotEmpty() == true) send() } }
        }.also { cb -> runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(cb) } }
        scope.launch {
            I18n.lang = (application as SvetloApp).settings.flow.first().lang
            Sensor.state(applicationContext).collect { refresh() }
        }
        settle()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Sensor.state(this).value == null) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(power) }
        online?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        scope.cancel()
        if (wake.isHeld) wake.release()
        super.onDestroy()
    }

    /** Зарядка изменилась: ждём, держится ли изменение, и отправляем. Телефону на это время не даём уснуть. */
    private fun settle() {
        wake.acquire(3 * 60_000L)
        Sensor.observe(this)
        settle?.cancel()
        settle = scope.launch {
            delay(Sensor.DEBOUNCE_MS + 1_000)
            Sensor.observe(applicationContext)
            Sensor.arm(applicationContext)
            // Роутер гаснет вместе со светом: пока телефон переходит на мобильный интернет, пробуем несколько раз.
            for (pause in longArrayOf(0, 10_000, 20_000, 40_000)) {
                if (Sensor.state(applicationContext).value?.events.isNullOrEmpty()) break
                delay(pause)
                if (send()) break
            }
            if (wake.isHeld) wake.release()   // при новом событии эту задачу отменяют, и телефон не спит дальше
        }
    }

    private suspend fun send() = runCatching { Sensor.beat(applicationContext) }.getOrDefault(false)

    private fun refresh() {
        if (Sensor.state(this).value == null) return
        runCatching { getSystemService(android.app.NotificationManager::class.java).notify(Notifications.ID_SENSOR, notification()) }
    }

    private fun notification(): android.app.Notification {
        val s = Sensor.state(this).value
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(Notifications.OPEN, "homelink"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val now = LocalDateTime.now(DataSource.Kyiv)
        val text = if (s == null) "" else HomeLink.time(s.since / 1000, now).let { t ->
            if (s.power) tr("Світло є з $t", "Свет есть с $t", "Power on since $t") else tr("Світла немає з $t", "Света нет с $t", "No power since $t")
        }
        return NotificationCompat.Builder(this, Notifications.SENSOR)
            .setSmallIcon(R.drawable.ic_stat_bolt)
            .setContentTitle(tr("Датчик світла працює", "Датчик света работает", "Power sensor is running"))
            .setContentText(text).setContentIntent(open).setOngoing(true).setSilent(true).setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}

/** Проверка домов, за которыми следит этот телефон, с уведомлением об изменениях. */
object HomeWatch {
    suspend fun run(ctx: Context) {
        val s = (ctx.applicationContext as SvetloApp).settings.flow.first()
        I18n.lang = s.lang
        HomeLink.poll(ctx, LocalDateTime.now(DataSource.Kyiv)).forEach { (h, text) ->
            Notifications.show(ctx, Notifications.ID_HOME + (h.code.hashCode() and 0xFFF), Notifications.HOME, text.first, text.second, route = "homelink")
        }
    }
}

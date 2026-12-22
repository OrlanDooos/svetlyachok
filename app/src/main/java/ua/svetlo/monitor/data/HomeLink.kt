package ua.svetlo.monitor.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ua.svetlo.monitor.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDateTime

/**
 * «Світло за фактом»: старый телефон на зарядке (датчик, см. notify/Sensor.kt) сообщает серверу, есть ли дома свет.
 * Близкие узнают об этом сразу в Telegram-боте или в этом же приложении — по коду датчика.
 * На статус и графики это не влияет: их по-прежнему определяет облэнерго.
 *
 * На сервер уходят только название («Дім») и «свет есть / нет» со временем — ни адреса, ни очереди.
 */
object HomeLink {
    const val BOT = "svitlyachokUA_bot"
    const val MAX_NAME = 30
    /** Сколько домов можно отслеживать с одного телефона. */
    const val MAX_WATCHED = 5

    /** Состояние дома: время — секунды epoch. [lost] — датчик замолчал. */
    data class Home(val code: String, val name: String, val power: Boolean, val since: Long, val seen: Long, val lost: Boolean,
                    /** Изменения от старых к новым: свет появился (true) или пропал. */
                    val log: List<Pair<Boolean, Long>> = emptyList()) {
        /** Когда свет пропал в последний раз, если сейчас он есть. */
        val offBefore: Long? get() = if (power) log.lastOrNull { !it.first && it.second <= since }?.second else null
    }

    enum class Result { Ok, NotFound, TooMany, Full, Failed }

    class Reply(val code: Int, val body: JSONObject?)

    // ——— Код и ссылки ———

    private val Raw = Regex("[A-HJKMNP-Z2-9]{10}")
    private val InLink = Regex("start(?:group)?=h_([A-Za-z0-9]{10})")

    /** Код из того, что вставили: «ABCDE-FGHJK», ссылка на бота или всё сообщение целиком. null — кода нет. */
    fun parseCode(text: String): String? {
        InLink.find(text)?.let { m -> return m.groupValues[1].uppercase().takeIf { Raw.matches(it) } }
        val plain = text.uppercase().filter { it.isLetterOrDigit() }
        if (Raw.matches(plain)) return plain
        return Regex("(?<![A-Z0-9])([A-Z0-9]{5})-([A-Z0-9]{5})(?![A-Z0-9])").find(text.uppercase())
            ?.let { it.groupValues[1] + it.groupValues[2] }?.takeIf { Raw.matches(it) }
    }

    fun prettyCode(code: String) = code.take(5) + "-" + code.drop(5)
    fun botLink(code: String) = "https://t.me/$BOT?start=h_$code"
    fun groupLink(code: String) = "https://t.me/$BOT?startgroup=h_$code"

    // ——— Тексты ———

    private fun local(at: Long): LocalDateTime = Instant.ofEpochSecond(at).atZone(DataSource.Kyiv).toLocalDateTime()

    /** «14:03», а если не сегодня — «21 грудня, 14:03». */
    fun time(at: Long, now: LocalDateTime): String =
        local(at).let { if (it.toLocalDate() == now.toLocalDate()) it.hm() else "${it.toLocalDate().ruDayMonth()}, ${it.hm()}" }

    fun title(h: Home): String = when {
        h.lost && h.power -> tr("Датчик мовчить", "Датчик молчит", "Sensor is silent")
        h.power -> tr("Світло є", "Свет есть", "Power is on")
        else -> tr("Світла немає", "Света нет", "No power")
    }

    fun details(h: Home, now: LocalDateTime): String = when {
        h.lost && h.power -> tr("Немає зв'язку з ${time(h.seen, now)}. Імовірно, зникло світло, а разом із ним інтернет.",
            "Нет связи с ${time(h.seen, now)}. Вероятно, пропал свет, а вместе с ним интернет.",
            "No contact since ${time(h.seen, now)}. The power probably went off together with the internet.")
        h.lost -> tr("З ${time(h.since, now)}. Датчик мовчить з ${time(h.seen, now)}: розрядився або без інтернету.",
            "С ${time(h.since, now)}. Датчик молчит с ${time(h.seen, now)}: разрядился или без интернета.",
            "Since ${time(h.since, now)}. The sensor has been silent since ${time(h.seen, now)}: flat battery or no internet.")
        else -> tr("З ${time(h.since, now)}", "С ${time(h.since, now)}", "Since ${time(h.since, now)}") +
            (h.offBefore?.let { off -> formatDuration((h.since - off) / 60).let { d -> tr(". До цього не було $d", ". До этого не было $d", ". It was off for $d before that") } } ?: "")
    }

    /** О чём уведомить: [was] — что видели в прошлый раз. null — ничего нового. */
    fun news(was: Home?, h: Home, now: LocalDateTime): Pair<String, String>? {
        if (was == null || (was.power == h.power && was.since == h.since && was.lost == h.lost)) return null
        val title = when {
            was.since == h.since && was.lost && h.power -> tr("датчик знову на зв'язку", "датчик снова на связи", "the sensor is back online")
            h.lost && h.power -> tr("датчик мовчить", "датчик молчит", "the sensor is silent")
            h.lost || (was.since == h.since && was.lost) -> tr("світла досі немає", "света всё ещё нет", "still no power")
            h.power -> tr("світло є", "свет есть", "power is back")
            else -> tr("світло зникло", "свет пропал", "power went off")
        }
        return "${h.name}: $title" to details(h, now)
    }

    fun shareText(name: String, code: String): String = tr(
        "Дізнавайся, чи є світло: «$name».\nTelegram (повідомить одразу): ${botLink(code)}\nАбо в застосунку «Світлячок»: Ще → Світло за фактом, код ${prettyCode(code)}",
        "Узнавай, есть ли свет: «$name».\nTelegram (сообщит сразу): ${botLink(code)}\nИли в приложении «Світлячок»: Ещё → Свет по факту, код ${prettyCode(code)}",
        "See if the power is on: \"$name\".\nTelegram (instant messages): ${botLink(code)}\nOr in the Svitlyachok app: More → Actual power, code ${prettyCode(code)}")

    // ——— Сеть ———

    /** Запрос к серверу; code 0 — нет сети. */
    suspend fun call(path: String, body: JSONObject? = null): Reply = withContext(Dispatchers.IO) {
        if (!Pins.enabled) return@withContext Reply(0, null)
        runCatching {
            val c = URL(Pins.endpoint(path)).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10000; c.readTimeout = 15000
                c.setRequestProperty("User-Agent", "Svetlyachok-Android")
                if (body != null) {
                    c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                val code = c.responseCode
                val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }
                Reply(code, text?.let { runCatching { JSONObject(it) }.getOrNull() })
            } finally { c.disconnect() }
        }.getOrDefault(Reply(0, null))
    }

    fun parse(code: String, o: JSONObject): Home {
        val log = o.optJSONArray("log") ?: JSONArray()
        return Home(code, o.getString("name"), o.getInt("power") == 1, o.getLong("since"), o.getLong("seen"), o.optInt("lost") == 1,
            (0 until log.length()).map { i -> log.getJSONArray(i).let { (it.getInt(0) == 1) to it.getLong(1) } })
    }

    private fun toJson(h: Home) = JSONObject().put("code", h.code).put("name", h.name).put("power", if (h.power) 1 else 0).put("since", h.since)
        .put("seen", h.seen).put("lost", if (h.lost) 1 else 0).put("log", JSONArray(h.log.map { JSONArray(listOf(if (it.first) 1 else 0, it.second)) }))

    // ——— Дома, за которыми следит этот телефон ———

    private val _watched = MutableStateFlow<List<Home>?>(null)
    private val lock = Mutex()

    private fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("homelink", Context.MODE_PRIVATE)

    fun watched(ctx: Context): StateFlow<List<Home>?> {
        if (_watched.value == null) _watched.value = load(ctx)
        return _watched
    }

    fun setForTest(list: List<Home>?) { _watched.value = list }

    fun decode(raw: String): List<Home> = JSONArray(raw).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { parse(it.getString("code"), it) } } }
    fun encode(list: List<Home>): String = JSONArray(list.map(::toJson)).toString()

    private fun load(ctx: Context) = prefs(ctx).getString("watched", null)?.let { runCatching { decode(it) }.getOrNull() } ?: emptyList()

    private fun save(ctx: Context, list: List<Home>) {
        prefs(ctx).edit().putString("watched", encode(list)).apply()
        _watched.value = list
    }

    suspend fun add(ctx: Context, code: String): Result = lock.withLock {
        val list = load(ctx)
        if (list.size >= MAX_WATCHED && list.none { it.code == code }) return@withLock Result.Full
        val r = call("home?code=$code")
        val h = if (r.code == 200) r.body?.let { runCatching { parse(code, it) }.getOrNull() } else null
        when {
            h != null -> { save(ctx, list.filter { it.code != code } + h); Result.Ok }
            r.code == 404 -> Result.NotFound
            else -> Result.Failed
        }
    }

    suspend fun remove(ctx: Context, code: String) = lock.withLock { save(ctx, load(ctx).filter { it.code != code }) }

    /** Свежее состояние всех домов. Возвращает, о чём уведомить: (дом, заголовок и текст). */
    suspend fun poll(ctx: Context, now: LocalDateTime): List<Pair<Home, Pair<String, String>>> = lock.withLock {
        val old = load(ctx)
        if (old.isEmpty()) return@withLock emptyList()
        val out = mutableListOf<Pair<Home, Pair<String, String>>>()
        val next = old.mapNotNull { was ->
            val r = call("home?code=${was.code}")
            if (r.code == 404 && r.body?.optString("error") == "not found") {
                out += was to ("${was.name}: " + tr("датчик вимкнули", "датчик выключили", "the sensor was turned off") to
                    tr("Повідомлень про світло більше не буде.", "Сообщений о свете больше не будет.", "There will be no more messages about the power."))
                return@mapNotNull null
            }
            val h = if (r.code == 200) r.body?.let { runCatching { parse(was.code, it) }.getOrNull() } else null
            if (h == null) return@mapNotNull was
            news(was, h, now)?.let { out += h to it }
            h
        }
        save(ctx, next)
        out
    }
}

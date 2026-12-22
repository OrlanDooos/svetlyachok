package ua.svetlo.monitor.data

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ua.svetlo.monitor.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime

/**
 * «Написати відгук»: текст уходит на наш сервер (BuildConfig.PINS_URL + /feedback), тот пересылает его автору
 * в Telegram. Автор отвечает там же (reply), ответ лежит на сервере, приложение забирает его через
 * GET /feedback/mine и показывает в «Мої відгуки» (и уведомлением из фоновой проверки).
 *
 * Кроме текста отправляем тему, версию приложения, область, модель телефона и — если пользователь не снял
 * галочку — что приложение показывало для выбранного адреса (адрес, очередь, статус, график, время данных).
 * Тот же обезличенный id установки, что и у отметок: по нему сервер отдаёт ответы только этой установке.
 */
object Feedback {
    val enabled: Boolean get() = BuildConfig.PINS_URL.isNotBlank()
    const val MAX = 2000
    private const val PREFS = "feedback"
    /** Сколько после последнего отзыва фоновая проверка ещё ждёт ответов. */
    private const val WATCH_DAYS = 30L
    private const val CHECK_EVERY_MS = 30 * 60_000L

    enum class Result { Ok, TooMany, Failed }

    enum class Kind(val wire: String, private val uk: String, private val ru: String, private val en: String) {
        Schedule("schedule", "Помилка в графіку", "Ошибка в графике", "Schedule error"),
        Queue("queue", "Не та черга чи адреса", "Не та очередь или адрес", "Wrong queue or address"),
        Bug("bug", "Щось не працює", "Что-то не работает", "Something doesn't work"),
        Idea("idea", "Ідея", "Идея", "Idea"),
        Other("other", "Інше", "Другое", "Other");

        val title: String get() = tr(uk, ru, en)
        /** Подсказка в поле ввода: что написать, чтобы автор смог разобраться. */
        val hint: String get() = when (this) {
            Schedule -> tr("Що не так? Наприклад: світло вимкнули о 14:00, а в графіку відключення з 16:00.", "Что не так? Например: свет выключили в 14:00, а в графике отключение с 16:00.", "What is wrong? For example: power went off at 14:00, but the schedule shows an outage from 16:00.")
            Queue -> tr("Яка черга у вас насправді і звідки ви це знаєте (рахунок, сайт обленерго)?", "Какая очередь у вас на самом деле и откуда вы это знаете (счёт, сайт облэнерго)?", "What is your actual queue and how do you know (bill, oblenergo website)?")
            Bug -> tr("Що ви робили і що сталося? Який екран?", "Что вы делали и что произошло? Какой экран?", "What were you doing and what happened? Which screen?")
            Idea -> tr("Що додати або змінити?", "Что добавить или изменить?", "What should we add or change?")
            Other -> tr("Ваш відгук", "Ваш отзыв", "Your feedback")
        }
        /** Контекст (адрес, график) по умолчанию прикладываем к отзывам о данных и ошибкам. */
        val attachByDefault: Boolean get() = this != Idea

        companion object { fun of(wire: String?) = entries.firstOrNull { it.wire == wire } ?: Other }
    }

    data class Reply(val text: String, val at: Long)
    data class Item(val id: Int, val kind: Kind, val text: String, val created: Long, val parent: Int?, val replies: List<Reply>)

    fun device(): String = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}".take(60)

    /** Что приложение показывает для адреса сейчас — чтобы по отзыву «графік не той» сразу было видно, о чём речь. */
    fun context(repo: OutageRepository, a: Address, now: LocalDateTime): Map<String, String> {
        val st = repo.now(a, now)
        val status = when {
            st.fault != null -> "${st.fault.title}. ${st.fault.untilText(now)}"
            st.lightOn == true && st.nextChange != null -> tr("світло є, вимкнуть о ${st.nextChange.hm()}", "свет есть, выключат в ${st.nextChange.hm()}", "power on, off at ${st.nextChange.hm()}")
            st.lightOn == true -> tr("світло є, відключень немає", "свет есть, отключений нет", "power on, no outages")
            st.lightOn == false && st.nextChange != null -> tr("світла немає, увімкнуть о ${st.nextChange.hm()}", "света нет, включат в ${st.nextChange.hm()}", "no power, back on at ${st.nextChange.hm()}")
            st.lightOn == false -> tr("світла немає", "света нет", "no power")
            else -> st.type.title
        } + if (st.schedulesSuspended && st.lightOn != null) tr(" (аварійні, графік може не діяти)", " (аварийные, график может не действовать)", " (emergency, the schedule may not apply)") else ""
        fun day(d: java.time.LocalDate): String {
            val sc = repo.schedule(a.region, a.queue, d)
            if (!sc.known) return tr("графіка немає", "графика нет", "no schedule")
            val w = sc.windows(Slot.Off).map { r -> "%02d:%02d–%02d:%02d".format(r.first / 2, r.first % 2 * 30, (r.last + 1) / 2, (r.last + 1) % 2 * 30) }
            return (if (w.isEmpty()) tr("без відключень", "без отключений", "no outages") else w.joinToString(", ")) + if (sc.forecast) tr(" (прогноз)", " (прогноз)", " (forecast)") else ""
        }
        val region = repo.summary(a.region)?.name ?: a.region
        val address = listOf(a.street, a.city).filter { it.isNotBlank() }.joinToString(", ").ifBlank { region }
        return linkedMapOf(
            "address" to (if (a.street.isBlank() || a.city.contains(region.substringBefore(" ")) || region.contains(a.city)) address else "$address ($region)"),
            "queue" to a.queue,
            "status" to status,
            "today" to day(now.toLocalDate()),
            "tomorrow" to day(now.toLocalDate().plusDays(1)),
            "updated" to (st.updatedAt?.atZoneSameInstant(DataSource.Kyiv)?.toLocalDateTime()?.let { "${it.toLocalDate().ruDayMonth()} ${it.hm()}" } ?: ""),
            "source" to (st.sourceNote ?: st.operator ?: ""),
        ).filterValues { it.isNotBlank() }
    }

    /** Тот же контекст строками для показа пользователю перед отправкой. */
    fun contextLines(ctx: Map<String, String>): List<String> = listOfNotNull(
        ctx["address"]?.let { a -> a + (ctx["queue"]?.let { tr(" · черга $it", " · очередь $it", " · queue $it") } ?: "") },
        ctx["status"]?.let { tr("Зараз: $it", "Сейчас: $it", "Now: $it") },
        ctx["today"]?.let { tr("Сьогодні: $it", "Сегодня: $it", "Today: $it") },
        ctx["tomorrow"]?.let { tr("Завтра: $it", "Завтра: $it", "Tomorrow: $it") },
        ctx["updated"]?.let { tr("Дані від $it", "Данные от $it", "Data as of $it") + (ctx["source"]?.let { s -> ", $s" } ?: "") },
    )

    fun body(text: String, contact: String, region: String, install: String, device: String,
             kind: Kind = Kind.Other, ctx: Map<String, String>? = null, parent: Int? = null): String =
        JSONObject().put("text", text.trim().take(MAX)).put("contact", contact.trim().take(100))
            .put("app", BuildConfig.VERSION_NAME).put("region", region).put("device", device)
            .put("install", install).put("kind", kind.wire)
            .apply { if (!ctx.isNullOrEmpty()) put("ctx", JSONObject(ctx.mapValues { it.value.take(160) })) }
            .apply { if (parent != null) put("parent", parent) }
            .toString()

    suspend fun send(ctx: Context, text: String, contact: String, region: String,
                     kind: Kind = Kind.Other, context: Map<String, String>? = null, parent: Int? = null): Result {
        if (!enabled) return Result.Failed
        return withContext(Dispatchers.IO) {
            runCatching {
                val c = URL(Pins.endpoint("feedback")).openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10000; c.readTimeout = 15000
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setRequestProperty("User-Agent", "Svetlyachok-Android")
                c.outputStream.use { it.write(body(text, contact, region, Pins.installId(ctx), device(), kind, context, parent).toByteArray()) }
                val code = c.responseCode
                c.disconnect()
                when (code) { in 200..299 -> Result.Ok; 429 -> Result.TooMany; else -> Result.Failed }
            }.getOrDefault(Result.Failed).also { r ->
                if (r == Result.Ok) prefs(ctx).edit().putLong("last_sent", System.currentTimeMillis()).apply()
            }
        }
    }

    fun parse(json: String): List<Item> {
        val arr = JSONObject(json).optJSONArray("items") ?: JSONArray()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val rs = o.optJSONArray("replies") ?: JSONArray()
            Item(o.getInt("id"), Kind.of(o.optString("kind")), o.optString("text"), o.optLong("created"),
                o.optInt("parent", 0).takeIf { it > 0 },
                (0 until rs.length()).map { j -> rs.getJSONObject(j).let { Reply(it.optString("t"), it.optLong("at")) } })
        }
    }

    /** Мои отзывы с ответами с сервера (и кеш на диск); null — нет сети. */
    suspend fun mine(ctx: Context): List<Item>? {
        if (!enabled) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val u = Pins.endpoint("feedback/mine") + "?install=" + URLEncoder.encode(Pins.installId(ctx), "UTF-8")
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 10000; c.readTimeout = 15000
                c.setRequestProperty("User-Agent", "Svetlyachok-Android")
                val body = if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null
                c.disconnect()
                body?.let { b -> parse(b).also { prefs(ctx).edit().putString("cache", b).putLong("last_check", System.currentTimeMillis()).apply() } }
            }.getOrNull()
        }
    }

    /** Последний скачанный список (без сети). */
    fun cached(ctx: Context): List<Item> = prefs(ctx).getString("cache", null)?.let { runCatching { parse(it) }.getOrNull() } ?: emptyList()

    private fun replyCount(items: List<Item>) = items.sumOf { it.replies.size }

    /** Сколько ответов автор прислал с тех пор, как пользователь последний раз открывал «Мої відгуки». */
    fun unseen(ctx: Context): Int = (replyCount(cached(ctx)) - prefs(ctx).getInt("seen", 0)).coerceAtLeast(0)

    fun markSeen(ctx: Context, items: List<Item>) = prefs(ctx).edit().putInt("seen", replyCount(items)).apply()

    /**
     * Фоновая проверка (из RefreshWorker): есть ли новые ответы. Только в течение месяца после последнего отзыва
     * и не чаще раза в 30 минут. Возвращает новые ответы (уже отмеченные как «уведомили»).
     */
    suspend fun checkReplies(ctx: Context): List<Pair<Item, Reply>> {
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        val last = p.getLong("last_sent", 0)
        if (last == 0L || now - last > WATCH_DAYS * 86_400_000L || now - p.getLong("last_check", 0) < CHECK_EVERY_MS) return emptyList()
        val items = mine(ctx) ?: return emptyList()
        val notified = p.getInt("notified", 0).coerceAtLeast(p.getInt("seen", 0))
        val total = replyCount(items)
        if (total <= notified) return emptyList()
        p.edit().putInt("notified", total).apply()
        return items.flatMap { i -> i.replies.map { i to it } }.sortedBy { it.second.at }.takeLast(total - notified)
    }

    fun draft(ctx: Context): Pair<String, Kind> = prefs(ctx).let { (it.getString("draft", "") ?: "") to Kind.of(it.getString("draft_kind", null)) }
    fun saveDraft(ctx: Context, text: String, kind: Kind) = prefs(ctx).edit().putString("draft", text).putString("draft_kind", kind.wire).apply()

    fun date(epoch: Long): String = Instant.ofEpochSecond(epoch).atZone(DataSource.Kyiv).toLocalDateTime().let { "${it.toLocalDate().ruDayMonth()}, ${it.hm()}" }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

package ua.svetlo.monitor.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ua.svetlo.monitor.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.UUID

/**
 * Анонимный подсчёт пользователей: раз в сутки (по Киеву) приложение сообщает серверу «я есть».
 * Отправляем только свой случайный id (отдельный от id отзывов и отметок), версию, сборку (main/own)
 * и область выбранного адреса. Ни адреса, ни очереди, ни данных устройства.
 * fg = true — человек сегодня открывал приложение; false — работал только фон (уведомления).
 */
object Stats {
    private const val PREFS = "stats"

    fun installId(ctx: Context): String {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getString("id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("id", it).apply() }
    }

    val build: String get() = if (BuildConfig.APPLICATION_ID.endsWith(".own")) "own" else "main"

    fun body(install: String, region: String, fg: Boolean): String =
        JSONObject().put("install", install).put("app", BuildConfig.VERSION_NAME).put("code", BuildConfig.VERSION_CODE)
            .put("build", build).put("region", region).put("fg", fg).toString()

    /** Нужно ли слать сегодня: фон — раз в день, открытие — ещё раз, если сегодня ещё не отмечали открытие. */
    fun due(lastAny: String?, lastFg: String?, today: String, fg: Boolean): Boolean =
        if (fg) lastFg != today else lastAny != today

    suspend fun ping(ctx: Context, region: String, fg: Boolean) {
        if (!Pins.enabled) return
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now(DataSource.Kyiv).toString()
        if (!due(p.getString("day", null), p.getString("fg_day", null), today, fg)) return
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val c = URL(Pins.endpoint("ping")).openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8000; c.readTimeout = 8000
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setRequestProperty("User-Agent", "Svetlyachok-Android")
                c.outputStream.use { it.write(body(installId(ctx), region, fg).toByteArray()) }
                val code = c.responseCode
                c.disconnect(); code in 200..299 || code in 400..499   // 4xx не повторяем каждый раз
            }.getOrDefault(false)
        }
        if (ok) p.edit().putString("day", today).apply { if (fg) putString("fg_day", today) }.apply()
    }
}

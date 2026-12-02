package ua.svetlo.monitor.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ua.svetlo.monitor.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Самообновление без Google Play. Сборщик кладёт в ветку data файл v1/app/update.json (его публикует
 * tools/publish_apk.sh вместе с APK) — по одному разделу на сборку:
 * `{"main": {"code": 36, "name": "1.14", "apk": "svitlyachok-main.apk", "sha256": "…", "size": 3000000,
 *   "notes": "…", "min": 30}, "own": {…}}`.
 * Основная сборка обновляется только из "main", сборка «только наши данные» (ua.svetlo.monitor.own) — из "own".
 * `min` — версии ниже неё считаются устаревшими (показываем настойчивее).
 */
object AppUpdate {
    data class Info(val code: Int, val name: String, val url: String, val sha256: String?, val size: Long, val notes: String?, val min: Int)

    sealed interface State {
        data object None : State
        data class Available(val info: Info) : State
        data class Downloading(val info: Info, val progress: Float) : State
        /** APK скачан и проверен; ждём, пока пользователь разрешит установку из этого приложения. */
        data class Ready(val info: Info, val file: File) : State
        data class Failed(val info: Info, val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.None)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Где лежит update.json: GitHub Pages (ветка data), запасной — raw ветки apk (там он появляется сразу). */
    val Bases = listOf(
        "https://orlandooos.github.io/svetlyachok/v1/app/",
        "https://raw.githubusercontent.com/OrlanDooos/svetlyachok/apk/v1/app/",
    )

    fun channel(ctx: Context): String = if (ctx.packageName.endsWith(".own")) "own" else "main"

    @Volatile private var lastCheck = 0L

    /** Разбор update.json для своей сборки. null — обновления нет. */
    fun parse(json: String, channel: String, base: String, current: Int = BuildConfig.VERSION_CODE): Info? {
        val o = JSONObject(json).optJSONObject(channel) ?: return null
        val code = o.optInt("code", 0)
        if (code <= current) return null
        val apk = o.optString("apk").ifBlank { return null }
        return Info(
            code = code, name = o.optString("name", code.toString()),
            url = if (apk.startsWith("https://")) apk else base + apk,
            sha256 = o.optString("sha256").ifBlank { null }?.lowercase(), size = o.optLong("size", 0),
            notes = o.optString("notes").ifBlank { null }, min = o.optInt("min", 0),
        )
    }

    /** Проверка новой версии (не чаще раза в [minIntervalMs]). Возвращает найденное обновление. */
    suspend fun check(ctx: Context, minIntervalMs: Long = 3 * 3600_000L): Info? = withContext(Dispatchers.IO) {
        val cur = _state.value
        when (cur) { is State.Downloading -> return@withContext cur.info; is State.Ready -> return@withContext cur.info; else -> {} }
        val t = System.currentTimeMillis()
        if (t - lastCheck < minIntervalMs) return@withContext (cur as? State.Available)?.info
        for (base in Bases) {
            val json = runCatching { get(base + "update.json") }.getOrNull() ?: continue
            lastCheck = t
            val info = runCatching { parse(json, channel(ctx), base) }.getOrNull()
            _state.value = if (info != null) State.Available(info) else State.None
            return@withContext info
        }
        null
    }

    private fun get(url: String): String {
        val c = URL("$url?t=${System.currentTimeMillis() / 60_000}").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        c.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    /** Скачивает APK, сверяет sha256 и запускает установку. */
    suspend fun downloadAndInstall(ctx: Context, info: Info) {
        val app = ctx.applicationContext
        val done = (_state.value as? State.Ready)?.takeIf { it.info.code == info.code && it.file.exists() }
        if (done != null) { install(ctx, done.file); return }
        _state.value = State.Downloading(info, 0f)
        val file = runCatching { withContext(Dispatchers.IO) { download(app, info) } }.getOrElse { e ->
            _state.value = State.Failed(info, e.message ?: e.toString()); return
        }
        _state.value = State.Ready(info, file)
        install(ctx, file)
    }

    private fun download(ctx: Context, info: Info): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "svitlyachok-${info.code}.apk")
        val tmp = File(dir, "download.part")
        var url = URL(info.url)
        var c: HttpURLConnection
        // HttpURLConnection не переходит по перенаправлениям между хостами — проходим их сами.
        var hops = 0
        while (true) {
            c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000; c.instanceFollowRedirects = false
            val code = c.responseCode
            if (code in 300..399 && hops++ < 5) { url = URL(url, c.getHeaderField("Location")); c.disconnect(); continue }
            if (code != 200) { c.disconnect(); error("HTTP $code") }
            break
        }
        val total = c.contentLengthLong.takeIf { it > 0 } ?: info.size
        val md = MessageDigest.getInstance("SHA-256")
        try {
            c.inputStream.use { inp -> tmp.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var n: Int; var got = 0L; var shown = 0f
                while (inp.read(buf).also { n = it } >= 0) {
                    o.write(buf, 0, n); md.update(buf, 0, n); got += n
                    if (total > 0) { val p = (got.toFloat() / total).coerceIn(0f, 1f); if (p - shown >= 0.01f) { shown = p; _state.value = State.Downloading(info, p) } }
                }
            } }
        } finally { c.disconnect() }
        val sum = md.digest().joinToString("") { "%02x".format(it) }
        if (info.sha256 != null && sum != info.sha256) { tmp.delete(); error(tr("файл пошкоджено під час завантаження", "файл повреждён при загрузке", "file corrupted during download")) }
        if (!tmp.renameTo(out)) error("rename")
        return out
    }

    /** Можно ли этому приложению ставить APK (Android 8+: «Установка неизвестных приложений»). */
    fun canInstall(ctx: Context): Boolean = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** Ждём возврата из настроек «Разрешить установку», чтобы сразу продолжить. */
    @Volatile var waitingPermission = false
        private set

    fun install(ctx: Context, file: File) {
        if (!canInstall(ctx)) {
            waitingPermission = true
            val i = Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(i) }
            return
        }
        waitingPermission = false
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", file)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }.onFailure { e ->
            (_state.value as? State.Ready)?.let { _state.value = State.Failed(it.info, e.message ?: e.toString()) }
        }
    }

    /** Вызывается при возврате в приложение: если пользователь только что разрешил установку — ставим. */
    fun resume(ctx: Context) {
        val r = _state.value as? State.Ready ?: return
        if (waitingPermission && canInstall(ctx)) install(ctx, r.file)
    }

    /** Для тестов и экрана-скриншота. */
    fun setStateForTest(s: State) { _state.value = s }
}

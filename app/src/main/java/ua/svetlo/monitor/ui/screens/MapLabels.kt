package ua.svetlo.monitor.ui.screens

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import ua.svetlo.monitor.data.CityMap

import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Подписи на нашей схеме города: названия улиц вдоль дорог и номера домов вблизи.
 * Рисуются в экранных координатах, поэтому текст одного размера на любом масштабе;
 * подписи не налезают друг на друга, одна и та же улица подписана не чаще раза на ~200 dp.
 */
internal class MapLabels(private val density: Float, ink: Color, bg: Color) {
    private val street = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 11.5f * density; color = ink.copy(alpha = 0.78f).toArgb(); textAlign = Paint.Align.CENTER
    }
    private val streetHalo = Paint(street).apply {
        style = Paint.Style.STROKE; strokeWidth = 3f * density; strokeJoin = Paint.Join.ROUND; color = bg.copy(alpha = 0.92f).toArgb()
    }
    private val house = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 10f * density; color = ink.copy(alpha = 0.85f).toArgb(); textAlign = Paint.Align.CENTER
    }
    private val houseHalo = Paint(house).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.5f * density; strokeJoin = Paint.Join.ROUND; color = bg.copy(alpha = 0.7f).toArgb()
    }
    private val taken = ArrayList<RectF>()
    private val named = HashMap<String, MutableList<Offset>>()

    private fun free(r: RectF): Boolean { for (t in taken) if (RectF.intersects(t, r)) return false; taken += r; return true }

    fun draw(
        scope: DrawScope, city: CityMap, index: CityIndex, z: Float,
        left: Float, top: Float, right: Float, bottom: Float, center: Offset, wpx: Float, hpx: Float,
        addrOf: (Int) -> String?,
    ) {
        val dpm = z / density  // dp экрана на метр
        taken.clear(); named.clear()
        fun sx(x: Float) = wpx / 2f + (x - center.x) * z
        fun sy(y: Float) = hpx / 2f + (y - center.y) * z
        scope.drawIntoCanvas { cv ->
            val canvas = cv.nativeCanvas
            // Номера домов — с ~2 dp/м (дом 10 м ≈ 20 dp): сначала они, чтобы улицы обходили их.
            if (dpm >= HouseDpm) {
                val cx0 = floor(left / CELL).toInt(); val cx1 = floor(right / CELL).toInt()
                val cy0 = floor(top / CELL).toInt(); val cy1 = floor(bottom / CELL).toInt()
                val asc = house.fontMetrics.let { (it.ascent + it.descent) / 2f }
                for (gx in cx0..cx1) for (gy in cy0..cy1) index.cells[cellKey(gx, gy)]?.forEach { i ->
                    val b = city.buildings[i]
                    if (b.cx < left || b.cx > right || b.cy < top || b.cy > bottom) return@forEach
                    val num = addrOf(i)?.let(::houseNumber) ?: return@forEach
                    val w = house.measureText(num)
                    // Не подписываем дом, если номер шире самого дома: на мелких сараях это шум.
                    if ((b.maxX - b.minX) * z < w * 0.8f && (b.maxY - b.minY) * z < w * 0.8f) return@forEach
                    val x = sx(b.cx); val y = sy(b.cy)
                    if (!free(RectF(x - w / 2 - 2 * density, y - 7 * density, x + w / 2 + 2 * density, y + 7 * density))) return@forEach
                    canvas.drawText(num, x, y - asc, houseHalo)
                    canvas.drawText(num, x, y - asc, house)
                }
            }
            // Улицы: главные раньше и с меньшего масштаба.
            val asc = street.fontMetrics.let { (it.ascent + it.descent) / 2f }
            val pad = 4 * density
            val visible = index.lines.filter { (_, _, r, l) -> l.name != null && r.right >= left && r.left <= right && r.bottom >= top && r.top <= bottom }
            for ((kind, minDpm) in StreetKinds) {
                if (dpm < minDpm) continue
                for ((k, _, _, l) in visible) {
                    if (k != kind) continue
                    val name = l.name ?: continue
                    val p = l.points; val n = p.size / 2
                    if (n < 2) continue
                    // Самый длинный видимый кусок отрезка (обрезанный рамкой экрана с отступом).
                    var bestLen = 0f; var bx0 = 0f; var by0 = 0f; var bx1 = 0f; var by1 = 0f
                    val m = 16 * density / z
                    for (k in 0 until n - 1) {
                        val c = clip(p[2 * k], p[2 * k + 1], p[2 * k + 2], p[2 * k + 3], left + m, top + m, right - m, bottom - m) ?: continue
                        val len = hypot(c[2] - c[0], c[3] - c[1]) * z
                        if (len > bestLen) { bestLen = len; bx0 = c[0]; by0 = c[1]; bx1 = c[2]; by1 = c[3] }
                    }
                    val text = shortStreet(name)
                    val w = street.measureText(text)
                    if (bestLen < w + 2 * pad) continue
                    var x0 = sx(bx0); var y0 = sy(by0); var x1 = sx(bx1); var y1 = sy(by1)
                    if (x1 < x0) { var t = x0; x0 = x1; x1 = t; t = y0; y0 = y1; y1 = t }  // текст не вверх ногами
                    val mx = (x0 + x1) / 2; val my = (y0 + y1) / 2
                    val same = named.getOrPut(name) { mutableListOf() }
                    if (same.any { hypot(it.x - mx, it.y - my) < 200 * density }) continue
                    val angle = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
                    // Рамка повёрнутой подписи (по осям экрана) — для проверки наложений.
                    val ca = kotlin.math.abs(kotlin.math.cos(Math.toRadians(angle.toDouble()))).toFloat()
                    val sa = kotlin.math.abs(kotlin.math.sin(Math.toRadians(angle.toDouble()))).toFloat()
                    val hw = (w / 2 + pad) * ca + 7 * density * sa; val hh = (w / 2 + pad) * sa + 7 * density * ca
                    if (!free(RectF(mx - hw, my - hh, mx + hw, my + hh))) continue
                    same += Offset(mx, my)
                    canvas.save(); canvas.translate(mx, my); canvas.rotate(angle)
                    canvas.drawText(text, 0f, -asc, streetHalo)
                    canvas.drawText(text, 0f, -asc, street)
                    canvas.restore()
                }
            }
        }
    }

    companion object {
        /** Отрезок, обрезанный прямоугольником (Лян — Барски), или null, если он целиком снаружи. */
        fun clip(x0: Float, y0: Float, x1: Float, y1: Float, l: Float, t: Float, r: Float, b: Float): FloatArray? {
            val dx = x1 - x0; val dy = y1 - y0
            var u0 = 0f; var u1 = 1f
            val ps = floatArrayOf(-dx, dx, -dy, dy); val qs = floatArrayOf(x0 - l, r - x0, y0 - t, b - y0)
            for (i in 0..3) {
                if (ps[i] == 0f) { if (qs[i] < 0) return null; continue }
                val u = qs[i] / ps[i]
                if (ps[i] < 0) { if (u > u1) return null; if (u > u0) u0 = u } else { if (u < u0) return null; if (u < u1) u1 = u }
            }
            return floatArrayOf(x0 + u0 * dx, y0 + u0 * dy, x0 + u1 * dx, y0 + u1 * dy)
        }

        /** С какого масштаба (dp на метр) подписывать улицы каждого вида. */
        val StreetKinds = listOf("primary" to 0.12f, "secondary" to 0.2f, "tertiary" to 0.45f, "residential" to 0.8f, "pedestrian" to 1.4f)
        const val HouseDpm = 2f

        /** «вул. Хлібна, 12а» → «12а». */
        fun houseNumber(addr: String): String? {
            val i = addr.lastIndexOf(", ")
            if (i < 0) return null
            val n = addr.substring(i + 2).trim()
            return n.takeIf { it.isNotEmpty() && it.length <= 9 && it[0].isDigit() }
        }

        /** Длинные слова-типы улиц сокращаем, как на бумажных картах. */
        fun shortStreet(name: String): String = name
            .replace(Regex("^вулиця ", RegexOption.IGNORE_CASE), "вул. ")
            .replace(Regex("^проспект ", RegexOption.IGNORE_CASE), "просп. ")
            .replace(Regex("^провулок ", RegexOption.IGNORE_CASE), "пров. ")
            .replace(Regex("^бульвар ", RegexOption.IGNORE_CASE), "бульв. ")
            .replace(Regex(" вулиця$", RegexOption.IGNORE_CASE), " вул.")
            .replace(Regex(" проспект$", RegexOption.IGNORE_CASE), " просп.")
            .replace(Regex(" провулок$", RegexOption.IGNORE_CASE), " пров.")
            .replace(Regex(" бульвар$", RegexOption.IGNORE_CASE), " бульв.")
    }
}


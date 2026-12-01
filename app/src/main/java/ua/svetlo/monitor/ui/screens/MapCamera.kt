package ua.svetlo.monitor.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/**
 * Камера карты города: масштаб в пикселях на метр и центр экрана в метрах.
 * Вся математика жестов здесь, чтобы её можно было проверить без экрана:
 * при щипке точка карты под пальцами остаётся под пальцами (как в Google Maps).
 */
@Stable
class MapCamera(center: Offset) {
    var zoom by mutableFloatStateOf(0f)
    var center by mutableStateOf(center)
    var minZoom = 0.01f
    var maxZoom = 12f
    var viewW = 1f
    var viewH = 1f
    /** Центр не уходит за пределы города, чтобы карту нельзя было «потерять». */
    var bounds: android.graphics.RectF? = null

    fun toWorld(p: Offset) = Offset(center.x + (p.x - viewW / 2f) / zoom, center.y + (p.y - viewH / 2f) / zoom)
    fun toScreen(x: Float, y: Float) = Offset(viewW / 2f + (x - center.x) * zoom, viewH / 2f + (y - center.y) * zoom)

    /**
     * Масштабирует вокруг точки экрана [focus]. С [rubber] можно чуть выйти за пределы
     * (с нарастающим сопротивлением), после отпускания карта мягко возвращается — см. [settle].
     */
    fun zoomBy(factor: Float, focus: Offset, rubber: Boolean = false) {
        if (factor <= 0f || factor.isNaN() || zoom <= 0f) return
        val before = toWorld(focus)
        var f = factor
        if (rubber) {
            // Чем дальше за пределом, тем слабее отклик; не больше ~30 % за предел.
            if (f > 1f && zoom > maxZoom) f = f.pow((1f - ln(zoom / maxZoom) / ln(Overshoot)).coerceAtLeast(0f))
            if (f < 1f && zoom < minZoom) f = f.pow((1f - ln(minZoom / zoom) / ln(Overshoot)).coerceAtLeast(0f))
            zoom = (zoom * f).coerceIn(minZoom / Overshoot, maxZoom * Overshoot)
        } else zoom = (zoom * f).coerceIn(minZoom, maxZoom)
        val after = toWorld(focus)
        center = clampCenter(center + (before - after))
    }

    /** Сдвиг карты пальцем: [delta] в пикселях экрана. */
    fun panBy(delta: Offset) { center = clampCenter(center - delta / zoom) }

    fun clampCenter(c: Offset): Offset {
        val b = bounds ?: return c
        return Offset(c.x.coerceIn(b.left, b.right), c.y.coerceIn(b.top, b.bottom))
    }

    private var job: Job? = null
    /** Любое касание останавливает анимацию (полёт, инерцию). */
    fun stop() { job?.cancel(); job = null }
    private fun run(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit) { stop(); job = scope.launch(block = block) }

    /** Плавно приблизить/отдалить в [factor] раз вокруг точки экрана (кнопки +/−, двойной тап). */
    fun animateZoomBy(scope: CoroutineScope, factor: Float, focus: Offset = Offset(viewW / 2f, viewH / 2f)) {
        val target = (zoom * factor).coerceIn(minZoom, maxZoom)
        animateZoomTo(scope, target, focus)
    }

    private fun animateZoomTo(scope: CoroutineScope, target: Float, focus: Offset) = run(scope) {
        val z0 = zoom
        if (z0 <= 0f || abs(target / z0 - 1f) < 1e-3f) return@run
        val t = Animatable(0f)
        var last = z0
        t.animateTo(1f, tween(ZoomMs, easing = FastOutSlowInEasing)) {
            // Масштаб меняется по логарифму: приближение ×2 ощущается одинаково на любом уровне.
            val z = z0 * (target / z0).pow(value)
            zoomBy(z / last, focus, rubber = true)
            last = zoom
        }
    }

    /** Перелёт к точке (поиск, «мой дом»): центр и масштаб меняются вместе. */
    fun flyTo(scope: CoroutineScope, x: Float, y: Float, targetZoom: Float = zoom) = run(scope) {
        val z0 = zoom; val c0 = center
        val z1 = targetZoom.coerceIn(minZoom, maxZoom)
        val c1 = clampCenter(Offset(x, y))
        if (z0 <= 0f) { zoom = z1; center = c1; return@run }
        val t = Animatable(0f)
        t.animateTo(1f, tween(FlyMs, easing = FastOutSlowInEasing)) {
            zoom = z0 * (z1 / z0).pow(value)
            center = c0 + (c1 - c0) * value
        }
    }

    /** Инерция после сдвига: [velocity] в пикселях экрана в секунду. */
    fun fling(scope: CoroutineScope, velocity: Offset) = run(scope) {
        val v = velocity.let { if (it.getDistance() > MaxFling) it * (MaxFling / it.getDistance()) else it }
        val a = Animatable(center, Offset.VectorConverter)
        a.animateDecay(-v / zoom, exponentialDecay(frictionMultiplier = 1.6f)) {
            val c = clampCenter(value)
            center = c
            if (c != value) launch { a.stop() }  // упёрлись в край города
        }
    }

    /** Вернуть масштаб в пределы после «резинки», вокруг точки [focus]. */
    fun settle(scope: CoroutineScope, focus: Offset) {
        if (zoom > maxZoom) animateZoomTo(scope, maxZoom, focus)
        else if (zoom < minZoom) animateZoomTo(scope, minZoom, focus)
    }

    companion object {
        const val Overshoot = 1.3f
        const val ZoomMs = 280
        const val FlyMs = 550
        const val MaxFling = 9000f
    }
}

/**
 * Все жесты карты в одном обработчике:
 *  • один палец — сдвиг с инерцией;
 *  • два пальца — масштаб вокруг точки между пальцами и сдвиг одновременно;
 *  • двойной тап — приблизить ×2 к точке касания;
 *  • двойной тап и вести пальцем вверх/вниз — масштаб одной рукой;
 *  • тап двумя пальцами — отдалить ×2;
 *  • одиночный тап — [onTap] (выбор дома), после паузы двойного тапа.
 */
suspend fun PointerInputScope.mapGestures(camera: MapCamera, scope: CoroutineScope, onTap: (Offset) -> Unit) = coroutineScope {
    val slop = viewConfiguration.touchSlop
    val doubleTapMs = viewConfiguration.doubleTapTimeoutMillis
    val near = 48.dp.toPx()
    var lastTapAt = 0L
    var lastTapPos = Offset.Zero
    var pendingTap: Job? = null
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        camera.stop()
        val second = pendingTap?.isActive == true && down.uptimeMillis - lastTapAt < doubleTapMs &&
            (down.position - lastTapPos).getDistance() < near
        if (second) pendingTap?.cancel()
        pendingTap = null
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        var moved = false
        var quickZoom = false
        var maxPointers = 1
        var lastPointers = 1
        var acc = Offset.Zero
        var accZoom = 1f
        var focus = down.position
        var upAt = down.uptimeMillis
        while (true) {
            val ev = awaitPointerEvent()
            val pressed = ev.changes.count { it.pressed }
            if (pressed == 0) { upAt = ev.changes.maxOf { it.uptimeMillis }; break }
            maxPointers = max(maxPointers, pressed)
            if (pressed != lastPointers) { tracker.resetTracking(); lastPointers = pressed }
            if (second && maxPointers == 1) {
                // Двойной тап с удержанием: вниз — ближе, вверх — дальше.
                val ch = ev.changes.first { it.pressed }
                if (!quickZoom && abs(ch.position.y - down.position.y) > slop) quickZoom = true
                if (quickZoom) {
                    camera.zoomBy(exp((ch.position.y - ch.previousPosition.y) * QuickZoomPerPx / density), down.position, rubber = true)
                    ch.consume()
                }
                continue
            }
            val gz = ev.calculateZoom()
            val pan = ev.calculatePan()
            val centroid = ev.calculateCentroid(useCurrent = true)
            if (!moved) {
                acc += pan; accZoom *= gz
                val zoomMotion = abs(1 - accZoom) * ev.calculateCentroidSize(useCurrent = true)
                if (acc.getDistance() > slop || zoomMotion > slop) moved = true
            }
            if (moved && centroid != Offset.Unspecified) {
                // Сначала масштаб вокруг прежнего центра пальцев, потом сдвиг —
                // так точка карты под пальцами идёт за пальцами.
                camera.zoomBy(gz, centroid - pan, rubber = true)
                camera.panBy(pan)
                focus = centroid
                ev.changes.forEach { if (it.positionChanged()) it.consume() }
            }
            if (pressed == 1) ev.changes.firstOrNull { it.pressed }?.let { tracker.addPosition(it.uptimeMillis, it.position) }
        }
        when {
            second && quickZoom -> camera.settle(scope, down.position)
            second && maxPointers == 1 -> camera.animateZoomBy(scope, 2f, down.position)
            !moved && maxPointers >= 2 && upAt - down.uptimeMillis < 400 -> camera.animateZoomBy(scope, 0.5f, focus)
            !moved && maxPointers == 1 -> {
                lastTapAt = upAt; lastTapPos = down.position
                pendingTap = launch { delay(doubleTapMs); onTap(down.position) }
            }
            moved -> {
                if (camera.zoom > camera.maxZoom || camera.zoom < camera.minZoom) camera.settle(scope, focus)
                else if (lastPointers == 1) {
                    val v = tracker.calculateVelocity()
                    val vo = Offset(v.x, v.y)
                    if (vo.getDistance() > MinFlingPx * density) camera.fling(scope, vo)
                }
            }
        }
    }
}

private fun androidx.compose.ui.input.pointer.PointerEvent.calculateCentroidSize(useCurrent: Boolean): Float {
    val c = calculateCentroid(useCurrent)
    if (c == Offset.Unspecified) return 0f
    val pts = changes.filter { if (useCurrent) it.pressed else it.previousPressed }
    if (pts.size < 2) return 0f
    return pts.sumOf { ((if (useCurrent) it.position else it.previousPosition) - c).getDistance().toDouble() }.toFloat() / pts.size
}

/** Чувствительность масштаба одним пальцем: 100 dp пути ≈ ×2,7. */
private const val QuickZoomPerPx = 0.01f
/** Медленнее — не инерция, а просто отпустили палец. */
private const val MinFlingPx = 120f

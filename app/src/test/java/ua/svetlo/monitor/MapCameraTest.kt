package ua.svetlo.monitor

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.svetlo.monitor.ui.screens.MapCamera
import ua.svetlo.monitor.ui.screens.MapLabels

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MapCameraTest {
    private fun cam() = MapCamera(Offset(1000f, 2000f)).apply {
        viewW = 1000f; viewH = 2000f; zoom = 1f; minZoom = 0.1f; maxZoom = 10f
        bounds = android.graphics.RectF(0f, 0f, 10000f, 10000f)
    }

    @Test fun pinchKeepsPointUnderFingers() {
        val c = cam()
        val focus = Offset(200f, 1500f)
        val before = c.toWorld(focus)
        c.zoomBy(2.5f, focus)
        assertEquals(2.5f, c.zoom, 1e-4f)
        val after = c.toWorld(focus)
        assertEquals(before.x, after.x, 1e-3f); assertEquals(before.y, after.y, 1e-3f)
    }

    @Test fun pinchWithPanFollowsFingers() {
        // Пальцы раздвинулись и сдвинулись: точка, бывшая под прежним центром пальцев, — под новым.
        val c = cam()
        val prev = Offset(300f, 800f); val pan = Offset(40f, -25f)
        val w = c.toWorld(prev)
        c.zoomBy(1.3f, prev); c.panBy(pan)
        val s = c.toScreen(w.x, w.y)
        assertEquals(prev.x + pan.x, s.x, 1e-2f); assertEquals(prev.y + pan.y, s.y, 1e-2f)
    }

    @Test fun limitsAndRubberBand() {
        val c = cam()
        c.zoomBy(100f, Offset(500f, 1000f))
        assertEquals(10f, c.zoom, 1e-4f)
        // «Резинка»: можно чуть дальше предела, но не больше чем на 30 %, и всё туже.
        repeat(50) { c.zoomBy(1.2f, Offset(500f, 1000f), rubber = true) }
        assertTrue(c.zoom > 10f && c.zoom <= 13f + 1e-3f)
        c.zoom = 1f
        c.zoomBy(0.0001f, Offset.Zero)
        assertEquals(0.1f, c.zoom, 1e-5f)
    }

    @Test fun centerStaysInsideCity() {
        val c = cam()
        c.panBy(Offset(1e7f, 1e7f))
        assertEquals(0f, c.center.x, 1e-3f); assertEquals(0f, c.center.y, 1e-3f)
    }

    @Test fun clipSegment() {
        val c = MapLabels.clip(-10f, 5f, 20f, 5f, 0f, 0f, 10f, 10f)!!
        assertEquals(0f, c[0], 1e-4f); assertEquals(10f, c[2], 1e-4f)
        assertNull(MapLabels.clip(-10f, -5f, 20f, -5f, 0f, 0f, 10f, 10f))
    }

    @Test fun labelTexts() {
        assertEquals("12а", MapLabels.houseNumber("вул. Хлібна, 12а"))
        assertEquals("165", MapLabels.houseNumber("пр. Соборний, 165"))
        assertNull(MapLabels.houseNumber("Соборний проспект"))
        assertEquals("вул. Хлібна", MapLabels.shortStreet("вулиця Хлібна"))
        assertEquals("Соборний просп.", MapLabels.shortStreet("Соборний проспект"))
    }
}

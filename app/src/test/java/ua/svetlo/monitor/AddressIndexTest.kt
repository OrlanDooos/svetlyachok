package ua.svetlo.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.svetlo.monitor.data.AddressIndex

/** Областной список Прикарпаттяобленерго: улица с населённым пунктом, улицы без номеров домов. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AddressIndexTest {
    private val idx = AddressIndex.parse(
        """{"places":true,"streets":{
          "гута карпатська":{"n":"Гута, Карпатська","q":{"1.2":"1|2|11е"}},
          "бистрець гаптівка":{"n":"Бистрець, Гаптівка","q":{},"all":"1.1"},
          "івано-франківськ незалежності":{"n":"Івано-Франківськ, Незалежності","q":{"1.2":"2|4","1.2,3.2":"7"}},
          "івано-франківськ галицька":{"n":"Івано-Франківськ, Галицька","q":{"2.1":"8"}},
          "івано-франківськ вовчинецька":{"n":"Івано-Франківськ, Вовчинецька","q":{"6.1":"1"}},
          "гута незалежності":{"n":"Гута, Незалежності","q":{"4.1":"3"}}
        },"aliases":{}}""",
    )

    @Test fun houseWithPlace() {
        assertEquals(listOf("1.2"), idx.queuesFor("Гута, Карпатська, 11-Е"))
        assertEquals(listOf("1.2", "3.2"), idx.queuesFor("Івано-Франківськ, Незалежності, 7"))
        assertNull(idx.queuesFor("Гута, Карпатська, 3"))
        assertEquals("Гута", idx.placeOf("Гута, Карпатська, 1"))
    }

    @Test fun wholeStreet() {
        assertEquals(listOf("1.1"), idx.queuesFor("Бистрець, Гаптівка"))
        assertEquals(listOf("1.1"), idx.wholeStreet("бистрець гаптівка"))
        assertNull(idx.wholeStreet("гута карпатська"))
    }

    @Test fun searchByWordsBiggerPlaceFirst() {
        assertEquals(listOf("Гута, Карпатська"), idx.findStreets("гута карп").map { it.second })
        assertEquals(listOf("Івано-Франківськ, Незалежності", "Гута, Незалежності"), idx.findStreets("незалежн").map { it.second })
        assertEquals(listOf("Гута, Незалежності, 3"), idx.search("гута незалежності 3"))
    }
}

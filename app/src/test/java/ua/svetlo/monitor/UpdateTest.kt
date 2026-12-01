package ua.svetlo.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.svetlo.monitor.data.AppUpdate

/** update.json: каждая сборка берёт только свой раздел и только более новую версию. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UpdateTest {
    private val json = """{"main":{"code":40,"name":"1.15","apk":"svetlyachok-main.apk","sha256":"ABC","size":3000000,"notes":"нове","min":30},
        "own":{"code":39,"name":"1.14-own","apk":"svetlyachok-own.apk"}}"""
    private val base = "https://orlandooos.github.io/svetlyachok/v1/app/"

    @Test fun mainChannel() {
        val i = AppUpdate.parse(json, "main", base, current = 34)!!
        assertEquals(40, i.code); assertEquals("1.15", i.name); assertEquals(base + "svetlyachok-main.apk", i.url)
        assertEquals("abc", i.sha256); assertEquals(30, i.min); assertEquals("нове", i.notes)
    }
    @Test fun ownChannelOnlyOwnApk() {
        val i = AppUpdate.parse(json, "own", base, current = 34)!!
        assertEquals(base + "svetlyachok-own.apk", i.url); assertNull(i.sha256); assertEquals(0, i.min)
    }
    @Test fun noUpdateWhenCurrent() {
        assertNull(AppUpdate.parse(json, "main", base, current = 40))
        assertNull(AppUpdate.parse(json, "main", base, current = 41))
        assertNull(AppUpdate.parse("""{"own":{"code":99,"apk":"x.apk"}}""", "main", base, current = 1))
    }
}

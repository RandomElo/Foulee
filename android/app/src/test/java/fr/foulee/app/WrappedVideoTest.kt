package fr.foulee.app

import fr.foulee.app.ui.VideoPlan
import fr.foulee.app.ui.Yuv
import org.junit.Assert.assertEquals
import org.junit.Test

class WrappedVideoTest {
    @Test
    fun `the film has a picture every thirtieth of a second, the last one included`() {
        assertEquals(30, VideoPlan.frames(1000))
        assertEquals(31, VideoPlan.frames(1001))
        assertEquals(6570, VideoPlan.frames(219_000))
    }

    @Test
    fun `white, black and red in limited range`() {
        fun convert(colour: Long) = Yuv(2, 2).apply { convert(IntArray(4) { colour.toInt() }, 0) }.let { listOf(it.y[0], it.u[0], it.v[0]).map { b -> b.toInt() and 255 } }
        assertEquals(listOf(235, 128, 128), convert(0xFFFFFFFF))
        assertEquals(listOf(16, 128, 128), convert(0xFF000000))
        assertEquals(listOf(82, 90, 240), convert(0xFFFF0000))
    }

    @Test
    fun `two lines taken further in the pixels read`() {
        val rows = IntArray(8) { if (it < 4) 0xFF000000.toInt() else -1 }
        val picture = Yuv(2, 4).apply { convert(rows, 2, 4) }
        assertEquals(235, picture.y[4].toInt() and 255)
        assertEquals(0, picture.y[0].toInt())
    }
}

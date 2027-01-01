package fr.foulee.app

import fr.foulee.app.ui.VideoPlan
import fr.foulee.app.ui.Yuv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WrappedVideoTest {
    @Test
    fun `a slide lasts 3 and a half seconds and fades only at its end`() {
        assertEquals(3.5, VideoPlan.SLIDE_FRAMES.toDouble() / VideoPlan.FPS, 0.0)
        val weights = (0 until VideoPlan.SLIDE_FRAMES).map { VideoPlan.blend(it, last = false) }
        assertEquals(VideoPlan.FADE_FRAMES, weights.count { it > 0 })
        assertEquals(weights.sorted(), weights)
        assertTrue(weights.last() in 200..255)
        assertTrue((0 until VideoPlan.SLIDE_FRAMES).all { VideoPlan.blend(it, last = true) == 0 })
    }

    @Test
    fun `white, black and red in limited range`() {
        fun convert(colour: Long) = Yuv(2, 2).apply { convert(IntArray(4) { colour.toInt() }, 0) }.let { listOf(it.y[0], it.u[0], it.v[0]).map { b -> b.toInt() and 255 } }
        assertEquals(listOf(235, 128, 128), convert(0xFFFFFFFF))
        assertEquals(listOf(16, 128, 128), convert(0xFF000000))
        assertEquals(listOf(82, 90, 240), convert(0xFFFF0000))
    }

    @Test
    fun `half way between two pictures`() {
        val black = Yuv(2, 2).apply { convert(IntArray(4) { 0xFF000000.toInt() }, 0) }
        val white = Yuv(2, 2).apply { convert(IntArray(4) { -1 }, 0) }
        val mixed = Yuv(2, 2).apply { mix(black, white, 128) }
        assertEquals(125, mixed.y[0].toInt() and 255)
    }
}

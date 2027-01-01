package fr.foulee.app

import fr.foulee.app.domain.TraceMasquee
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as outils/rewind/test_rewind.py. */
class TraceMasqueeTest {
    private val metre = 1 / 111_195.0

    @Test
    fun `home is never drawn, even when passing by it in the middle`() {
        val out = (0..100).map { it * 10 }
        val points = (out + out.reversed() + out).mapIndexed { i, y -> 48 + y * metre to 2 + (i / 101) * 20 * metre }
        val segments = TraceMasquee.visible(points)
        assertTrue(segments.size > 1)
        for (p in segments.flatten()) {
            for (end in listOf(points.first(), points.last())) assertTrue(TraceMasquee.metres(p, end) >= 300)
        }
        assertNull(TraceMasquee.shape(points.take(50))) // 490 m: nothing left
    }

    @Test
    fun `a false start or a jump draws nothing, and home is never crossed`() {
        val line = (0..200).map { 48 + it * 10 * metre to 2.0 }
        assertEquals(emptyList<Any>(), TraceMasquee.visible(listOf(48.05 to 2.0) + line.drop(1)))
        assertEquals(emptyList<Any>(), TraceMasquee.cut(listOf(48 - 400 * metre to 2.0, 48 + 400 * metre to 2.0), listOf(48.0 to 2.0)))
    }

    @Test
    fun `the shape is normalised`() {
        val line = (0..200).map { 48 + it * 10 * metre to 2.0 + it * metre }
        val values = TraceMasquee.shape(line)!!.flatten().flatMap { listOf(it.first, it.second) }
        assertTrue(values.all { it >= -1.001 && it <= 1.001 })
    }
}

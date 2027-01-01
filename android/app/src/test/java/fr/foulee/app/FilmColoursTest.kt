package fr.foulee.app

import fr.foulee.app.ui.BANDS
import fr.foulee.app.ui.colourCurves
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class FilmColoursTest {
    /** The chart seen through a screen doing [screen] to the red, green and blue of a colour. */
    private fun seen(screen: (FloatArray) -> FloatArray) = (0 until BANDS).flatMap { band ->
        val colour = if (band < 256) FloatArray(3) { band.toFloat() } else FloatArray(3) { if (it == band - 256) 255f else 0f }
        screen(colour).map { it.roundToInt().toFloat() }
    }.toFloatArray()

    private fun restored(curves: ByteArray, value: Int, channel: Int) = curves[value * 4 + channel].toInt() and 255

    @Test
    fun untouchedColoursNeedNothing() {
        assertNull(colourCurves(seen { it }))
    }

    @Test
    fun dimmedAndTintedColoursComeBack() {
        val scale = floatArrayOf(0.52f, 0.5f, 0.35f)
        val curves = colourCurves(seen { c -> FloatArray(3) { c[it] * scale[it] } })!!
        for (level in 0..255) {
            for (channel in 0..2) assertEquals(level.toDouble(), restored(curves, (level * scale[channel]).roundToInt(), channel).toDouble(), 2.0)
        }
        assertEquals(255, restored(curves, 255, 0))
    }

    @Test
    fun whatCannotBeUndoneIsRefused() {
        assertThrows(IllegalStateException::class.java) { colourCurves(seen { c -> FloatArray(3) { (c[0] + c[1] + c[2]) / 3 } }) }
        assertThrows(IllegalStateException::class.java) { colourCurves(seen { c -> FloatArray(3) { c[it] * 0.1f } }) }
        assertThrows(IllegalStateException::class.java) { colourCurves(seen { c -> FloatArray(3) { 255 - c[it] } }) }
    }
}

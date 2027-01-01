package fr.foulee.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The settings of the phone that dim or tint its screen (extra dim, night light) also apply to the screens that only exist in
 * memory, not to what PixelCopy reads. A chart of known colours is shown on one of them before filming: what is read back of it
 * gives the curves that restore the colours of the page.
 */

private const val LEVELS = 256

/** Bands of the chart: every grey from black to white, then red, green and blue. */
internal const val BANDS = LEVELS + 3

/** Largest gap, in levels, that a colour seen through and restored may keep. */
private const val TOLERANCE = 4

/** Less than that between black and white seen, and too many colours are lost to restore them. */
private const val MIN_RANGE = 64

/** The chart, its [BANDS] from top to bottom. */
internal class ColourChart(context: Context) : View(context) {
    private val paint = Paint()

    override fun onDraw(canvas: Canvas) {
        val band = height.toFloat() / BANDS
        for (i in 0 until BANDS) {
            paint.color = when (i) {
                LEVELS -> Color.RED
                LEVELS + 1 -> Color.GREEN
                LEVELS + 2 -> Color.BLUE
                else -> Color.rgb(i, i, i)
            }
            canvas.drawRect(0f, i * band, width.toFloat(), (i + 1) * band, paint)
        }
    }
}

/**
 * From what was [seen] of each band of the chart (red, green and blue of one band after the other): null when colours come
 * through as they are, otherwise 256 × RGBA giving for each level seen the level of the page. Throws when what the screen
 * does cannot be undone channel by channel.
 */
internal fun colourCurves(seen: FloatArray): ByteArray? {
    fun at(band: Int, channel: Int) = seen[band * 3 + channel]
    for (primary in 0..2) {
        for (channel in 0..2) {
            val wanted = if (channel == primary) at(LEVELS - 1, channel) else at(0, channel)
            check(abs(at(LEVELS + primary, channel) - wanted) <= TOLERANCE) { "Couleurs de l'écran mélangées" }
        }
    }
    if ((0 until LEVELS).all { level -> (0..2).all { abs(at(level, it) - level) <= 1.5f } }) return null
    val curves = ByteArray(LEVELS * 4) { -1 }
    for (channel in 0..2) {
        val curve = FloatArray(LEVELS) { at(it, channel) }
        check(curve.last() - curve.first() >= MIN_RANGE && (1 until LEVELS).all { curve[it] >= curve[it - 1] - 1 }) { "Couleurs de l'écran trop atténuées" }
        // Noise must not make it go down
        for (i in 1 until LEVELS) curve[i] = maxOf(curve[i], curve[i - 1])
        var above = 0
        val back = IntArray(LEVELS) { value ->
            while (above < LEVELS - 1 && curve[above] < value) above++
            var last = above
            while (last < LEVELS - 1 && curve[last + 1] <= value) last++
            when {
                // Several levels look the same: the middle one
                curve[above] == value.toFloat() -> (above + last) / 2
                above == 0 || curve[above] < value -> above
                else -> (above - 1 + (value - curve[above - 1]) / (curve[above] - curve[above - 1])).roundToInt()
            }
        }
        for (level in 0 until LEVELS) check(abs(back[curve[level].roundToInt().coerceIn(0, LEVELS - 1)] - level) <= TOLERANCE) { "Couleurs de l'écran impossibles à rétablir" }
        for (value in 0 until LEVELS) curves[value * 4 + channel] = back[value].toByte()
    }
    return curves
}

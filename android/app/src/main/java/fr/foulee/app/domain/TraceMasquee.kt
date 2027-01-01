package fr.foulee.app.domain

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal typealias Point = Pair<Double, Double>

/*
 * The shape of a run without its ends, for the year in review. Port of `segments_visibles` and `trace_masquee`
 * (outils/rewind/source_strava.py): no real coordinate leaves this file. Points are (latitude, longitude).
 */
object TraceMasquee {
    private const val HIDDEN_M = 300.0
    private const val GAP_M = 200.0

    /** The stored tracks carry no time: a longer step is taken for a GPS jump, and nothing is drawn. */
    private const val JUMP_M = 100.0
    private const val MIN_POINTS = 8
    private const val MAX_POINTS = 120

    fun metres(a: Point, b: Point): Double {
        val p = a.first * PI / 180
        val q = b.first * PI / 180
        val h = sin((q - p) / 2).let { it * it } + cos(p) * cos(q) * sin((b.second - a.second) * PI / 360).let { it * it }
        return 12_742_000 * asin(min(1.0, sqrt(h)))
    }

    /** Metres from [p] to the straight line drawn between [a] and [b] (local flat projection). */
    private fun chordDistance(p: Point, a: Point, b: Point): Double {
        val k = cos(p.first * PI / 180)
        val ax = (a.second - p.second) * k
        val ay = a.first - p.first
        val dx = (b.second - p.second) * k - ax
        val dy = b.first - p.first - ay
        val u = if (dx != 0.0 || dy != 0.0) (-(ax * dx + ay * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0) else 0.0
        return hypot(ax + u * dx, ay + u * dy) * 111_195
    }

    /** Splits a segment wherever a drawn chord would be long or cross a hidden area. */
    fun cut(segment: List<Point>, ends: List<Point>): List<List<Point>> {
        val out = mutableListOf(mutableListOf(segment.first()))
        for ((a, b) in segment.zipWithNext()) {
            if (metres(a, b) > GAP_M || ends.any { chordDistance(it, a, b) < HIDDEN_M * 0.9 }) out.add(mutableListOf())
            out.last().add(b)
        }
        return out.filter { it.size > 1 }
    }

    private fun usable(track: List<Point>) = track.filter { Math.abs(it.first) > 0.01 || Math.abs(it.second) > 0.01 }

    /** The runs of points that may be drawn: the first and last 300 m are removed, as well as every later pass near the start or the finish. */
    fun visible(track: List<Point>): List<List<Point>> {
        val gps = usable(track)
        if (gps.size < 3) return emptyList()
        val distances = DoubleArray(gps.size)
        for (i in 1 until gps.size) {
            val step = metres(gps[i - 1], gps[i])
            if (step > JUMP_M) return emptyList()
            distances[i] = distances[i - 1] + step
        }
        val ends = listOf(gps.first(), gps.last())
        val segments = mutableListOf<MutableList<Point>>()
        var current = mutableListOf<Point>()
        gps.forEachIndexed { i, p ->
            if (distances[i] >= HIDDEN_M && distances.last() - distances[i] >= HIDDEN_M && ends.all { metres(p, it) >= HIDDEN_M }) {
                current.add(p)
            } else if (current.isNotEmpty()) {
                segments.add(current)
                current = mutableListOf()
            }
        }
        if (current.isNotEmpty()) segments.add(current)
        return segments.flatMap { cut(it, ends) }
    }

    /** Visible segments normalised to [-1, 1], north up. Null when there is nothing worth drawing. */
    fun shape(track: List<Point>): List<List<Point>>? {
        var segments = visible(track)
        val total = segments.sumOf { it.size }
        if (total < MIN_POINTS) return null
        val step = max(1, total / MAX_POINTS)
        val gps = usable(track)
        val ends = listOf(gps.first(), gps.last())
        segments = segments.map { s -> s.filterIndexed { i, _ -> i % step == 0 } }.filter { it.size > 1 }.flatMap { cut(it, ends) }
        val all = segments.flatten()
        if (all.isEmpty()) return null
        val k = cos(all.first().first * PI / 180)
        val xs = all.map { it.second * k }
        val ys = all.map { -it.first }
        val cx = (xs.min() + xs.max()) / 2
        val cy = (ys.min() + ys.max()) / 2
        val r = max(xs.max() - xs.min(), ys.max() - ys.min()) / 2
        if (r == 0.0) return null
        fun thousandth(v: Double) = Math.round(v * 1000) / 1000.0
        return segments.map { s -> s.map { thousandth((it.second * k - cx) / r) to thousandth((-it.first - cy) / r) } }
    }
}

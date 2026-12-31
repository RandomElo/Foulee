package fr.foulee.app.domain

import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** One way of OpenStreetMap: its points as (lat, lon). [track] marks a running track, never a road to lay a trace on. */
class Way(val id: Long, val points: List<Pair<Double, Double>>, val track: Boolean = false)

/**
 * Lays a trace on the roads, on the phone. A small Viterbi picks, for the whole trace at once, the sequence of ways (or "off road")
 * that explains it best: a point taken alone would jump between two parallel streets.
 */
class RoadMatch(ways: List<Way>, projection: Projection) {
    // Vertices: the points of the ways, cut every STEP metres. A point shared by two ways is one vertex, which connects them.
    private val vx = ArrayList<Double>()
    private val vy = ArrayList<Double>()
    private val links = ArrayList<MutableList<Int>>()
    private val vertexHeading = ArrayList<Double>()

    private class Segment(val way: Long, val a: Int, val b: Int)

    private val segments = HashMap<Long, MutableList<Segment>>()
    private val trackSegments = HashMap<Long, MutableList<DoubleArray>>()

    init {
        val shared = HashMap<Pair<Double, Double>, Int>()
        for (way in ways.distinctBy { it.id }) {
            val points = way.points.map { projection.x(it.second) to projection.y(it.first) }
            if (way.track) {
                points.zipWithNext { a, b -> forCells(a.first, a.second, b.first, b.second, TRACK_MARGIN) { trackSegments.getOrPut(it) { ArrayList() }.add(doubleArrayOf(a.first, a.second, b.first, b.second)) } }
                continue
            }
            var previous = -1
            points.forEachIndexed { i, p ->
                val v = shared.getOrPut(way.points[i]) { vertex(p.first, p.second) }
                if (previous >= 0 && previous != v) {
                    val x0 = vx[previous]
                    val y0 = vy[previous]
                    val pieces = max(1, ceil(hypot(p.first - x0, p.second - y0) / TraceMerge.STEP).toInt())
                    val heading = atan2(p.second - y0, p.first - x0)
                    var from = previous
                    for (k in 1..pieces) {
                        val to = if (k == pieces) v else vertex(x0 + (p.first - x0) * k / pieces, y0 + (p.second - y0) * k / pieces)
                        vertexHeading[from] = heading
                        vertexHeading[to] = heading
                        links[from].add(to)
                        links[to].add(from)
                        val segment = Segment(way.id, from, to)
                        forCells(vx[from], vy[from], vx[to], vy[to], RADIUS) { segments.getOrPut(it) { ArrayList() }.add(segment) }
                        from = to
                    }
                }
                previous = v
            }
        }
    }

    private fun vertex(x: Double, y: Double): Int {
        vx.add(x)
        vy.add(y)
        links.add(ArrayList(2))
        vertexHeading.add(0.0)
        return vx.size - 1
    }

    fun x(v: Int) = vx[v]
    fun y(v: Int) = vy[v]
    fun heading(v: Int) = vertexHeading[v]

    private inline fun forCells(x0: Double, y0: Double, x1: Double, y1: Double, margin: Double, block: (Long) -> Unit) {
        for (cx in floor((min(x0, x1) - margin) / CELL).toInt()..floor((max(x0, x1) + margin) / CELL).toInt()) {
            for (cy in floor((min(y0, y1) - margin) / CELL).toInt()..floor((max(y0, y1) + margin) / CELL).toInt()) block(TraceMerge.key(cx, cy))
        }
    }

    private fun distance(px: Double, py: Double, x0: Double, y0: Double, x1: Double, y1: Double): Double {
        val dx = x1 - x0
        val dy = y1 - y0
        val length = dx * dx + dy * dy
        val t = if (length == 0.0) 0.0 else (((px - x0) * dx + (py - y0) * dy) / length).coerceIn(0.0, 1.0)
        return hypot(px - x0 - t * dx, py - y0 - t * dy)
    }

    private fun nearTrack(x: Double, y: Double): Boolean =
        trackSegments[TraceMerge.key(floor(x / CELL).toInt(), floor(y / CELL).toInt())]?.any { distance(x, y, it[0], it[1], it[2], it[3]) <= TRACK_MARGIN } == true

    private class State(val way: Long, val vertex: Int, val emission: Double, val a: Int, val b: Int)

    private fun candidates(path: Path, i: Int): List<State> {
        val x = path.x[i]
        val y = path.y[i]
        val heading = path.heading(i)
        val byWay = HashMap<Long, State>()
        for (s in segments[TraceMerge.key(floor(x / CELL).toInt(), floor(y / CELL).toInt())] ?: return emptyList()) {
            val d = distance(x, y, vx[s.a], vy[s.a], vx[s.b], vy[s.b])
            if (d > RADIUS) continue
            val turn = TraceMerge.axisDifference(heading, atan2(vy[s.b] - vy[s.a], vx[s.b] - vx[s.a]))
            // At a bend the direction read on the trace is off: a cost, not a refusal
            val cost = (d / SIGMA) * (d / SIGMA) / 2 + if (turn > MAX_TURN) HEADING_COST else 0.0
            if (cost >= (byWay[s.way]?.emission ?: Double.MAX_VALUE)) continue
            val v = if (hypot(x - vx[s.a], y - vy[s.a]) <= hypot(x - vx[s.b], y - vy[s.b])) s.a else s.b
            byWay[s.way] = State(s.way, v, cost, s.a, s.b)
        }
        return byWay.values.sortedBy { it.emission }.take(CANDIDATES)
    }

    private fun transition(a: State, b: State): Double = when {
        a.way == b.way -> 0.0
        a.way == OFF || b.way == OFF -> OFF_SWITCH
        connected(a.vertex, b.vertex) -> CONNECTED
        else -> JUMP
    }

    // Asked thousands of times for the same pairs: a street run twenty times
    private val connections = HashMap<Long, Boolean>()

    private fun connected(a: Int, b: Int): Boolean = connections.getOrPut(TraceMerge.key(a, b)) {
        // Too far apart to be within the hops of [route]: no search needed
        hypot(vx[a] - vx[b], vy[a] - vy[b]) <= HOPS * TraceMerge.STEP && route(a, b) != null
    }

    /** The vertex each point is laid on, -1 off road. [free] points are never matched. */
    fun match(path: Path, free: BooleanArray = BooleanArray(path.size)): IntArray {
        val off = State(OFF, -1, OFF_COST, -1, -1)
        val states = (0 until path.size).map { i -> if (free[i] || nearTrack(path.x[i], path.y[i])) listOf(off) else candidates(path, i) + off }
        var costs = DoubleArray(states[0].size) { states[0][it].emission }
        val back = ArrayList<IntArray>()
        for (i in 1 until path.size) {
            val before = states[i - 1]
            val next = DoubleArray(states[i].size)
            val from = IntArray(states[i].size)
            states[i].forEachIndexed { j, s ->
                var best = Double.MAX_VALUE
                before.forEachIndexed { k, p ->
                    val c = costs[k] + transition(p, s)
                    if (c < best) {
                        best = c
                        from[j] = k
                    }
                }
                next[j] = best + s.emission
            }
            costs = next
            back.add(from)
        }
        val out = IntArray(path.size) { -1 }
        var j = costs.indices.minBy { costs[it] }
        for (i in path.size - 1 downTo 0) {
            out[i] = states[i][j].vertex
            if (i > 0) j = back[i - 1][j]
        }
        // A short stretch on a road is a crossing or a street passed by, not a road followed
        val minimum = (MIN_RUN / TraceMerge.STEP).toInt()
        var i = 0
        while (i < out.size) {
            var end = i
            while (end < out.size && (out[end] >= 0) == (out[i] >= 0)) end++
            if (out[i] >= 0 && end - i < minimum) out.fill(-1, i, end)
            i = end
        }
        return out
    }

    /** The vertices from [a] (excluded) to [b] (included) along the roads when they are a few steps apart, else null. */
    fun route(a: Int, b: Int): List<Int>? {
        if (a == b) return emptyList()
        val parent = HashMap<Int, Int>()
        parent[a] = a
        var frontier = listOf(a)
        repeat(HOPS) {
            val next = ArrayList<Int>()
            for (u in frontier) {
                for (v in links[u]) {
                    if (v in parent) continue
                    parent[v] = u
                    if (v == b) {
                        val out = ArrayList<Int>()
                        var c = b
                        while (c != a) {
                            out.add(c)
                            c = parent.getValue(c)
                        }
                        out.reverse()
                        return out
                    }
                    next.add(v)
                }
            }
            frontier = next
        }
        return null
    }

    companion object {
        private const val CELL = 40.0
        private const val RADIUS = 25.0
        private const val TRACK_MARGIN = 20.0
        private const val SIGMA = 8.0
        private const val HEADING_COST = 2.0
        private const val OFF_COST = 2.0
        private const val OFF_SWITCH = 4.0
        private const val CONNECTED = 1.0
        private const val JUMP = 10.0
        private const val MIN_RUN = 80.0
        private const val CANDIDATES = 4
        private const val HOPS = 8
        private const val OFF = Long.MIN_VALUE
        private val MAX_TURN = 35 * Math.PI / 180
    }
}

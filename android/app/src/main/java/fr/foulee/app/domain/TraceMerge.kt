package fr.foulee.app.domain

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Flat local coordinates in metres. One projection for the whole map, so that all the traces compare. */
class Projection(refLat: Double) {
    private val kx = METRES_PER_DEGREE * cos(refLat * PI / 180)
    fun x(lon: Double) = lon * kx
    fun y(lat: Double) = lat * METRES_PER_DEGREE
    fun lon(x: Double) = x / kx
    fun lat(y: Double) = y / METRES_PER_DEGREE

    companion object {
        const val METRES_PER_DEGREE = 111_320.0
    }
}

/** A continuous piece of a trace, one point every [TraceMerge.STEP] metres. */
class Path(val x: DoubleArray, val y: DoubleArray) {
    val size get() = x.size

    /** Direction at point [i], radians, read over the neighbours. */
    fun heading(i: Int): Double {
        val a = max(i - 1, 0)
        val b = min(i + 1, size - 1)
        return atan2(y[b] - y[a], x[b] - x[a])
    }
}

/** The merged network: nodes in metres, edges with the number of activities that went through. */
class Network(val projection: Projection, val x: DoubleArray, val y: DoubleArray, val from: IntArray, val to: IntArray, val count: IntArray) {
    val edges get() = from.size
    val nodes get() = x.size
    fun lat(i: Int) = projection.lat(y[i])
    fun lon(i: Int) = projection.lon(x[i])
}

/**
 * Draws many GPS traces as one network. On a road of the map (see [RoadMatch]) a point takes the exact geometry of the road; elsewhere it
 * joins a node already drawn close by and in the same direction, so that twenty outings on a path make one line.
 */
class TraceMerge(private val projection: Projection, private val roads: RoadMatch? = null) {
    private val xs = ArrayList<Double>()
    private val ys = ArrayList<Double>()
    private val headings = ArrayList<Double>()
    private val grid = HashMap<Long, MutableList<Int>>()
    private val roadNodes = HashMap<Int, Int>() // road vertex -> node
    private val neighbours = ArrayList<MutableList<Int>>()

    private class Edge(var count: Int, var last: Int)

    private val edges = HashMap<Long, Edge>()
    private var activity = 0

    /** Number of points laid on a road, for the tests and the caption of the map. */
    var onRoad = 0
        private set

    fun add(track: List<Pair<Double, Double>>, type: String) {
        activity++
        for (path in paths(track, projection)) addPath(path, type)
    }

    private fun addPath(path: Path, type: String) {
        // Laps of a stadium or tight loops of a cross-country must never be pulled onto a road nearby
        val free = if (type == "track_running") BooleanArray(path.size) { true } else tightLoops(path)
        val matches = roads?.match(path, free)
        var previous = -1
        var previousVertex = -1
        var attached = false
        for (i in 0 until path.size) {
            val vertex = matches?.get(i) ?: -1
            if (vertex >= 0) {
                onRoad++
                // The vertices between two matched ones are walked, so the line follows the road instead of cutting the bend
                val chain = if (previousVertex >= 0 && roads != null) roads.route(previousVertex, vertex) else null
                if (chain != null) {
                    for (v in chain) previous = link(previous, roadNode(v))
                } else {
                    previous = link(previous, roadNode(vertex))
                }
                previousVertex = vertex
                attached = false
            } else {
                val heading = path.heading(i)
                // Once on an existing line a trace stays on it a bit further: two recordings of one path drift apart without becoming two
                val found = nearest(path.x[i], path.y[i], heading, if (attached) DETACH else ATTACH, previous)
                attached = found >= 0
                previous = link(previous, if (found >= 0) found else newNode(path.x[i], path.y[i], heading))
                previousVertex = -1
            }
        }
    }

    private fun roadNode(vertex: Int): Int = roadNodes.getOrPut(vertex) {
        val r = roads!!
        newNode(r.x(vertex), r.y(vertex), r.heading(vertex))
    }

    private fun cell(x: Double, y: Double) = key(floor(x / CELL).toInt(), floor(y / CELL).toInt())

    private fun newNode(x: Double, y: Double, heading: Double): Int {
        val id = xs.size
        xs.add(x)
        ys.add(y)
        headings.add(heading)
        neighbours.add(ArrayList(2))
        grid.getOrPut(cell(x, y)) { ArrayList(4) }.add(id)
        return id
    }

    private fun nearest(x: Double, y: Double, heading: Double, radius: Double, previous: Int): Int {
        var best = -1
        var bestDistance = radius
        val cx = floor(x / CELL).toInt()
        val cy = floor(y / CELL).toInt()
        for (dx in -1..1) {
            for (dy in -1..1) {
                for (n in grid[key(cx + dx, cy + dy)] ?: continue) {
                    val d = hypot(xs[n] - x, ys[n] - y)
                    // The node just left is only kept when the point has really not moved on
                    if (d > bestDistance || (n == previous && d > STEP / 2)) continue
                    if (axisDifference(headings[n], heading) > MAX_TURN) continue
                    best = n
                    bestDistance = d
                }
            }
        }
        return best
    }

    /** Joins [a] to [b] and returns [b]. When the two are already joined through a short detour, that detour is counted instead of a shortcut. */
    private fun link(a: Int, b: Int): Int {
        if (a < 0 || a == b) return b
        val direct = edges[edgeKey(a, b)]
        if (direct == null) {
            val detour = shortPath(a, b)
            if (detour != null) {
                detour.zipWithNext { u, v -> visit(edges.getValue(edgeKey(u, v))) }
                return b
            }
            edges[edgeKey(a, b)] = Edge(1, activity)
            neighbours[a].add(b)
            neighbours[b].add(a)
        } else {
            visit(direct)
        }
        return b
    }

    private fun visit(e: Edge) {
        // Ten laps of a stadium are one outing on that stretch
        if (e.last != activity) {
            e.last = activity
            e.count++
        }
    }

    private fun shortPath(a: Int, b: Int): List<Int>? {
        val limit = hypot(xs[a] - xs[b], ys[a] - ys[b]) * 1.6 + STEP
        for (m in neighbours[a]) {
            val am = hypot(xs[a] - xs[m], ys[a] - ys[m])
            if (b in neighbours[m] && am + hypot(xs[m] - xs[b], ys[m] - ys[b]) <= limit) return listOf(a, m, b)
        }
        return null
    }

    fun network(): Network {
        val from = IntArray(edges.size)
        val to = IntArray(edges.size)
        val count = IntArray(edges.size)
        var i = 0
        for ((key, e) in edges) {
            from[i] = (key shr 32).toInt()
            to[i] = key.toInt()
            count[i] = e.count
            i++
        }
        return Network(projection, xs.toDoubleArray(), ys.toDoubleArray(), from, to, count)
    }

    companion object {
        const val STEP = 10.0
        const val MAX_GAP = 150.0
        private const val ATTACH = 12.0
        private const val DETACH = 18.0
        private const val CELL = 18.0
        private val MAX_TURN = 40 * PI / 180
        private const val LOOP_LENGTH = 1200.0
        private const val LOOP_BOX = 220.0

        internal fun key(a: Int, b: Int): Long = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)
        private fun edgeKey(a: Int, b: Int) = key(min(a, b), max(a, b))

        /** Angle between two directions taken as lines: going and coming back are the same line. */
        fun axisDifference(a: Double, b: Double): Double {
            var d = abs(a - b) % PI
            if (d > PI / 2) d = PI - d
            return d
        }

        /** Cuts a trace where the signal jumped and puts a point every [STEP] metres. */
        fun paths(track: List<Pair<Double, Double>>, projection: Projection): List<Path> {
            val out = ArrayList<Path>()
            val px = ArrayList<Double>()
            val py = ArrayList<Double>()
            var lastX = 0.0
            var lastY = 0.0
            var walked = 0.0
            fun close() {
                if (px.size >= 2) {
                    // The end of the trace, between two steps, is kept
                    if (hypot(lastX - px.last(), lastY - py.last()) > STEP / 2) {
                        px.add(lastX)
                        py.add(lastY)
                    }
                    out.add(Path(px.toDoubleArray(), py.toDoubleArray()))
                }
                px.clear()
                py.clear()
            }
            for ((lat, lon) in track) {
                val x = projection.x(lon)
                val y = projection.y(lat)
                val d = if (px.isEmpty()) 0.0 else hypot(x - lastX, y - lastY)
                if (px.isEmpty() || d > MAX_GAP) {
                    close()
                    px.add(x)
                    py.add(y)
                    walked = 0.0
                } else if (d > 0) {
                    var at = STEP - walked
                    while (at <= d) {
                        px.add(lastX + (x - lastX) * at / d)
                        py.add(lastY + (y - lastY) * at / d)
                        at += STEP
                    }
                    walked = d - (at - STEP)
                }
                lastX = x
                lastY = y
            }
            close()
            return out
        }

        /** Points inside a long stretch that never left a small box: track session, hill repeats on a spot, cross-country loops. */
        fun tightLoops(path: Path): BooleanArray {
            val window = (LOOP_LENGTH / STEP).toInt()
            val out = BooleanArray(path.size)
            var start = 0
            while (start + window <= path.size) {
                var minX = path.x[start]
                var maxX = minX
                var minY = path.y[start]
                var maxY = minY
                for (i in start until start + window) {
                    minX = min(minX, path.x[i])
                    maxX = max(maxX, path.x[i])
                    minY = min(minY, path.y[i])
                    maxY = max(maxY, path.y[i])
                    if (hypot(maxX - minX, maxY - minY) > LOOP_BOX) break
                }
                if (hypot(maxX - minX, maxY - minY) <= LOOP_BOX) for (i in start until start + window) out[i] = true
                start += window / 8
            }
            return out
        }
    }
}

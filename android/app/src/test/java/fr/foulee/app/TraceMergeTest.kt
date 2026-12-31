package fr.foulee.app

import fr.foulee.app.domain.Network
import fr.foulee.app.domain.Projection
import fr.foulee.app.domain.RoadMatch
import fr.foulee.app.domain.TraceMerge
import fr.foulee.app.domain.Way
import fr.foulee.app.sync.Roads
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Synthetic traces in metres around a point of France, with a seeded GPS noise. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TraceMergeTest {
    private val projection = Projection(48.0)
    private val x0 = projection.x(2.0)
    private val y0 = projection.y(48.0)
    private val random = Random(7)

    private fun geo(x: Double, y: Double) = projection.lat(y0 + y) to projection.lon(x0 + x)

    /** Points every [step] metres along the corners, moved by a drift common to the outing plus a little jitter. */
    private fun trace(vararg corners: Pair<Double, Double>, step: Double = 8.0, drift: Double = 0.0, jitter: Double = 1.0): List<Pair<Double, Double>> {
        val dx = random.nextGaussian() * drift
        val dy = random.nextGaussian() * drift
        val out = ArrayList<Pair<Double, Double>>()
        corners.toList().zipWithNext { a, b ->
            val n = maxOf(1, (hypot(b.first - a.first, b.second - a.second) / step).toInt())
            for (i in 0 until n) out.add(geo(a.first + (b.first - a.first) * i / n + dx + random.nextGaussian() * jitter, a.second + (b.second - a.second) * i / n + dy + random.nextGaussian() * jitter))
        }
        out.add(geo(corners.last().first + dx, corners.last().second + dy))
        return out
    }

    private fun way(id: Long, vararg points: Pair<Double, Double>, track: Boolean = false) = Way(id, points.map { geo(it.first, it.second) }, track)

    private fun length(n: Network) = (0 until n.edges).sumOf { hypot(n.x[n.from[it]] - n.x[n.to[it]], n.y[n.from[it]] - n.y[n.to[it]]) }

    private fun merge(traces: List<List<Pair<Double, Double>>>, roads: List<Way>? = null, type: String = "running"): Pair<TraceMerge, Network> {
        val merge = TraceMerge(projection, roads?.let { RoadMatch(it, projection) })
        traces.forEach { merge.add(it, type) }
        return merge to merge.network()
    }

    private fun median(values: IntArray) = values.sorted()[values.size / 2]

    @Test
    fun vingtPassagesUneSeuleLigne() {
        val (_, n) = merge((1..20).map { trace(0.0 to 0.0, 1000.0 to 0.0, drift = 4.0) })
        assertTrue("longueur ${length(n)}", length(n) < 1250)
        assertTrue("compte ${median(n.count)}", median(n.count) >= 17)
    }

    @Test
    fun allerRetourCompteUneSortie() {
        val (_, n) = merge(listOf(trace(0.0 to 0.0, 600.0 to 0.0, 0.0 to 3.0)))
        assertTrue("longueur ${length(n)}", length(n) < 700)
        assertTrue(n.count.all { it == 1 })
    }

    @Test
    fun deuxRuesParallelesRestentDeux() {
        val (_, n) = merge((1..8).map { trace(0.0 to (it % 2) * 40.0, 800.0 to (it % 2) * 40.0, drift = 3.0) })
        assertTrue("longueur ${length(n)}", length(n) in 1500.0..1850.0)
    }

    @Test
    fun unTrouNEstPasRelie() {
        val (_, n) = merge(listOf(trace(0.0 to 0.0, 200.0 to 0.0) + trace(600.0 to 0.0, 800.0 to 0.0)))
        assertTrue((0 until n.edges).all { abs(n.x[n.from[it]] - n.x[n.to[it]]) < 30 })
    }

    @Test
    fun surLaRouteLaTracePrendLaGeometrieDeLaRoute() {
        val road = way(1, 0.0 to 0.0, 500.0 to 0.0, 500.0 to 400.0)
        // Sparse points, 40 m apart, around a right angle
        val (m, n) = merge((1..10).map { trace(0.0 to 4.0, 496.0 to 4.0, 496.0 to 400.0, step = 40.0, drift = 3.0) }, listOf(road))
        assertTrue("sur route ${m.onRoad}", m.onRoad > 700)
        // Every node exactly on the road, no diagonal across the bend
        for (i in 0 until n.nodes) {
            val x = n.x[i] - x0
            val y = n.y[i] - y0
            assertTrue("$x $y", minOf(abs(y), abs(x - 500)) < 0.5)
        }
        assertTrue("longueur ${length(n)}", length(n) in 850.0..930.0)
    }

    @Test
    fun routesParallelesProchesSansAlternance() {
        val roads = listOf(way(1, 0.0 to 0.0, 800.0 to 0.0), way(2, 0.0 to 12.0, 800.0 to 12.0))
        val (_, n) = merge(listOf(trace(0.0 to 5.0, 800.0 to 5.0, jitter = 3.0)), roads)
        assertTrue("longueur ${length(n)}", length(n) < 900)
    }

    @Test
    fun laPisteNEstJamaisPoseeSurLaRueVoisine() {
        val oval = (0..40).map {
            val a = it * PI / 20
            (80 * cos(a) + 0.0) to (40 * sin(a) + 0.0)
        }.toTypedArray()
        val roads = listOf(way(1, -200.0 to -55.0, 200.0 to -55.0), way(2, *oval, track = true))
        val laps = (1..10).flatMap { trace(*oval, drift = 0.0) }
        for (type in listOf("running", "track_running")) {
            val (m, n) = merge(listOf(laps), roads, type)
            assertEquals(type, 0, m.onRoad)
            // One ring, not ten
            assertTrue("$type ${length(n)}", length(n) < 700)
        }
    }

    @Test
    fun leCrossEnBouclesResteHorsRoute() {
        val loop = arrayOf(0.0 to 10.0, 150.0 to 10.0, 150.0 to 110.0, 0.0 to 110.0, 0.0 to 10.0)
        val (m, _) = merge(listOf((1..4).flatMap { trace(*loop) }), listOf(way(1, -100.0 to 0.0, 300.0 to 0.0)))
        assertEquals(0, m.onRoad)
    }

    @Test
    fun routePuisChampPuisRoute() {
        val roads = listOf(way(1, 0.0 to 0.0, 300.0 to 0.0), way(2, 600.0 to 0.0, 900.0 to 0.0))
        val (m, n) = merge(listOf(trace(0.0 to 2.0, 300.0 to 2.0, 450.0 to 90.0, 600.0 to 2.0, 900.0 to 2.0)), roads)
        assertTrue("sur route ${m.onRoad}", m.onRoad in 50..75)
        assertTrue((0 until n.edges).all { hypot(n.x[n.from[it]] - n.x[n.to[it]], n.y[n.from[it]] - n.y[n.to[it]]) < 45 })
    }

    @Test
    fun traverserUneRueNeDevientPasUneRue() {
        val (m, _) = merge(listOf(trace(0.0 to -200.0, 0.0 to 200.0)), listOf(way(1, -200.0 to 0.0, 200.0 to 0.0)))
        assertEquals(0, m.onRoad)
    }

    @Test
    fun reponseOverpassCompactee() {
        val json = JSONObject("""{"elements":[{"type":"way","id":5,"tags":{"leisure":"track"},"geometry":[{"lat":48.0,"lon":2.0},{"lat":48.1,"lon":2.1}]}]}""")
        assertEquals("[[5,1,[48,2,48.1,2.1]]]", Roads.compact(json).toString())
        assertEquals(Roads.Cell(960, 40), Roads.cellOf(48.01, 2.01))
    }
}

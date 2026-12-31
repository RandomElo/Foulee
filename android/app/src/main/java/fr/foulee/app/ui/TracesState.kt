package fr.foulee.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.Db
import fr.foulee.app.domain.Projection
import fr.foulee.app.domain.RoadMatch
import fr.foulee.app.domain.TraceMerge
import fr.foulee.app.domain.Way
import fr.foulee.app.sync.GarminAuth
import fr.foulee.app.sync.Roads
import fr.foulee.app.sync.Sync
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlinx.coroutines.Job

/** The work of the traces map: merging, downloading roads and missing traces. It outlives the screen. */
class TracesState(private val context: Context, private val db: Db, private val auth: GarminAuth, private val io: (() -> Unit) -> Job) {
    private val prefs = context.getSharedPreferences("foulee-carte", Context.MODE_PRIVATE)
    private val roads = Roads(File(context.filesDir, "routes"))

    /** The network of the selected year (null: every year), with what it was built from. */
    class Built(val key: String, val view: NetworkView)

    var built by mutableStateOf<Built?>(null)

    /** Lay the traces on the roads: chosen by hand, off by default since the squares of the outings are sent to OpenStreetMap. */
    var onRoads by mutableStateOf(prefs.getBoolean("routes", false))
        private set

    /** What is running ("Routes : 3 / 12"), empty when nothing does, and since when. */
    var busy by mutableStateOf("")
        private set
    var since by mutableStateOf(0L)
        private set
    var problem by mutableStateOf("")
        private set

    /** Outdoor activities whose trace was never downloaded. */
    var missing by mutableStateOf<List<ActivityRow>>(emptyList())
        private set

    @Volatile
    private var stop = false

    fun cancel() {
        stop = true
    }

    /** After a restore wrote the choice. */
    fun reloadSettings() {
        onRoads = prefs.getBoolean("routes", false)
        built = null
    }

    fun chooseRoads(on: Boolean) {
        onRoads = on
        prefs.edit().putBoolean("routes", on).apply()
        built = null
    }

    // Raised by [clear]: a work started before must not publish nor write anything more
    @Volatile
    private var generation = 0

    /** Logout or reset: the map, the roads of the outings, the choices and the shared images all go. */
    fun clear() {
        generation++
        stop = true
        built = null
        missing = emptyList()
        failed = null
        problem = ""
        onRoads = false
        prefs.edit().clear().apply()
        File(context.filesDir, "routes").deleteRecursively()
        File(context.cacheDir, "partage").deleteRecursively()
    }

    /** The key of the build that failed: not tried again on its own, only on demand. */
    private var failed: String? = null

    private fun start(label: String, block: () -> Unit) {
        if (busy.isNotEmpty()) return
        stop = false
        busy = label
        since = System.currentTimeMillis()
        io {
            try {
                block()
            } catch (e: Exception) {
                db.addLog("E", "carte", "$label : ${e.javaClass.simpleName}: ${e.message}")
                problem = "Erreur : ${e.message ?: e.javaClass.simpleName}"
            } catch (e: OutOfMemoryError) {
                db.addLog("E", "carte", "$label : mémoire insuffisante")
                problem = "Trop de traces pour la mémoire : choisis une année."
            } finally {
                busy = ""
            }
        }
    }

    fun retry() {
        failed = null
        problem = ""
        built = null
    }

    private var builtWith = false

    /** Activities Garmin has no GPS trace for: not asked again. */
    private fun without(): Set<String> = prefs.getStringSet("sans-trace", emptySet())!!

    private fun outdoor(a: ActivityRow) = a.id > 0 && (a.distance ?: 0.0) >= 300 && !a.type.contains("treadmill") && !a.type.contains("indoor") && !a.type.contains("strength") && !a.type.contains("swim")

    fun build(activities: List<ActivityRow>, year: Int?) {
        val selected = activities.filter { outdoor(it) && (year == null || it.startLocal.startsWith("$year")) }.sortedBy { it.startLocal }
        // The number of stored traces: one that arrives later (sync, a session opened) redraws the map
        val key = "$year/$onRoads/${selected.size}/${activities.size}/${db.trackCount()}"
        if (built?.key == key || failed == key) return
        val mine = generation
        start("Préparation de la carte") {
            // Kept until the build goes through: a failure must not start it again in a loop
            failed = key
            val startedAt = System.currentTimeMillis()
            if (builtWith != onRoads) problem = ""
            builtWith = onRoads
            val downloaded = db.detailIds()
            missing = activities.filter { outdoor(it) && it.id !in downloaded && "${it.id}" !in without() }.sortedByDescending { it.startLocal }
            // The traces are read one at a time, twice, so that they are never all in memory
            val cells = LinkedHashSet<Roads.Cell>()
            val near = HashSet<Long>()
            var refLat: Double? = null
            for (a in selected) {
                for ((lat, lon) in db.track(a.id) ?: continue) {
                    if (refLat == null) refLat = lat
                    if (onRoads) {
                        cells.add(Roads.cellOf(lat, lon))
                        near.add(fine(lat, lon))
                    }
                }
            }
            val projection = Projection(refLat ?: 46.0)
            var match: RoadMatch? = null
            var lost = 0
            if (onRoads) {
                val wanted = cells.filter { !roads.cached(it) }
                for ((i, cell) in wanted.withIndex()) {
                    if (stop) break
                    busy = "Routes : zone ${i + 1} / ${wanted.size}"
                    try {
                        roads.fetch(cell)
                    } catch (e: Exception) {
                        lost++
                        db.addLog("W", "carte", "routes : ${e.javaClass.simpleName}: ${e.message}")
                        // The server does not answer: no point in trying every square
                        if (lost >= 3) break
                    }
                }
                busy = "Pose des traces sur les routes"
                // Only the roads near a trace are kept
                match = RoadMatch(roads.ways(cells) { way -> passesNear(way, near) }, projection)
                problem = if (lost > 0 || stop) "Routes incomplètes : des traces restent brutes. Réessaie plus tard." else ""
            }
            val merge = TraceMerge(projection, match)
            // A stop asked during the downloads keeps the merge going; asked again during the merge, it ends it
            stop = false
            var traces = 0
            for ((i, a) in selected.withIndex()) {
                if (stop) {
                    problem = "Carte arrêtée en cours de route."
                    break
                }
                if (i % 10 == 0) busy = "Fusion des traces : $i / ${selected.size}"
                val track = db.track(a.id)?.takeIf { it.size > 1 } ?: continue
                merge.add(track, a.type)
                traces++
            }
            if (mine != generation) return@start
            built = Built(key, NetworkView(merge.network()))
            failed = null
            db.addLog("I", "carte", "$traces traces fusionnées en ${(System.currentTimeMillis() - startedAt) / 1000} s")
        }
    }

    /** A square of about 200 m. */
    private fun fine(lat: Double, lon: Double): Long = TraceMerge.key(floor(lat / FINE).toInt(), floor(lon / FINE).toInt())

    private fun passesNear(way: Way, near: Set<Long>): Boolean = way.points.indices.any { i ->
        val (lat, lon) = way.points[i]
        val (nextLat, nextLon) = way.points[minOf(i + 1, way.points.lastIndex)]
        // Long straight segments are read every 100 m or so
        val pieces = 1 + (maxOf(abs(nextLat - lat), abs(nextLon - lon)) / (FINE / 2)).toInt()
        (0 until pieces).any { k ->
            val y = lat + (nextLat - lat) * k / pieces
            val x = lon + (nextLon - lon) * k / pieces
            (-1..1).any { dy -> (-1..1).any { dx -> fine(y + dy * FINE, x + dx * FINE) in near } }
        }
    }

    /** Asks Garmin for the traces never downloaded, newest first. Stops on demand, and after several failures in a row. */
    fun fetchMissing(activities: List<ActivityRow>, year: Int?) {
        val todo = missing
        val mine = generation
        problem = ""
        start("Récupération des traces") {
            var failures = 0
            for ((i, a) in todo.withIndex()) {
                if (stop || failures >= 3 || mine != generation) break
                busy = "Traces : ${i + 1} / ${todo.size}"
                try {
                    if (Sync.detail(auth, db, a.id, known = a).track.size < 2) prefs.edit().putStringSet("sans-trace", without() + "${a.id}").apply()
                    failures = 0
                } catch (e: fr.foulee.app.sync.AuthException) {
                    throw e
                } catch (e: Exception) {
                    failures++
                    db.addLog("W", "carte", "trace ${a.id} : ${e.javaClass.simpleName}: ${e.message}")
                }
                Thread.sleep(150)
            }
            if (failures >= 3) problem = "Garmin ne répond pas, réessaie plus tard."
            val downloaded = db.detailIds()
            missing = activities.filter { outdoor(it) && it.id !in downloaded && "${it.id}" !in without() }
            failed = null
            built = null
        }
    }

    private companion object {
        const val FINE = 0.002
    }
}

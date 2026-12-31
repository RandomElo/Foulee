package fr.foulee.app.ui

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import fr.foulee.app.domain.Network
import kotlin.math.abs
import kotlin.math.floor
import kotlinx.coroutines.delay
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay

/** What the map draws, prepared off the main thread: positions, edges by frequency and where to look first. */
class NetworkView(val network: Network) {
    val lat = DoubleArray(network.nodes) { network.lat(it) }
    val lon = DoubleArray(network.nodes) { network.lon(it) }

    // Edges by frequency, so that the busy ones are drawn on top
    val buckets: Array<IntArray> = Array(3) { b -> (0 until network.edges).filter { bucket(network.count[it]) == b }.toIntArray() }
    val area: BoundingBox? = mainArea(network)

    private fun bucket(count: Int) = if (count >= 10) 2 else if (count >= 3) 1 else 0
}

/** The whole network in one layer: only what is on screen is drawn, the stretches done often thicker and darker. */
private class NetworkOverlay(private val view: NetworkView, private val colors: IntArray, private val widths: FloatArray) : Overlay() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val x = FloatArray(view.network.nodes)
    private val y = FloatArray(view.network.nodes)
    private val visible = BooleanArray(view.network.nodes)
    private var segments = FloatArray(4096)
    private val point = android.graphics.Point()
    private val geo = GeoPoint(0.0, 0.0)

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val network = view.network
        val projection = mapView.projection
        val box = projection.boundingBox
        val margin = 0.002
        for (i in 0 until network.nodes) {
            val lat = view.lat[i]
            val lon = view.lon[i]
            visible[i] = lat <= box.latNorth + margin && lat >= box.latSouth - margin && lon <= box.lonEast + margin && lon >= box.lonWest - margin
            if (!visible[i]) continue
            geo.setCoords(lat, lon)
            projection.toPixels(geo, point)
            x[i] = point.x.toFloat()
            y[i] = point.y.toFloat()
        }
        val density = mapView.resources.displayMetrics.density
        view.buckets.forEachIndexed { b, edges ->
            var n = 0
            for (e in edges) {
                val from = network.from[e]
                val to = network.to[e]
                // Both ends out of sight: a step of a few metres cannot cross the screen
                if (!visible[from] || !visible[to]) continue
                if (n + 4 > segments.size) segments = segments.copyOf(segments.size * 2)
                segments[n++] = x[from]
                segments[n++] = y[from]
                segments[n++] = x[to]
                segments[n++] = y[to]
            }
            paint.color = colors[b]
            paint.strokeWidth = widths[b] * density
            canvas.drawLines(segments, 0, n, paint)
        }
    }
}

/** The part of the world with the most of the network: a holiday far away must not shrink home to a dot. */
internal fun mainArea(network: Network): BoundingBox? {
    if (network.nodes == 0) return null
    val cells = (0 until network.nodes).groupBy { floor(network.lat(it) * 5).toInt() to floor(network.lon(it) * 5).toInt() }
    val (row, col) = cells.maxBy { it.value.size }.key
    val near = cells.filterKeys { abs(it.first - row) <= 1 && abs(it.second - col) <= 1 }.values.flatten()
    // Without the farthest 2 %, so one long ride does not set the zoom
    val lats = near.map { network.lat(it) }.sorted()
    val lons = near.map { network.lon(it) }.sorted()
    val cut = near.size / 50
    return BoundingBox(lats[lats.size - 1 - cut], lons[lons.size - 1 - cut], lats[cut], lons[cut])
}

/** Grey then inverted: inverted colours alone turn the woods purple. */
private fun darkTiles(): android.graphics.ColorMatrixColorFilter {
    val matrix = android.graphics.ColorMatrix().apply { setSaturation(0f) }
    matrix.postConcat(android.graphics.ColorMatrix(floatArrayOf(-0.85f, 0f, 0f, 0f, 225f, 0f, -0.85f, 0f, 0f, 225f, 0f, 0f, -0.85f, 0f, 235f, 0f, 0f, 0f, 1f, 0f)))
    return android.graphics.ColorMatrixColorFilter(matrix)
}

@Composable
private fun NetworkMap(view: NetworkView, modifier: Modifier) {
    val pal = LocalPal.current
    val context = LocalContext.current
    remember {
        Configuration.getInstance().apply {
            userAgentValue = context.packageName
            osmdroidBasePath = java.io.File(context.cacheDir, "osmdroid")
            osmdroidTileCache = java.io.File(context.cacheDir, "osmdroid/tiles")
        }
    }
    // Fixed blues to purple: the tiles of OpenStreetMap stay light in every theme
    val colors = intArrayOf(0xFF4C8DF0.toInt(), 0xFF2343B8.toInt(), 0xFF7B1FA2.toInt())
    androidx.compose.runtime.key(view) {
        AndroidView(
            modifier = modifier.clipToBounds(),
            factory = { ctx ->
                MapView(ctx).apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(true)
                    zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
                    if (pal.dark) overlayManager.tilesOverlay.setColorFilter(darkTiles())
                    overlays.add(NetworkOverlay(view, if (pal.dark) intArrayOf(0xFF4C9BFF.toInt(), 0xFF52E0C4.toInt(), 0xFFFFD23F.toInt()) else colors, floatArrayOf(2.5f, 3.5f, 5f)))
                    view.area?.let { box -> addOnFirstLayoutListener { _, _, _, _, _ -> zoomToBoundingBox(box, false, 48) } }
                    onResume()
                }
            },
            onRelease = { it.onDetach() }
        )
    }
}

@Composable
fun TracesScreen(state: AppState, snap: Snapshot, onClose: () -> Unit) {
    val pal = LocalPal.current
    val traces = state.traces
    var year by rememberSaveable { mutableIntStateOf(0) }
    var askRoads by remember { mutableStateOf(false) }
    val years = remember(snap) { snap.activities.map { it.startLocal.take(4).toInt() }.distinct().sortedDescending() }
    LaunchedEffect(snap, year, traces.onRoads, traces.built == null, traces.busy.isEmpty()) {
        traces.build(snap.activities, year.takeIf { it > 0 })
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = pal.text) }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Sur les routes", traces.onRoads) {
                    if (traces.busy.isEmpty()) {
                        if (traces.onRoads) traces.chooseRoads(false) else askRoads = true
                    }
                }
                Chip("Tout", year == 0) { year = 0 }
                years.forEach { y -> Chip("$y", year == y) { year = y } }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val built = traces.built
            if (built != null && built.view.network.edges > 0) {
                NetworkMap(built.view, Modifier.fillMaxSize())
                Text("© contributeurs OpenStreetMap", Modifier.align(Alignment.BottomEnd).background(pal.card.copy(alpha = 0.85f)).padding(horizontal = 6.dp, vertical = 2.dp), color = pal.muted, fontSize = 11.sp)
            } else if (traces.busy.isEmpty()) {
                Muted("Aucune trace GPS pour cette période.", Modifier.align(Alignment.Center), size = 14)
            }
            Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (traces.busy.isNotEmpty()) Banner { Busy(traces) }
                if (traces.busy.isEmpty() && traces.problem.isNotEmpty()) {
                    Banner {
                        Text(traces.problem, Modifier.weight(1f), color = pal.text, fontSize = 13.sp)
                        TextButton(onClick = { traces.retry() }) { Text("Réessayer") }
                    }
                }
                if (traces.busy.isEmpty() && traces.missing.isNotEmpty() && !state.syncing) {
                    Banner {
                        Text("${traces.missing.size} trace${if (traces.missing.size > 1) "s" else ""} à récupérer", Modifier.weight(1f), color = pal.text, fontSize = 13.sp)
                        TextButton(onClick = { traces.fetchMissing(snap.activities, year.takeIf { it > 0 }) }) { Text("Récupérer") }
                    }
                }
            }
        }
    }
    if (askRoads) {
        AlertDialog(
            onDismissRequest = { askRoads = false },
            title = { Text("Poser sur les routes ?") },
            text = { Text("Les routes sont téléchargées depuis OpenStreetMap, par carrés d'environ 5 km : le serveur voit dans quels carrés tu cours. Tes traces restent sur le téléphone.") },
            confirmButton = {
                TextButton(onClick = {
                    askRoads = false
                    traces.chooseRoads(true)
                }) { Text("Activer") }
            },
            dismissButton = { TextButton(onClick = { askRoads = false }) { Text("Annuler") } }
        )
    }
}

@Composable
private fun Banner(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val pal = LocalPal.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(pal.card).padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Busy(traces: TracesState) {
    val pal = LocalPal.current
    var seconds by remember(traces.since) { mutableIntStateOf(0) }
    LaunchedEffect(traces.since) {
        while (true) {
            seconds = ((System.currentTimeMillis() - traces.since) / 1000).toInt()
            delay(1000)
        }
    }
    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = pal.accent)
    Text("${traces.busy} · $seconds s", Modifier.weight(1f).padding(start = 10.dp), color = pal.text, fontSize = 13.sp)
    TextButton(onClick = { traces.cancel() }) { Text("Arrêter") }
}

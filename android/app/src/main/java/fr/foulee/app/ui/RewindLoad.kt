package fr.foulee.app.ui

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.domain.Energy
import fr.foulee.app.domain.RewindJson
import fr.foulee.app.domain.YearReview
import fr.foulee.app.sync.Avatars
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/* Reading the year for the animated review: the real steps, told as they go, and the result kept for the next opening. */

/** [done] from 0 to 1, what is being done, and what has been found so far. */
internal data class Loading(val done: Float = 0f, val doing: String = "Lecture des activités", val found: List<String> = emptyList())

/** A download goes on after the page is shown: its picture is there at the next opening. */
private val downloads = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private const val PHOTO_WAIT_MS = 1500L

private fun number(v: Int) = String.format(java.util.Locale.FRANCE, "%,d", v)

/** The figures of the year, kept between openings; they hold personal data and stay in the private cache. */
internal class RewindCache(context: Context) {
    private val folder = File(context.cacheDir, "bilan")

    /** With the data it was read from. */
    fun clear() {
        folder.deleteRecursively()
    }

    fun read(year: Int): String? = runCatching { File(folder, "$year.json").readText() }.getOrNull()

    fun write(year: Int, json: String) {
        runCatching {
            folder.mkdirs()
            File(folder, "$year.tmp").apply { writeText(json) }.renameTo(File(folder, "$year.json"))
        }
    }
}

/** Same page but for the traces, which grow while the details of old runs are fetched: not worth restarting the story. */
internal fun sameStory(a: String, b: String): Boolean {
    fun strip(json: String) = JSONObject(json).apply { remove("traces") }.toString()
    return strip(a) == strip(b)
}

/** Reads every item on all the cores, [step] told after each one. */
private suspend fun <T : Any> readAll(ids: List<Long>, read: (Long) -> T?, step: (Int) -> Unit): Map<Long, T> = coroutineScope {
    val count = AtomicInteger()
    val cores = Runtime.getRuntime().availableProcessors()
    ids.chunked(maxOf(1, ids.size / (cores * 8))).map { chunk ->
        async(Dispatchers.Default) {
            chunk.mapNotNull { id ->
                val value = read(id)
                step(count.incrementAndGet())
                value?.let { id to it }
            }
        }
    }.awaitAll().flatten().toMap()
}

/** The data of the year for the page, or null without enough of it. To be called off the main thread. */
internal suspend fun rewindContent(context: Context, state: AppState, snap: Snapshot, all: List<ActivityRow>, year: Int, tell: (Loading) -> Unit): String? = coroutineScope {
    var mark = SystemClock.elapsedRealtime()
    fun lap(what: String) {
        val now = SystemClock.elapsedRealtime()
        android.util.Log.i("Foulee", "Bilan $year : $what en ${now - mark} ms")
        mark = now
    }
    val found = mutableListOf<String>()
    val lock = Any()
    var done = 0f
    fun say(at: Float, doing: String, fact: String? = null) = synchronized(lock) {
        fact?.let { found.add(it) }
        done = maxOf(done, at)
        tell(Loading(done, doing, found.toList()))
    }

    // The same activities as the review: these first figures are the ones it will show
    val inYear = Energy.withoutDuplicates(all).filter { it.startLocal.startsWith("$year") }
    say(0.08f, "Lecture des sorties", "${number(inYear.size)} activités lues")
    say(0.08f, "Lecture des sorties", "Kilomètres : ${number((inYear.sumOf { it.distance ?: 0.0 } / 1000).roundToInt())}")
    lap("activités")

    // The traces are read beside the curves; their count is only told once the figures are there
    val mapped = snap.activities.filter { it.isRun && it.startLocal.startsWith("$year") }.sortedBy { it.startLocal }.map { it.id }
    var waiting = false
    val traces = async {
        readAll(mapped, { state.storedTrack(it)?.takeIf { t -> t.size > 1 } }) { if (waiting) say(0.65f + 0.2f * it / mapped.size, "Traces GPS : $it / ${mapped.size}") }
    }
    val runs = inYear.filter { it.isRun }.map { it.id }
    val samples = readAll(runs, state::storedSamples) { say(0.08f + 0.5f * it / runs.size, "Meilleurs temps : $it / ${runs.size} sorties") }
    lap("courbes (${samples.size})")
    val review = YearReview.of(all, year, curves = samples::get, weightKg = state.weightKg) ?: return@coroutineScope null
    say(0.65f, "Traces GPS", review.extras.kudos?.let { "Kudos : ${number(it.total)}" })
    lap("chiffres")

    waiting = true
    val read = traces.await()
    val tracks = mapped.mapNotNull { read[it] }
    val top = review.extras.kudos?.let { state.storedTrack(it.top.id) }
    lap("traces (${tracks.size})")

    val addresses = (review.extras.kudos?.fans.orEmpty() + review.extras.partners).mapNotNull { it.photo }.distinct()
    if (addresses.isNotEmpty()) say(0.86f, "Photos des amis")
    val folder = File(context.cacheDir, "avatars")
    val loading = addresses.map { url -> url to downloads.async { Avatars.load(folder, url)?.let(RewindPage::dataUri) } }
    // Never held up by the network: whoever is missing keeps initials this time
    withTimeoutOrNull(PHOTO_WAIT_MS) { loading.map { it.second }.awaitAll() }
    val photos = loading.mapNotNull { (url, job) -> if (job.isCompleted) job.await()?.let { url to it } else null }.toMap()
    lap("photos (${photos.size} sur ${addresses.size})")

    say(0.88f, "Tracés masqués et mise en forme")
    RewindJson.of(review, state.firstName, tracks, top, photos).toString().also {
        lap("masquage et données (${it.length} caractères)")
        say(0.95f, "Mise en page")
    }
}

/** What is read while the page is not there yet. */
@Composable
internal fun RewindLoader(year: Int, loading: Loading) {
    Column(Modifier.fillMaxSize().background(Color(0xFF0B1020)).padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.Start) {
        Text("Ton année", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium)
        Text("$year", color = Color(0xFFC8F560), fontSize = 72.sp, fontWeight = FontWeight.Black)
        LinearProgressIndicator(
            progress = { loading.done },
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp).height(8.dp),
            color = Color(0xFFC8F560),
            trackColor = Color.White.copy(alpha = 0.15f),
            drawStopIndicator = {}
        )
        Text(loading.doing, Modifier.padding(top = 12.dp), color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
        Column(Modifier.padding(top = 28.dp).height(140.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            loading.found.forEach { Text(it, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/** "Encore environ 3 min", from the pace so far. */
internal fun remaining(done: Float, elapsedMs: Long): String {
    if (done < 0.02f || elapsedMs <= 0) return "Estimation du temps restant"
    val seconds = (elapsedMs / done * (1 - done) / 1000).roundToInt()
    return if (seconds < 60) "Encore moins d'une minute" else "Encore environ ${(seconds + 30) / 60} min"
}

/**
 * The whole screen while the video is filmed: a window of its own, opaque, over the page being filmed (which belongs to the window below:
 * it never shows, and this window never gets in the film). Back cancels.
 */
@Composable
internal fun ExportScreen(video: VideoExport) {
    val done = video.progress ?: return
    val properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)
    Dialog(onDismissRequest = { video.cancel() }, properties = properties) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window?.setBackgroundDrawable(ColorDrawable(0xFF0B1020.toInt()))
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        Column(Modifier.fillMaxSize().background(Color(0xFF0B1020)).padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Ta vidéo ${video.year}", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            Text("${(done * 100).toInt()} %", Modifier.padding(top = 8.dp), color = Color(0xFFC8F560), fontSize = 80.sp, fontWeight = FontWeight.Black)
            LinearProgressIndicator(
                progress = { done },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(8.dp),
                color = Color(0xFFC8F560),
                trackColor = Color.White.copy(alpha = 0.15f),
                drawStopIndicator = {}
            )
            Text(video.slide?.let { "Diapo ${it.first} / ${it.second}" } ?: "Préparation", Modifier.padding(top = 20.dp), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            val elapsed = if (video.startedAt > 0) SystemClock.elapsedRealtime() - video.startedAt else 0
            Text(remaining(done, elapsed), Modifier.padding(top = 6.dp), color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
            Text("Garde Foulée à l'écran", Modifier.padding(top = 32.dp), color = Color.White.copy(alpha = 0.55f), fontSize = 13.sp)
            OutlinedButton(
                onClick = { video.cancel() },
                modifier = Modifier.padding(top = 16.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
            ) { Text("Annuler") }
        }
    }
}

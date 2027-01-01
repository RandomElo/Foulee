package fr.foulee.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.JavascriptInterface
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import fr.foulee.app.domain.YearReview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Writes the image in the cache and hands it to the share sheet of Android. */
internal fun shareImage(context: Context, image: Bitmap, name: String) {
    val uri = cachedImage(context, image, name)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, "Partager"))
}

/** What the page asks of the app: the slide [k] as a PNG to keep, and whether its grid is open. Called off the main thread. */
private class Bridge(private val act: (String, Int, String?) -> Unit, private val grid: (Boolean) -> Unit) {
    @JavascriptInterface
    fun copier(k: Int, png: String?) = act("copier", k, png)

    @JavascriptInterface
    fun enregistrer(k: Int, png: String?) = act("enregistrer", k, png)

    @JavascriptInterface
    fun partager(k: Int, png: String?) = act("partager", k, png)

    @JavascriptInterface
    fun grille(ouverte: Boolean) = grid(ouverte)
}

/** The year in review, full screen: the animated page, and around it what only the app can do. */
@Composable
fun WrappedScreen(state: AppState, snap: Snapshot, onClose: () -> Unit) {
    val all = remember(snap) { snap.activities + snap.stravaOnly }
    val years = remember(snap) { YearReview.years(all) }
    var year by rememberSaveable { mutableIntStateOf(YearReview.defaultYear(years, java.time.LocalDate.now())) }
    var slide by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var grid by remember { mutableStateOf(false) }
    val video = remember { VideoExport(scope) }
    val withStorage = rememberStorage()
    val template = remember { RewindPage.template(context) }
    // The screen stays on while the video is made
    val view = LocalView.current
    val exporting = video.progress != null
    DisposableEffect(exporting) {
        view.keepScreenOn = exporting
        onDispose { view.keepScreenOn = false }
    }

    // Over everything, the page being filmed included
    if (video.progress != null) ExportScreen(video)

    val currentYear by rememberUpdatedState(year)
    var shown by remember { mutableStateOf(false) }
    val web = remember {
        runCatching { RewindPage.webView(context, onSlide = { slide = it }, onLoaded = { shown = true }) }
            .onFailure { android.util.Log.w("Foulee", "WebView indisponible", it) }.getOrNull()
    }
    val picture by rememberUpdatedState { action: String, k: Int, png: String? ->
        val image = RewindPage.slide(k, png)
        val name = "foulee-$currentYear-${k + 1}"
        fun run(done: String?, failure: String, what: (Bitmap) -> Unit) {
            scope.launch {
                val ok = image != null && withContext(Dispatchers.IO) { runCatching { what(image) }.isSuccess }
                (if (ok) done else failure)?.let { toast(context, it) }
            }
        }
        when (action) {
            "copier" -> run("Image copiée", "Copie impossible") { copyImage(context, it, name) }
            "partager" -> run(null, "Partage impossible") { shareImage(context, it, name) }
            else -> withStorage { run("Enregistrée dans la galerie", "Enregistrement impossible") { saveImage(context, it, name) } }
        }
    }
    val lifecycle = (context as? ComponentActivity)?.lifecycle
    DisposableEffect(web) {
        web?.addJavascriptInterface(Bridge({ a, k, png -> web.post { picture(a, k, png) } }, { open -> web.post { grid = open } }), "Foulee")
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) web?.onPause() else if (event == Lifecycle.Event.ON_RESUME) web?.onResume()
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            web?.destroy()
        }
    }

    // Back cancels the video, closes the menu or the grid, then the review
    BackHandler {
        when {
            video.progress != null -> video.cancel()
            web == null -> onClose()
            else -> web.evaluateJavascript("window.rewind ? window.rewind.ferme() : false") { if (it != "true") onClose() }
        }
    }

    // What was read last time is shown at once; the figures are then read again, one reading at a time
    // (a synchronisation brings many in a row), and the page is only loaded again when they differ
    var loading by remember { mutableStateOf(Loading()) }
    var loaded by remember { mutableStateOf<Pair<Int, String>?>(null) }
    val latest by rememberUpdatedState(snap)
    LaunchedEffect(year) {
        val cache = RewindCache(context)
        loading = Loading()
        shown = false
        withContext(Dispatchers.IO) { cache.read(year) }?.let { loaded = year to it }
        snapshotFlow { latest }.conflate().collect { s ->
            val json = withContext(Dispatchers.IO) {
                rewindContent(context, state, s, s.activities + s.stravaOnly, year) { loading = it }?.also { cache.write(year, it) }
            }
            val current = loaded?.takeIf { it.first == year }?.second
            if (json != null && (current == null || !sameStory(current, json))) loaded = year to json
        }
    }
    val data = loaded?.takeIf { it.first == year }?.second

    fun page(start: Int) = RewindPage.fill(template, JSONObject(checkNotNull(data)).put("depart", start).toString())
    LaunchedEffect(data) {
        if (data != null && web != null) {
            grid = false
            RewindPage.load(web, page(slide))
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Fermer", tint = Color.White) }
            Row(Modifier.weight(1f).padding(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (years.size > 1) {
                    years.take(4).forEach { y ->
                        Chip("$y", y == year) {
                            if (y != year) {
                                year = y
                                slide = 0
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                year !in years -> Text("Pas encore assez d'activités pour un bilan.", color = Color.White)
                web == null -> Text("Le bilan a besoin d'Android System WebView : active-le ou mets-le à jour.", Modifier.padding(24.dp), color = Color.White)
                else -> {
                    if (data != null) AndroidView(factory = { web }, Modifier.fillMaxSize())
                    if (data == null || !shown) RewindLoader(year, loading)
                }
            }
        }
        val activity = context as? Activity
        if (data != null && web != null && activity != null && (grid || video.progress != null || video.year == year && (video.result != null || video.failed))) {
            VideoBar(video, year) {
                withStorage {
                    // The same page as on screen, so the same figures
                    val html = page(0)
                    video.start(year) { progress -> exportFilm(activity, "foulee-rewind-$year", html, { n, of -> video.slide = n to of }, progress) }
                }
            }
        }
    }
}

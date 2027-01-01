package fr.foulee.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import fr.foulee.app.domain.YearReview
import fr.foulee.app.sync.Avatars
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SLIDE_MS = 7000f

/** Writes the image in the cache and hands it to the share sheet of Android. */
internal fun shareImage(context: Context, image: Bitmap, name: String) {
    val uri = cachedImage(context, image, name)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, "Partager"))
}

/** The year in review, full screen, as a story: tap right for the next slide, left for the one before, hold to pause. */
@Composable
fun WrappedScreen(state: AppState, snap: Snapshot, onClose: () -> Unit) {
    val all = remember(snap) { snap.activities + snap.stravaOnly }
    val years = remember(snap) { YearReview.years(all) }
    var year by rememberSaveable { mutableIntStateOf(YearReview.defaultYear(years, java.time.LocalDate.now())) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var gallery by rememberSaveable { mutableStateOf(false) }
    val video = remember { VideoExport(context.applicationContext, scope) }
    // The screen stays on while the video is made, grid open or not
    val view = LocalView.current
    val exporting = video.progress != null
    DisposableEffect(exporting) {
        view.keepScreenOn = exporting
        onDispose { view.keepScreenOn = false }
    }

    Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        if (year !in years) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Pas encore assez d'activités pour un bilan.", color = Color.White)
                Button(onClick = onClose, Modifier.padding(top = 16.dp)) { Text("Retour") }
            }
            return@Box
        }
        // The figures (with the best efforts, read from the curves) and the shapes of the runs, computed off the main thread
        val loaded by produceState<Triple<YearReview?, List<List<Pair<Double, Double>>>, List<Pair<Double, Double>>?>?>(null, snap, year) {
            // A synchronisation brings new figures: the old ones stay up meanwhile, and the grid keeps its place
            if (value?.first?.year != year) value = null
            value = withContext(Dispatchers.IO) {
                val review = YearReview.of(all, year, curves = state::storedSamples, weightKg = state.weightKg)
                val shapes = snap.activities.filter { it.isRun && it.startLocal.startsWith("$year") }.sortedBy { it.startLocal }.mapNotNull { state.storedTrack(it.id)?.takeIf { t -> t.size > 1 } }
                Triple(review, shapes, review?.extras?.kudos?.let { state.storedTrack(it.top.id) })
            }
        }
        val review = loaded?.first
        val shapes = loaded?.second
        val topTrack = loaded?.third
        if (review == null || shapes == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            return@Box
        }
        val slides = remember(review, shapes) { WrappedArt.slides(review, shapes.size) }
        // Pictures of the three fans, from the cache of the app; the slide shows initials until they are there
        val avatars by produceState(emptyMap<String, Bitmap>(), review) {
            value = withContext(Dispatchers.IO) {
                val folder = File(context.cacheDir, "avatars")
                (review.extras.kudos?.fans.orEmpty() + review.extras.partners).mapNotNull { it.photo }.mapNotNull { url -> Avatars.load(folder, url)?.let { url to it } }.toMap()
            }
        }
        var index by rememberSaveable(year) { mutableIntStateOf(0) }
        val at = index.coerceIn(0, slides.lastIndex)
        var progress by remember { mutableFloatStateOf(0f) }
        var held by remember { mutableStateOf(false) }
        // Kept as long as the figures do not change: the grid and the video draw the same pictures as the story
        val render = remember(review, shapes, avatars) { { slide: WrappedArt.Slide -> WrappedArt.render(review, slide, state.firstName, shapes, avatars, topTrack) } }
        if (gallery) {
            WrappedGallery(year, slides, at, render, video, onPick = {
                index = it
                held = false
                gallery = false
            }, onBack = { gallery = false })
            return@Box
        }
        val image by produceState<Pair<Int, Bitmap>?>(null, review, at, shapes, avatars) {
            value = null
            value = at to withContext(Dispatchers.Default) { render(slides[at]) }
        }
        LaunchedEffect(at, year) {
            progress = 0f
            var last = withFrameMillis { it }
            while (progress < 1f) {
                val now = withFrameMillis { it }
                if (!held) progress += (now - last) / SLIDE_MS
                last = now
            }
            // The last slide stays
            if (at < slides.lastIndex) index = at + 1
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                slides.indices.forEach { i ->
                    Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.28f))) {
                        Box(Modifier.fillMaxWidth(if (i < at) 1f else if (i == at) progress.coerceIn(0f, 1f) else 0f).height(4.dp).background(Color.White))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Fermer", tint = Color.White) }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    if (years.size > 1) {
                        years.take(4).forEach { y -> Chip("$y", y == year) { year = y } }
                    }
                }
                IconButton(onClick = { gallery = true }) { Icon(Icons.Filled.GridView, "Toutes les diapos", tint = Color.White) }
            }
            Box(
                Modifier.weight(1f).fillMaxWidth().pointerInput(year, slides.size) {
                    detectTapGestures(
                        onPress = {
                            val from = System.currentTimeMillis()
                            held = true
                            tryAwaitRelease()
                            held = false
                            // A long hold only pauses
                            if (System.currentTimeMillis() - from < 300) {
                                index = if (it.x < size.width / 3f) (index - 1).coerceAtLeast(0) else (index + 1).coerceAtMost(slides.lastIndex)
                            }
                        }
                    )
                },
                contentAlignment = Alignment.Center
            ) {
                image?.let { (_, bitmap) -> Image(bitmap.asImageBitmap(), "Diapo ${at + 1} sur ${slides.size}", Modifier.fillMaxSize().padding(8.dp), contentScale = ContentScale.Fit) }
            }
            Button(
                onClick = {
                    val current = image ?: return@Button
                    // Paused while the share sheet is up; the next touch starts again
                    held = true
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { shareImage(context, current.second, "foulee-$year-${current.first + 1}") } }
                            .onFailure { android.widget.Toast.makeText(context, "Partage impossible", android.widget.Toast.LENGTH_SHORT).show() }
                    }
                },
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
            ) {
                Icon(Icons.Filled.Share, null, Modifier.padding(end = 8.dp))
                Text("Partager cette image")
            }
        }
    }
}

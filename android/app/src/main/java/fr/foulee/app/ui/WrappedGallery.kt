package fr.foulee.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The export of the video, kept by the review: it goes on while the grid is closed, and stops with the review. */
internal class VideoExport(private val context: Context, private val scope: CoroutineScope) {
    var year by mutableStateOf(0)
        private set
    var progress by mutableStateOf<Float?>(null)
        private set
    var result by mutableStateOf<Uri?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    private var job: Job? = null

    fun start(year: Int, count: Int, slide: (Int) -> Bitmap) {
        if (job?.isCompleted == false) return
        this.year = year
        result = null
        failed = false
        progress = 0f
        job = scope.launch {
            try {
                result = withContext(Dispatchers.Default) { exportVideo(context, "foulee-rewind-$year", count, slide) { progress = it } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Foulee", "Vidéo du bilan", e)
                failed = true
            } finally {
                progress = null
            }
        }
    }

    fun cancel() = job?.cancel()
}

/** Runs the action after the storage permission, which only Android before 10 needs to write in the gallery. */
@Composable
private fun rememberStorage(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<() -> Unit>(1) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pending[0]?.invoke() else toast(context, "Autorisation refusée")
    }
    return { action ->
        if (Build.VERSION.SDK_INT >= 29 || context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pending[0] = action
            ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

/** All the slides of the year at once, to copy or save them one by one, or all of them as a video. */
@Composable
internal fun WrappedGallery(
    year: Int,
    slides: List<WrappedArt.Slide>,
    current: Int,
    render: (WrappedArt.Slide) -> Bitmap,
    video: VideoExport,
    onPick: (Int) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val withStorage = rememberStorage()
    val thumbnails = remember(render) { mutableStateMapOf<WrappedArt.Slide, Bitmap>() }
    BackHandler(onBack = onBack)

    fun act(slide: WrappedArt.Slide, number: Int, done: String, failure: String, action: (Bitmap, String) -> Unit) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { action(render(slide), "foulee-$year-$number") }.isSuccess }
            toast(context, if (ok) done else failure)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour au bilan", tint = Color.White) }
            Text("Diapos $year", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = rememberLazyGridState((current - 1).coerceAtLeast(0)),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            itemsIndexed(slides, key = { _, s -> s.name }) { i, slide ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val thumbnail by produceState(thumbnails[slide], render, slide) {
                        if (value == null) {
                            value = withContext(Dispatchers.Default) { Bitmap.createScaledBitmap(render(slide), 360, 640, true) }.also { thumbnails[slide] = it }
                        }
                    }
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(9f / 16f).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f))
                            .clickable { onPick(i) }
                    ) {
                        thumbnail?.let { Image(it.asImageBitmap(), "Voir la diapo ${WrappedArt.label(slide)}", Modifier.fillMaxSize()) }
                    }
                    Text(WrappedArt.label(slide), Modifier.padding(vertical = 6.dp), color = Color.White, fontSize = 14.sp, maxLines = 1)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CellButton("Copier", Modifier.weight(1f)) {
                            act(slide, i + 1, "Image copiée", "Copie impossible") { bitmap, name -> copyImage(context, bitmap, name) }
                        }
                        CellButton("Enregistrer", Modifier.weight(1.3f)) {
                            withStorage { act(slide, i + 1, "Enregistrée dans la galerie", "Enregistrement impossible") { bitmap, name -> saveImage(context, bitmap, name) } }
                        }
                    }
                }
            }
        }
        VideoBar(video, year) { withStorage { video.start(year, slides.size) { render(slides[it]) } } }
    }
}

@Composable
private fun CellButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 40.dp),
        contentPadding = PaddingValues(horizontal = 4.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
    ) {
        Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false)
    }
}

/** At the bottom of the grid: make the video, follow it, then share it. */
@Composable
private fun VideoBar(video: VideoExport, year: Int, onStart: () -> Unit) {
    val context = LocalContext.current
    val white = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val progress = video.progress
        val result = video.result?.takeIf { video.year == year }
        if (progress != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Vidéo ${video.year} : ${(progress * 100).roundToInt()} %", color = Color.White, fontSize = 14.sp)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(6.dp),
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.25f),
                        drawStopIndicator = {}
                    )
                }
                OutlinedButton(
                    onClick = { video.cancel() },
                    modifier = Modifier.padding(start = 12.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                ) { Text("Annuler") }
            }
        } else if (result != null) {
            Text("Vidéo enregistrée dans la galerie", color = Color.White, fontSize = 14.sp)
            Button(onClick = { runCatching { shareVideo(context, result) }.onFailure { toast(context, "Partage impossible") } }, Modifier.fillMaxWidth().padding(top = 6.dp), colors = white) {
                Text("Partager la vidéo")
            }
        } else {
            if (video.failed && video.year == year) Text("La vidéo n'a pas pu être créée", Modifier.padding(bottom = 6.dp), color = Color(0xFFFF9B9B), fontSize = 14.sp)
            Button(onClick = onStart, Modifier.fillMaxWidth(), colors = white) { Text("Enregistrer la vidéo") }
        }
    }
}

package fr.foulee.app.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The film of the animated review, filmed picture by picture: the page is asked for the instant t, the rendering is waited for, the picture is read.
 * A slow phone loses no picture. To be called on the main thread.
 *
 * The page is filmed by WebViews of its own, rendered by the graphics chip. With [gl], each is alone on a screen that only exists
 * in memory, whose frames go straight to the encoder: a frame composed after the page is settled holds it whole.
 * Without, when the phone refuses that way, they are on top of the screen of the app and read by PixelCopy of that window.
 * The user does not see them: an opaque window of progress covers them (status bar and notifications are other windows too, none gets in the film).
 * Drawing a hidden WebView by software took three times as long on the S20 FE.
 *
 * A picture is mostly waited for: the page renders it, then the screen has to draw it twice more before every part of it is there
 * (read sooner, one picture in a few thousand misses a background or a title). So several copies of the page, the cameras, one over the other,
 * take the pictures in turn: while one is read, the others get theirs ready, each with the same wait as a single page would have.
 * Letting a page run by itself and telling the pictures apart by a mark drawn beside the slide was tried and is wrong: the mark of
 * a picture may be drawn over parts of the one before.
 */
internal class RewindCapture(private val activity: Activity, private val html: String, cameras: Int = CAMERAS, private val gl: FilmGl? = null) : AutoCloseable {
    private val webs = ArrayList<WebView>()
    private val screens = ArrayList<VirtualDisplay>()
    private val windows = ArrayList<Presentation>()

    /** What each picture waited for, in milliseconds: the reading for its camera, the camera for its page and its frame. */
    private val readyWaits = ArrayList<Long>()
    private val pageTimes = ArrayList<Long>()
    private val frameTimes = ArrayList<Long>()
    private val drawnWaits = ArrayList<Long>()
    private val readWaits = ArrayList<Long>()
    private var formerMode: Int? = null

    /** What a camera still answers once closed is let go: a destroyed WebView refuses to be asked anything. */
    private var closed = false

    /** For each camera, completed once the picture last asked is ready to be read, or its frame kept by [gl]; false if empty. */
    private val ready = MutableList(cameras) { CompletableDeferred<Boolean>() }

    val cameras get() = ready.size

    /** Loads the page in every camera and returns the length of the film in milliseconds. */
    @SuppressLint("ClickableViewAccessibility")
    suspend fun open(): Long {
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        // Below the status bar: the window of progress does not reach behind it, the page would show through that strip
        val top = content.rootWindowInsets?.let { WindowInsetsCompat.toWindowInsetsCompat(it).getInsets(WindowInsetsCompat.Type.statusBars()).top } ?: 0
        // A smaller window shows it reduced; the picture read is still 1080 × 1920
        val scale = minOf(1f, content.width.toFloat() / RewindPage.WIDTH, (content.height - top).toFloat() / RewindPage.HEIGHT)
        val loaded = List(cameras) { CompletableDeferred<Unit>() }
        for (camera in 0 until cameras) {
            val done = { loaded[camera].complete(Unit).let {} }
            if (gl != null) {
                offScreen(camera, gl, done)
                continue
            }
            val view = camera(activity, done)
            content.addView(view, ViewGroup.LayoutParams(RewindPage.WIDTH, RewindPage.HEIGHT))
            view.elevation = 100f
            view.translationY = top.toFloat()
            view.pivotX = 0f
            view.pivotY = 0f
            view.scaleX = scale
            view.scaleY = scale
        }
        fastScreen()
        for (view in webs) RewindPage.load(view, html)
        withTimeout(LOAD_MS) { loaded.forEach { it.await() } }
        return checkNotNull(evaluate("window.rewind.duree()").toDoubleOrNull()) { "Page du bilan en erreur" }.toLong()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun camera(context: Context, onLoaded: () -> Unit): WebView {
        val view = RewindPage.webView(context, onLoaded = onLoaded)
        webs += view
        // A touch would change the slide in the middle of the film
        view.setOnTouchListener { _, _ -> true }
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        return view
    }

    /** A camera alone on its own screen, of the size of the film and the density of the phone, drawn in a texture of [gl]. */
    private suspend fun offScreen(camera: Int, gl: FilmGl, onLoaded: () -> Unit) {
        val surface = gl.input(RewindPage.WIDTH, RewindPage.HEIGHT)
        val density = activity.resources.displayMetrics.densityDpi
        val screen = activity.getSystemService(DisplayManager::class.java).createVirtualDisplay("film$camera", RewindPage.WIDTH, RewindPage.HEIGHT, density, surface, 0)
        screens += checkNotNull(screen) { "Écran virtuel refusé" }
        val window = Presentation(activity, screen.display, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        checkNotNull(window.window).addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        windows += window
        if (camera == 0) calibrate(window, gl)
        window.setContentView(camera(window.context, onLoaded), FILL)
        window.show()
    }

    /** Shows the chart of colours on the screen of the first camera: [gl] learns what that screen does to them. */
    private suspend fun calibrate(window: Presentation, gl: FilmGl) {
        val chart = ColourChart(window.context)
        window.setContentView(chart, FILL)
        window.show()
        val shown = CompletableDeferred<Boolean>()
        withTimeout(LOAD_MS) {
            suspendCancellableCoroutine { next -> chart.post { drawn(chart, SETTLE_FRAMES) { if (next.isActive) next.resume(Unit) } } }
            gl.keep(0, System.nanoTime(), shown)
            chart.invalidate()
            check(shown.await()) { "Mire vide" }
        }
        gl.calibrate(0, RewindPage.HEIGHT)
    }

    /** The instant each slide starts at, in milliseconds. */
    suspend fun starts(): List<Double> = evaluate("DEBUTS.join(',')").trim('"').split(',').mapNotNull { it.toDoubleOrNull() }

    /** Asks the [camera] for the instant [ms], without waiting: [read] does. */
    fun ask(camera: Int, ms: Double) {
        val view = webs[camera]
        val done = CompletableDeferred<Boolean>()
        ready[camera] = done
        val asked = SystemClock.elapsedRealtime()
        view.evaluateJavascript("window.rewind.va($ms)") {
            if (closed) return@evaluateJavascript
            view.postVisualStateCallback(
                0,
                object : WebView.VisualStateCallback() {
                    // The page can be drawn as asked; every part of it is there two frames of the window later
                    override fun onComplete(requestId: Long) {
                        if (closed) return
                        val from = SystemClock.elapsedRealtime()
                        fun settled() {
                            if (closed) return
                            // Frames of a quick screen are too short a wait
                            if (SystemClock.elapsedRealtime() - from < SETTLE_MS) return drawn(view, 1, ::settled)
                            // Asked again meanwhile
                            if (ready[camera] !== done) return
                            val settled = SystemClock.elapsedRealtime()
                            pageTimes += settled - asked
                            if (gl == null) {
                                done.complete(true)
                                return
                            }
                            // One more drawing: the first frame composed from now on holds the whole page
                            done.invokeOnCompletion { view.post { frameTimes += SystemClock.elapsedRealtime() - settled } }
                            gl.keep(camera, System.nanoTime(), done)
                            view.invalidate()
                        }
                        drawn(view, SETTLE_FRAMES, ::settled)
                    }
                }
            )
        }
    }

    /** Runs [then] once the window was drawn [times] more. */
    private fun drawn(view: View, times: Int, then: () -> Unit) {
        if (times == 0) return then()
        if (Build.VERSION.SDK_INT >= 29) {
            view.viewTreeObserver.registerFrameCommitCallback { drawn(view, times - 1, then) }
            view.invalidate()
        } else {
            view.postOnAnimation { drawn(view, times - 1, then) }
        }
    }

    /**
     * Writes in [target] the picture the [camera] was last asked, of the instant [ms]. [then] runs once that picture is on
     * screen, before its reading: the place to [ask] the camera its next one, what is on screen not changing before the next
     * drawing of the window. An empty picture is never written in the film: the picture is asked again, and [then] runs once more.
     */
    suspend fun read(camera: Int, ms: Double, target: Bitmap, then: () -> Unit) = take(camera, ms) { view ->
        var from = SystemClock.elapsedRealtime()
        // This camera over the others, and the window drawn that way
        for (other in webs) other.translationZ = if (other === view) 1f else 0f
        suspendCancellableCoroutine { next -> drawn(view, 1) { if (next.isActive) next.resume(Unit) } }
        drawnWaits += SystemClock.elapsedRealtime() - from
        then()
        from = SystemClock.elapsedRealtime()
        val copied = copy(view, target)
        readWaits += SystemClock.elapsedRealtime() - from
        copied && !isBlank(target)
    }

    /**
     * Sends to the encoder of [gl] the picture the [camera] was last asked, of the instant [ms], written at [time] nanoseconds.
     * [then] runs once it is gone: the place to [ask] the camera its next one.
     */
    suspend fun film(camera: Int, ms: Double, time: Long, then: () -> Unit) {
        val graphics = checkNotNull(gl)
        take(camera, ms) {
            val from = SystemClock.elapsedRealtime()
            graphics.draw(camera, time)
            readWaits += SystemClock.elapsedRealtime() - from
            true
        }
        then()
    }

    /** Runs [picture] on the [camera] once its page is ready, again while it gives nothing. */
    private suspend fun take(camera: Int, ms: Double, picture: suspend (WebView) -> Boolean) {
        val view = webs[camera]
        repeat(RETRIES) { attempt ->
            // In the background nothing is rendered: wait rather than film black pictures
            var waited = false
            while (!resumed()) {
                waited = true
                delay(RETRY_MS)
            }
            if (attempt > 0 || waited) ask(camera, ms)
            val asked = ready[camera]
            val taken = withTimeoutOrNull(RENDER_MS) {
                val from = SystemClock.elapsedRealtime()
                val rendered = asked.await()
                readyWaits += SystemClock.elapsedRealtime() - from
                rendered && picture(view)
            }
            if (taken == true) return
            delay(RETRY_MS)
        }
        error("Image vide ou rendu trop long")
    }

    /** Where the time of a picture goes, for the log: half of them waited less than this. */
    fun report() {
        fun median(waits: List<Long>) = waits.sorted().getOrElse(waits.size / 2) { 0 }
        val reading = if (gl == null) "attente du dessin ${median(drawnWaits)} ms, PixelCopy ${median(readWaits)} ms" else "trame après ${median(frameTimes)} ms, envoi à l'encodeur ${median(readWaits)} ms"
        Log.i("Foulee", "Film : médianes par image, page prête après ${median(pageTimes)} ms, attendue ${median(readyWaits)} ms, $reading")
    }

    private fun resumed() = (activity as? ComponentActivity)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) != false

    private suspend fun evaluate(code: String): String = suspendCancellableCoroutine { next ->
        webs.first().evaluateJavascript(code) { if (next.isActive) next.resume(it) }
    }

    private suspend fun copy(view: View, target: Bitmap): Boolean = suspendCancellableCoroutine { next ->
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val area = Rect(at[0], at[1], at[0] + (view.width * view.scaleX).toInt(), at[1] + (view.height * view.scaleY).toInt())
        PixelCopy.request(activity.window, area, target, { if (next.isActive) next.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
    }

    /** The quickest mode of the screen at its present size: every step waits for a frame of the screen, the shorter the better. */
    private fun fastScreen() {
        val display = activity.window.decorView.display ?: return
        val now = display.mode
        val quickest = display.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }.maxByOrNull { it.refreshRate } ?: return
        if (quickest.refreshRate <= now.refreshRate) return
        formerMode = activity.window.attributes.preferredDisplayModeId
        activity.window.attributes = activity.window.attributes.apply { preferredDisplayModeId = quickest.modeId }
    }

    override fun close() {
        closed = true
        formerMode?.let { mode -> activity.window.attributes = activity.window.attributes.apply { preferredDisplayModeId = mode } }
        formerMode = null
        windows.forEach { it.dismiss() }
        windows.clear()
        for (view in webs) {
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
        webs.clear()
        screens.forEach { it.release() }
        screens.clear()
    }

    companion object {
        private val FILL = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        private const val LOAD_MS = 20_000L
        private const val RENDER_MS = 5_000L
        private const val RETRY_MS = 300L
        private const val RETRIES = 5
        private const val SETTLE_FRAMES = 2
        private const val SETTLE_MS = 30L

        /** Pages filming in turn: each one more takes its share of memory, and the reading sets the pace beyond. */
        const val CAMERAS = 3

        /** Without reading of the pixels, the waiting sets the pace: more cameras share it. */
        const val CAMERAS_GL = 5

        /** A slide always holds a gradient and text: one colour everywhere means nothing was rendered. */
        fun isBlank(picture: Bitmap): Boolean {
            val colour = picture.getPixel(0, 0)
            for (x in 1..24) {
                for (y in 1..42) {
                    if (picture.getPixel(x * (picture.width - 1) / 25, y * (picture.height - 1) / 43) != colour) return false
                }
            }
            return true
        }
    }
}

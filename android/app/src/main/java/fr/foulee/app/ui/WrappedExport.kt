package fr.foulee.app.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.concurrent.thread
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* What leaves the year in review: a picture to the clipboard or the gallery, and the whole review as a video. */

private const val FOLDER = "Foulée"

/** The image written in the cache, readable by another app through the FileProvider. */
internal fun cachedImage(context: Context, image: Bitmap, name: String): Uri {
    val folder = File(context.cacheDir, "partage").apply { mkdirs() }
    val file = File(folder, "$name.png")
    file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return FileProvider.getUriForFile(context, "${context.packageName}.partage", file)
}

/** Puts the picture in the clipboard: the app that pastes it gets the right to read it. */
internal fun copyImage(context: Context, image: Bitmap, name: String) {
    val uri = cachedImage(context, image, name)
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newUri(context.contentResolver, name, uri))
}

/** Saves the picture in Pictures/Foulée. */
internal fun saveImage(context: Context, image: Bitmap, name: String): Uri = addToGallery(context, "$name.png", "image/png", video = false) {
    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
}

/** A new entry of the gallery, filled by [write]. Nothing is left behind when the writing fails. */
private fun addToGallery(context: Context, name: String, mime: String, video: Boolean, write: (OutputStream) -> Unit): Uri {
    val resolver = context.contentResolver
    val directory = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$directory/$FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        } else {
            // Before Android 10: the path is given, and the storage permission asked before
            @Suppress("DEPRECATION")
            val folder = File(Environment.getExternalStoragePublicDirectory(directory), FOLDER).apply { mkdirs() }

            @Suppress("DEPRECATION")
            put(MediaStore.MediaColumns.DATA, File(folder, name).absolutePath)
        }
    }
    val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val uri = checkNotNull(resolver.insert(collection, values))
    var done = false
    try {
        checkNotNull(resolver.openOutputStream(uri)).use(write)
        if (Build.VERSION.SDK_INT >= 29) resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        done = true
    } finally {
        if (!done) resolver.delete(uri, null, null)
    }
    return uri
}

internal fun shareVideo(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, "Partager"))
}

/** Timing of the video. */
internal object VideoPlan {
    const val FPS = 30

    /** Pictures of a film of [ms] milliseconds. */
    fun frames(ms: Long) = ((ms * FPS + 999) / 1000).toInt()
}

/** A picture in YUV 4:2:0, limited range BT.601: one plane of light, two of colour at half the size. */
internal class Yuv(val width: Int, val height: Int) {
    val y = ByteArray(width * height)
    val u = ByteArray(width * height / 4)
    val v = ByteArray(width * height / 4)

    /** The lines from [from] to [until] (both even) of [bitmap]: several threads can share a picture. */
    fun read(bitmap: Bitmap, from: Int = 0, until: Int = height) {
        val rows = IntArray(width * LINES)
        for (top in from until until step LINES) {
            val lines = minOf(LINES, until - top)
            bitmap.getPixels(rows, 0, width, 0, top, width, lines)
            for (line in 0 until lines step 2) convert(rows, top + line, line * width)
        }
    }

    /** Two lines of ARGB pixels, found at [offset] in [rows], written at the line [top]. */
    fun convert(rows: IntArray, top: Int, offset: Int = 0) {
        for (x in 0 until width step 2) {
            var red = 0
            var green = 0
            var blue = 0
            for (k in 0..3) {
                val line = k / 2
                val column = x + k % 2
                val p = rows[offset + line * width + column]
                val r = p shr 16 and 255
                val g = p shr 8 and 255
                val b = p and 255
                y[(top + line) * width + column] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
                red += r
                green += g
                blue += b
            }
            red /= 4
            green /= 4
            blue /= 4
            val at = (top / 2) * (width / 2) + x / 2
            u[at] = (((-38 * red - 74 * green + 112 * blue + 128) shr 8) + 128).toByte()
            v[at] = (((112 * red - 94 * green - 18 * blue + 128) shr 8) + 128).toByte()
        }
    }

    private companion object {
        /** Lines read from a bitmap in one go. */
        const val LINES = 16
    }
}

private fun copyPlane(data: ByteArray, width: Int, height: Int, plane: Image.Plane) {
    val buffer = plane.buffer
    val stride = plane.rowStride
    val step = plane.pixelStride
    // With colours interleaved ([step] of 2), a line also holds the other colour: read, changed and written back in one go
    val row = ByteArray((width - 1) * step + 1)
    for (line in 0 until height) {
        buffer.position(line * stride)
        if (step == 1) {
            buffer.put(data, line * width, width)
        } else {
            buffer.get(row)
            for (x in 0 until width) row[x * step] = data[line * width + x]
            buffer.position(line * stride)
            buffer.put(row)
        }
    }
}

/** H.264 in an MP4 file, fed picture by picture: the time of each one is exact, whatever the speed of the phone. */
private class Mp4Writer(file: File, private val width: Int, private val height: Int, keyEvery: Int, onSurface: Boolean = false) : AutoCloseable {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private var muxer: MediaMuxer? = null
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var ended = false

    /** Where the pictures are drawn when they are not given to [write]; the encoded ones then leave on a thread of their own. */
    var surface: Surface? = null
        private set
    private var drainer: Thread? = null

    @Volatile private var stopped = false

    @Volatile private var failure: Throwable? = null

    init {
        var ready = false
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, if (onSurface) CodecCapabilities.COLOR_FormatSurface else CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, width * height * 3)
                setInteger(MediaFormat.KEY_FRAME_RATE, VideoPlan.FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, keyEvery)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                // Without it the encoder keeps the pace of a camera of 30 pictures a second, and the drawings wait for it
                if (onSurface) setInteger(MediaFormat.KEY_OPERATING_RATE, OPERATING_RATE)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            if (onSurface) surface = codec.createInputSurface()
            codec.start()
            muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (onSurface) {
                drainer = thread(name = "film-encodeur") {
                    // A drawing waits for room in the encoder: its output is emptied beside
                    runCatching { while (!ended && !stopped) drain(10_000) }.onFailure { failure = it }
                }
            }
            ready = true
        } finally {
            if (!ready) {
                surface?.release()
                codec.release()
            }
        }
    }

    private fun time(frame: Int) = frame * 1_000_000L / VideoPlan.FPS

    private fun freeInput(): Int {
        val from = System.currentTimeMillis()
        while (true) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) return index
            drain()
            check(System.currentTimeMillis() - from < 10_000) { "Encodeur bloqué" }
        }
    }

    fun write(picture: Yuv, frame: Int) {
        val index = freeInput()
        val capacity = checkNotNull(codec.getInputBuffer(index)).capacity()
        val image = checkNotNull(codec.getInputImage(index))
        copyPlane(picture.y, width, height, image.planes[0])
        copyPlane(picture.u, width / 2, height / 2, image.planes[1])
        copyPlane(picture.v, width / 2, height / 2, image.planes[2])
        val size = minOf(capacity, image.planes[0].rowStride * height * 3 / 2)
        codec.queueInputBuffer(index, 0, size, time(frame), 0)
        drain()
    }

    /** Ends the stream and waits for the last pictures. */
    fun finish(frames: Int) {
        codec.queueInputBuffer(freeInput(), 0, 0, time(frames), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        val from = System.currentTimeMillis()
        while (!ended) {
            drain(10_000)
            check(System.currentTimeMillis() - from < 30_000) { "Encodeur bloqué" }
        }
        checkNotNull(muxer).stop()
    }

    /** Same as [finish] for the pictures drawn on [surface]. To be called off the main thread. */
    fun finishSurface() {
        codec.signalEndOfInputStream()
        checkNotNull(drainer).join(30_000)
        failure?.let { throw IllegalStateException("Encodeur en erreur", it) }
        check(ended) { "Encodeur bloqué" }
        checkNotNull(muxer).stop()
    }

    private fun drain(wait: Long = 0) {
        val out = checkNotNull(muxer)
        while (!ended) {
            val index = codec.dequeueOutputBuffer(info, wait)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = out.addTrack(codec.outputFormat)
                out.start()
            } else if (index >= 0) {
                // The codec configuration is already in the format of the track
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) out.writeSampleData(track, checkNotNull(codec.getOutputBuffer(index)), info)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
                codec.releaseOutputBuffer(index, false)
            } else {
                return
            }
        }
    }

    override fun close() {
        stopped = true
        drainer?.join(1_000)
        runCatching { codec.stop() }
        surface?.release()
        codec.release()
        // Throws on a file left unfinished, which is deleted anyway
        runCatching { muxer?.release() }
    }
}

/**
 * An MP4 in Movies/Foulée, written by [write] at the size it is given. Cancellable, no partial file is left.
 * Full size first, 720p if the encoder of the phone refuses it.
 */
private suspend fun movie(context: Context, name: String, write: suspend (File, Int, Int) -> Unit): Uri {
    val folder = File(context.cacheDir, "video")
    // What a killed export may have left
    folder.listFiles()?.forEach { it.delete() }
    folder.mkdirs()
    val file = File(folder, "$name.mp4")
    try {
        try {
            write(file, RewindPage.WIDTH, RewindPage.HEIGHT)
        } catch (e: IllegalArgumentException) {
            write(file, 720, 1280)
        } catch (e: MediaCodec.CodecException) {
            write(file, 720, 1280)
        }
        coroutineContext.ensureActive()
        return withContext(Dispatchers.IO) {
            addToGallery(context, "$name.mp4", "video/mp4", video = true) { out -> file.inputStream().use { it.copyTo(out) } }
        }
    } finally {
        file.delete()
    }
}

/** The video already made of a page: asked again, it is given at once. */
private class VideoMemory(private val context: Context, private val name: String, html: String) {
    private val kept = context.getSharedPreferences("video_bilan", Context.MODE_PRIVATE)

    // An update of the app may film the same page otherwise
    private val print = MessageDigest.getInstance("SHA-256")
        .digest("${context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime}\n$html".toByteArray())
        .joinToString("") { "%02x".format(it) }

    /** Null when the page changed, or the file is gone from the gallery. */
    fun find(): Uri? {
        if (kept.getString("$name.empreinte", null) != print) return null
        val uri = Uri.parse(kept.getString("$name.uri", null) ?: return null)
        val columns = if (Build.VERSION.SDK_INT >= 30) arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.IS_TRASHED) else arrayOf(MediaStore.MediaColumns.SIZE)
        val there = runCatching {
            context.contentResolver.query(uri, columns, null, null, null)?.use { it.moveToFirst() && it.getLong(0) > 0 && (it.columnCount == 1 || it.getInt(1) == 0) }
        }.getOrNull()
        return uri.takeIf { there == true }
    }

    fun keep(uri: Uri) = kept.edit().putString("$name.empreinte", print).putString("$name.uri", uri.toString()).apply()
}

/**
 * The animated review as a video: every picture is asked to the page at its exact instant. To be called on the main thread:
 * the page renders there, the encoding goes on beside it. The frames go straight from the graphics chip to the encoder;
 * a phone that refuses that has its pixels read and converted.
 */
internal suspend fun exportFilm(activity: Activity, name: String, html: String, slide: (Int, Int) -> Unit, progress: (Float) -> Unit): Uri {
    val memory = VideoMemory(activity.applicationContext, name, html)
    memory.find()?.let { return it }
    val uri = try {
        drawnFilm(activity, name, html, slide, progress)
    } catch (e: TimeoutCancellationException) {
        Log.w("Foulee", "Film : voie directe abandonnée", e)
        readFilm(activity, name, html, slide, progress)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("Foulee", "Film : voie directe abandonnée", e)
        readFilm(activity, name, html, slide, progress)
    }
    memory.keep(uri)
    return uri
}

private fun instant(frame: Int) = frame * 1000.0 / VideoPlan.FPS

private fun logFilm(capture: RewindCapture, total: Int, started: Long, waited: Long) {
    val spent = SystemClock.elapsedRealtime() - started
    Log.i("Foulee", "Film : $total images lues en ${spent / 1000} s, ${spent * 10 / total / 10.0} ms par image dont ${waited * 10 / total / 10.0} ms d'attente de l'encodeur, ${capture.cameras} caméras")
    capture.report()
}

/** The film with the frames of the cameras drawn on the input of the encoder. */
private suspend fun drawnFilm(activity: Activity, name: String, html: String, slide: (Int, Int) -> Unit, progress: (Float) -> Unit): Uri = movie(activity.applicationContext, name) { file, width, height ->
    Mp4Writer(file, width, height, FILM_KEY_SECONDS, onSurface = true).use { writer ->
        FilmGl(checkNotNull(writer.surface), width, height).use { gl ->
            RewindCapture(activity, html, RewindCapture.CAMERAS_GL, gl).use { capture ->
                val total = VideoPlan.frames(capture.open())
                val starts = capture.starts()
                val cameras = capture.cameras
                val started = SystemClock.elapsedRealtime()
                for (frame in 0 until minOf(cameras, total)) capture.ask(frame, instant(frame))
                for (frame in 0 until total) {
                    val camera = frame % cameras
                    capture.film(camera, instant(frame), frame * 1_000_000_000L / VideoPlan.FPS) { if (frame + cameras < total) capture.ask(camera, instant(frame + cameras)) }
                    if (frame % VideoPlan.FPS == 0) {
                        slide(starts.count { it <= instant(frame) }, starts.size)
                        progress(frame.toFloat() / total)
                    }
                }
                withContext(Dispatchers.IO) { writer.finishSurface() }
                logFilm(capture, total, started, 0)
            }
        }
    }
}

/** The film with each picture read by PixelCopy, then converted and given to the encoder. */
private suspend fun readFilm(activity: Activity, name: String, html: String, slide: (Int, Int) -> Unit, progress: (Float) -> Unit): Uri = RewindCapture(activity, html).use { capture ->
    val duration = capture.open()
    val starts = capture.starts()
    val total = VideoPlan.frames(duration)
    movie(activity.applicationContext, name) { file, width, height ->
        coroutineScope {
            // A few pictures ahead at most, their bitmaps used again
            val free = Channel<Bitmap>(PICTURES)
            repeat(PICTURES) { free.send(Bitmap.createBitmap(RewindPage.WIDTH, RewindPage.HEIGHT, Bitmap.Config.ARGB_8888)) }
            val filmed = Channel<Bitmap>(PICTURES)
            launch(Dispatchers.Default) {
                Mp4Writer(file, width, height, FILM_KEY_SECONDS).use { writer ->
                    val yuv = Yuv(width, height)
                    var frame = 0
                    var convertMs = 0L
                    var writeMs = 0L
                    for (picture in filmed) {
                        val before = SystemClock.elapsedRealtime()
                        if (picture.width == width) {
                            // The conversion is the long part of the encoding: shared between the cores
                            val part = (height / THREADS + 1) / 2 * 2
                            coroutineScope { for (top in 0 until height step part) launch { yuv.read(picture, top, minOf(height, top + part)) } }
                        } else {
                            val scaled = Bitmap.createScaledBitmap(picture, width, height, true)
                            yuv.read(scaled)
                            scaled.recycle()
                        }
                        val converted = SystemClock.elapsedRealtime()
                        writer.write(yuv, frame++)
                        convertMs += converted - before
                        writeMs += SystemClock.elapsedRealtime() - converted
                        free.send(picture)
                    }
                    if (frame == total) writer.finish(total)
                    if (frame > 0) Log.i("Foulee", "Film : conversion ${convertMs / frame} ms et encodage ${writeMs / frame} ms par image")
                }
            }
            val started = SystemClock.elapsedRealtime()
            var waited = 0L
            val cameras = capture.cameras
            for (frame in 0 until minOf(cameras, total)) capture.ask(frame, instant(frame))
            for (frame in 0 until total) {
                val before = SystemClock.elapsedRealtime()
                val picture = free.receive()
                waited += SystemClock.elapsedRealtime() - before
                // The cameras take the pictures in turn: each renders its next one while the others are read
                val camera = frame % cameras
                capture.read(camera, instant(frame), picture) { if (frame + cameras < total) capture.ask(camera, instant(frame + cameras)) }
                filmed.send(picture)
                if (frame % VideoPlan.FPS == 0) {
                    slide(starts.count { it <= instant(frame) }, starts.size)
                    progress(frame.toFloat() / total)
                }
            }
            filmed.close()
            logFilm(capture, total, started, waited)
        }
    }
}

private const val PICTURES = 4
private const val THREADS = 4

/** Pictures a second the encoder is asked to keep up with; the film itself stays at [VideoPlan.FPS]. */
private const val OPERATING_RATE = 120

/** Seconds between two whole pictures of the film, which weigh far more than the others. */
private const val FILM_KEY_SECONDS = 3

package fr.foulee.app.ui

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
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/* What leaves the year in review: a picture to the clipboard or the gallery, and all the slides as a video. */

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

/** Timing of the video: each slide lasts the same, the end of one fades into the next. */
internal object VideoPlan {
    const val FPS = 30
    const val SLIDE_FRAMES = 105
    const val FADE_FRAMES = 12

    /** Weight of the next slide (0..256) on the frame [frame] of a slide; nothing follows the [last] one. */
    fun blend(frame: Int, last: Boolean): Int {
        val into = frame - (SLIDE_FRAMES - FADE_FRAMES)
        return if (last || into < 0) 0 else (into + 1) * 256 / (FADE_FRAMES + 1)
    }
}

/** A picture in YUV 4:2:0, limited range BT.601: one plane of light, two of colour at half the size. */
internal class Yuv(val width: Int, val height: Int) {
    val y = ByteArray(width * height)
    val u = ByteArray(width * height / 4)
    val v = ByteArray(width * height / 4)

    fun read(bitmap: Bitmap) {
        val rows = IntArray(width * 2)
        for (top in 0 until height step 2) {
            bitmap.getPixels(rows, 0, width, 0, top, width, 2)
            convert(rows, top)
        }
    }

    /** Two lines of ARGB pixels, starting at the line [top]. */
    fun convert(rows: IntArray, top: Int) {
        for (x in 0 until width step 2) {
            var red = 0
            var green = 0
            var blue = 0
            for (k in 0..3) {
                val line = k / 2
                val column = x + k % 2
                val p = rows[line * width + column]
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

    /** This picture becomes [from] fading into [to]; [weight] of [to] goes from 0 to 256. */
    fun mix(from: Yuv, to: Yuv, weight: Int) {
        mix(y, from.y, to.y, weight)
        mix(u, from.u, to.u, weight)
        mix(v, from.v, to.v, weight)
    }

    private fun mix(out: ByteArray, a: ByteArray, b: ByteArray, weight: Int) {
        for (i in out.indices) {
            val first = a[i].toInt() and 255
            out[i] = (first + (((b[i].toInt() and 255) - first) * weight shr 8)).toByte()
        }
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
private class Mp4Writer(file: File, private val width: Int, private val height: Int) : AutoCloseable {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private var muxer: MediaMuxer? = null
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var ended = false

    init {
        var ready = false
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, width * height * 3)
                setInteger(MediaFormat.KEY_FRAME_RATE, VideoPlan.FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            ready = true
        } finally {
            if (!ready) codec.release()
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
        runCatching { codec.stop() }
        codec.release()
        // Throws on a file left unfinished, which is deleted anyway
        runCatching { muxer?.release() }
    }
}

private suspend fun encode(file: File, count: Int, width: Int, height: Int, slide: (Int) -> Bitmap, progress: (Float) -> Unit) {
    fun picture(i: Int): Yuv {
        val full = slide(i)
        val scaled = if (full.width == width && full.height == height) full else Bitmap.createScaledBitmap(full, width, height, true)
        return Yuv(width, height).apply { read(scaled) }
    }
    Mp4Writer(file, width, height).use { writer ->
        val total = count * VideoPlan.SLIDE_FRAMES
        var current = picture(0)
        val mixed = Yuv(width, height)
        var frame = 0
        for (i in 0 until count) {
            val next = if (i + 1 < count) picture(i + 1) else null
            for (f in 0 until VideoPlan.SLIDE_FRAMES) {
                coroutineContext.ensureActive()
                val weight = VideoPlan.blend(f, next == null)
                if (weight > 0 && next != null) mixed.mix(current, next, weight)
                writer.write(if (weight > 0) mixed else current, frame++)
                if (frame % VideoPlan.FPS == 0) progress(frame.toFloat() / total)
            }
            if (next != null) current = next
        }
        writer.finish(total)
    }
}

/**
 * The [count] slides as an MP4 in Movies/Foulée. To be called off the main thread; cancellable, no partial file is left.
 * Full size first, 720p if the encoder of the phone refuses it.
 */
internal suspend fun exportVideo(context: Context, name: String, count: Int, slide: (Int) -> Bitmap, progress: (Float) -> Unit): Uri {
    val folder = File(context.cacheDir, "video")
    // What a killed export may have left
    folder.listFiles()?.forEach { it.delete() }
    folder.mkdirs()
    val file = File(folder, "$name.mp4")
    try {
        try {
            encode(file, count, WrappedArt.WIDTH, WrappedArt.HEIGHT, slide, progress)
        } catch (e: IllegalArgumentException) {
            encode(file, count, 720, 1280, slide, progress)
        } catch (e: MediaCodec.CodecException) {
            encode(file, count, 720, 1280, slide, progress)
        }
        coroutineContext.ensureActive()
        return addToGallery(context, "$name.mp4", "video/mp4", video = true) { out -> file.inputStream().use { it.copyTo(out) } }
    } finally {
        file.delete()
    }
}

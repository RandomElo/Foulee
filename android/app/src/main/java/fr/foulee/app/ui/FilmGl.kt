package fr.foulee.app.ui

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/*
 * The shortest way of a picture to the encoder: each camera renders in a texture, the frame wanted is kept aside, then drawn
 * by the graphics chip on the input of the encoder when its turn comes: the cameras never wait for one another. No reading of the pixels, no conversion of colours by the processor. Everything of OpenGL on one thread.
 */
internal class FilmGl(encoderInput: Surface, private val width: Int, private val height: Int) : AutoCloseable {
    private val thread = HandlerThread("film-gl").apply { start() }
    private val handler = Handler(thread.looper)
    private val dispatcher = handler.asCoroutineDispatcher()

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private lateinit var fromCamera: Program
    private lateinit var fromCopy: Program
    private lateinit var probe: Target
    private val pixels = ByteBuffer.allocateDirect(PROBE_WIDTH * PROBE_HEIGHT * 4).order(ByteOrder.nativeOrder())
    private val corners = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val places = floats(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    private val matrix = FloatArray(16)
    private val still = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    /** Restores the colours of the pictures on their way to the encoder, when the screens of the cameras change them. */
    private var restoring: Program? = null

    private class Program(val id: Int) {
        val position = GLES20.glGetAttribLocation(id, "position")
        val coordinate = GLES20.glGetAttribLocation(id, "coordinate")
        val transform = GLES20.glGetUniformLocation(id, "transform")
    }

    /** A texture drawn in, to keep a picture. */
    private class Target(val texture: Int, val frame: Int)

    private inner class Input(val texture: Int, val stream: SurfaceTexture, val surface: Surface, val kept: Target) {
        /** Set while a picture is wanted: the first one composed after [after] (System.nanoTime). */
        var wanted: CompletableDeferred<Boolean>? = null
        var after = 0L
    }

    private val inputs = ArrayList<Input>()

    init {
        var ready = false
        try {
            runBlocking(dispatcher) { setUp(encoderInput) }
            ready = true
        } finally {
            if (!ready) close()
        }
    }

    /** The surface a new camera, of [sourceWidth] × [sourceHeight] pictures, renders in; its number is the order of the calls. */
    suspend fun input(sourceWidth: Int, sourceHeight: Int): Surface = withContext(dispatcher) {
        val names = IntArray(1)
        GLES20.glGenTextures(1, names, 0)
        parameters(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, names[0], GLES20.GL_LINEAR)
        val stream = SurfaceTexture(names[0])
        stream.setDefaultBufferSize(sourceWidth, sourceHeight)
        val input = Input(names[0], stream, Surface(stream), target(sourceWidth, sourceHeight, GLES20.GL_LINEAR))
        inputs += input
        // Every frame is taken as it comes, or the camera would end up waiting for room
        stream.setOnFrameAvailableListener({ arrived(input, sourceWidth, sourceHeight) }, handler)
        input.surface
    }

    /**
     * Keeps the first frame of the [camera] composed after [after], then completes [done]: false when that frame is empty.
     * To be asked before whatever makes the camera compose that frame.
     */
    fun keep(camera: Int, after: Long, done: CompletableDeferred<Boolean>) {
        handler.post {
            inputs[camera].after = after
            inputs[camera].wanted = done
        }
    }

    /**
     * Reads back the [ColourChart] kept of the [camera], [sourceHeight] pixels high: from then on the pictures are drawn with
     * the colours it was shown with. False when they already come through as they are.
     */
    suspend fun calibrate(camera: Int, sourceHeight: Int): Boolean = withContext(dispatcher) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, inputs[camera].kept.frame)
        val seen = FloatArray(BANDS * 3)
        val row = ByteBuffer.allocateDirect(SAMPLES * 4)
        for (band in 0 until BANDS) {
            // OpenGL counts the lines from the bottom
            val line = sourceHeight - 1 - ((band + 0.5f) * sourceHeight / BANDS).toInt()
            row.position(0)
            GLES20.glReadPixels(width / 2, line, SAMPLES, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, row)
            for (channel in 0..2) seen[band * 3 + channel] = (0 until SAMPLES).sumOf { row.get(it * 4 + channel).toInt() and 255 } / SAMPLES.toFloat()
        }
        val curves = colourCurves(seen) ?: return@withContext false
        val names = IntArray(1)
        GLES20.glGenTextures(1, names, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        parameters(GLES20.GL_TEXTURE_2D, names[0], GLES20.GL_NEAREST)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, curves.size / 4, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(curves.size).put(curves).apply { position(0) })
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        restoring = program(RESTORE).also {
            GLES20.glUseProgram(it.id)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(it.id, "curves"), 1)
        }
        val white = (0..2).joinToString { seen[255 * 3 + it].toInt().toString() }
        Log.i("Foulee", "Film : écran atténué ou teinté (blanc vu $white), couleurs rétablies")
        true
    }

    /** The frame kept of the [camera] is drawn for the encoder, at the time [time] in nanoseconds. Waits while the encoder is full. */
    suspend fun draw(camera: Int, time: Long) = withContext(dispatcher) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        draw(restoring ?: fromCopy, GLES20.GL_TEXTURE_2D, inputs[camera].kept.texture, still, width, height)
        check(EGLExt.eglPresentationTimeANDROID(display, window, time)) { "Heure de l'image refusée" }
        check(EGL14.eglSwapBuffers(display, window)) { "Image refusée par l'encodeur" }
    }

    private fun arrived(input: Input, sourceWidth: Int, sourceHeight: Int) {
        val wanted = input.wanted
        try {
            input.stream.updateTexImage()
            if (wanted == null || input.stream.timestamp <= input.after) return
            input.wanted = null
            input.stream.getTransformMatrix(matrix)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, probe.frame)
            draw(fromCamera, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, input.texture, matrix, PROBE_WIDTH, PROBE_HEIGHT)
            if (isEmpty()) {
                wanted.complete(false)
                return
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, input.kept.frame)
            draw(fromCamera, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, input.texture, matrix, sourceWidth, sourceHeight)
            wanted.complete(true)
        } catch (e: RuntimeException) {
            wanted?.completeExceptionally(e)
        }
    }

    /** The same points as [RewindCapture.isBlank], of the picture just drawn that small. */
    private fun isEmpty(): Boolean {
        pixels.position(0)
        GLES20.glReadPixels(0, 0, PROBE_WIDTH, PROBE_HEIGHT, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        val words = pixels.asIntBuffer()
        val colour = words.get(0)
        return (1 until PROBE_WIDTH * PROBE_HEIGHT).all { words.get(it) == colour }
    }

    private fun draw(program: Program, kind: Int, texture: Int, turned: FloatArray, toWidth: Int, toHeight: Int) {
        GLES20.glViewport(0, 0, toWidth, toHeight)
        GLES20.glUseProgram(program.id)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(kind, texture)
        GLES20.glUniformMatrix4fv(program.transform, 1, false, turned, 0)
        GLES20.glEnableVertexAttribArray(program.position)
        GLES20.glVertexAttribPointer(program.position, 2, GLES20.GL_FLOAT, false, 0, corners)
        GLES20.glEnableVertexAttribArray(program.coordinate)
        GLES20.glVertexAttribPointer(program.coordinate, 2, GLES20.GL_FLOAT, false, 0, places)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        val error = GLES20.glGetError()
        check(error == GLES20.GL_NO_ERROR) { "OpenGL $error" }
    }

    private fun target(ofWidth: Int, ofHeight: Int, filter: Int): Target {
        val names = IntArray(1)
        GLES20.glGenTextures(1, names, 0)
        val texture = names[0]
        parameters(GLES20.GL_TEXTURE_2D, texture, filter)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, ofWidth, ofHeight, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glGenFramebuffers(1, names, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, names[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texture, 0)
        check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "Image intermédiaire refusée" }
        return Target(texture, names[0])
    }

    private fun program(fragment: String): Program {
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glLinkProgram(program)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
        check(linked[0] == GLES20.GL_TRUE) { "Programme OpenGL refusé" }
        return Program(program)
    }

    private fun setUp(encoderInput: Surface) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL indisponible" }
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val found = IntArray(1)
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, found, 0) && found[0] > 0) { "Aucune configuration EGL" }
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        window = EGL14.eglCreateWindowSurface(display, configs[0], encoderInput, intArrayOf(EGL14.EGL_NONE), 0)
        check(window != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, window, window, context)) { "Surface de l'encodeur refusée" }

        fromCamera = program("#extension GL_OES_EGL_image_external : require\n" + fragment("samplerExternalOES"))
        fromCopy = program(fragment("sampler2D"))
        probe = target(PROBE_WIDTH, PROBE_HEIGHT, GLES20.GL_NEAREST)
    }

    private fun parameters(target: Int, texture: Int, filter: Int) {
        GLES20.glBindTexture(target, texture)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, filter)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, filter)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun shader(type: Int, code: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, code)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        check(compiled[0] == GLES20.GL_TRUE) { GLES20.glGetShaderInfoLog(shader) }
        return shader
    }

    override fun close() {
        handler.post {
            for (input in inputs) {
                input.stream.setOnFrameAvailableListener(null)
                input.surface.release()
                input.stream.release()
            }
            inputs.clear()
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
                // Takes the textures, the program and the buffers with it
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
                EGL14.eglTerminate(display)
            }
        }
        thread.quitSafely()
        // The surface of the encoder is let go of before the encoder is
        thread.join(CLOSE_MS)
    }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
        const val PROBE_WIDTH = 24
        const val PROBE_HEIGHT = 42
        const val CLOSE_MS = 2_000L

        /** Pixels averaged in each band of the chart. */
        const val SAMPLES = 16

        const val RESTORE = """
            precision highp float;
            uniform sampler2D picture;
            uniform sampler2D curves;
            varying vec2 place;
            void main() {
                vec3 seen = texture2D(picture, place).rgb * (255.0 / 256.0) + 0.5 / 256.0;
                gl_FragColor = vec4(
                    texture2D(curves, vec2(seen.r, 0.5)).r,
                    texture2D(curves, vec2(seen.g, 0.5)).g,
                    texture2D(curves, vec2(seen.b, 0.5)).b,
                    1.0
                );
            }
        """

        const val VERTEX = """
            attribute vec4 position;
            attribute vec4 coordinate;
            uniform mat4 transform;
            varying vec2 place;
            void main() {
                gl_Position = position;
                place = (transform * coordinate).xy;
            }
        """

        fun fragment(sampler: String) = """
            precision mediump float;
            uniform $sampler picture;
            varying vec2 place;
            void main() {
                gl_FragColor = texture2D(picture, place);
            }
        """

        fun floats(vararg values: Float) = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values).apply { position(0) }
    }
}

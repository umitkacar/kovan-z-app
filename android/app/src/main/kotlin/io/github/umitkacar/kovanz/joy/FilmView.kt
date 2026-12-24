package io.github.umitkacar.kovanz.joy

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Plays a film with transparency once, without its sound. Android's decoders do not know transparency, so the file is two pictures
 * side by side: the colours on the left, already dimmed by the cover, and the cover itself on the right in white. The graphics chip
 * puts them together. Whatever goes wrong, [onEnd] comes, once.
 */
@SuppressLint("ViewConstructor")
class FilmView(context: Context, private val file: String, private val onFirstPicture: () -> Unit, private val onEnd: () -> Unit) : TextureView(context), TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var painter: Painter? = null
    private var isOver = false
    private var isSeen = false
    private val late = Runnable { finish() }

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        main.postDelayed(late, LATEST_MS)
    }

    override fun onDetachedFromWindow() {
        // The view is taken away: nobody waits for the end any more.
        isOver = true
        release()
        super.onDetachedFromWindow()
    }

    override fun onSurfaceTextureAvailable(screen: SurfaceTexture, width: Int, height: Int) {
        if (isOver || painter != null) return
        painter = Painter(screen, width, height, isReady = { film -> main.post { play(film) } }, isPainted = { main.post(::seen) }, failed = { main.post(::finish) })
    }

    override fun onSurfaceTextureSizeChanged(screen: SurfaceTexture, width: Int, height: Int) { painter?.resize(width, height) }
    override fun onSurfaceTextureUpdated(screen: SurfaceTexture) = Unit
    /** False: the painter lets go of it when its thread has ended. */
    override fun onSurfaceTextureDestroyed(screen: SurfaceTexture): Boolean {
        val left = painter ?: return true
        painter = null
        left.quit(screen)
        return false
    }

    private fun play(film: Surface) {
        if (isOver) return film.release()
        val new = MediaPlayer()
        player = new
        try {
            context.assets.openFd(file).use { new.setDataSource(it) }
            new.setSurface(film)
            new.setVolume(0f, 0f)
            new.setOnPreparedListener { if (!isOver) it.start() }
            new.setOnCompletionListener { finish() }
            new.setOnErrorListener { _, _, _ -> finish(); true }
            new.prepareAsync()
        } catch (_: IOException) { finish() } catch (_: IllegalStateException) { finish() } finally { film.release() }
    }

    private fun seen() {
        if (isOver || isSeen) return
        isSeen = true
        onFirstPicture()
    }

    private fun finish() {
        if (isOver) return
        isOver = true
        release()
        onEnd()
    }

    private fun release() {
        main.removeCallbacks(late)
        player?.release()
        player = null
    }

    /** Everything of the graphics chip, on a thread of its own. */
    private class Painter(
        private val screen: SurfaceTexture, private var width: Int, private var height: Int,
        private val isReady: (Surface) -> Unit, private val isPainted: () -> Unit, private val failed: () -> Unit,
    ) {
        private val thread = HandlerThread("film").apply { start() }
        private val handler = Handler(thread.looper)
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var chip: EGLContext = EGL14.EGL_NO_CONTEXT
        private var window: EGLSurface = EGL14.EGL_NO_SURFACE
        private var film: SurfaceTexture? = null
        private var program = 0
        private val place = FloatArray(16)
        /** The four corners as the picture has them. */
        private val corners = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)).apply { position(0) }

        init { handler.post { if (!begin()) failed() } }

        fun resize(w: Int, h: Int) { handler.post { width = w; height = h } }

        fun quit(last: SurfaceTexture) {
            handler.post {
                // A picture that waits behind this one would touch a film that is gone, on a thread where nobody catches it.
                film?.setOnFrameAvailableListener(null)
                film?.release()
                film = null
                if (display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
                    if (chip != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, chip)
                    EGL14.eglReleaseThread()
                }
                last.release()
                thread.quitSafely()
            }
        }

        private fun begin(): Boolean {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) return false
            val wish = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE)
            val found = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            if (!EGL14.eglChooseConfig(display, wish, 0, found, 0, 1, count, 0) || count[0] == 0) return false
            chip = EGL14.eglCreateContext(display, found[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (chip == EGL14.EGL_NO_CONTEXT) return false
            window = EGL14.eglCreateWindowSurface(display, found[0], screen, intArrayOf(EGL14.EGL_NONE), 0)
            if (window == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, window, window, chip)) return false
            program = build() ?: return false
            val texture = IntArray(1)
            GLES20.glGenTextures(1, texture, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture[0])
            for ((name, value) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) {
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, name, value)
            }
            val new = SurfaceTexture(texture[0])
            new.setOnFrameAvailableListener({ paint(it) }, handler)
            film = new
            isReady(Surface(new))
            return true
        }

        private fun build(): Int? {
            val whole = GLES20.glCreateProgram()
            for ((kind, words) in listOf(GLES20.GL_VERTEX_SHADER to CORNERS, GLES20.GL_FRAGMENT_SHADER to COLOURS)) {
                val part = GLES20.glCreateShader(kind)
                GLES20.glShaderSource(part, words)
                GLES20.glCompileShader(part)
                GLES20.glAttachShader(whole, part)
            }
            GLES20.glLinkProgram(whole)
            val state = IntArray(1)
            GLES20.glGetProgramiv(whole, GLES20.GL_LINK_STATUS, state, 0)
            return whole.takeIf { state[0] == GLES20.GL_TRUE }
        }

        private fun paint(film: SurfaceTexture) {
            if (film !== this.film) return
            film.updateTexImage()
            film.getTransformMatrix(place)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "place"), 1, false, place, 0)
            val at = GLES20.glGetAttribLocation(program, "corner")
            GLES20.glEnableVertexAttribArray(at)
            GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, corners)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            if (EGL14.eglSwapBuffers(display, window)) isPainted()
        }
    }

    private companion object {
        /** The film has 3.2 seconds. */
        const val LATEST_MS = 6_000L

        const val CORNERS = """
            attribute vec2 corner;
            varying vec2 spot;
            void main() { spot = corner; gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0); }
        """

        /** Half a dot away from the middle, or the cover would shine into the colours there. No colour is stronger than its cover: that would be a light rim. */
        const val COLOURS = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES film;
            uniform mat4 place;
            varying vec2 spot;
            vec3 at(float x) { return texture2D(film, (place * vec4(x, spot.y, 0.0, 1.0)).xy).rgb; }
            void main() {
                float x = clamp(spot.x * 0.5, 0.0006, 0.4994);
                float cover = at(x + 0.5).g;
                gl_FragColor = vec4(min(at(x), vec3(cover)), cover);
            }
        """
    }
}

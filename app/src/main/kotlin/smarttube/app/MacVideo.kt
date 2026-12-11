package smarttube.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/**
 * The video on macOS. mpv can't draw into a window inside a Java window there (Java draws its windows with Core
 * Animation layers, and AWT components have no native view of their own), so mpv renders each frame with its
 * OpenGL render API (render.h) into an off-screen OpenGL framebuffer on its own thread, the frame is read back,
 * and Compose draws it in the player's video panel ([VideoPanel]).
 *
 * The frame is rendered at the panel's size, but never above the video's own size (a 1080p video in a Retina
 * fullscreen window is rendered at 1080p and scaled up when drawn), so reading it back stays cheap.
 * Three frame buffers: mpv's thread fills one, the newest finished one waits, and Compose draws the third.
 */
object MacVideo {
    /** Bumped for every new frame: Compose redraws the panel when it changes. */
    private var frameCount by mutableLongStateOf(0L)

    /** The video's display size (mpv's dwidth/dheight), from Player's property events; 0 = not known yet. */
    @Volatile var videoWidth = 0
    @Volatile var videoHeight = 0

    @Volatile private var panel = IntSize(1280, 720)
    private val signal = Object()
    private var wake = false
    /** The thread rendering for the current mpv; a render thread stops once it isn't this one. */
    @Volatile private var thread: Thread? = null

    private class Frame(val bitmap: Bitmap, val width: Int, val height: Int) {
        /** Where its pixels are (BGRA, top row first). */
        val pixels: Pointer = Pointer(bitmap.peekPixels()!!.addr)
    }
    private val swap = Object()
    private var back: Frame? = null
    private var ready: Frame? = null
    private var front: Frame? = null
    private var fresh = false

    /** Called by Player for a new mpv (option vo=libmpv, after start()): starts rendering its video. */
    fun attach(mpv: Mpv, lib: MpvLib) {
        thread?.let { stop(it) }
        val t = Thread({ renderLoop(mpv, lib) }, "mpv-render").apply { isDaemon = true }
        thread = t
        t.start()
        mpv.beforeDestroy = { stop(t) }
    }

    /** Stops render thread [t] (its render context is freed before its mpv goes). */
    private fun stop(t: Thread) {
        synchronized(this) { if (thread === t) thread = null }
        poke()
        if (t !== Thread.currentThread()) t.join(3_000)
    }

    private val running: Boolean get() = thread === Thread.currentThread()

    private fun poke() = synchronized(signal) { wake = true; signal.notifyAll() }

    /** The video panel: draws the newest frame, fitted to the panel; clicks pause, a double-click is fullscreen. */
    @Composable
    fun VideoPanel(modifier: Modifier = Modifier) {
        Canvas(
            modifier.fillMaxSize().background(Color.Black)
                .onSizeChanged { panel = it; poke() }
                .pointerHoverIcon(if (Player.screenOff) PointerIcon(Player.blankCursor) else PointerIcon.Default)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { if (Player.screenOff) Player.turnScreenOff(false) else Player.togglePause() },
                        onDoubleTap = { if (Player.screenOff) Player.turnScreenOff(false) else Player.fullscreen = !Player.fullscreen },
                    )
                },
        ) {
            @Suppress("UNUSED_VARIABLE") val tick = frameCount // redraw on every new frame
            val frame = synchronized(swap) {
                if (fresh) { val t = front; front = ready; ready = t; fresh = false }
                front
            } ?: return@Canvas
            if (Player.screenOff || Player.item == null) return@Canvas
            val scale = minOf(size.width / frame.width, size.height / frame.height)
            val w = (frame.width * scale).toInt()
            val h = (frame.height * scale).toInt()
            drawImage(
                frame.bitmap.asComposeImageBitmap(),
                srcSize = IntSize(frame.width, frame.height),
                dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
                dstSize = IntSize(w, h),
                filterQuality = FilterQuality.Medium,
            )
        }
    }

    /** The size to render at: the video fitted into the panel, at most the video's own size. */
    private fun targetSize(): IntSize {
        val p = panel
        val vw = videoWidth.takeIf { it > 0 } ?: 1920
        val vh = videoHeight.takeIf { it > 0 } ?: 1080
        val scale = minOf(p.width.toDouble() / vw, p.height.toDouble() / vh, 1.0)
        return IntSize(((vw * scale).toInt() and 1.inv()).coerceAtLeast(2), ((vh * scale).toInt() and 1.inv()).coerceAtLeast(2))
    }

    private fun renderLoop(mpv: Mpv, lib: MpvLib) {
        val gl = try { Gl.INSTANCE } catch (e: Throwable) { System.err.println("MacVideo: no OpenGL: $e"); return }
        // An off-screen OpenGL 3.2+ core context of our own, current on this thread only
        val attrs = intArrayOf(CGL_PFA_OPENGL_PROFILE, CGL_OGL_VERSION_3_2_CORE, CGL_PFA_ACCELERATED, CGL_PFA_ALLOW_OFFLINE_RENDERERS, 0)
        val pix = PointerByReference()
        val n = IntByReference()
        if (gl.CGLChoosePixelFormat(attrs, pix, n) != 0 || pix.value == null) { System.err.println("MacVideo: no pixel format"); return }
        val ctxRef = PointerByReference()
        val err = gl.CGLCreateContext(pix.value, null, ctxRef)
        gl.CGLDestroyPixelFormat(pix.value)
        val cgl = ctxRef.value
        if (err != 0 || cgl == null) { System.err.println("MacVideo: CGLCreateContext failed: $err"); return }
        gl.CGLSetCurrentContext(cgl)

        val openGl = NativeLibrary.getInstance("OpenGL")
        val getProc = object : GetProcAddress {
            override fun invoke(ctx: Pointer?, name: String): Pointer? = try { openGl.getFunction(name) } catch (e: UnsatisfiedLinkError) { null }
        }
        val onUpdate = object : UpdateCallback {
            override fun invoke(data: Pointer?) = poke()
        }
        val apiType = Memory(16).apply { setString(0, "opengl") }
        val initParams = Memory(16).apply { setPointer(0, CallbackReference.getFunctionPointer(getProc)); setPointer(8, null) }
        val createParams = renderParams(MPV_RENDER_PARAM_API_TYPE to apiType, MPV_RENDER_PARAM_OPENGL_INIT_PARAMS to initParams)
        val rctxRef = PointerByReference()
        val created = lib.mpv_render_context_create(rctxRef, mpv.handle, createParams)
        val rctx = rctxRef.value
        if (created < 0 || rctx == null) {
            System.err.println("MacVideo: mpv_render_context_create failed: ${lib.mpv_error_string(created)}")
            gl.CGLSetCurrentContext(null); gl.CGLDestroyContext(cgl)
            return
        }
        lib.mpv_render_context_set_update_callback(rctx, onUpdate, null)
        System.err.println("MacVideo: rendering with OpenGL")

        val ids = IntArray(1)
        var fbo = 0
        var tex = 0
        var fboSize = IntSize.Zero
        val fboParam = Memory(16)
        // -Dsmarttube.video.flipY=true: in case the picture comes out upside down on some Mac
        val flip = Memory(4).apply { setInt(0, if (System.getProperty("smarttube.video.flipY") == "true") 1 else 0) }
        val renderParams = renderParams(MPV_RENDER_PARAM_OPENGL_FBO to fboParam, MPV_RENDER_PARAM_FLIP_Y to flip)
        var lastSize = IntSize.Zero
        try {
            while (running) {
                synchronized(signal) {
                    if (!wake) signal.wait(250)
                    wake = false
                }
                if (!running) break
                val flags = lib.mpv_render_context_update(rctx)
                val target = targetSize()
                if (flags and MPV_RENDER_UPDATE_FRAME == 0L && target == lastSize) continue
                lastSize = target
                if (target != fboSize) {
                    if (fbo != 0) { ids[0] = fbo; gl.glDeleteFramebuffers(1, ids); ids[0] = tex; gl.glDeleteTextures(1, ids) }
                    gl.glGenTextures(1, ids); tex = ids[0]
                    gl.glBindTexture(GL_TEXTURE_2D, tex)
                    gl.glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, target.width, target.height, 0, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, null)
                    gl.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
                    gl.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
                    gl.glGenFramebuffers(1, ids); fbo = ids[0]
                    gl.glBindFramebuffer(GL_FRAMEBUFFER, fbo)
                    gl.glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0)
                    val status = gl.glCheckFramebufferStatus(GL_FRAMEBUFFER)
                    if (status != GL_FRAMEBUFFER_COMPLETE) System.err.println("MacVideo: framebuffer incomplete: 0x${status.toString(16)}")
                    fboSize = target
                }
                // struct mpv_opengl_fbo { int fbo; int w; int h; int internal_format; }
                fboParam.setInt(0, fbo); fboParam.setInt(4, target.width); fboParam.setInt(8, target.height); fboParam.setInt(12, 0)
                lib.mpv_render_context_render(rctx, renderParams)
                val frame = backFrame(target)
                gl.glBindFramebuffer(GL_FRAMEBUFFER, fbo)
                gl.glPixelStorei(GL_PACK_ALIGNMENT, 4)
                gl.glPixelStorei(GL_PACK_ROW_LENGTH, frame.bitmap.rowBytes / 4)
                // Rows come bottom-up from OpenGL, and mpv draws upside down into a framebuffer (flip_y 0): top-down here
                gl.glReadPixels(0, 0, target.width, target.height, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, frame.pixels)
                lib.mpv_render_context_report_swap(rctx)
                frame.bitmap.notifyPixelsChanged()
                synchronized(swap) { back = ready; ready = frame; fresh = true }
                frameCount++
            }
        } catch (e: Throwable) {
            System.err.println("MacVideo: rendering stopped: $e")
        } finally {
            lib.mpv_render_context_set_update_callback(rctx, null, null)
            lib.mpv_render_context_free(rctx)
            if (fbo != 0) { ids[0] = fbo; gl.glDeleteFramebuffers(1, ids); ids[0] = tex; gl.glDeleteTextures(1, ids) }
            gl.CGLSetCurrentContext(null)
            gl.CGLDestroyContext(cgl)
            // Keep the callbacks reachable until mpv can no longer call them
            getProc.hashCode(); onUpdate.hashCode()
        }
    }

    /** A free frame buffer of [size] for mpv's thread to fill (never the one Compose is drawing). */
    private fun backFrame(size: IntSize): Frame {
        val b = synchronized(swap) { back.also { back = null } }
        if (b != null && b.width == size.width && b.height == size.height) return b
        b?.bitmap?.close()
        val bitmap = Bitmap().apply { allocPixels(ImageInfo(size.width, size.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)) }
        return Frame(bitmap, size.width, size.height)
    }

    /** An mpv_render_param array ({ int type; void *data; } each, ended by type 0). */
    private fun renderParams(vararg params: Pair<Int, Pointer>): Memory = Memory(16L * (params.size + 1)).apply {
        clear()
        params.forEachIndexed { i, (type, data) -> setInt(16L * i, type); setPointer(16L * i + 8, data) }
    }

    interface UpdateCallback : Callback { fun invoke(data: Pointer?) }
    interface GetProcAddress : Callback { fun invoke(ctx: Pointer?, name: String): Pointer? }

    /** The few CGL and OpenGL calls used (macOS's OpenGL.framework). */
    @Suppress("FunctionName")
    interface Gl : Library {
        fun CGLChoosePixelFormat(attribs: IntArray, pix: PointerByReference, npix: IntByReference): Int
        fun CGLCreateContext(pix: Pointer, share: Pointer?, ctx: PointerByReference): Int
        fun CGLDestroyPixelFormat(pix: Pointer): Int
        fun CGLSetCurrentContext(ctx: Pointer?): Int
        fun CGLDestroyContext(ctx: Pointer): Int
        fun glGenTextures(n: Int, ids: IntArray)
        fun glDeleteTextures(n: Int, ids: IntArray)
        fun glBindTexture(target: Int, texture: Int)
        fun glTexImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, border: Int, format: Int, type: Int, pixels: Pointer?)
        fun glTexParameteri(target: Int, name: Int, value: Int)
        fun glGenFramebuffers(n: Int, ids: IntArray)
        fun glDeleteFramebuffers(n: Int, ids: IntArray)
        fun glBindFramebuffer(target: Int, framebuffer: Int)
        fun glFramebufferTexture2D(target: Int, attachment: Int, texTarget: Int, texture: Int, level: Int)
        fun glCheckFramebufferStatus(target: Int): Int
        fun glPixelStorei(name: Int, value: Int)
        fun glReadPixels(x: Int, y: Int, width: Int, height: Int, format: Int, type: Int, pixels: Pointer)

        companion object {
            val INSTANCE: Gl by lazy { Native.load("OpenGL", Gl::class.java) }
        }
    }

    private const val MPV_RENDER_PARAM_API_TYPE = 1
    private const val MPV_RENDER_PARAM_OPENGL_INIT_PARAMS = 2
    private const val MPV_RENDER_PARAM_OPENGL_FBO = 3
    private const val MPV_RENDER_PARAM_FLIP_Y = 4
    private const val MPV_RENDER_UPDATE_FRAME = 1L

    private const val CGL_PFA_ACCELERATED = 73
    private const val CGL_PFA_ALLOW_OFFLINE_RENDERERS = 96
    private const val CGL_PFA_OPENGL_PROFILE = 99
    private const val CGL_OGL_VERSION_3_2_CORE = 0x3200

    private const val GL_TEXTURE_2D = 0x0DE1
    private const val GL_RGBA8 = 0x8058
    private const val GL_BGRA = 0x80E1
    private const val GL_UNSIGNED_INT_8_8_8_8_REV = 0x8367
    private const val GL_TEXTURE_MIN_FILTER = 0x2801
    private const val GL_TEXTURE_MAG_FILTER = 0x2800
    private const val GL_LINEAR = 0x2601
    private const val GL_FRAMEBUFFER = 0x8D40
    private const val GL_COLOR_ATTACHMENT0 = 0x8CE0
    private const val GL_FRAMEBUFFER_COMPLETE = 0x8CD5
    private const val GL_PACK_ALIGNMENT = 0x0D05
    private const val GL_PACK_ROW_LENGTH = 0x0D02
}

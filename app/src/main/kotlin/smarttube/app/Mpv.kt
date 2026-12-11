package smarttube.app

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.File

/**
 * The few libmpv calls the player needs (mpv's C client API, client.h), via JNA.
 * libmpv (libmpv-2.dll / libmpv.2.dylib) is found by [Mpv.load]. On Windows mpv draws into a native window given as
 * the "wid" option; on macOS it renders through its render API (render.h) for [MacVideo].
 */
@Suppress("FunctionName")
interface MpvLib : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_set_option_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_free(data: Pointer)
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_command_async(ctx: Pointer, replyUserdata: Long, args: Array<String?>): Int
    fun mpv_observe_property(ctx: Pointer, replyUserdata: Long, name: String, format: Int): Int
    fun mpv_request_log_messages(ctx: Pointer, minLevel: String): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer
    fun mpv_error_string(error: Int): String
    // render.h (macOS: mpv renders frames for the app to draw)
    fun mpv_render_context_create(res: com.sun.jna.ptr.PointerByReference, mpv: Pointer, params: Pointer): Int
    fun mpv_render_context_set_update_callback(ctx: Pointer, callback: MacVideo.UpdateCallback?, callbackCtx: Pointer?)
    fun mpv_render_context_update(ctx: Pointer): Long
    fun mpv_render_context_render(ctx: Pointer, params: Pointer): Int
    fun mpv_render_context_report_swap(ctx: Pointer)
    fun mpv_render_context_free(ctx: Pointer)
}

/** One mpv player instance. Thread-safe (libmpv is). Events arrive on its own thread via [onEvent]. */
class Mpv(lib: MpvLib, private val onEvent: (Event) -> Unit) {
    sealed class Event {
        data class Property(val name: String, val value: String?) : Event()
        /** reason: 0 = end of file, 2 = stopped, 3 = quit, 4 = error, 5 = redirect */
        data class EndFile(val reason: Int, val error: Int) : Event()
        data object FileLoaded : Event()
        data object PlaybackRestart : Event()
        data class Log(val level: String, val prefix: String, val text: String) : Event()
    }

    private val mpv = lib
    private val ctx: Pointer = lib.mpv_create() ?: error("mpv_create failed")
    @Volatile private var alive = true
    @Volatile private var destroyed = false

    /** False once mpv has shut down (it can't be used any more; make a new one). */
    val isAlive: Boolean get() = alive

    /** The mpv_handle (for the render API). */
    val handle: Pointer get() = ctx

    /** Runs before mpv is destroyed (macOS: the render context has to go first). */
    @Volatile var beforeDestroy: (() -> Unit)? = null

    fun option(name: String, value: String) = check(mpv.mpv_set_option_string(ctx, name, value), "option $name=$value")
    fun set(name: String, value: String) = check(mpv.mpv_set_property_string(ctx, name, value), "set $name=$value")
    fun get(name: String): String? = mpv.mpv_get_property_string(ctx, name)?.let { p ->
        try { p.getString(0, "UTF-8") } finally { mpv.mpv_free(p) }
    }
    fun command(vararg args: String) = check(mpv.mpv_command(ctx, arrayOf(*args, null)), "command ${args.joinToString(" ")}")
    /** Like [command] without waiting for it (safe from the UI thread). */
    fun commandAsync(vararg args: String) = check(mpv.mpv_command_async(ctx, 0, arrayOf(*args, null)), "command ${args.joinToString(" ")}")
    /** Changes of [name] arrive as [Event.Property] with the value as a string. */
    fun observe(name: String) = check(mpv.mpv_observe_property(ctx, 0, name, FORMAT_STRING), "observe $name")

    fun start(logLevel: String = "warn") {
        check(mpv.mpv_initialize(ctx), "initialize")
        mpv.mpv_request_log_messages(ctx, logLevel)
        Thread({ eventLoop() }, "mpv-events").apply { isDaemon = true; start() }
    }

    fun destroy() {
        alive = false
        if (destroyed) return
        destroyed = true
        runCatching { beforeDestroy?.invoke() }
        mpv.mpv_terminate_destroy(ctx)
    }

    private fun check(code: Int, what: String): Int {
        if (code < 0) System.err.println("mpv: $what failed: ${mpv.mpv_error_string(code)}")
        return code
    }

    // struct mpv_event { int event_id; int error; uint64_t reply_userdata; void *data; } (64-bit layout)
    private fun eventLoop() {
        while (alive) {
            val e = mpv.mpv_wait_event(ctx, 0.5)
            val id = e.getInt(0)
            val data = e.getPointer(16)
            val event = when (id) {
                EVENT_NONE -> continue
                EVENT_SHUTDOWN -> {
                    System.err.println("mpv: shut down")
                    alive = false
                    Thread({ destroy() }, "mpv-destroy").apply { isDaemon = true; start() }
                    null
                }
                EVENT_LOG_MESSAGE -> data?.let {
                    // { const char *prefix; const char *level; const char *text; int log_level; }
                    Event.Log(it.getPointer(8).getString(0), it.getPointer(0).getString(0), it.getPointer(16).getString(0).trimEnd())
                }
                EVENT_END_FILE -> data?.let { Event.EndFile(it.getInt(0), it.getInt(4)) } // { int reason; int error; ... }
                EVENT_FILE_LOADED -> Event.FileLoaded
                EVENT_PLAYBACK_RESTART -> Event.PlaybackRestart
                EVENT_PROPERTY_CHANGE -> data?.let {
                    // { const char *name; mpv_format format; void *data; } - data is char** for MPV_FORMAT_STRING
                    val name = it.getPointer(0).getString(0)
                    val format = it.getInt(8)
                    val value = if (format == FORMAT_STRING) it.getPointer(16)?.getPointer(0)?.getString(0, "UTF-8") else null
                    Event.Property(name, value)
                }
                else -> null
            }
            if (event != null) runCatching { onEvent(event) }.onFailure { it.printStackTrace() }
        }
    }

    companion object {
        private const val FORMAT_STRING = 1
        private const val EVENT_NONE = 0
        private const val EVENT_SHUTDOWN = 1
        private const val EVENT_LOG_MESSAGE = 2
        private const val EVENT_END_FILE = 7
        private const val EVENT_FILE_LOADED = 8
        private const val EVENT_PLAYBACK_RESTART = 21
        private const val EVENT_PROPERTY_CHANGE = 22

        /** The player library's file name on this system. */
        val libraryName = if (windows.Platform.MAC) "libmpv.2.dylib" else "libmpv-2.dll"

        /**
         * libmpv: -Dsmarttube.mpv=<path>, else the one shipped in the app's resources folder, else mpv/ (Windows) or
         * mpv-macos/ (macOS) next to the app or in the working folder and its parents, else wherever the system finds
         * it (PATH; on macOS also Homebrew's). Null if there is none.
         */
        fun load(): MpvLib? {
            val name = libraryName
            val candidates = buildList {
                System.getProperty("smarttube.mpv")?.let { add(File(it)) }
                // The installed app: shipped in its resources folder
                System.getProperty("compose.application.resources.dir")?.let { add(File(it, name)) }
                val dirs = buildList {
                    ProcessHandle.current().info().command().orElse(null)?.let { add(File(it).parentFile) }
                    var d: File? = File(System.getProperty("user.dir")).absoluteFile
                    while (d != null) { add(d); d = d.parentFile }
                }
                val folder = if (windows.Platform.MAC) "mpv-macos" else "mpv"
                dirs.filterNotNull().forEach { add(File(it, "$folder/$name")); add(File(it, "app/$name")); add(File(it, name)) }
                if (windows.Platform.MAC) { add(File("/opt/homebrew/lib/$name")); add(File("/usr/local/lib/$name")) }
            }
            val path = candidates.firstOrNull { it.isFile }?.absolutePath ?: if (windows.Platform.MAC) "mpv" else "libmpv-2"
            return try {
                Native.load(path, MpvLib::class.java)
            } catch (e: UnsatisfiedLinkError) {
                System.err.println("mpv: $name not found ($path): ${e.message}")
                null
            }
        }
    }
}

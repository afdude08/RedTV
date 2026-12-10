package smarttube.app

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.File

/**
 * The few libmpv calls the player needs (mpv's C client API, client.h), via JNA.
 * libmpv-2.dll is found by [Mpv.find]; mpv draws into a native window given as the "wid" option.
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

        /**
         * libmpv-2.dll: -Dsmarttube.mpv=<path>, else mpv\libmpv-2.dll (or libmpv-2.dll) next to the app or in the
         * working folder and its parents, else wherever Windows finds it (PATH). Null if there is none.
         */
        fun load(): MpvLib? {
            val candidates = buildList {
                System.getProperty("smarttube.mpv")?.let { add(File(it)) }
                // The installed app: shipped in its resources folder
                System.getProperty("compose.application.resources.dir")?.let { add(File(it, "libmpv-2.dll")) }
                val dirs = buildList {
                    ProcessHandle.current().info().command().orElse(null)?.let { add(File(it).parentFile) }
                    var d: File? = File(System.getProperty("user.dir")).absoluteFile
                    while (d != null) { add(d); d = d.parentFile }
                }
                dirs.filterNotNull().forEach { add(File(it, "mpv/libmpv-2.dll")); add(File(it, "app/libmpv-2.dll")); add(File(it, "libmpv-2.dll")) }
            }
            val path = candidates.firstOrNull { it.isFile }?.absolutePath ?: "libmpv-2"
            return try {
                Native.load(path, MpvLib::class.java)
            } catch (e: UnsatisfiedLinkError) {
                System.err.println("mpv: libmpv-2.dll not found ($path): ${e.message}")
                null
            }
        }
    }
}

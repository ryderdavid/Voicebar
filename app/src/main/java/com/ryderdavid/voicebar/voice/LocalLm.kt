package com.ryderdavid.voicebar.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.google.ai.edge.litertlm.ThinkingConfig
import com.ryderdavid.voicebar.AppLog
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Google's Gemma 4 E2B (Apache 2.0), downloaded once (about 2.6 GB) and run on this phone through
 * LiteRT-LM, on the GPU (the CPU if the GPU won't take it): the cleanup model when there's no
 * connection or no key, or always if chosen. Fast enough on a recent flagship (a Snapdragon 8 Elite
 * Gen 5 reads a prompt at a few thousand tokens a second and writes 50 to 90 a second).
 *
 * One model, loaded once and shared: it starts loading as a dictation begins (the first load takes a
 * few seconds), runs one prompt at a time, and is let go a few minutes after it was last used, so
 * the keyboard doesn't hold its memory while nobody's talking.
 */
object LocalLm {
    const val NAME = "Gemma 4 E2B"
    private const val FILE = "gemma-4-E2B-it.litertlm"
    private const val BASE = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/3d48132a00cf76de57d926de30f5c5c5ed9b8c0d/"
    val pack = ModelPack(NAME, "gemma-4-e2b", BASE, listOf(
        ModelPack.File(FILE, 2_588_147_712, "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"),
    ))

    /** The prompt and the reply together, at most: the instructions, the screen and the field's text fit with room to spare. */
    private const val MAX_TOKENS = 4096
    /** Let go this long after the last use. */
    private const val IDLE_MS = 3 * 60_000L

    fun ready(context: Context) = pack.ready(context)

    private val work = Executors.newSingleThreadExecutor { r -> Thread(r, "voicebar-local-lm").apply { isDaemon = true } }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var engine: Engine? = null
    @Volatile private var running: Conversation? = null
    @Volatile private var lastUse = 0L
    private var preferCpu = android.os.Build.HARDWARE in setOf("ranchu", "goldfish")
    /** How the model is running ("GPU", "CPU"), once loaded. */
    @Volatile var backend: String? = null
        private set

    /** Starts loading the model, if it's downloaded and not loaded already, so it's ready when the dictation ends. */
    fun warm(context: Context) {
        if (!ready(context)) return
        val app = context.applicationContext
        touch()
        if (engine == null) work.execute { runCatching { load(app) } }
    }

    /** What came back from [generate]: the reply, or why there's none. */
    data class Reply(val text: String?, val problem: String?, val ms: Long)

    /** Cancellation belongs to one caller, even when dictation and typing share the engine. */
    private class Request {
        @Volatile var cancelled = false
        @Volatile var conversation: Conversation? = null
        fun cancel() { cancelled = true; runCatching { conversation?.cancelProcess() } }
    }

    /**
     * Runs [system] and [user] through the model and returns its reply, waiting at most [timeoutMs]
     * (the first use includes the load). Called off the main thread.
     */
    fun generate(context: Context, system: String, user: String, maxOutput: Int, timeoutMs: Long,
                 active: () -> Boolean = { true }, thinking: Boolean = false): Reply {
        val app = context.applicationContext
        val t0 = SystemClock.uptimeMillis()
        if (!ready(app)) return Reply(null, "$NAME isn't downloaded", 0)
        touch()
        val request = Request()
        val job: Future<String?> = work.submit<String?> { run(app, system, user, maxOutput, request, thinking) }
        return try {
            var text: String? = null
            while (true) {
                if (!active()) {
                    request.cancel(); job.cancel(false)
                    return Reply(null, "cancelled", SystemClock.uptimeMillis() - t0)
                }
                val remaining = timeoutMs - (SystemClock.uptimeMillis() - t0)
                if (remaining <= 0) throw TimeoutException()
                try { text = job.get(minOf(50L, remaining), TimeUnit.MILLISECONDS); break }
                catch (_: TimeoutException) { /* Check caller cancellation without blocking a key. */ }
            }
            Reply(text, if (text.isNullOrBlank()) "$NAME gave no reply" else null, SystemClock.uptimeMillis() - t0)
        } catch (_: TimeoutException) {
            request.cancel()
            job.cancel(false)
            Reply(null, "$NAME on the phone took too long (over ${timeoutMs / 1000} s)", SystemClock.uptimeMillis() - t0)
        } catch (t: Throwable) {
            request.cancel(); job.cancel(false)
            val cause = (t as? java.util.concurrent.ExecutionException)?.cause ?: t
            Log.w(TAG, "generate", cause)
            Reply(null, "$NAME failed: ${cause.message?.take(100) ?: cause.javaClass.simpleName}", SystemClock.uptimeMillis() - t0)
        } finally {
            touch()
        }
    }

    /** Lets the model go now (a removed download, low memory). */
    fun release() { work.execute { close() } }

    private fun run(context: Context, system: String, user: String, maxOutput: Int, request: Request, thinking: Boolean): String? {
        if (request.cancelled) return null
        val e = load(context) ?: throw IllegalStateException("the model wouldn't load")
        if (request.cancelled) return null
        val config = ConversationConfig(
            systemInstruction = Contents.of(system),
            // greedy: the same words every time, and no wandering
            samplerConfig = SamplerConfig(1, 1.0, 1.0, 0),
            maxOutputToken = maxOutput,
            thinkingConfig = ThinkingConfig(thinking),
        )
        val t0 = SystemClock.uptimeMillis()
        com.ryderdavid.voicebar.NativeHeapLog.event("gemma.conversation.begin")
        return try {
            e.createConversation(config).use { c ->
                running = c
                request.conversation = c
                try {
                    if (request.cancelled) return null
                    val reply = c.sendMessage(user)
                    reply.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                        .also { Log.i(TAG, "reply in ${SystemClock.uptimeMillis() - t0} ms on $backend (${it.length} chars)") }
                } finally {
                    request.conversation = null
                    running = null
                }
            }
        } finally {
            com.ryderdavid.voicebar.NativeHeapLog.event("gemma.conversation.end")
        }
    }

    /** The loaded model, loading it first if need be (on [work] only). */
    private fun load(context: Context): Engine? {
        engine?.let { return it }
        val path = pack.file(context, FILE).absolutePath
        val spec = SpeculativeDecodingConfig(SpeculativeDecodingMode.ON)
        // the GPU with its speed-up (drafting tokens ahead), then without, then the CPU
        val tries = if (preferCpu) listOf(Triple("CPU", Backend.CPU(), null)) else listOf<Triple<String, Backend, SpeculativeDecodingConfig?>>(
            Triple("GPU", Backend.GPU(), spec), Triple("GPU", Backend.GPU(), null), Triple("CPU", Backend.CPU(), null),
        )
        for ((name, b, s) in tries) {
            com.ryderdavid.voicebar.NativeHeapLog.event("gemma.load.$name.begin")
            val t0 = SystemClock.uptimeMillis()
            val e = runCatching {
                Engine(EngineConfig(modelPath = path, backend = b, maxNumTokens = MAX_TOKENS, cacheDir = context.cacheDir.path, speculativeDecodingConfig = s))
                    .also { it.initialize() }
            }.onFailure {
                Log.w(TAG, "load on $name" + (if (s != null) " with drafting" else ""), it)
                com.ryderdavid.voicebar.NativeHeapLog.event("gemma.load.$name.failed")
            }.getOrNull() ?: continue
            engine = e
            backend = name + if (s != null) " (drafting)" else ""
            com.ryderdavid.voicebar.NativeHeapLog.event("gemma.load.$name.end")
            val ms = SystemClock.uptimeMillis() - t0
            Log.i(TAG, "$NAME loaded on $backend in $ms ms")
            AppLog.log("cleanup", "$NAME loaded on $backend in $ms ms")
            scheduleIdle()
            return e
        }
        AppLog.log("cleanup", "$NAME wouldn't load on this phone")
        return null
    }

    private fun touch() { lastUse = SystemClock.uptimeMillis(); scheduleIdle() }

    private val idleCheck = Runnable {
        if (engine != null && SystemClock.uptimeMillis() - lastUse >= IDLE_MS) work.execute {
            if (running == null && SystemClock.uptimeMillis() - lastUse >= IDLE_MS) close()
        } else if (engine != null) scheduleIdle()
    }

    private fun scheduleIdle() {
        main.removeCallbacks(idleCheck)
        main.postDelayed(idleCheck, IDLE_MS + 1_000L)
    }

    private fun close() {
        val e = engine ?: return
        com.ryderdavid.voicebar.NativeHeapLog.event("gemma.release.begin")
        engine = null
        backend = null
        runCatching { e.close() }
        com.ryderdavid.voicebar.NativeHeapLog.event("gemma.release.end")
        Log.i(TAG, "$NAME let go")
        AppLog.log("cleanup", "$NAME let go (not used for a while)")
    }

    private const val TAG = "VoicebarLocalLm"
}

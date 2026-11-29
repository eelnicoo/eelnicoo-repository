package com.eelnicoo.telefono.ai

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.eelnicoo.telefono.data.Prefs
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/** Por qué se pide la IA: lo que pides tú en pantalla, o un trabajo de fondo. */
enum class AiUse { INTERACTIVE, BACKGROUND }

class AiUnavailable(message: String) : Exception(message)

enum class AiStatus { NO_MODEL, UNLOADED, LOADING, READY, GENERATING, ERROR }

data class AiState(val status: AiStatus, val detail: String = "", val loadMillis: Long = 0)

/**
 * Gestor del modelo local (LiteRT-LM). Nunca está cargado «porque sí»:
 *
 *  - Se carga solo cuando hace falta: al escribir al asistente (o al abrir su
 *    pestaña, para que la primera respuesta llegue antes), o cuando hay notas
 *    que resumir.
 *  - Se descarga solo tras unos minutos sin usarse, al salir de la app, si
 *    Android pide memoria y, sobre todo, en cuanto entra o sale una llamada:
 *    durante una llamada la IA no ocupa ni RAM ni CPU.
 *  - Los trabajos de fondo solo corren con el móvil cargando (o con batería de
 *    sobra), sin ahorro de batería y sin el móvil caliente.
 *
 * Todo el trabajo con el motor va en un único hilo.
 */
object AiManager {
    private const val TAG = "AiManager"

    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "ia-local").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val dispatcher = thread.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    private lateinit var app: Context
    private var engine: Engine? = null
    private var engineBackend: String? = null
    @Volatile private var current: Conversation? = null
    @Volatile private var callActive = false
    private var unloadJob: Job? = null

    private val _state = MutableStateFlow(AiState(AiStatus.NO_MODEL))
    val state: StateFlow<AiState> = _state

    fun init(context: Context) {
        app = context.applicationContext
        refreshIdleState()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            // Al salir de la app, se suelta en 30 s si nadie lo está usando.
            override fun onStop(owner: LifecycleOwner) = scheduleUnload(30_000)
        })
    }

    fun modelFile(): File? = Prefs.get(app).modelPath?.let(::File)?.takeIf { it.exists() }

    private fun refreshIdleState() {
        if (engine == null) {
            _state.value = if (modelFile() == null) AiState(AiStatus.NO_MODEL) else AiState(AiStatus.UNLOADED)
        }
    }

    fun onModelChanged() {
        scope.launch { mutex.withLock { closeEngine() } ; refreshIdleState() }
    }

    // --- Cuándo se puede usar ---

    /** Devuelve el motivo por el que ahora NO conviene cargar la IA, o null si se puede. */
    fun blocker(use: AiUse): String? {
        if (modelFile() == null) return "No hay ningún modelo importado"
        if (callActive) return "Hay una llamada en curso"
        val pm = app.getSystemService(PowerManager::class.java)
        if (pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) return "El móvil está demasiado caliente"
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.let {
            val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (l >= 0) l * 100 / s else 100
        } ?: 100
        val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        when (use) {
            AiUse.INTERACTIVE -> if (!charging && level <= 5) return "Batería muy baja ($level %)"
            AiUse.BACKGROUND -> {
                if (pm.isPowerSaveMode && !charging) return "Ahorro de batería activado"
                if (!charging && level < 50) return "Esperando a que el móvil se cargue"
                val am = app.getSystemService(ActivityManager::class.java)
                val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                if (mi.lowMemory) return "Poca memoria libre"
            }
        }
        return null
    }

    // --- Ciclo de vida del motor ---

    private fun backendFor(id: String): Backend = when (id) {
        "gpu" -> Backend.GPU()
        else -> Backend.CPU()
    }

    private var engineAudio = false
    private var audioSupportCache: Pair<String, Boolean>? = null

    /** ¿El modelo puesto entiende audio? (Gemma 4 E2B/E4B sí; los Qwen no.) */
    fun modelSupportsAudio(): Boolean {
        val f = modelFile() ?: return false
        audioSupportCache?.let { (path, v) -> if (path == f.absolutePath) return v }
        val v = runCatching { ModelInfo.from(f.absolutePath).use { it.inputModalities().audio } }.getOrDefault(false)
        audioSupportCache = f.absolutePath to v
        return v
    }

    private fun loadEngine(needAudio: Boolean = false) {
        val file = modelFile() ?: throw AiUnavailable("No hay ningún modelo importado")
        val wanted = Prefs.get(app).aiBackend
        if (needAudio && !modelSupportsAudio()) throw AiUnavailable("Este modelo no entiende audio: usa Gemma 4 E2B")
        if (engine != null && engineBackend == wanted && (!needAudio || engineAudio)) return
        closeEngine()
        pendingAudio = needAudio
        _state.value = AiState(AiStatus.LOADING, "Cargando ${file.name}…")
        val t0 = SystemClock.elapsedRealtime()
        val e = try {
            createEngine(file, wanted)
        } catch (t: Throwable) {
            if (wanted != "cpu") {
                // La GPU no ha podido con este modelo: se queda en CPU para no reintentarlo cada vez.
                Log.w(TAG, "Fallo con $wanted, pruebo con CPU", t)
                Prefs.get(app).aiBackend = "cpu"
                createEngine(file, "cpu").also { engineBackend = "cpu" }
            } else throw t
        }
        engine = e
        if (engineBackend == null) engineBackend = wanted
        val ms = SystemClock.elapsedRealtime() - t0
        _state.value = AiState(AiStatus.READY, "Lista (${engineBackend?.uppercase()}, cargada en ${ms / 100 / 10.0} s)", ms)
        Log.i(TAG, "Modelo cargado en $ms ms")
    }

    private var pendingAudio = false

    private fun createEngine(file: File, backend: String): Engine {
        engineBackend = null
        engineAudio = pendingAudio
        val cfg = EngineConfig(
            modelPath = file.absolutePath,
            backend = backendFor(backend),
            audioBackend = if (pendingAudio) Backend.CPU() else null,
            maxNumTokens = 4096,
            cacheDir = app.cacheDir.absolutePath,
        )
        return Engine(cfg).also { it.initialize() }
    }

    private fun closeEngine() {
        unloadJob?.cancel()
        engine?.let { runCatching { it.close() } }
        engine = null
        engineBackend = null
        engineAudio = false
        Runtime.getRuntime().gc()
    }

    /** Suelta el modelo y la memoria que ocupa. */
    fun unloadNow() {
        current?.runCatching { cancelProcess() }
        scope.launch {
            mutex.withLock { if (engine != null) { closeEngine(); Log.i(TAG, "Modelo descargado") } }
            refreshIdleState()
        }
    }

    private fun scheduleUnload(afterMs: Long) {
        if (!::app.isInitialized) return
        unloadJob?.cancel()
        unloadJob = scope.launch {
            delay(afterMs)
            mutex.withLock { if (engine != null) closeEngine() }
            refreshIdleState()
        }
    }

    private fun touch() = scheduleUnload(Prefs.get(app).aiUnloadMinutes * 60_000L)

    /** Al abrir el asistente: precarga para que la primera respuesta llegue antes. */
    fun prewarm() {
        if (blocker(AiUse.INTERACTIVE) != null || engine != null) return
        scope.launch {
            mutex.withLock {
                runCatching { loadEngine() }.onFailure { fail(it) }
            }
            if (engine != null) touch()
        }
    }

    fun onCallStarted() {
        callActive = true
        unloadNow()
    }

    fun onCallsEnded(context: Context) {
        callActive = false
        AiJobs.processNotesSoon(context)
    }

    fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            unloadNow()
        }
    }

    private fun fail(t: Throwable) {
        Log.e(TAG, "Error de la IA", t)
        closeEngine()
        _state.value = AiState(AiStatus.ERROR, t.message ?: t.javaClass.simpleName)
    }

    // --- Generar ---

    /**
     * Genera una respuesta. Carga el modelo si hace falta y programa su descarga.
     * @param history pares (usuario, modelo) anteriores de la conversación
     */
    suspend fun generate(
        system: String,
        prompt: String,
        use: AiUse,
        history: List<Pair<String, String>> = emptyList(),
        maxTokens: Int = 400,
        temperature: Double = 0.6,
        /** Audio WAV (16 kHz, mono) que el modelo debe escuchar junto al [prompt]. */
        audio: ByteArray? = null,
        onPartial: ((String) -> Unit)? = null,
    ): String = withContext(dispatcher) {
        blocker(use)?.let { throw AiUnavailable(it) }
        mutex.withLock {
            try {
                loadEngine(needAudio = audio != null)
            } catch (u: AiUnavailable) {
                throw u
            } catch (t: Throwable) {
                fail(t); throw AiUnavailable("No se pudo cargar el modelo: ${t.message}")
            }
            val e = engine!!
            _state.value = _state.value.copy(status = AiStatus.GENERATING)
            val initial = history.flatMap { (u, m) -> listOf(Message.user(u), Message.model(m)) }
            val conv = e.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(system),
                    initialMessages = initial,
                    samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = temperature),
                    maxOutputToken = maxTokens,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                )
            )
            current = conv
            var acc = ""
            try {
                val flow = if (audio != null) {
                    conv.sendMessageAsync(Message.user(Contents.of(Content.AudioBytes(audio), Content.Text(prompt))))
                } else conv.sendMessageAsync(prompt)
                flow.collect { msg ->
                    val chunk = msg.text()
                    acc = if (acc.isNotEmpty() && chunk.startsWith(acc)) chunk else acc + chunk
                    onPartial?.invoke(clean(acc))
                }
            } catch (t: Throwable) {
                if (acc.isEmpty()) {
                    _state.value = _state.value.copy(status = AiStatus.READY)
                    throw AiUnavailable(if (callActive) "Se ha parado por una llamada" else "Error al generar: ${t.message}")
                }
            } finally {
                current = null
                runCatching { conv.close() }
            }
            _state.value = _state.value.copy(status = AiStatus.READY)
            if (callActive) closeEngine()
            touch()
            clean(acc)
        }
    }

    private fun Message.text(): String =
        contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

    /** Quita los «pensamientos» de los modelos que razonan y espacios sobrantes. */
    fun clean(s: String): String {
        var out = s.replace(Regex("(?s)<think>.*?</think>"), "")
        val open = out.indexOf("<think>")
        if (open >= 0) out = out.substring(0, open)
        return out.trim()
    }
}

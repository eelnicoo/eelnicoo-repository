package com.eelnicoo.telefono.rec

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Se ejecuta DENTRO de Shizuku, en otro proceso y con los permisos de ADB
 * (usuario «shell»). Ese usuario sí tiene CAPTURE_AUDIO_OUTPUT, así que puede
 * grabar la fuente VOICE_CALL: las dos voces de la llamada, sin altavoz.
 * Escribe en el archivo que le pasa la app (por descriptor).
 */
class ShizukuRecorderService : IRecorderService.Stub {
    private val context: Context?
    private var recorder: MediaRecorder? = null

    constructor() { context = null }
    constructor(context: Context) { this.context = context }

    override fun destroy() {
        stop()
        exitProcess(0)
    }

    /**
     * Contexto con el paquete «com.android.shell»: Shizuku nos da uno con el nombre de
     * nuestra app pero corriendo como usuario shell, y Android rechaza grabar si el
     * paquete no es de ese usuario.
     */
    private fun shellContext(): Context? = runCatching {
        val base = context ?: run {
            // Sin contexto de Shizuku: se saca el del sistema de este proceso.
            val at = Class.forName("android.app.ActivityThread")
            val cur = at.getMethod("currentActivityThread").invoke(null) ?: at.getMethod("systemMain").invoke(null)
            at.getMethod("getSystemContext").invoke(cur) as Context
        }
        base.createPackageContext("com.android.shell", 0)
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun build(ctx: Context?, file: ParcelFileDescriptor): MediaRecorder {
        val r = if (ctx != null) MediaRecorder(ctx) else MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_CALL)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16000)
            r.setAudioEncodingBitRate(32000)
            r.setOutputFile(file.fileDescriptor)
            r.prepare()
            r.start()
            return r
        } catch (t: Throwable) {
            runCatching { r.release() }
            throw t
        }
    }

    override fun start(file: ParcelFileDescriptor): String? {
        stop()
        val errors = ArrayList<String>()
        try {
            // Se prueba primero como «shell», luego con lo que nos dé Shizuku.
            for ((label, ctx) in listOf("shell" to shellContext(), "app" to context, "sin contexto" to null)) {
                if (label != "sin contexto" && ctx == null) continue
                try {
                    // Cada intento empieza el archivo desde cero
                    runCatching { android.system.Os.ftruncate(file.fileDescriptor, 0); android.system.Os.lseek(file.fileDescriptor, 0, 0) }
                    recorder = build(ctx, file)
                    return null
                } catch (t: Throwable) {
                    errors += "$label: ${t.javaClass.simpleName}: ${t.message}"
                }
            }
            return errors.joinToString(" | ")
        } finally {
            runCatching { file.close() } // MediaRecorder ya tiene su propia copia del descriptor
        }
    }

    override fun info(): String {
        val uid = android.os.Process.myUid()
        val ctx = shellContext() ?: context
        val perm = runCatching {
            ctx?.checkSelfPermission("android.permission.CAPTURE_AUDIO_OUTPUT") == android.content.pm.PackageManager.PERMISSION_GRANTED
        }.getOrNull()
        return "uid=$uid · paquete=${ctx?.packageName ?: "?"} · grabar llamadas=" +
            when (perm) { true -> "sí"; false -> "no"; null -> "?" }
    }

    override fun stop() {
        recorder?.let { r ->
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        recorder = null
    }

    override fun maxAmplitude(): Int = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
}

/** El lado de la app: comprueba Shizuku, pide permiso y lanza el grabador. */
object ShizukuRecorder {
    private const val TAG = "ShizukuRecorder"
    const val REQUEST_CODE = 4711

    enum class Status { NOT_RUNNING, NO_PERMISSION, NO_CAPTURE_PERMISSION, READY }

    /** Cómo acabó el último intento: el archivo donde se graba (puede cambiar a .aac) o el error. */
    data class StartResult(val file: File?, val error: String?)

    private val _status = MutableStateFlow(Status.NOT_RUNNING)
    val status: StateFlow<Status> = _status

    /** Por qué no se pudo grabar con Shizuku la última vez (null si fue bien). */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    private lateinit var app: Context

    fun init(context: Context) {
        app = context.applicationContext
        runCatching {
            Shizuku.addBinderReceivedListenerSticky { refresh() }
            Shizuku.addBinderDeadListener { refresh() }
            Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        }
        refresh()
    }

    fun refresh(): Status {
        val s = runCatching {
            when {
                !Shizuku.pingBinder() || Shizuku.isPreV11() -> Status.NOT_RUNNING
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Status.NO_PERMISSION
                Shizuku.checkRemotePermission("android.permission.CAPTURE_AUDIO_OUTPUT") != PackageManager.PERMISSION_GRANTED ->
                    Status.NO_CAPTURE_PERMISSION
                else -> Status.READY
            }
        }.getOrDefault(Status.NOT_RUNNING)
        _status.value = s
        return s
    }

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(REQUEST_CODE) }
    }

    /** Ya no hace falta arrancar nada antes: el grabador se lanza en el momento. */
    fun warmUp() = Unit

    // --- Vía 1: el grabador como comando de ADB (funciona también en perfiles secundarios) ---

    @Volatile private var proc: Process? = null
    private var copier: Thread? = null
    @Volatile private var bytes = 0L
    @Volatile private var lastBytes = 0L

    private fun newProcess(vararg cmd: String): Process {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java,
        )
        m.isAccessible = true
        return m.invoke(null, cmd, null, null) as Process
    }

    private fun shellCommand(arg: String): Array<String> {
        val apk = app.applicationInfo.sourceDir
        val main = ShellRecorderMain::class.java.name
        return arrayOf("sh", "-c", "CLASSPATH='$apk' exec app_process /system/bin $main $arg")
    }

    /** Lee la primera línea de estado (LISTO / ERROR / INFO), con tiempo máximo. */
    private fun firstStatusLine(p: Process, timeoutMs: Long): String? {
        val result = arrayOfNulls<String>(1)
        val latch = CountDownLatch(1)
        Thread {
            runCatching {
                val r = p.errorStream.bufferedReader()
                while (true) {
                    val line = r.readLine() ?: break
                    if (line.startsWith("LISTO") || line.startsWith("ERROR") || line.startsWith("INFO")) {
                        result[0] = line; break
                    }
                }
            }
            latch.countDown()
        }.start()
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return result[0]
    }

    private fun startProcess(target: File): StartResult {
        val out = File(target.parentFile, target.nameWithoutExtension + ".aac")
        val p = runCatching { newProcess(*shellCommand("grabar")) }
            .getOrElse { return StartResult(null, "No se pudo lanzar el grabador: ${it.message}") }
        val status = firstStatusLine(p, 8000)
        if (status == null || !status.startsWith("LISTO")) {
            runCatching { p.destroy() }
            return StartResult(null, status?.removePrefix("ERROR ")?.trim() ?: "El grabador no ha contestado")
        }
        proc = p
        bytes = 0; lastBytes = 0
        copier = Thread {
            runCatching {
                out.outputStream().use { o ->
                    val buf = ByteArray(16 * 1024)
                    val input = p.inputStream
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        bytes += n
                    }
                }
            }
        }.apply { start() }
        target.delete()
        return StartResult(out, null)
    }

    private fun stopProcess() {
        val p = proc ?: return
        runCatching { p.outputStream.write("parar\n".toByteArray()); p.outputStream.flush() }
        runCatching { copier?.join(4000) }
        runCatching { p.destroy() }
        proc = null
        copier = null
    }

    // --- Vía 2 (plan B): servicio de Shizuku (UserService) ---

    @Volatile private var service: IRecorderService? = null
    private var bound = false
    @Volatile private var connected: CountDownLatch? = null

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(app.packageName, ShizukuRecorderService::class.java.name))
            .daemon(false).processNameSuffix("grabador").debuggable(false).version(2)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = binder?.takeIf { it.pingBinder() }?.let { IRecorderService.Stub.asInterface(it) }
            connected?.countDown()
        }
        override fun onServiceDisconnected(name: ComponentName?) { service = null; bound = false }
    }

    private fun awaitService(timeoutMs: Long): IRecorderService? {
        service?.let { return it }
        if (!bound) {
            runCatching {
                connected = CountDownLatch(1)
                Handler(Looper.getMainLooper()).post { runCatching { Shizuku.bindUserService(args, connection) } }
                bound = true
            }
        }
        connected?.await(timeoutMs, TimeUnit.MILLISECONDS)
        if (service == null) {
            // No arrancó: se suelta para reintentar de cero la próxima vez
            runCatching { Shizuku.unbindUserService(args, connection, true) }
            bound = false
        }
        return service
    }

    private fun startService(target: File): StartResult {
        val s = awaitService(6000) ?: return StartResult(null, "el servicio de Shizuku no arranca")
        val err = runCatching {
            val pfd = ParcelFileDescriptor.open(
                target,
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
            )
            pfd.use { s.start(it) }
        }.getOrElse { it.toString() }
        return if (err == null) StartResult(target, null) else StartResult(null, err)
    }

    // --- Lo que usa la app ---

    @Volatile private var mode = 0 // 0 nada, 1 comando, 2 servicio

    /** Graba la llamada. Llamar fuera del hilo principal. */
    fun start(target: File): StartResult {
        val st = refresh()
        if (st != Status.READY) return StartResult(null, "Shizuku no está listo ($st)").also { _lastError.value = it.error }
        val a = startProcess(target)
        if (a.error == null) { mode = 1; _lastError.value = null; return a }
        Log.w(TAG, "Vía comando: ${a.error}")
        val b = startService(target)
        if (b.error == null) { mode = 2; _lastError.value = null; return b }
        val msg = "${a.error} · plan B: ${b.error}"
        _lastError.value = msg
        return StartResult(null, msg)
    }

    fun stop() {
        when (mode) {
            1 -> stopProcess()
            2 -> runCatching { service?.stop() }
        }
        mode = 0
    }

    /** Algo parecido al volumen: con la vía de comando, si llegan datos nuevos. */
    fun maxAmplitude(): Int = when (mode) {
        1 -> { val b = bytes; val moving = b > lastBytes; lastBytes = b; if (moving) 1000 else 0 }
        2 -> runCatching { service?.maxAmplitude() ?: -1 }.getOrDefault(-1)
        else -> -1
    }

    fun release() {
        if (bound) runCatching { Shizuku.unbindUserService(args, connection, true) }
        bound = false
        service = null
    }

    /**
     * Ejecuta un comando de shell con los permisos de ADB y devuelve lo que escribe
     * (o null si Shizuku no está listo). Llamar fuera del hilo principal.
     */
    fun shell(command: String, timeoutMs: Long = 10000): String? {
        if (refresh() == Status.NOT_RUNNING || refresh() == Status.NO_PERMISSION) return null
        val p = runCatching { newProcess("sh", "-c", command) }.getOrNull() ?: return null
        val out = StringBuilder()
        val t = Thread {
            runCatching { p.inputStream.bufferedReader().forEachLine { out.appendLine(it) } }
        }.apply { start() }
        val e = Thread {
            runCatching { p.errorStream.bufferedReader().forEachLine { synchronized(out) { out.appendLine(it) } } }
        }.apply { start() }
        t.join(timeoutMs); e.join(500)
        runCatching { p.destroy() }
        return synchronized(out) { out.toString() }
    }

    /** Para el botón «Probar Shizuku» de Ajustes. Llamar fuera del hilo principal. */
    fun diagnose(): String {
        when (refresh()) {
            Status.NOT_RUNNING -> return "Shizuku no está en marcha"
            Status.NO_PERMISSION -> return "Falta darle permiso a Teléfono en Shizuku"
            else -> Unit
        }
        val p = runCatching { newProcess(*shellCommand("comprobar")) }
            .getOrElse { return "No se pudo lanzar el grabador: ${it.message}" }
        val line = firstStatusLine(p, 8000)
        runCatching { p.destroy() }
        return when {
            line == null -> "El grabador no ha contestado"
            line.startsWith("INFO") -> "Grabador en marcha · " + line.removePrefix("INFO").trim()
            else -> line
        }
    }
}

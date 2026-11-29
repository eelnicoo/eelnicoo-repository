package com.eelnicoo.telefono.rec

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.IBinder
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

    @Suppress("DEPRECATION")
    override fun start(file: ParcelFileDescriptor): String? {
        stop()
        return try {
            val r = if (context != null) MediaRecorder(context) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_CALL)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16000)
            r.setAudioEncodingBitRate(32000)
            r.setOutputFile(file.fileDescriptor)
            r.prepare()
            r.start()
            recorder = r
            null
        } catch (t: Throwable) {
            recorder?.runCatching { release() }
            recorder = null
            t.toString()
        } finally {
            runCatching { file.close() } // MediaRecorder ya tiene su propia copia del descriptor
        }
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

/** El lado de la app: comprueba Shizuku, pide permiso y habla con el servicio de grabación. */
object ShizukuRecorder {
    private const val TAG = "ShizukuRecorder"
    const val REQUEST_CODE = 4711

    enum class Status { NOT_RUNNING, NO_PERMISSION, NO_CAPTURE_PERMISSION, READY }

    private val _status = MutableStateFlow(Status.NOT_RUNNING)
    val status: StateFlow<Status> = _status

    @Volatile private var service: IRecorderService? = null
    private var bound = false
    private lateinit var app: Context

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(app.packageName, ShizukuRecorderService::class.java.name))
            .daemon(false)
            .processNameSuffix("grabador")
            .debuggable(false)
            .version(1)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = binder?.takeIf { it.pingBinder() }?.let { IRecorderService.Stub.asInterface(it) }
            connected?.countDown()
        }
        override fun onServiceDisconnected(name: ComponentName?) { service = null; bound = false }
    }
    @Volatile private var connected: CountDownLatch? = null

    fun init(context: Context) {
        app = context.applicationContext
        runCatching {
            Shizuku.addBinderReceivedListenerSticky { refresh() }
            Shizuku.addBinderDeadListener { service = null; bound = false; refresh() }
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

    /** Arranca el proceso de grabación de antemano (tarda un segundo), para tenerlo listo al descolgar. */
    fun warmUp() {
        if (refresh() != Status.READY || bound) return
        runCatching {
            connected = CountDownLatch(1)
            Shizuku.bindUserService(args, connection)
            bound = true
        }.onFailure { Log.w(TAG, "No se pudo arrancar el servicio de Shizuku", it) }
    }

    /** Espera (como mucho [timeoutMs]) a que el servicio esté listo. Llamar fuera del hilo principal. */
    private fun awaitService(timeoutMs: Long): IRecorderService? {
        service?.let { return it }
        warmUp()
        connected?.await(timeoutMs, TimeUnit.MILLISECONDS)
        return service
    }

    /** Graba la llamada en [file]. Devuelve null si va bien, o el motivo por el que no. */
    fun start(file: File, timeoutMs: Long = 3000): String? {
        if (refresh() != Status.READY) return "Shizuku no está listo"
        val s = awaitService(timeoutMs) ?: return "El servicio de Shizuku no ha respondido"
        return runCatching {
            val pfd = ParcelFileDescriptor.open(
                file,
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
            )
            pfd.use { s.start(it) }
        }.getOrElse { it.toString() }
    }

    fun stop() { runCatching { service?.stop() } }

    fun maxAmplitude(): Int = runCatching { service?.maxAmplitude() ?: -1 }.getOrDefault(-1)

    /** Cierra el proceso de grabación cuando no hay llamadas (no hace falta tenerlo abierto). */
    fun release() {
        if (!bound) return
        runCatching { Shizuku.unbindUserService(args, connection, true) }
        bound = false
        service = null
    }
}

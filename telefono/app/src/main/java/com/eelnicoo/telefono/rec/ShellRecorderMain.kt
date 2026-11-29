package com.eelnicoo.telefono.rec

import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Looper
import android.os.Process
import java.io.BufferedReader
import java.io.FileDescriptor
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Programa que Shizuku ejecuta como comando de ADB (`app_process`), con el
 * usuario «shell», que sí puede grabar el audio de la llamada (VOICE_CALL).
 *
 * - `grabar`: graba en AAC (ADTS) y lo escribe por la salida estándar; la app lo
 *   recoge y lo guarda. Para al recibir una línea por la entrada estándar.
 * - `comprobar`: dice por la salida de error con qué usuario corre y si tiene el permiso.
 *
 * Los mensajes de estado van SIEMPRE por la salida de error (la estándar es el audio).
 */
object ShellRecorderMain {

    private fun shellContext(): Context? = runCatching {
        if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
        val at = Class.forName("android.app.ActivityThread")
        val thread = at.getMethod("systemMain").invoke(null)
        val system = at.getMethod("getSystemContext").invoke(thread) as Context
        system.createPackageContext("com.android.shell", 0)
    }.getOrNull()

    @JvmStatic
    fun main(args: Array<String>) {
        val err = System.err
        try {
            val ctx = shellContext()
            when (args.firstOrNull()) {
                "comprobar" -> {
                    val perm = ctx?.checkSelfPermission("android.permission.CAPTURE_AUDIO_OUTPUT")
                    err.println(
                        "INFO uid=${Process.myUid()} · paquete=${ctx?.packageName ?: "?"} · grabar llamadas=" +
                            when (perm) { PackageManager.PERMISSION_GRANTED -> "sí"; null -> "?"; else -> "no" }
                    )
                }
                else -> {
                    @Suppress("DEPRECATION")
                    val r = if (ctx != null) MediaRecorder(ctx) else MediaRecorder()
                    r.setAudioSource(MediaRecorder.AudioSource.VOICE_CALL)
                    r.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS) // se puede escribir en una tubería
                    r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    r.setAudioChannels(1)
                    r.setAudioSamplingRate(16000)
                    r.setAudioEncodingBitRate(32000)
                    r.setOutputFile(FileDescriptor.out)
                    r.prepare()
                    r.start()
                    err.println("LISTO")
                    err.flush()
                    // Espera la orden de parar (o que la app cierre la tubería)
                    runCatching { BufferedReader(InputStreamReader(System.`in`)).readLine() }
                    runCatching { r.stop() }
                    r.release()
                    err.println("FIN")
                }
            }
        } catch (t: Throwable) {
            err.println("ERROR ${t.javaClass.simpleName}: ${t.message}")
        }
        err.flush()
        exitProcess(0)
    }
}

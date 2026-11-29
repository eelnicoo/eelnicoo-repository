package com.eelnicoo.telefono.rec

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.eelnicoo.telefono.MainActivity
import com.eelnicoo.telefono.R
import com.eelnicoo.telefono.call.CallManager
import com.eelnicoo.telefono.data.Phonebook
import com.eelnicoo.telefono.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Graba el micrófono durante la llamada.
 *
 * Android no deja a las apps normales grabar el audio de la llamada en sí (la
 * voz del otro): eso solo pueden las apps del sistema. Lo que sí deja es grabar
 * el micrófono durante la llamada si la app tiene un servicio de accesibilidad
 * activo. Tu voz se graba siempre; la de la otra persona, solo si está el
 * altavoz puesto (por eso existe la opción «Altavoz al grabar»).
 */
object CallRecorder {
    data class Active(
        val file: File,
        val number: String,
        val name: String?,
        val incoming: Boolean,
        val auto: Boolean,
        val startedAt: Long,
        val startedElapsed: Long,
        /** true si se graba la llamada de verdad (Shizuku); false si solo el micrófono. */
        val bothSides: Boolean = false,
    )

    private val _active = MutableStateFlow<Active?>(null)
    val active: StateFlow<Active?> = _active

    /** true si Android está mandando silencio a la grabación (falta el permiso de accesibilidad). */
    private val _silenced = MutableStateFlow(false)
    val silenced: StateFlow<Boolean> = _silenced

    internal fun setActive(a: Active?) { _active.value = a }
    internal fun setSilenced(v: Boolean) { _silenced.value = v }

    fun canRecord(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun accessibilityEnabled(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val me = ComponentName(ctx, RecorderAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** ¿Se graba sola esta llamada según los ajustes? */
    fun shouldAutoRecord(ctx: Context, number: String, isContact: Boolean): Boolean {
        val p = Prefs.get(ctx)
        if (!p.recordCalls) return false
        val k = Phonebook.key(number)
        if (k.isNotEmpty() && p.neverRecord.any { Phonebook.key(it.first) == k }) return false
        return when (p.autoRecord) {
            "todas" -> true
            "desconocidos" -> !isContact
            else -> false
        }
    }

    fun start(ctx: Context, number: String, name: String?, incoming: Boolean, auto: Boolean): Boolean {
        if (_active.value != null || !canRecord(ctx)) return false
        val i = Intent(ctx, RecordingService::class.java).setAction(RecordingService.ACTION_START)
            .putExtra("number", number).putExtra("name", name).putExtra("incoming", incoming).putExtra("auto", auto)
        return runCatching { ctx.startForegroundService(i) }.isSuccess
    }

    fun stop(ctx: Context) {
        if (_active.value == null) return
        runCatching { ctx.startService(Intent(ctx, RecordingService::class.java).setAction(RecordingService.ACTION_STOP)) }
    }
}

/** Servicio en primer plano que mantiene la grabación (obligatorio en Android para usar el micrófono). */
class RecordingService : Service() {
    private var recorder: MediaRecorder? = null
    private var shizukuMode = false
    @Volatile private var stopRequested = false
    private val handler = Handler(Looper.getMainLooper())
    private var quietSince = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin(intent)
            ACTION_STOP -> finish()
        }
        return START_NOT_STICKY
    }

    private fun channel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Grabando llamada", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun notification(text: String): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rec)
            .setContentTitle("Grabando la llamada")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(MainActivity.pendingIntent(this, MainActivity.TAB_ASSISTANT))
            .build()

    private fun begin(intent: Intent) {
        stopRequested = false
        channel()
        val number = intent.getStringExtra("number").orEmpty()
        val name = intent.getStringExtra("name")
        val incoming = intent.getBooleanExtra("incoming", true)
        val auto = intent.getBooleanExtra("auto", false)
        val who = name ?: Phonebook.format(number)
        runCatching {
            startForeground(NOTIF_ID, notification(who), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        }.onFailure { Log.w(TAG, "No se pudo pasar a primer plano", it); stopSelf(); return }

        val file = Recordings.newFile(this, number, name, incoming)
        val prefs = Prefs.get(this)
        // Fuera del hilo principal: arrancar Shizuku puede tardar un segundo.
        Thread {
            // 1) Con Shizuku: la llamada de verdad, las dos voces.
            var both = false
            var file = file
            if (prefs.useShizuku) {
                val r = ShizukuRecorder.start(file)
                if (r.error == null && r.file != null) { both = true; file = r.file }
                else Log.w(TAG, "Shizuku no ha podido grabar: ${r.error}")
            }
            // 2) Si no, el micrófono. VOICE_RECOGNITION capta casi sin filtrar (el altavoz se oye).
            val rec = if (both) null else listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
                .firstNotNullOfOrNull { src ->
                    runCatching {
                        MediaRecorder(this).apply {
                            setAudioSource(src)
                            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                            setAudioChannels(1)
                            setAudioSamplingRate(16000) // voz: 16 kHz sobra y es lo que escucha la IA
                            setAudioEncodingBitRate(32000)
                            setOutputFile(file.absolutePath)
                            prepare()
                            start()
                        }
                    }.onFailure { Log.w(TAG, "Fuente $src no disponible", it) }.getOrNull()
                }
            handler.post {
                if (stopRequested) {
                    // Se colgó mientras se preparaba la grabación
                    if (both) { ShizukuRecorder.stop(); ShizukuRecorder.release() }
                    rec?.runCatching { stop() }; rec?.release(); file.delete()
                    stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return@post
                }
                if (!both && rec == null) { file.delete(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return@post }
                recorder = rec
                shizukuMode = both
                if (!both && prefs.speakerWhenRecording) CallManager.setSpeaker(true)
                CallRecorder.setActive(
                    CallRecorder.Active(file, number, name, incoming, auto, System.currentTimeMillis(), SystemClock.elapsedRealtime(), both)
                )
                getSystemService(NotificationManager::class.java).notify(
                    NOTIF_ID, notification(who + if (both) " · las dos voces" else " · solo micrófono"),
                )
                quietSince = 0L
                handler.post(watch)
            }
        }.start()
    }

    /** Comprueba cada segundo si Android está silenciando la grabación. */
    private val watch = object : Runnable {
        override fun run() {
            val r = recorder
            if (r == null && !shizukuMode) return
            val silencedByPolicy = r != null && runCatching { r.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)
            val amp = if (shizukuMode) ShizukuRecorder.maxAmplitude().let { if (it < 0) 1 else it }
            else runCatching { r!!.maxAmplitude }.getOrDefault(1)
            val now = SystemClock.elapsedRealtime()
            if (amp == 0) { if (quietSince == 0L) quietSince = now } else quietSince = 0L
            CallRecorder.setSilenced(silencedByPolicy || (quietSince > 0 && now - quietSince > 4000))
            handler.postDelayed(this, 1000)
        }
    }

    private fun finish() {
        stopRequested = true
        handler.removeCallbacks(watch)
        val a = CallRecorder.active.value
        if (shizukuMode) { ShizukuRecorder.stop(); ShizukuRecorder.release() }
        shizukuMode = false
        recorder?.runCatching { stop() }
        recorder?.release()
        recorder = null
        CallRecorder.setActive(null)
        CallRecorder.setSilenced(false)
        if (a != null && a.file.exists() && a.file.length() > 2000) {
            val dur = SystemClock.elapsedRealtime() - a.startedElapsed
            Recordings.add(this, a.file, a.number, a.name, a.startedAt, dur, a.incoming, a.auto)
            if (Prefs.get(this).autoAnalyzeRecordings) RecordingJobs.analyzeWhenCharging(this)
            runCatching { com.eelnicoo.telefono.ai.ModelsProvider.notifyChanged(this) }
            val n = Notification.Builder(this, com.eelnicoo.telefono.call.CallNotifications.CH_NOTES)
                .setSmallIcon(R.drawable.ic_stat_rec)
                .setContentTitle("Llamada grabada · ${a.name ?: Phonebook.format(a.number)}")
                .setContentText("Toca para escucharla o para que la IA te la resuma")
                .setAutoCancel(true)
                .setTimeoutAfter(30 * 60 * 1000L)
                .setContentIntent(MainActivity.pendingIntent(this, MainActivity.TAB_ASSISTANT))
                .build()
            getSystemService(NotificationManager::class.java).notify(7, n)
        } else {
            a?.file?.delete()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (recorder != null || shizukuMode) finish()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.eelnicoo.telefono.REC_START"
        const val ACTION_STOP = "com.eelnicoo.telefono.REC_STOP"
        private const val CHANNEL = "grabacion"
        private const val NOTIF_ID = 6
        private const val TAG = "CallRecorder"
    }
}

/**
 * Servicio de accesibilidad «vacío»: no lee la pantalla ni lo que escribes.
 * Solo existe porque Android permite grabar el micrófono durante una llamada a
 * las apps que tienen uno activo.
 */
class RecorderAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}

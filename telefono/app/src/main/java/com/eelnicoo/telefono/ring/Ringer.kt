package com.eelnicoo.telefono.ring

import android.app.NotificationManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import com.eelnicoo.telefono.R
import com.eelnicoo.telefono.data.Prefs

/**
 * Suena y vibra cuando entra una llamada. La app se encarga del timbre ella
 * misma (IN_CALL_SERVICE_RINGING), así que aquí se respetan el modo silencio,
 * No molestar y los ajustes de vibración, igual que haría el sistema.
 */
class Ringer(private val context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val prefs = Prefs.get(context)
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var flip: FlipDetector? = null
    var isRinging = false
        private set

    /**
     * @param handle número que llama (para comprobar No molestar)
     * @param silent si el filtro de llamadas pidió que suene en silencio
     */
    fun start(handle: Uri?, silent: Boolean) {
        if (isRinging) return
        if (silent || !allowedByDnd(handle)) {
            Log.i(TAG, "Llamada silenciada (filtro o No molestar)")
            return
        }
        isRinging = true
        val mode = audio.ringerMode
        val ringVolume = audio.getStreamVolume(AudioManager.STREAM_RING)
        val playSound = mode == AudioManager.RINGER_MODE_NORMAL && ringVolume > 0
        val vibrate = when (mode) {
            AudioManager.RINGER_MODE_NORMAL -> prefs.vibrateWhenRinging
            AudioManager.RINGER_MODE_VIBRATE -> prefs.vibrateWhenSilent
            else -> false
        }
        if (playSound) startSound()
        if (vibrate) startVibration(prefs.vibrationPattern, prefs.vibrationIntensity)
        if (prefs.flipToSilence && (playSound || vibrate)) {
            flip = FlipDetector(context) { silence() }.also { it.start() }
        }
    }

    /** Calla el timbre pero la llamada sigue entrando (botón de volumen, boca abajo...). */
    fun silence() = stop()

    fun stop() {
        isRinging = false
        flip?.stop(); flip = null
        player?.runCatching { stop(); release() }
        player = null
        vibrator.cancel()
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
    }

    private fun allowedByDnd(handle: Uri?): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java)
        val filter = nm.currentInterruptionFilter
        if (filter == NotificationManager.INTERRUPTION_FILTER_ALL) return true
        if (handle == null) return false
        // Pregunta al sistema si este número puede saltarse No molestar (contactos permitidos, repetidas...).
        return runCatching { nm.matchesCallFilter(handle) }.getOrElse {
            filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY &&
                com.eelnicoo.telefono.data.Phonebook.isContact(context, handle.schemeSpecificPart)
        }
    }

    private fun startSound() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs).build().also { audio.requestAudioFocus(it) }
        val uri = resolveRingtone(context, prefs.ringtoneUri)
        player = createPlayer(uri, attrs) ?: createPlayer(builtinUri(context), attrs)
    }

    private fun createPlayer(uri: Uri, attrs: AudioAttributes): MediaPlayer? = runCatching {
        MediaPlayer().apply {
            setAudioAttributes(attrs)
            setDataSource(context, uri)
            isLooping = true
            prepare()
            start()
        }
    }.onFailure { Log.w(TAG, "No se pudo reproducir $uri", it) }.getOrNull()

    private fun startVibration(patternId: String, intensity: Int) {
        if (!vibrator.hasVibrator()) return
        val p = VibrationPatterns.byId(patternId)
        val amps = VibrationPatterns.scaled(p, intensity)
        val effect = if (vibrator.hasAmplitudeControl()) {
            VibrationEffect.createWaveform(p.timings, amps, 0)
        } else {
            // Sin control de amplitud: un tramo «apagado» y otro «encendido», empezando por apagado.
            val t = longArrayOf(0) + p.timings
            VibrationEffect.createWaveform(t, 1)
        }
        vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_RINGTONE))
    }

    companion object {
        private const val TAG = "Ringer"

        fun builtinUri(context: Context): Uri =
            Uri.parse("android.resource://${context.packageName}/${R.raw.marimba_telefono}")

        fun resolveRingtone(context: Context, pref: String?): Uri = when (pref) {
            null -> builtinUri(context)
            "system" -> RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE)
                ?: builtinUri(context)
            else -> Uri.parse(pref)
        }

        /** Para el botón «Probar» de Ajustes: vibra ~4 s con el patrón elegido. */
        fun preview(context: Context, patternId: String, intensity: Int) {
            val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
            val p = VibrationPatterns.byId(patternId)
            val amps = VibrationPatterns.scaled(p, intensity)
            // Repite el patrón hasta llenar unos 4 segundos.
            val t = ArrayList<Long>(); val a = ArrayList<Int>()
            var total = 0L
            while (total < 4000) {
                for (i in p.timings.indices) { t += p.timings[i]; a += amps[i]; total += p.timings[i] }
            }
            vibrator.vibrate(
                VibrationEffect.createWaveform(t.toLongArray(), a.toIntArray(), -1),
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_RINGTONE),
            )
        }

        fun stopPreview(context: Context) =
            context.getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
    }
}

/** Detecta cuando pones el móvil boca abajo mientras suena (como «Girar para silenciar»). */
private class FlipDetector(context: Context, private val onFlip: () -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var faceUpSeen = false
    private var faceDownSince = 0L
    private var fired = false

    fun start() {
        sensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    fun stop() = sm.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        val z = e.values[2]
        if (z > 3f) faceUpSeen = true
        if (faceUpSeen && z < -8.5f) {
            val now = SystemClock.elapsedRealtime()
            if (faceDownSince == 0L) faceDownSince = now
            if (!fired && now - faceDownSince > 500) { fired = true; onFlip() }
        } else {
            faceDownSince = 0L
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

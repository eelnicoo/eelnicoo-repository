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
import android.os.Vibrator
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
        // Dos vibraciones distintas: una para el modo sonido y otra para el modo vibración.
        val pattern = if (mode == AudioManager.RINGER_MODE_NORMAL)
            VibrationPatterns.byId(prefs.vibrationPatternRing, VibrationPatterns.IPHONE_TONE)
        else VibrationPatterns.byId(prefs.vibrationPatternSilent, VibrationPatterns.IPHONE)
        val intensity = prefs.vibrationIntensity
        // Si la vibración va nota a nota con el tono, se reinicia cada vez que el tono vuelve a empezar.
        val sync = playSound && vibrate && pattern.syncWithTone
        if (playSound) startSound(loop = !sync)
        val p = player
        if (vibrate) {
            if (sync && p != null) {
                vibrateOnce(vibrator, pattern, intensity)
                p.setOnCompletionListener { mp ->
                    if (!isRinging) return@setOnCompletionListener
                    mp.seekTo(0); mp.start()
                    vibrateOnce(vibrator, pattern, intensity)
                }
            } else {
                vibrateRepeating(vibrator, pattern, intensity)
            }
        }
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

    private fun startSound(loop: Boolean) {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs).build().also { audio.requestAudioFocus(it) }
        val uri = resolveRingtone(context, prefs.ringtoneUri)
        player = createPlayer(context, uri, attrs, loop) ?: createPlayer(context, builtinUri(context), attrs, loop)
    }

    companion object {
        private const val TAG = "Ringer"

        private val ringAttrs get() = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_RINGTONE)

        fun createPlayer(context: Context, uri: Uri, attrs: AudioAttributes, loop: Boolean): MediaPlayer? = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(attrs)
                setDataSource(context, uri)
                isLooping = loop
                prepare()
                start()
            }
        }.onFailure { Log.w(TAG, "No se pudo reproducir $uri", it) }.getOrNull()

        private fun effect(v: Vibrator, p: VibrationPatterns.Pattern, intensity: Int, repeat: Int): VibrationEffect {
            if (v.hasAmplitudeControl()) {
                return VibrationEffect.createWaveform(p.timings, VibrationPatterns.scaled(p, intensity), repeat)
            }
            // Sin control de amplitud: se juntan los tramos en «apagado/encendido», empezando por apagado.
            val t = ArrayList<Long>()
            var on = false
            var acc = 0L
            for (i in p.timings.indices) {
                val isOn = p.amplitudes[i] > 0
                if (isOn != on) { t += acc; acc = 0; on = isOn }
                acc += p.timings[i]
            }
            t += acc
            return VibrationEffect.createWaveform(t.toLongArray(), if (repeat >= 0) 0 else -1)
        }

        fun vibrateRepeating(v: Vibrator, p: VibrationPatterns.Pattern, intensity: Int) {
            if (v.hasVibrator()) v.vibrate(effect(v, p, intensity, 0), ringAttrs)
        }

        fun vibrateOnce(v: Vibrator, p: VibrationPatterns.Pattern, intensity: Int) {
            if (v.hasVibrator()) v.vibrate(effect(v, p, intensity, -1), ringAttrs)
        }

        fun builtinUri(context: Context): Uri =
            Uri.parse("android.resource://${context.packageName}/${R.raw.marimba_telefono}")

        fun resolveRingtone(context: Context, pref: String?): Uri = when (pref) {
            null -> builtinUri(context)
            "system" -> RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE)
                ?: builtinUri(context)
            else -> Uri.parse(pref)
        }

        /**
         * Para el botón «Probar» de Ajustes. Con [withTone] suena el tono elegido a la vez
         * (para comprobar que la vibración sincronizada cuadra); devuelve el reproductor para pararlo.
         */
        fun preview(context: Context, patternId: String, intensity: Int, withTone: Boolean = false): MediaPlayer? {
            val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
            val p = VibrationPatterns.byId(patternId)
            if (withTone) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                val mp = createPlayer(context, resolveRingtone(context, Prefs.get(context).ringtoneUri), attrs, false)
                vibrateOnce(vibrator, p, intensity)
                return mp?.apply { setOnCompletionListener { it.release(); vibrator.cancel() } }
            }
            vibrateOnce(vibrator, p, intensity)
            return null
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

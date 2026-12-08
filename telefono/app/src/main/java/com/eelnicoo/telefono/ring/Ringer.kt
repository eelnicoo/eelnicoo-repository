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
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.eelnicoo.telefono.R
import com.eelnicoo.telefono.data.Prefs
import kotlin.concurrent.thread

/**
 * Suena y vibra cuando entra una llamada. La app se encarga del timbre ella
 * misma (IN_CALL_SERVICE_RINGING), así que aquí se respetan el modo silencio,
 * No molestar y los ajustes de vibración, igual que haría el sistema.
 *
 * Hay dos vibraciones: una para el modo sonido y otra para el modo vibración.
 */
class Ringer(private val context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val prefs = Prefs.get(context)
    private var player: MediaPlayer? = null
    private var sync: ToneSync? = null
    private var focus: AudioFocusRequest? = null
    private var flip: FlipDetector? = null
    private var vibSound: VibrationSound? = null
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
        val pattern = if (mode == AudioManager.RINGER_MODE_NORMAL)
            VibrationPatterns.byId(prefs.vibrationPatternRing, VibrationPatterns.TONE)
        else VibrationPatterns.byId(prefs.vibrationPatternSilent, VibrationPatterns.IPHONE)
        val intensity = prefs.vibrationIntensity
        val toneUri = resolveRingtone(context, prefs.ringtoneUri)

        if (playSound) startSound(toneUri)
        if (vibrate) {
            if (pattern.id == VibrationPatterns.TONE_ID) {
                val rhythm = ToneRhythms.cached(context, toneUri)
                val p = player
                when {
                    rhythm == null -> {
                        // Aún no se ha analizado este tono: se analiza para la próxima y ahora va la del vídeo.
                        vibrateWithSound(VibrationPatterns.IPHONE, intensity, prefs.hdVibration, mode)
                        thread(name = "analiza-tono") { ToneRhythms.analyze(context, toneUri) }
                    }
                    p != null -> sync = ToneSync(p, rhythm, vibrator, intensity).also { it.start() }
                    else -> vibrateWithSound(rhythm.asPattern(), intensity, false, mode)
                }
            } else {
                vibrateWithSound(pattern, intensity, prefs.hdVibration, mode)
            }
        }
        if (prefs.flipToSilence && (playSound || vibrate)) {
            flip = FlipDetector(context) { silence() }.also { it.start() }
        }
    }

    /** Vibra y, en modo vibración, el altavoz la acompaña muy bajito (si está activado). */
    private fun vibrateWithSound(p: VibrationPatterns.Pattern, intensity: Int, hd: Boolean, mode: Int) {
        if (mode == AudioManager.RINGER_MODE_VIBRATE && prefs.vibrationSound) {
            vibSound = VibrationSound.prepare(context, vibrator, p, usesHd(vibrator, p, hd), prefs.vibrationSoundLevel, loop = true)
            vibSound?.play()
        }
        vibrateRepeating(vibrator, p, intensity, hd)
    }

    /** Calla el timbre pero la llamada sigue entrando (botón de volumen, boca abajo...). */
    fun silence() = stop()

    fun stop() {
        isRinging = false
        flip?.stop(); flip = null
        sync?.finish(); sync = null
        vibSound?.stop(); vibSound = null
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

    private fun startSound(uri: Uri) {
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(RING_AUDIO).build().also { audio.requestAudioFocus(it) }
        player = createPlayer(context, uri, loop = true) ?: createPlayer(context, builtinUri(context), loop = true)
    }

    companion object {
        private const val TAG = "Ringer"

        val RING_AUDIO: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        private val ringAttrs get() = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_RINGTONE)

        fun createPlayer(context: Context, uri: Uri, loop: Boolean): MediaPlayer? = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(RING_AUDIO)
                setDataSource(context, uri)
                isLooping = loop
                prepare()
                start()
            }
        }.onFailure { Log.w(TAG, "No se pudo reproducir $uri", it) }.getOrNull()

        fun effect(v: Vibrator, timings: LongArray, amplitudes: IntArray, intensity: Int, repeat: Int): VibrationEffect {
            val amps = VibrationPatterns.scaled(amplitudes, intensity)
            if (v.hasAmplitudeControl()) return VibrationEffect.createWaveform(timings, amps, repeat)
            // Sin control de amplitud: se juntan los tramos en «apagado/encendido», empezando por apagado.
            val t = ArrayList<Long>()
            var on = false
            var acc = 0L
            for (i in timings.indices) {
                val isOn = amps[i] > 0
                if (isOn != on) { t += acc; acc = 0; on = isOn }
                acc += timings[i]
            }
            t += acc
            return VibrationEffect.createWaveform(t.toLongArray(), if (repeat >= 0) 0 else -1)
        }

        /** ¿Este móvil sabe hacer vibraciones con agudos y graves (Android 16)? */
        fun supportsHd(v: Vibrator): Boolean =
            Build.VERSION.SDK_INT >= 36 && runCatching { v.areEnvelopeEffectsSupported() }.getOrDefault(false)

        /** La versión con agudos y graves, o null si no se puede (y entonces va la normal). */
        private fun hdEffect(v: Vibrator, p: VibrationPatterns.Pattern, intensity: Int, repeat: Boolean): VibrationEffect? {
            val env = p.envelope ?: return null
            if (!supportsHd(v) || Build.VERSION.SDK_INT < 36) return null
            return runCatching {
                // Se adapta a los límites del motor: si un tramo es más largo de lo que admite, se parte;
                // si es más corto, se alarga. Si aun así no cabe, se usa la vibración normal.
                val info = v.envelopeEffectInfo
                val minD = info.minControlPointDurationMillis.coerceAtLeast(1)
                val maxD = info.maxControlPointDurationMillis
                if (minD > 30) return null // los golpes cortos no saldrían bien
                val f = intensity.coerceIn(10, 100) / 100f
                val pts = ArrayList<Triple<Float, Float, Long>>()
                var prevI = 0f
                var prevS = env.first().sharpness
                for (pt in env) {
                    val target = (pt.intensity * f).coerceIn(0f, 1f)
                    val d = pt.durationMs.coerceAtLeast(minD)
                    if (maxD in 1 until d) {
                        val n = ((d + maxD - 1) / maxD).toInt()
                        var used = 0L
                        for (k in 1..n) {
                            val frac = k / n.toFloat()
                            val dk = if (k == n) d - used else d / n
                            used += dk
                            pts += Triple(prevI + (target - prevI) * frac, prevS + (pt.sharpness - prevS) * frac, dk)
                        }
                    } else {
                        pts += Triple(target, pt.sharpness, d)
                    }
                    prevI = target; prevS = pt.sharpness
                }
                val total = pts.sumOf { it.third }
                if (info.maxDurationMillis in 1 until total) return null
                // Si el motor dice su curva de frecuencias, se le piden frecuencias exactas:
                // agudas en su frecuencia de máxima fuerza y golpes graves algo más abajo.
                val freqs = frequencies(v)
                val once = if (freqs != null) {
                    fun hz(sharp: Float) = sharpToHz(sharp, freqs)
                    val b = VibrationEffect.WaveformEnvelopeBuilder().setInitialFrequencyHz(hz(env.first().sharpness))
                    pts.forEach { (i, sh, d) -> b.addControlPoint(i, hz(sh), d) }
                    b.build()
                } else {
                    val b = VibrationEffect.BasicEnvelopeBuilder().setInitialSharpness(env.first().sharpness)
                    pts.forEach { (i, sh, d) -> b.addControlPoint(i, sh, d) }
                    b.build()
                }
                if (repeat) VibrationEffect.createRepeatingEffect(once) else once
            }.onFailure { Log.w(TAG, "Sin agudos y graves: ${it.message}") }.getOrNull()
        }

        /**
         * Agudeza → frecuencia: de la de los golpes (grave) a la de las agudas, sin saltos,
         * para que la aguda que «se tambalea» baje y suba de tono suave.
         */
        internal fun sharpToHz(sharp: Float, freqs: Triple<Float, Float, Float>): Float {
            val (aguda, grave, toque) = freqs
            if (sharp < VibrationPatterns.GRAVE) {
                // De los golpes hacia abajo: los toques, lo más graves posible
                val k = ((sharp - VibrationPatterns.TOQUE) / (VibrationPatterns.GRAVE - VibrationPatterns.TOQUE)).coerceIn(0f, 1f)
                return toque + (grave - toque) * k
            }
            val k = ((sharp - VibrationPatterns.GRAVE) / (VibrationPatterns.AGUDA - VibrationPatterns.GRAVE)).coerceIn(0f, 1f)
            return grave + (aguda - grave) * k
        }

        /** ¿Esta vibración saldrá con agudos y graves? (para que el sonido de la vibración vaya igual) */
        internal fun usesHd(v: Vibrator, p: VibrationPatterns.Pattern, hd: Boolean): Boolean =
            hd && hdEffect(v, p, 100, repeat = false) != null

        /**
         * Frecuencias para «agudas» y «graves»: la aguda, donde el motor da más fuerza
         * (su resonancia); la grave, lo más abajo posible conservando al menos el 60 % de esa fuerza.
         */
        fun frequencies(v: Vibrator): Triple<Float, Float, Float>? {
            if (Build.VERSION.SDK_INT < 36) return null
            return runCatching {
                val prof = v.frequencyProfile ?: return null
                val min = prof.minFrequencyHz
                val max = prof.maxFrequencyHz
                if (!(max > min)) return null
                var best = v.resonantFrequency.takeIf { !it.isNaN() && it in min..max } ?: min
                var bestA = prof.getOutputAccelerationGs(best)
                var f = min
                while (f <= max) {
                    val a = prof.getOutputAccelerationGs(f)
                    if (a > bestA) { bestA = a; best = f }
                    f += 1f
                }
                if (bestA <= 0f) return null
                // Lo más abajo posible conservando una fuerza mínima
                fun lowest(minShare: Float): Float {
                    var low = best
                    var x = best
                    while (x >= min) {
                        if (prof.getOutputAccelerationGs(x) >= minShare * bestA) low = x else break
                        x -= 1f
                    }
                    return low
                }
                val grave = lowest(0.6f)
                // Golpes un poco menos graves (un 30 % hacia las agudas); toques, lo más graves que se noten bien
                Triple(best, grave + (best - grave) * 0.3f, lowest(0.35f))
            }.getOrNull()
        }

        /** Para enseñarlo en Ajustes. */
        fun hdInfo(v: Vibrator): String? = frequencies(v)?.let { (a, g, t) ->
            "Agudas a ${a.toInt()} Hz (donde tu motor vibra más fuerte), golpes a ${g.toInt()} Hz y toques graves a ${t.toInt()} Hz."
        }

        /** ¿La vibración de llamadas está apagada en los ajustes del sistema? (null si no se sabe) */
        fun systemRingVibrationOff(context: Context): Boolean? = runCatching {
            android.provider.Settings.System.getInt(context.contentResolver, "ring_vibration_intensity") == 0
        }.getOrNull()

        fun vibrateRepeating(v: Vibrator, p: VibrationPatterns.Pattern, intensity: Int, hd: Boolean = false) {
            if (!v.hasVibrator() || p.timings.isEmpty()) return
            val e = (if (hd) hdEffect(v, p, intensity, repeat = true) else null) ?: effect(v, p.timings, p.amplitudes, intensity, 0)
            v.vibrate(e, ringAttrs)
        }

        fun vibrateOnce(v: Vibrator, p: VibrationPatterns.Pattern, intensity: Int, hd: Boolean = false) {
            if (!v.hasVibrator() || p.timings.isEmpty()) return
            val e = (if (hd) hdEffect(v, p, intensity, repeat = false) else null) ?: effect(v, p.timings, p.amplitudes, intensity, -1)
            v.vibrate(e, ringAttrs)
        }

        internal fun vibratePulse(v: Vibrator, pulse: Pulse, intensity: Int) {
            v.vibrate(effect(v, pulse.timings, pulse.amplitudes, intensity, -1), ringAttrs)
        }

        fun builtinUri(context: Context): Uri =
            Uri.parse("android.resource://${context.packageName}/${R.raw.marimba_telefono}")

        fun resolveRingtone(context: Context, pref: String?): Uri = when (pref) {
            null -> builtinUri(context)
            "system" -> RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE)
                ?: builtinUri(context)
            else -> Uri.parse(pref)
        }

        /** Algo que se está probando en Ajustes y que hay que poder parar. */
        class Preview internal constructor(
            private val player: MediaPlayer?, private val sync: ToneSync?, private val v: Vibrator,
            private val sound: VibrationSound? = null,
        ) {
            fun stop() {
                sound?.stop()
                sync?.finish()
                player?.runCatching { stop(); release() }
                v.cancel()
            }
        }

        /**
         * Para «Probar» en Ajustes. Con [withTone] suena el tono elegido una vez, con la
         * vibración encima, para comprobar que cuadran. Hay que llamarlo fuera del hilo principal
         * la primera vez que se prueba un tono (lo analiza).
         */
        fun preview(context: Context, patternId: String, intensity: Int, withTone: Boolean = false, withVibSound: Boolean = false): Preview {
            val v = context.getSystemService(VibratorManager::class.java).defaultVibrator
            val toneUri = resolveRingtone(context, Prefs.get(context).ringtoneUri)
            val p = VibrationPatterns.byId(patternId)
            val rhythm = if (p.id == VibrationPatterns.TONE_ID) ToneRhythms.analyze(context, toneUri) else null
            if (withTone) {
                val mp = createPlayer(context, toneUri, loop = false)
                if (mp != null) {
                    val s = if (rhythm != null) ToneSync(mp, rhythm, v, intensity, loop = false).also { it.start() } else null
                    if (s == null) vibrateOnce(v, p, intensity, Prefs.get(context).hdVibration)
                    mp.setOnCompletionListener { s?.finish(); v.cancel(); it.release() }
                    return Preview(mp, s, v)
                }
            }
            val prefs = Prefs.get(context)
            val once = rhythm?.asPattern() ?: p
            val hd = prefs.hdVibration && rhythm == null
            // Como en modo vibración: con el zumbido por el altavoz, si está activado
            val sound = if (withVibSound && prefs.vibrationSound)
                VibrationSound.prepare(context, v, once, usesHd(v, once, hd), prefs.vibrationSoundLevel, loop = false)
            else null
            sound?.play()
            vibrateOnce(v, once, intensity, hd)
            return Preview(null, null, v, sound)
        }

        fun stopPreview(context: Context) =
            context.getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
    }
}

/**
 * Lanza cada pulso de vibración en el momento exacto en que suena su nota,
 * mirando la posición REAL de reproducción del audio (con su retraso de salida
 * incluido). Así no se adelanta ni se va descuadrando, y vuelve a empezar con
 * cada vuelta del tono.
 */
internal class ToneSync(
    private val player: MediaPlayer,
    rhythm: Rhythm,
    private val vibrator: Vibrator,
    private val intensity: Int,
    private val loop: Boolean = true,
) {
    private val pulses = rhythm.pulses()
    @Volatile private var running = true
    private var worker: Thread? = null

    fun start() {
        worker = thread(name = "vibra-con-tono", priority = Thread.MAX_PRIORITY) { run() }
    }

    fun finish() {
        running = false
        worker?.join(200)
        worker = null
    }

    private val startedAt = SystemClock.elapsedRealtime()

    /**
     * Posición que se está oyendo ahora mismo, en ms. Mientras el audio todavía no ha
     * empezado a salir por el altavoz (primeros instantes) devuelve null, para no
     * adelantar la primera nota.
     */
    private fun position(duration: Long): Long? = runCatching {
        val ts = player.timestamp
        val raw = if (ts != null && ts.mediaClockRate > 0f) {
            ts.anchorMediaTimeUs / 1000 + ((System.nanoTime() - ts.anchorSystemNanoTime) / 1_000_000.0 * ts.mediaClockRate).toLong()
        } else {
            if (SystemClock.elapsedRealtime() - startedAt < 600) return@runCatching null
            player.currentPosition.toLong()
        }
        if (duration > 0) raw % duration else raw
    }.getOrNull()

    private fun run() {
        val duration = runCatching { player.duration.toLong() }.getOrDefault(0L)
        var idx = 0
        var last = -1L
        while (running) {
            val pos = position(duration)
            if (pos == null) { Thread.sleep(5); continue }
            if (last >= 0 && pos + 300 < last) {
                if (!loop) break
                idx = 0 // el tono ha vuelto a empezar
            }
            last = pos
            while (idx < pulses.size && pos >= pulses[idx].timeMs - LEAD_MS) {
                // Si por lo que sea ya ha pasado de largo (más de 120 ms), no se lanza tarde.
                if (pos - pulses[idx].timeMs < 120) runCatching { Ringer.vibratePulse(vibrator, pulses[idx], intensity) }
                idx++
            }
            Thread.sleep(3)
        }
    }

    companion object {
        /** El motor tarda unos milisegundos en arrancar: se adelanta un poco la orden. */
        private const val LEAD_MS = 12L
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

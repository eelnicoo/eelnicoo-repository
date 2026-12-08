package com.eelnicoo.telefono.ring

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.os.Vibrator
import android.util.Log
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * «Sonido de la vibración»: en modo vibración, el altavoz acompaña muy bajito a la
 * vibración con el zumbido del motor (como cuando un móvil vibra encima de algo).
 *
 * El sonido se fabrica a partir de la propia vibración: sigue su misma forma (golpes,
 * subidas, bajadas) y su misma frecuencia (la del motor, o agudas y graves si están
 * activadas). Sale por el altavoz con el volumen multimedia, pero a un nivel fijo:
 * da igual cómo lo tengas, mientras no esté a cero.
 */
class VibrationSound private constructor(
    private val track: AudioTrack,
    private val data: ShortArray,
    private val loop: Boolean,
) {
    @Volatile private var running = true
    private var worker: Thread? = null

    /** Arranca (justo antes de vibrar). */
    fun play() {
        worker = thread(name = "sonido-vibracion") {
            runCatching {
                var off = 0
                // Se llena el búfer antes de dar al play para que empiece sin hueco
                off += track.write(data, 0, minOf(data.size, track.bufferSizeInFrames), AudioTrack.WRITE_NON_BLOCKING).coerceAtLeast(0)
                track.play()
                while (running) {
                    if (off >= data.size) { if (loop) off = 0 else break }
                    val n = track.write(data, off, minOf(CHUNK, data.size - off), AudioTrack.WRITE_NON_BLOCKING)
                    if (n < 0) break
                    off += n
                    if (n == 0) Thread.sleep(8)
                }
                // Sin repetir: se deja que acabe de sonar
                val end = SystemClock.elapsedRealtime() + 1000
                while (running && !loop && track.playbackHeadPosition < data.size && SystemClock.elapsedRealtime() < end) {
                    Thread.sleep(20)
                }
            }.onFailure { Log.w(TAG, "Sonido de vibración", it) }
            runCatching { track.pause(); track.flush(); track.stop() }
            runCatching { track.release() }
        }
    }

    fun stop() { running = false }

    /** Un tramo: la fuerza va de [i0] a [i1] y la frecuencia de [f0] a [f1] en [ms]. */
    private class Seg(val i0: Float, val i1: Float, val f0: Float, val f1: Float, val ms: Long)

    companion object {
        private const val TAG = "VibrationSound"
        private const val RATE = 48000
        private const val CHUNK = 2048
        /** Lo que tarda el audio en salir más que la vibración: el sonido se adelanta esto para ir a la vez. */
        private const val LEAD_MS = 40

        /** Nivel del ajuste (1–100) → dB respecto al máximo del altavoz. 35 → unos −46 dB: casi no se oye. */
        private fun targetDb(level: Int) = -60f + 0.4f * level.coerceIn(1, 100)

        /**
         * Prepara el sonido de [p] (sin arrancarlo). [hd]: si la vibración va con agudos y graves.
         * Devuelve null si no se puede o el volumen multimedia está a cero.
         */
        fun prepare(ctx: Context, v: Vibrator, p: VibrationPatterns.Pattern, hd: Boolean, level: Int, loop: Boolean): VibrationSound? =
            runCatching {
                val am = ctx.getSystemService(AudioManager::class.java)
                val index = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (index <= 0) return null
                val streamDb = runCatching {
                    am.getStreamVolumeDb(AudioManager.STREAM_MUSIC, index, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                }.getOrDefault(0f)
                val amp = 10f.pow((targetDb(level) - streamDb) / 20f).coerceIn(0f, 1f)
                val segs = segments(v, p, hd)
                if (segs.isEmpty()) return null
                val raw = render(segs, amp)
                val lead = LEAD_MS * RATE / 1000
                val data = if (loop) rotate(raw, lead) else raw.copyOfRange(minOf(lead, raw.size), raw.size)

                val minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(maxOf(minBuf, RATE / 10 * 2))
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
                // Siempre por el altavoz del móvil, como el ruido del motor (aunque haya cascos)
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?.let { track.setPreferredDevice(it) }
                VibrationSound(track, data, loop)
            }.onFailure { Log.w(TAG, "No se pudo preparar", it) }.getOrNull()

        /** La forma de la vibración en tramos, igual que la que hace el motor. */
        private fun segments(v: Vibrator, p: VibrationPatterns.Pattern, hd: Boolean): List<Seg> {
            val env = p.envelope
            val out = ArrayList<Seg>()
            if (hd && env != null) {
                val freqs = Ringer.frequencies(v)
                val base = motorHz(v)
                fun hz(sharp: Float) = freqs?.let { Ringer.sharpToHz(sharp, it) } ?: (base * (0.75f + 0.5f * sharp))
                var prevI = 0f
                var prevS = env.first().sharpness
                for (pt in env) {
                    out += Seg(prevI, pt.intensity.coerceIn(0f, 1f), hz(prevS), hz(pt.sharpness), pt.durationMs)
                    prevI = pt.intensity.coerceIn(0f, 1f); prevS = pt.sharpness
                }
            } else {
                val f = motorHz(v)
                for (i in p.timings.indices) {
                    val a = (p.amplitudes.getOrElse(i) { 0 } / 255f).coerceIn(0f, 1f)
                    out += Seg(a, a, f, f, p.timings[i])
                }
            }
            return out.filter { it.ms > 0 }
        }

        /** Frecuencia a la que vibra el motor (resonancia), o 160 Hz si no la dice. */
        private fun motorHz(v: Vibrator): Float {
            val r = v.resonantFrequency
            val f = if (!r.isNaN() && r > 0f) r else Ringer.frequencies(v)?.first ?: 160f
            return f.coerceIn(60f, 320f)
        }

        /** Un periodo del zumbido: la nota del motor con sus armónicos, que es lo que el altavoz del móvil sí saca. */
        private val TABLE: FloatArray by lazy {
            val n = 2048
            val t = FloatArray(n)
            val phases = floatArrayOf(0f, 1.3f, 2.1f, 0.4f, 2.9f, 1.7f, 0.9f, 2.5f, 0.2f, 1.1f, 2.7f, 0.6f)
            for (i in 0 until n) {
                val x = 2.0 * PI * i / n
                var s = 0.0
                for (k in 1..12) s += sin(k * x + phases[k - 1]) / k.toDouble().pow(1.1)
                t[i] = s.toFloat()
            }
            val peak = t.maxOf { kotlin.math.abs(it) }
            for (i in 0 until n) t[i] /= peak
            t
        }

        private fun render(segs: List<Seg>, amp: Float): ShortArray {
            val totalMs = segs.sumOf { it.ms }
            val out = ShortArray((totalMs * RATE / 1000).toInt())
            val table = TABLE
            val n = table.size
            // Suavizado de ~4 ms para que no haya chasquidos al cambiar de tramo
            val a = 1f - exp(-1f / (0.004f * RATE))
            var e = 0f
            var f = segs.first().f0
            var phase = 0.0
            var startMs = 0L
            for (s in segs) {
                val from = (startMs * RATE / 1000).toInt()
                startMs += s.ms
                val to = minOf(out.size, (startMs * RATE / 1000).toInt())
                val len = (to - from).coerceAtLeast(1)
                for (idx in from until to) {
                    val x = (idx - from) / len.toFloat()
                    e += (s.i0 + (s.i1 - s.i0) * x - e) * a
                    f += (s.f0 + (s.f1 - s.f0) * x - f) * a
                    phase += f / RATE
                    if (phase >= 1.0) phase -= 1.0
                    val pos = phase * n
                    val k = pos.toInt() % n
                    val fr = (pos - pos.toInt()).toFloat()
                    val w = table[k] + (table[(k + 1) % n] - table[k]) * fr
                    out[idx] = (w * e * amp * 32767f).toInt().coerceIn(-32767, 32767).toShort()
                }
            }
            return out
        }

        /** Mueve el principio [frames] hacia delante (lo que sobra va al final, para la vuelta siguiente). */
        private fun rotate(d: ShortArray, frames: Int): ShortArray {
            if (frames <= 0 || frames >= d.size) return d
            return d.copyOfRange(frames, d.size) + d.copyOfRange(0, frames)
        }
    }
}

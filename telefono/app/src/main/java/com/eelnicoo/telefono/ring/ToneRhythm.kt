package com.eelnicoo.telefono.ring

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/** Un golpe de vibración en un instante concreto del tono. */
data class Pulse(val timeMs: Long, val timings: LongArray, val amplitudes: IntArray)

/** Las notas de un tono, sacadas del propio audio. */
data class Rhythm(val durationMs: Long, val onsetsMs: List<Long>, val strengths: List<Float>) {

    /** Un pulso por nota: más largo y fuerte en los acentos; la última nota se apaga poco a poco. */
    fun pulses(): List<Pulse> {
        val out = ArrayList<Pulse>()
        for (i in onsetsMs.indices) {
            val t = onsetsMs[i]
            val gap = if (i + 1 < onsetsMs.size) onsetsMs[i + 1] - t else durationMs - t
            val s = strengths[i]
            val isFinal = gap > 600 || i == onsetsMs.lastIndex
            if (isFinal) {
                val tt = ArrayList<Long>(); val aa = ArrayList<Int>()
                tt += 120L; aa += 255
                val tail = ((gap - 150).coerceIn(0, 400) / 25).toInt()
                for (k in 0 until tail) { tt += 25L; aa += (200 - k * 135 / tail.coerceAtLeast(1)).coerceAtLeast(40) }
                out += Pulse(t, tt.toLongArray(), aa.toIntArray())
                continue
            }
            var (dur, amp) = when {
                s >= 0.75f -> 80L to 255
                s >= 0.5f -> 60L to 225
                s >= 0.3f -> 40L to 170
                else -> 40L to 150
            }
            if (gap >= 200) dur += 40
            dur = dur.coerceAtMost(gap - 30).coerceAtLeast(30)
            out += Pulse(t, longArrayOf(dur), intArrayOf(amp))
        }
        return out
    }

    /** El ritmo entero como una sola vibración (para el modo vibración, sin sonido). */
    fun asPattern(): VibrationPatterns.Pattern {
        val t = ArrayList<Long>(); val a = ArrayList<Int>()
        var now = 0L
        for (p in pulses()) {
            if (p.timeMs > now) { t += p.timeMs - now; a += 0; now = p.timeMs }
            for (k in p.timings.indices) { t += p.timings[k]; a += p.amplitudes[k]; now += p.timings[k] }
        }
        val cycle = maxOf(durationMs, now + 300)
        if (cycle > now) { t += cycle - now; a += 0 }
        if (t.isEmpty()) return VibrationPatterns.IPHONE
        return VibrationPatterns.Pattern(
            VibrationPatterns.TONE_ID, "Sincronizada con el tono", "", t.toLongArray(), a.toIntArray(), syncWithTone = true,
        )
    }

    fun toJson() = JSONObject().apply {
        put("d", durationMs)
        put("o", JSONArray(onsetsMs))
        put("s", JSONArray(strengths.map { it.toDouble() }))
    }

    companion object {
        fun fromJson(o: JSONObject): Rhythm {
            val on = o.getJSONArray("o"); val st = o.getJSONArray("s")
            return Rhythm(o.getLong("d"), List(on.length()) { on.getLong(it) }, List(st.length()) { st.getDouble(it).toFloat() })
        }
    }
}

/**
 * Saca el ritmo de cualquier tono: decodifica el audio en el móvil y busca dónde
 * empieza cada nota (flujo espectral). Así la vibración «Sincronizada con el
 * tono» cuadra con el tono que tengas puesto, sea cual sea. Se guarda en caché.
 */
object ToneRhythms {
    private const val TAG = "ToneRhythm"
    private const val MAX_SECONDS = 40

    private fun key(ctx: Context, uri: Uri): String {
        val size = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }
        }.getOrNull() ?: -1L
        return "r_" + (uri.toString() + "|" + size).hashCode()
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences("ritmos", Context.MODE_PRIVATE)

    fun cached(ctx: Context, uri: Uri): Rhythm? =
        sp(ctx).getString(key(ctx, uri), null)?.let { runCatching { Rhythm.fromJson(JSONObject(it)) }.getOrNull() }

    /** Analiza (si no está ya en caché). Tarda menos de un segundo con un tono normal. */
    fun analyze(ctx: Context, uri: Uri): Rhythm? {
        cached(ctx, uri)?.let { return it }
        val r = runCatching { compute(ctx, uri) }.onFailure { Log.w(TAG, "No se pudo analizar $uri", it) }.getOrNull()
        if (r != null && r.onsetsMs.isNotEmpty()) sp(ctx).edit().putString(key(ctx, uri), r.toJson().toString()).apply()
        return r
    }

    private fun compute(ctx: Context, uri: Uri): Rhythm? {
        val (pcm, rate) = decodeMono(ctx, uri) ?: return null
        // Se baja a ~11 kHz: sobra para ver las notas y va muy rápido.
        val k = (rate / 11025).coerceAtLeast(1)
        val sr = rate.toDouble() / k
        // 30 ms de silencio delante para que también se detecte una nota en el instante 0.
        val pad = (sr * 0.03).toInt()
        val x = FloatArray(pad + pcm.size / k) { i ->
            if (i < pad) 0f else { val b = (i - pad) * k; var s = 0f; for (j in 0 until k) s += pcm[b + j]; s / k }
        }
        val durationMs = (pcm.size * 1000L / rate)

        val n = 256
        val hop = (sr * 0.005).toInt().coerceAtLeast(1) // 5 ms
        val frames = (x.size - n) / hop
        if (frames < 4) return null
        val window = DoubleArray(n) { 0.5 - 0.5 * cos(2 * PI * it / (n - 1)) }
        val lo = (150 * n / sr).toInt(); val hi = (5000 * n / sr).toInt().coerceAtMost(n / 2)
        var prev = DoubleArray(hi - lo)
        val flux = DoubleArray(frames)
        val re = DoubleArray(n); val im = DoubleArray(n)
        for (f in 0 until frames) {
            for (i in 0 until n) { re[i] = x[f * hop + i] * window[i]; im[i] = 0.0 }
            fft(re, im)
            val cur = DoubleArray(hi - lo) { b -> ln(1 + 100 * sqrt(re[lo + b] * re[lo + b] + im[lo + b] * im[lo + b])) }
            if (f > 0) { var s = 0.0; for (b in cur.indices) { val d = cur[b] - prev[b]; if (d > 0) s += d }; flux[f] = s }
            prev = cur
        }
        val sorted = flux.sorted()
        val median = sorted[sorted.size / 2]
        val p99 = sorted[(sorted.size * 0.99).toInt().coerceAtMost(sorted.size - 1)]
        if (p99 <= median) return Rhythm(durationMs, emptyList(), emptyList())
        val thr = median + 0.25 * (p99 - median)
        val onsets = ArrayList<Long>(); val strengths = ArrayList<Float>()
        for (f in 3 until frames - 3) {
            val v = flux[f]
            if (v <= thr) continue
            var isMax = true
            for (j in f - 3..f + 3) if (flux[j] > v) { isMax = false; break }
            if (!isMax) continue
            val t = (((f * hop + n / 2) * 1000.0 / sr).toLong() - 30).coerceAtLeast(0)
            val st = (v / p99).toFloat()
            // Dos picos muy juntos (eco de compresión antes de la nota): se queda el más fuerte.
            if (onsets.isNotEmpty() && t - onsets.last() < 70) {
                if (st > strengths.last()) { onsets[onsets.lastIndex] = t; strengths[strengths.lastIndex] = st.coerceAtMost(1.5f) }
                continue
            }
            onsets += t
            strengths += st.coerceAtMost(1.5f)
        }
        Log.i(TAG, "Tono de $durationMs ms: ${onsets.size} notas")
        return Rhythm(durationMs, onsets, strengths)
    }

    /** Decodifica el audio a muestras mono (como mucho [maxSeconds]). También lo usan las grabaciones. */
    fun decodeMono(ctx: Context, uri: Uri, maxSeconds: Int = MAX_SECONDS): Pair<FloatArray, Int>? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(ctx, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val out = ArrayList<FloatArray>()
            var total = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val limit = rate * maxSeconds
            try {
                while (!outputDone && total < limit) {
                    if (!inputDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = codec.getInputBuffer(i)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                            } else {
                                codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance()
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = codec.outputFormat
                            rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        }
                        o >= 0 -> {
                            val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            val frames: FloatArray
                            if (floatPcm) {
                                val fb = buf.asFloatBuffer(); val cnt = fb.remaining() / channels
                                frames = FloatArray(cnt) { f -> var s = 0f; for (c in 0 until channels) s += fb.get(f * channels + c); s / channels }
                            } else {
                                val sb = buf.asShortBuffer(); val cnt = sb.remaining() / channels
                                frames = FloatArray(cnt) { f -> var s = 0f; for (c in 0 until channels) s += sb.get(f * channels + c); s / channels / 32768f }
                            }
                            out += frames; total += frames.size
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            } finally {
                runCatching { codec.stop() }; codec.release()
            }
            val all = FloatArray(total)
            var p = 0
            for (a in out) { a.copyInto(all, p); p += a.size }
            return all to rate
        } finally {
            ex.release()
        }
    }

    /** FFT radix-2 en sitio. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val tr = re[i]; re[i] = re[j]; re[j] = tr; val ti = im[i]; im[i] = im[j]; im[j] = ti }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar; im[i + k] += ai
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}

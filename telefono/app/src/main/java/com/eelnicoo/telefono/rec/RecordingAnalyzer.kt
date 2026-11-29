package com.eelnicoo.telefono.rec

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.eelnicoo.telefono.ai.AiJobs
import com.eelnicoo.telefono.ai.AiManager
import com.eelnicoo.telefono.ai.AiUnavailable
import com.eelnicoo.telefono.ai.AiUse
import com.eelnicoo.telefono.ai.CallStats
import com.eelnicoo.telefono.call.CallManager
import com.eelnicoo.telefono.ring.ToneRhythms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * La IA escucha la grabación: Gemma 4 entiende audio, así que se le pasa en
 * trozos de 30 s (lo que admite de una vez), transcribe cada uno, y con la
 * transcripción completa hace el resumen y contesta preguntas. Todo en el móvil.
 */
object RecordingAnalyzer {
    private const val RATE = 16000
    private const val CHUNK_SECONDS = 30
    /** Lo que se analiza como mucho (para no llenar la memoria junto al modelo). */
    const val MAX_MINUTES = 20

    /** Decodifica la grabación y la parte en trozos WAV de 16 kHz mono. */
    private fun chunks(ctx: Context, rec: Recording): List<ByteArray> {
        val (pcm, rate) = ToneRhythms.decodeMono(ctx, Uri.fromFile(rec.file), MAX_MINUTES * 60)
            ?: throw AiUnavailable("No se ha podido leer la grabación")
        // Remuestreo lineal a 16 kHz (las grabaciones de la app ya van a 16 kHz y no hace falta)
        val n = if (rate == RATE) pcm.size else (pcm.size.toLong() * RATE / rate).toInt()
        val x = if (rate == RATE) pcm else FloatArray(n) { i ->
            val pos = i.toDouble() * rate / RATE
            val j = pos.toInt(); val f = (pos - j).toFloat()
            val a = pcm[j.coerceAtMost(pcm.size - 1)]; val b = pcm[(j + 1).coerceAtMost(pcm.size - 1)]
            a + (b - a) * f
        }
        // Normaliza el volumen (las grabaciones de micrófono suelen salir bajas)
        val peak = x.maxOfOrNull { kotlin.math.abs(it) }?.takeIf { it > 1e-4f } ?: 1f
        val gain = (0.9f / peak).coerceAtMost(8f)
        val per = RATE * CHUNK_SECONDS
        return (0 until n step per).map { start ->
            val end = minOf(n, start + per)
            wav(x, start, end, gain)
        }.filter { it.size > 44 + RATE } // ignora restos de menos de medio segundo
    }

    private fun wav(x: FloatArray, from: Int, to: Int, gain: Float): ByteArray {
        val samples = to - from
        val data = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in from until to) data.putShort((x[i] * gain * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        val out = ByteArrayOutputStream(44 + samples * 2)
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + samples * 2); h.put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1); h.putInt(RATE); h.putInt(RATE * 2)
        h.putShort(2); h.putShort(16); h.put("data".toByteArray()); h.putInt(samples * 2)
        out.write(h.array()); out.write(data.array())
        return out.toByteArray()
    }

    private fun stamp(sec: Int) = "%02d:%02d".format(sec / 60, sec % 60)

    /** Transcribe la grabación entera. [progress] va de 0 a 1. */
    suspend fun transcribe(ctx: Context, rec: Recording, use: AiUse, progress: (Float) -> Unit = {}): String {
        val parts = withContext(Dispatchers.IO) { chunks(ctx, rec) }
        if (parts.isEmpty()) throw AiUnavailable("La grabación está vacía")
        val sb = StringBuilder()
        parts.forEachIndexed { i, wav ->
            if (CallManager.inCall) throw AiUnavailable("Se ha parado por una llamada")
            val text = AiManager.generate(
                system = "Eres un transcriptor de llamadas telefónicas.",
                prompt = "Transcribe literalmente lo que se dice en este audio, en el idioma en que se habla. " +
                    "Si hablan dos personas, empieza cada intervención en una línea nueva. " +
                    "Si no se entiende nada, escribe [inaudible]. No añadas comentarios.",
                use = use, maxTokens = 400, temperature = 0.1, audio = wav,
            )
            sb.append("[").append(stamp(i * CHUNK_SECONDS)).append("] ").append(text.trim()).append("\n")
            progress((i + 1f) / parts.size)
        }
        return sb.toString().trim()
    }

    private fun clip(t: String, max: Int = 9000): String =
        if (t.length <= max) t else t.take(max * 2 / 3) + "\n[…]\n" + t.takeLast(max / 3)

    suspend fun summarize(rec: Recording, transcript: String, use: AiUse): String = AiManager.generate(
        system = "Eres el asistente de la app Teléfono. Analizas llamadas grabadas por el usuario. Respondes en español.",
        prompt = """
Transcripción de una llamada con ${rec.title} (${CallStats.whenLabel(rec.start)}, ${CallStats.duration(rec.durationMs / 1000)}):
${clip(transcript)}

Analízala con este formato exacto (sin nada más):
RESUMEN: dos o tres frases con lo importante
TEMAS: los temas de los que se habló, separados por punto y coma
ACUERDOS: lo que se decidió o quedó pendiente, o «ninguno»
TONO: cómo fue la conversación (por ejemplo cordial, tensa, rápida...)
""".trim(),
        use = use, maxTokens = 400, temperature = 0.3,
    )

    /** Pregunta libre sobre una grabación ya transcrita. */
    suspend fun ask(rec: Recording, question: String): String {
        val t = rec.transcript ?: throw AiUnavailable("Primero hay que analizar la grabación")
        return AiManager.generate(
            system = "Eres el asistente de la app Teléfono. Contestas preguntas sobre una llamada grabada, en español, breve y solo con lo que aparece en la transcripción. Si no aparece, lo dices.",
            prompt = "Transcripción de la llamada con ${rec.title} (${CallStats.whenLabel(rec.start)}):\n${clip(t)}\n\nPREGUNTA: $question",
            use = AiUse.INTERACTIVE, maxTokens = 300, temperature = 0.3,
        )
    }

    /** Transcribe y resume, y lo guarda. */
    suspend fun analyze(ctx: Context, rec: Recording, use: AiUse, progress: (Float) -> Unit = {}) {
        try {
            val transcript = rec.transcript ?: transcribe(ctx, rec, use) { progress(it * 0.85f) }.also {
                Recordings.update(ctx, rec.file, transcript = it)
            }
            val summary = summarize(rec, transcript, use)
            Recordings.update(ctx, rec.file, summary = summary)
            progress(1f)
        } catch (e: AiUnavailable) {
            Recordings.update(ctx, rec.file, error = e.message)
            throw e
        }
    }
}

/** Analiza en segundo plano, con el móvil cargando, las grabaciones que falten. */
object RecordingJobs {
    private const val WORK = "analiza-grabaciones"

    fun analyzeWhenCharging(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<RecordingsWorker>()
            .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresBatteryNotLow(true).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req)
    }
}

class RecordingsWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (CallManager.inCall) return Result.retry()
        if (!AiManager.modelSupportsAudio()) return Result.success()
        if (AiManager.blocker(AiUse.BACKGROUND) != null) return Result.retry()
        val pending = withContext(Dispatchers.IO) { Recordings.refresh(ctx) }.filter { !it.analyzed && it.analysisError == null }
        try {
            for (r in pending) {
                if (CallManager.inCall) return Result.retry()
                RecordingAnalyzer.analyze(ctx, r, AiUse.BACKGROUND)
            }
        } catch (_: AiUnavailable) {
            return Result.retry()
        } finally {
            if (!AiJobs.appInForeground()) withContext(Dispatchers.Main) { AiManager.unloadNow() }
        }
        return Result.success()
    }
}

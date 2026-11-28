package com.eelnicoo.telefono.ai

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.provider.Settings
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.eelnicoo.telefono.MainActivity
import com.eelnicoo.telefono.R
import com.eelnicoo.telefono.call.CallNotifications
import com.eelnicoo.telefono.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/** Modelos que la app sabe descargar (de litert-community en Hugging Face, sin cuenta). */
data class CatalogModel(
    val id: String,
    val title: String,
    val description: String,
    val repo: String,
    val file: String,
    /** Por si cambian el nombre del archivo: se busca en el repo uno que encaje. */
    val match: Regex,
    val sizeMb: Int,
    val recommended: Boolean = false,
)

object ModelCatalog {
    val MODELS = listOf(
        CatalogModel(
            "qwen3-1.7b", "Qwen 3 · 1,7B", "Recomendado. Rápido y entiende bien el español.",
            "litert-community/Qwen3-1.7B", "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
            Regex("(?i)qwen3.?1\\.7b.*wi4.*\\.litertlm"), 977, recommended = true,
        ),
        CatalogModel(
            "qwen3-0.6b", "Qwen 3 · 0,6B", "El más ligero: carga al momento, respuestas más simples.",
            "litert-community/Qwen3-0.6B", "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
            Regex("(?i)qwen3.?0\\.6b.*wi4.*\\.litertlm"), 343,
        ),
        CatalogModel(
            "gemma4-e2b", "Gemma 4 · E2B", "La mejor calidad. Pesa más y tarda más en cargar.",
            "litert-community/gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm",
            Regex("(?i)^gemma-4-E2B-it\\.litertlm$"), 2588,
        ),
    )

    fun byId(id: String?) = MODELS.firstOrNull { it.id == id }
}

/** Descarga de modelos. Es lo único de la app que usa Internet. */
object ModelDownloads {
    const val WORK = "descarga-modelo"
    const val KEY_DONE = "done"
    const val KEY_TOTAL = "total"
    const val KEY_ERROR = "error"
    const val KEY_MODEL = "model"

    fun start(ctx: Context, model: CatalogModel) {
        val req = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(KEY_MODEL to model.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag(WORK)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancel(ctx: Context) = WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
}

class ModelDownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    private val nm = ctx.getSystemService(NotificationManager::class.java)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val model = ModelCatalog.byId(inputData.getString(ModelDownloads.KEY_MODEL))
            ?: return@withContext Result.failure(workDataOf(ModelDownloads.KEY_ERROR to "Modelo desconocido"))
        runCatching { setForeground(foregroundInfo(model, 0, model.sizeMb * 1_000_000L)) }
        try {
            val (path, size) = resolve(model)
            val dir = File(applicationContext.filesDir, "modelos").apply { mkdirs() }
            val part = File(dir, "$path.part")
            val free = dir.usableSpace
            if (size > 0 && free < (size - part.length()) + 300_000_000L) {
                return@withContext Result.failure(
                    workDataOf(ModelDownloads.KEY_ERROR to "No hay espacio: hacen falta ${size / 1_000_000} MB")
                )
            }
            download("https://huggingface.co/${model.repo}/resolve/main/${Uri.encode(path, "/")}", part, size, model)
            // Solo un modelo a la vez: se borra el anterior.
            val dest = File(dir, path)
            dir.listFiles()?.forEach { if (it != part) it.delete() }
            if (!part.renameTo(dest)) throw IOException("No se pudo guardar el modelo")
            val prefs = Prefs.get(applicationContext)
            prefs.modelPath = dest.absolutePath
            prefs.modelName = "${model.title} (${path})"
            AiManager.onModelChanged()
            notifyDone(model)
            Result.success()
        } catch (e: IOException) {
            if (isStopped) return@withContext Result.failure()
            if (runAttemptCount < 4) Result.retry() // sigue donde lo dejó (archivo .part)
            else Result.failure(workDataOf(ModelDownloads.KEY_ERROR to (e.message ?: "Error de red")))
        }
    }

    /** Confirma el nombre y tamaño real del archivo en el repo. */
    private fun resolve(model: CatalogModel): Pair<String, Long> {
        return runCatching {
            val c = open("https://huggingface.co/api/models/${model.repo}/tree/main")
            val body = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val arr = JSONArray(body)
            val files = List(arr.length()) { arr.getJSONObject(it) }.filter { it.optString("type") == "file" }
            val exact = files.firstOrNull { it.optString("path") == model.file }
                ?: files.firstOrNull { model.match.containsMatchIn(it.optString("path")) }
            exact?.let { it.optString("path") to it.optLong("size") }
        }.getOrNull() ?: (model.file to model.sizeMb * 1_000_000L)
    }

    private fun open(url: String, from: Long = 0): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Telefono-Android")
            if (from > 0) setRequestProperty("Range", "bytes=$from-")
        }

    private suspend fun download(url: String, part: File, expected: Long, model: CatalogModel) {
        var from = if (part.exists()) part.length() else 0L
        if (expected > 0 && from > expected) { part.delete(); from = 0 }
        val c = open(url, from)
        val code = c.responseCode
        if (code == 401 || code == 403) throw IOException("Hugging Face pide cuenta para este modelo")
        if (code == 416 && expected > 0 && from == expected) { c.disconnect(); return }
        if (code !in 200..299) throw IOException("Error $code al descargar")
        if (code == 200 && from > 0) from = 0 // el servidor no aceptó continuar: se empieza de cero
        val total = if (expected > 0) expected else from + c.contentLengthLong
        RandomAccessFile(part, "rw").use { out ->
            out.setLength(from)
            out.seek(from)
            c.inputStream.use { input ->
                val buf = ByteArray(256 * 1024)
                var done = from
                var lastReport = 0L
                while (true) {
                    if (isStopped) throw IOException("Cancelado")
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (done - lastReport > 4_000_000L) {
                        lastReport = done
                        setProgress(workDataOf(ModelDownloads.KEY_DONE to done, ModelDownloads.KEY_TOTAL to total))
                        nm.notify(NOTIF_ID, notification(model, done, total))
                    }
                }
                if (total > 0 && done < total) throw IOException("La descarga se cortó")
            }
        }
        c.disconnect()
    }

    private fun notification(model: CatalogModel, done: Long, total: Long): Notification {
        val pct = if (total > 0) (done * 100 / total).toInt() else 0
        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        return Notification.Builder(applicationContext, CallNotifications.CH_AI)
            .setSmallIcon(R.drawable.ic_stat_note)
            .setContentTitle("Descargando ${model.title}")
            .setContentText("${done / 1_000_000} de ${total / 1_000_000} MB · $pct %")
            .setProgress(100, pct, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Cancelar", cancel).build())
            .build()
    }

    private fun foregroundInfo(model: CatalogModel, done: Long, total: Long) =
        ForegroundInfo(NOTIF_ID, notification(model, done, total), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val model = ModelCatalog.byId(inputData.getString(ModelDownloads.KEY_MODEL)) ?: ModelCatalog.MODELS.first()
        return foregroundInfo(model, 0, model.sizeMb * 1_000_000L)
    }

    private fun notifyDone(model: CatalogModel) {
        val perms = PendingIntent.getActivity(
            applicationContext, 77,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${applicationContext.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(applicationContext, CallNotifications.CH_AI)
            .setSmallIcon(R.drawable.ic_stat_note)
            .setContentTitle("${model.title} listo")
            .setContentText("Ya puedes quitarle a Teléfono el permiso «Red»: la IA funciona sin Internet.")
            .setStyle(Notification.BigTextStyle().bigText("Ya puedes quitarle a Teléfono el permiso «Red»: la IA funciona sin Internet."))
            .setContentIntent(MainActivity.pendingIntent(applicationContext, MainActivity.TAB_ASSISTANT))
            .addAction(Notification.Action.Builder(null, "Quitar permiso de Red", perms).build())
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_DONE_ID, n)
    }

    companion object {
        private const val NOTIF_ID = 4
        private const val NOTIF_DONE_ID = 5
    }
}

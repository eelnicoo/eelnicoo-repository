package com.eelnicoo.telefono.ai

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.eelnicoo.telefono.call.CallManager
import com.eelnicoo.telefono.call.CallNotifications
import com.eelnicoo.telefono.data.Notes
import com.eelnicoo.telefono.data.Phonebook
import com.eelnicoo.telefono.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Trabajos en segundo plano. Ninguno usa la red: WorkManager solo decide cuándo. */
object AiJobs {
    private const val NOTES = "ia-notas"
    private const val DIGEST = "ia-resumen"

    /** Resumir notas pendientes: ya mismo si hay batería de sobra; si no, cuando cargues el móvil. */
    fun processNotesSoon(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<NotesWorker>()
            .setInitialDelay(5, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(NOTES, ExistingWorkPolicy.REPLACE, req)
    }

    /** Resumen de pendientes: cada 6 horas, pero solo con el móvil cargando. */
    fun schedulePeriodic(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<DigestWorker>(6, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder().setRequiresCharging(true).setRequiresBatteryNotLow(true).build()
            ).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(DIGEST, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun runDigestNow(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            "$DIGEST-ya", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<DigestWorker>().build(),
        )
    }

    /** «Recordármelo»: notificación para devolver la llamada pasado un rato. */
    fun remindCall(ctx: Context, number: String, name: String?, minutes: Int) {
        val req = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(minutes.toLong(), TimeUnit.MINUTES)
            .setInputData(workDataOf("number" to number, "name" to name))
            .build()
        WorkManager.getInstance(ctx).enqueue(req)
    }

    internal fun appInForeground() =
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
}

/** Resume las notas que aún no se han procesado. Si ahora no conviene, lo deja para cuando cargues. */
class NotesWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (CallManager.inCall) return Result.retry()
        val pending = Notes.pending(ctx)
        if (pending.isEmpty()) return Result.success()
        if (AiManager.blocker(AiUse.BACKGROUND) != null) {
            // Ya lo hará DigestWorker con el móvil cargando.
            return Result.success()
        }
        for (n in pending) {
            if (CallManager.inCall) break
            val (summary, todo) = runCatching { Assistant.processNote(n) }.getOrElse { break }
            Notes.update(ctx, n.id) { it.copy(summary = summary, todo = todo, processed = true) }
        }
        if (!AiJobs.appInForeground()) withContext(Dispatchers.Main) { AiManager.unloadNow() }
        return Result.success()
    }
}

/** Con el móvil cargando: procesa notas atrasadas y prepara el resumen de pendientes. */
class DigestWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (CallManager.inCall) return Result.retry()
        if (AiManager.blocker(AiUse.BACKGROUND) != null) return Result.success()
        try {
            for (n in Notes.pending(ctx)) {
                if (CallManager.inCall) break
                val (summary, todo) = Assistant.processNote(n)
                Notes.update(ctx, n.id) { it.copy(summary = summary, todo = todo, processed = true) }
            }
            val calls = withContext(Dispatchers.IO) { Phonebook.recentCalls(ctx, 200) }
            val digest = Assistant.digest(ctx, calls)
            Prefs.get(ctx).aiDigest = digest
            Prefs.get(ctx).aiDigestTime = System.currentTimeMillis()
        } catch (_: AiUnavailable) {
            // se intentará en la siguiente ventana de carga
        } finally {
            if (!AiJobs.appInForeground()) withContext(Dispatchers.Main) { AiManager.unloadNow() }
        }
        return Result.success()
    }
}

class ReminderWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val number = inputData.getString("number") ?: return Result.success()
        val name = inputData.getString("name")
        val note = Notes.forNumber(applicationContext, number).firstOrNull { it.todo != null && !it.done }?.todo
        CallNotifications.showReminder(applicationContext, number, name, note)
        return Result.success()
    }
}

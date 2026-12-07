package com.eelnicoo.telefono.ring

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.eelnicoo.telefono.data.Prefs

/**
 * Vibración propia para las notificaciones: un zumbido corto (~0,3 s) y flojito,
 * que sube rápido y se apaga enseguida.
 *
 * Android no deja cambiar la vibración de las notificaciones de otras apps, así
 * que la app las «ve» con su servicio de notificaciones y vibra ella. Hay que
 * apagar la vibración de notificaciones del sistema para que no vibre dos veces.
 */
object NotificationVibes {
    // Un zumbido corto y flojito (~0,3 s): sube rápido, un instante arriba y se apaga.
    private const val RISE_MS = 100L
    private const val PEAK_MS = 50L
    private const val FALL_MS = 150L
    /** Fuerza máxima del zumbido (de 0 a 1): a la mitad, para que se note poco. */
    private const val PEAK = 0.47f
    private var last = 0L
    private val seen = LinkedHashSet<String>()

    /** La forma en tramos de 25 ms, para los móviles sin envolventes. */
    private fun waveform(intensity: Int): Pair<LongArray, IntArray> {
        val f = intensity.coerceIn(10, 100) / 100f
        val top = (255 * PEAK).toInt()
        val t = ArrayList<Long>(); val a = ArrayList<Int>()
        val rise = (RISE_MS / 25).toInt()
        for (i in 0 until rise) {
            val x = (i + 1f) / rise
            t += 25L; a += (top * (0.25f + 0.75f * x * x)).toInt()
        }
        t += PEAK_MS; a += top
        val fall = (FALL_MS / 25).toInt()
        for (i in 0 until fall) {
            val x = (i + 1f) / fall
            t += 25L; a += (top * (1f - x) * (1f - x * 0.4f)).toInt().coerceAtLeast(6)
        }
        return t.toLongArray() to IntArray(a.size) { (a[it] * f).toInt().coerceIn(1, 255) }
    }

    private fun effect(v: Vibrator, intensity: Int): VibrationEffect {
        if (Build.VERSION.SDK_INT >= 36 && Ringer.supportsHd(v)) {
            runCatching {
                val f = intensity.coerceIn(10, 100) / 100f
                return VibrationEffect.BasicEnvelopeBuilder()
                    .setInitialSharpness(0.6f)
                    .addControlPoint(0.12f * f, 0.6f, 30)          // arranca flojito
                    .addControlPoint(PEAK * f, 0.6f, RISE_MS - 30)  // sube rápido
                    .addControlPoint(PEAK * f, 0.6f, PEAK_MS)
                    .addControlPoint(0.12f * f, 0.6f, FALL_MS - 40) // y se apaga
                    .addControlPoint(0f, 0.6f, 40)
                    .build()
            }
        }
        val (t, a) = waveform(intensity)
        return if (v.hasAmplitudeControl()) VibrationEffect.createWaveform(t, a, -1)
        else VibrationEffect.createOneShot(RISE_MS / 2 + PEAK_MS, VibrationEffect.DEFAULT_AMPLITUDE)
    }

    /** ¿Está apagada la vibración de notificaciones del sistema? (null si no se sabe) */
    fun systemNotificationVibrationOff(ctx: Context): Boolean? = runCatching {
        android.provider.Settings.System.getInt(ctx.contentResolver, "notification_vibration_intensity") == 0
    }.getOrNull()

    fun play(ctx: Context) {
        val v = ctx.getSystemService(VibratorManager::class.java).defaultVibrator
        if (!v.hasVibrator()) return
        // Si el sistema ya no vibra con notificaciones, se usa otro tipo de vibración que ese ajuste no silencie.
        val usage = if (systemNotificationVibrationOff(ctx) == true) VibrationAttributes.USAGE_HARDWARE_FEEDBACK
        else VibrationAttributes.USAGE_NOTIFICATION
        v.vibrate(effect(v, Prefs.get(ctx).vibrationIntensity), VibrationAttributes.createForUsage(usage))
    }

    /** Decide si esta notificación «vibraría» y, si es así, vibra. La llama el servicio de notificaciones. */
    fun onPosted(listener: NotificationListenerService, sbn: StatusBarNotification) {
        val ctx = listener
        if (!Prefs.get(ctx).notificationVibration) return
        val n = sbn.notification
        val update = !seen.add(sbn.key)
        if (seen.size > 300) seen.remove(seen.first())
        when {
            sbn.packageName == ctx.packageName -> return
            sbn.isOngoing -> return
            n.category == Notification.CATEGORY_CALL -> return
            n.flags and Notification.FLAG_GROUP_SUMMARY != 0 -> return
            update && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0 -> return
        }
        // Igual que el sistema: en silencio no vibra; con No molestar, solo lo que se permita.
        if (ctx.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_SILENT) return
        val r = NotificationListenerService.Ranking()
        if (runCatching { listener.currentRanking.getRanking(sbn.key, r) }.getOrDefault(false)) {
            if (!r.matchesInterruptionFilter()) return
            if (r.importance < NotificationManager.IMPORTANCE_DEFAULT) return
            if (r.channel?.shouldVibrate() == false && r.channel?.vibrationPattern == null) return
        }
        // Varias notificaciones de golpe: una sola vibración
        val now = SystemClock.elapsedRealtime()
        if (now - last < 1500) return
        last = now
        play(ctx)
    }
}

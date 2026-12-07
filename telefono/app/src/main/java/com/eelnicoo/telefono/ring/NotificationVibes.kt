package com.eelnicoo.telefono.ring

import android.app.Notification
import android.app.NotificationChannel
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
import android.media.AudioAttributes
import android.media.RingtoneManager
import com.eelnicoo.telefono.R
import com.eelnicoo.telefono.data.Prefs

/**
 * Vibración propia para las notificaciones: un zumbido corto (~0,3 s) y fuerte,
 * que arranca con fuerza y se corta enseguida.
 *
 * Android no deja cambiar la vibración de las notificaciones de otras apps, así
 * que la app las «ve» con su servicio de notificaciones y vibra ella. Hay que
 * apagar la vibración de notificaciones del sistema para que no vibre dos veces.
 */
object NotificationVibes {
    // Un zumbido corto (~0,3 s) y fuerte: arranca ya con fuerza, se queda arriba y se corta rápido.
    private const val RISE_MS = 50L
    private const val PEAK_MS = 125L
    private const val FALL_MS = 125L
    private var last = 0L
    private val seen = LinkedHashSet<String>()

    /** La forma en tramos de 25 ms, para los móviles sin envolventes. */
    private fun waveform(intensity: Int): Pair<LongArray, IntArray> {
        val f = intensity.coerceIn(10, 100) / 100f
        val t = longArrayOf(25, 25, PEAK_MS, 25, 25, 25, 25, 25)
        val a = intArrayOf(140, 220, 255, 200, 150, 100, 60, 25)
        return t to IntArray(a.size) { (a[it] * f).toInt().coerceIn(1, 255) }
    }

    private fun effect(v: Vibrator, intensity: Int): VibrationEffect {
        if (Build.VERSION.SDK_INT >= 36 && Ringer.supportsHd(v)) {
            runCatching {
                val f = intensity.coerceIn(10, 100) / 100f
                // A la frecuencia donde el motor da más fuerza, si la dice
                val hz = Ringer.frequencies(v)?.first
                return if (hz != null) VibrationEffect.WaveformEnvelopeBuilder()
                    .setInitialFrequencyHz(hz)
                    .addControlPoint(0.4f * f, hz, 25)              // arranca ya con fuerza
                    .addControlPoint(f, hz, RISE_MS - 25)           // al máximo
                    .addControlPoint(f, hz, PEAK_MS)
                    .addControlPoint(0.35f * f, hz, FALL_MS - 40)   // y se corta rápido
                    .addControlPoint(0f, hz, 40)
                    .build()
                else VibrationEffect.BasicEnvelopeBuilder()
                    .setInitialSharpness(0.5f)
                    .addControlPoint(0.4f * f, 0.5f, 25)
                    .addControlPoint(f, 0.5f, RISE_MS - 25)
                    .addControlPoint(f, 0.5f, PEAK_MS)
                    .addControlPoint(0.35f * f, 0.5f, FALL_MS - 40)
                    .addControlPoint(0f, 0.5f, 40)
                    .build()
            }
        }
        val (t, a) = waveform(intensity)
        return if (v.hasAmplitudeControl()) VibrationEffect.createWaveform(t, a, -1)
        else VibrationEffect.createOneShot(RISE_MS + PEAK_MS, VibrationEffect.DEFAULT_AMPLITUDE)
    }

    /**
     * Con la vibración de notificaciones del sistema apagada hay que vibrar con otro «tipo», y cada
     * tipo tiene su propio nivel en Ajustes. Se usa el que esté más alto, para que se note bien.
     */
    private fun strongestUsage(ctx: Context): Int {
        fun level(key: String) = runCatching {
            android.provider.Settings.System.getInt(ctx.contentResolver, key)
        }.getOrDefault(-1)
        return listOf(
            VibrationAttributes.USAGE_RINGTONE to level("ring_vibration_intensity"),
            VibrationAttributes.USAGE_HARDWARE_FEEDBACK to level("hardware_haptic_feedback_intensity"),
            VibrationAttributes.USAGE_ALARM to level("alarm_vibration_intensity"),
        ).filter { it.second != 0 }.maxByOrNull { it.second }?.first ?: VibrationAttributes.USAGE_HARDWARE_FEEDBACK
    }

    /** ¿Está apagada la vibración de notificaciones del sistema? (null si no se sabe) */
    fun systemNotificationVibrationOff(ctx: Context): Boolean? = runCatching {
        android.provider.Settings.System.getInt(ctx.contentResolver, "notification_vibration_intensity") == 0
    }.getOrNull()

    fun play(ctx: Context) {
        val v = ctx.getSystemService(VibratorManager::class.java).defaultVibrator
        if (!v.hasVibrator()) return
        // Si el sistema ya no vibra con notificaciones, se usa otro tipo de vibración que ese ajuste no silencie.
        val usage = if (systemNotificationVibrationOff(ctx) == true) strongestUsage(ctx)
        else VibrationAttributes.USAGE_NOTIFICATION
        v.vibrate(effect(v, Prefs.get(ctx).vibrationIntensity), VibrationAttributes.createForUsage(usage))
    }

    /** Canal de la notificación de prueba: suena como una normal y la app vibra con ella. */
    private const val TEST_CHANNEL = "prueba_vibracion"

    /** Manda una notificación de prueba con sonido, para ajustar el retraso de la vibración. */
    fun postTest(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(TEST_CHANNEL, "Prueba de vibración", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Para probar que la vibración va a la vez que el sonido"
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
                enableVibration(false)
            }
        )
        runCatching {
            nm.notify(
                4242,
                Notification.Builder(ctx, TEST_CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_note)
                    .setContentTitle("Prueba de vibración")
                    .setContentText("¿Van a la vez el sonido y la vibración?")
                    .setTimeoutAfter(5000)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }

    private val handler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** Decide si esta notificación «vibraría» y, si es así, vibra. La llama el servicio de notificaciones. */
    fun onPosted(listener: NotificationListenerService, sbn: StatusBarNotification) {
        val ctx = listener
        if (!Prefs.get(ctx).notificationVibration) return
        val n = sbn.notification
        val test = sbn.packageName == ctx.packageName && n.channelId == TEST_CHANNEL
        val update = !seen.add(sbn.key)
        if (seen.size > 300) seen.remove(seen.first())
        when {
            test -> {}
            sbn.packageName == ctx.packageName -> return
            sbn.isOngoing -> return
            n.category == Notification.CATEGORY_CALL -> return
            n.flags and Notification.FLAG_GROUP_SUMMARY != 0 -> return
            update && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0 -> return
        }
        // Igual que el sistema: en silencio no vibra; con No molestar, solo lo que se permita.
        val audio = ctx.getSystemService(AudioManager::class.java)
        if (audio.ringerMode == AudioManager.RINGER_MODE_SILENT) return
        val r = NotificationListenerService.Ranking()
        val ranked = runCatching { listener.currentRanking.getRanking(sbn.key, r) }.getOrDefault(false)
        if (ranked) {
            if (!r.matchesInterruptionFilter()) return
            if (r.importance < NotificationManager.IMPORTANCE_DEFAULT) return
            if (!test && r.channel?.shouldVibrate() == false && r.channel?.vibrationPattern == null) return
        }
        // Varias notificaciones de golpe: una sola vibración
        val now = SystemClock.elapsedRealtime()
        if (now - last < 1500) return
        last = now
        // Si va a sonar, el sonido tarda un poco en salir: se espera para vibrar a la vez.
        val sounds = audio.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
            audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION) > 0 &&
            (!ranked || r.channel?.sound != null)
        val delay = if (sounds) Prefs.get(ctx).notificationVibrationDelay.toLong() else 0L
        if (delay <= 0) play(ctx) else handler.postDelayed({ play(ctx.applicationContext) }, delay)
    }
}

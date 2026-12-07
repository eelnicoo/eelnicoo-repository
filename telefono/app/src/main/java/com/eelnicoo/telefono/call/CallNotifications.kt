package com.eelnicoo.telefono.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.util.Log
import com.eelnicoo.telefono.MainActivity
import com.eelnicoo.telefono.R

/** Notificaciones de llamada entrante, en curso, notas después de colgar y recordatorios. */
object CallNotifications {
    const val CH_INCOMING = "entrantes"
    const val CH_ONGOING = "en_curso"
    const val CH_NOTES = "notas"
    const val CH_REMINDERS = "recordatorios"
    const val CH_AI = "ia"

    private const val ID_CALL = 1
    const val ID_AI = 3
    private const val ID_NOTE_BASE = 1000
    private const val ID_REMINDER_BASE = 2000

    const val ACTION_DECLINE = "com.eelnicoo.telefono.DECLINE"
    const val ACTION_HANGUP = "com.eelnicoo.telefono.HANGUP"
    const val ACTION_NOTE = "com.eelnicoo.telefono.NOTE"
    const val EXTRA_NUMBER = "number"
    const val EXTRA_NAME = "name"
    const val EXTRA_NOTIF_ID = "notif_id"
    const val KEY_NOTE_TEXT = "note_text"

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_INCOMING, "Llamadas entrantes", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // el tono y la vibración los pone la app
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ONGOING, "Llamada en curso", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null); enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_NOTES, "Notas después de llamar", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_REMINDERS, "Recordatorios de llamada", NotificationManager.IMPORTANCE_HIGH)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_AI, "Asistente (IA local)", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun nm(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    private fun callScreen(ctx: Context, answer: Boolean): PendingIntent {
        val i = Intent(ctx, InCallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (answer) i.action = InCallActivity.ACTION_ANSWER
        return PendingIntent.getActivity(
            ctx, if (answer) 11 else 10, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun broadcast(ctx: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, code, Intent(ctx, CallActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun person(ctx: Context, call: UiCall): Person =
        Person.Builder().setName(call.title).setImportant(true)
            .setIcon(Icon.createWithResource(ctx, R.drawable.ic_person)).build()

    fun showIncoming(ctx: Context, call: UiCall) {
        val b = Notification.Builder(ctx, CH_INCOMING)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(call.title)
            .setContentText(if (call.selfManaged) "Llamada de ${call.appName ?: "otra app"}" else "Llamada entrante")
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setFullScreenIntent(callScreen(ctx, false), true)
            .setContentIntent(callScreen(ctx, false))
            .setColor(0xFF19C37D.toInt())
        val styled = runCatching {
            b.setStyle(
                Notification.CallStyle.forIncomingCall(
                    person(ctx, call), broadcast(ctx, ACTION_DECLINE, 20), callScreen(ctx, true),
                )
            ).build()
        }.getOrElse {
            Log.w("Notif", "CallStyle no disponible", it)
            b.setStyle(null)
                .addAction(Notification.Action.Builder(null, "Rechazar", broadcast(ctx, ACTION_DECLINE, 20)).build())
                .addAction(Notification.Action.Builder(null, "Contestar", callScreen(ctx, true)).build())
                .build()
        }
        nm(ctx).notify(ID_CALL, styled)
    }

    fun showOngoing(ctx: Context, call: UiCall) {
        val text = when (call.state) {
            android.telecom.Call.STATE_DIALING, android.telecom.Call.STATE_CONNECTING -> "Llamando…"
            android.telecom.Call.STATE_HOLDING -> "En espera"
            else -> "Llamada en curso"
        }
        val b = Notification.Builder(ctx, CH_ONGOING)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(call.title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(callScreen(ctx, false))
            .setColor(0xFF19C37D.toInt())
            .addAction(Notification.Action.Builder(null, "Colgar", broadcast(ctx, ACTION_HANGUP, 21)).build())
        if (call.connectTime > 0 && call.state == android.telecom.Call.STATE_ACTIVE) {
            b.setUsesChronometer(true).setWhen(call.connectTime).setShowWhen(true)
        }
        nm(ctx).notify(ID_CALL, b.build())
    }

    fun cancelCall(ctx: Context) = nm(ctx).cancel(ID_CALL)

    /** Después de colgar: «¿Apuntas algo?», con respuesta directa desde la notificación. */
    fun showPostCall(ctx: Context, number: String, name: String?, seconds: Long) {
        val id = ID_NOTE_BASE + (System.currentTimeMillis() % 900).toInt()
        val title = name ?: com.eelnicoo.telefono.data.Phonebook.format(number)
        val remote = RemoteInput.Builder(KEY_NOTE_TEXT).setLabel("Qué quieres recordar").build()
        val intent = Intent(ctx, NoteReceiver::class.java).setAction(ACTION_NOTE)
            .putExtra(EXTRA_NUMBER, number).putExtra(EXTRA_NAME, name).putExtra(EXTRA_NOTIF_ID, id)
        val pi = PendingIntent.getBroadcast(
            ctx, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val action = Notification.Action.Builder(
            Icon.createWithResource(ctx, R.drawable.ic_stat_note), "Añadir nota", pi,
        ).addRemoteInput(remote).setAllowGeneratedReplies(false).build()
        val n = Notification.Builder(ctx, CH_NOTES)
            .setSmallIcon(R.drawable.ic_stat_note)
            .setContentTitle("Llamada con $title · ${formatDuration(seconds)}")
            .setContentText("¿Apuntas algo? La IA lo resume y te lo recuerda.")
            .setAutoCancel(true)
            .setTimeoutAfter(15 * 60 * 1000L)
            .addAction(action)
            .setContentIntent(MainActivity.pendingIntent(ctx, MainActivity.TAB_ASSISTANT))
            .build()
        nm(ctx).notify(id, n)
    }

    fun noteSaved(ctx: Context, notifId: Int, title: String) {
        val n = Notification.Builder(ctx, CH_NOTES)
            .setSmallIcon(R.drawable.ic_stat_note)
            .setContentTitle("Nota guardada")
            .setContentText(title)
            .setTimeoutAfter(4000)
            .build()
        nm(ctx).notify(notifId, n)
    }

    fun showReminder(ctx: Context, number: String, name: String?, text: String?) {
        val id = ID_REMINDER_BASE + (Math.abs(number.hashCode()) % 900)
        val title = name ?: com.eelnicoo.telefono.data.Phonebook.format(number)
        val callPi = PendingIntent.getActivity(
            ctx, id, MainActivity.callIntent(ctx, number),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(ctx, CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle("Llamar a $title")
            .setContentText(text ?: "Te pediste que te lo recordara")
            .setAutoCancel(true)
            .setContentIntent(callPi)
            .addAction(Notification.Action.Builder(null, "Llamar", callPi).build())
            .build()
        nm(ctx).notify(id, n)
    }

    fun formatDuration(sec: Long): String {
        val m = sec / 60; val s = sec % 60
        return if (m >= 60) "%d h %02d min".format(m / 60, m % 60) else if (m > 0) "$m min" else "$s s"
    }

    fun telUri(number: String): Uri = Uri.fromParts("tel", number, null)
}

package com.eelnicoo.telefono.call

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telecom.Call
import com.eelnicoo.telefono.ai.AiJobs
import com.eelnicoo.telefono.data.Notes

/** Botones «Rechazar» y «Colgar» de las notificaciones. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val calls = CallManager.calls.value
        when (intent.action) {
            CallNotifications.ACTION_DECLINE ->
                calls.firstOrNull { it.state == Call.STATE_RINGING }?.let { CallManager.reject(it.call) }
            CallNotifications.ACTION_HANGUP ->
                CallManager.primary(calls)?.let { CallManager.hangup(it.call) }
        }
    }
}

/** Respuesta escrita en la notificación de después de colgar. */
class NoteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(CallNotifications.KEY_NOTE_TEXT)?.toString()?.trim()
        if (text.isNullOrEmpty()) return
        val number = intent.getStringExtra(CallNotifications.EXTRA_NUMBER).orEmpty()
        val name = intent.getStringExtra(CallNotifications.EXTRA_NAME)
        val notifId = intent.getIntExtra(CallNotifications.EXTRA_NOTIF_ID, 0)
        Notes.add(context, number, name, text)
        CallNotifications.noteSaved(context, notifId, text)
        AiJobs.processNotesSoon(context)
    }
}

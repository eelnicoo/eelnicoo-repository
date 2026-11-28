package com.eelnicoo.telefono.call

import android.content.Context
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.TelecomManager
import com.eelnicoo.telefono.data.Phonebook
import com.eelnicoo.telefono.data.Prefs

/**
 * Filtro de llamadas, sin IA (tiene que contestar en milisegundos):
 * - Números ocultos: se pueden rechazar.
 * - Silenciar desconocidos: la llamada entra pero sin sonar.
 * - Llamadas repetidas: si el mismo número insiste en menos de 3 minutos, suena igualmente.
 */
class ScreeningService : CallScreeningService() {

    override fun onScreenCall(details: Call.Details) {
        if (details.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondToCall(details, CallResponse.Builder().build())
            return
        }
        val prefs = Prefs.get(this)
        val number = details.handle?.schemeSpecificPart
        val hidden = number.isNullOrBlank() || details.handlePresentation != TelecomManager.PRESENTATION_ALLOWED
        val repeated = RepeatedCalls.check(this, number)

        val response = CallResponse.Builder()
        when {
            hidden && prefs.blockHidden -> response
                .setDisallowCall(true).setRejectCall(true)
                .setSkipCallLog(false).setSkipNotification(false)
            prefs.silenceUnknown && !hidden && !Phonebook.isContact(this, number) &&
                !(prefs.repeatedCalls && repeated) -> response.setSilenceCall(true)
            prefs.silenceUnknown && hidden -> response.setSilenceCall(true)
        }
        respondToCall(details, response.build())
    }
}

/** Recuerda cuándo llamó cada número para la regla de «llamadas repetidas». */
object RepeatedCalls {
    private const val WINDOW_MS = 3 * 60 * 1000L

    /** Devuelve true si este número ya llamó hace menos de 3 minutos, y apunta esta llamada. */
    fun check(ctx: Context, number: String?): Boolean {
        val key = Phonebook.key(number)
        if (key.isEmpty()) return false
        val sp = ctx.getSharedPreferences("repetidas", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = sp.getLong(key, 0L)
        sp.edit().apply {
            // limpia lo viejo para no acumular números
            sp.all.forEach { (k, v) -> if (v is Long && now - v > WINDOW_MS) remove(k) }
            putLong(key, now)
        }.apply()
        return last > 0 && now - last < WINDOW_MS
    }
}

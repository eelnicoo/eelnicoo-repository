package com.eelnicoo.telefono.call

import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.VideoProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Foto de una llamada para la interfaz. */
data class UiCall(
    val call: Call,
    val number: String,
    val name: String?,
    val state: Int,
    val connectTime: Long,
    val canHold: Boolean,
    val isIncoming: Boolean,
    /** Llamada de otra app (WhatsApp...) que llega por el sistema de llamadas de Android. */
    val selfManaged: Boolean = false,
    val appPackage: String? = null,
    val appName: String? = null,
) {
    val title get() = name?.takeIf { it.isNotBlank() }
        ?: com.eelnicoo.telefono.data.Phonebook.format(number).ifBlank { appName ?: "Número oculto" }
}

/** Estado compartido de las llamadas en curso entre el InCallService y las pantallas. */
object CallManager {
    private val _calls = MutableStateFlow<List<UiCall>>(emptyList())
    val calls: StateFlow<List<UiCall>> = _calls

    private val _audio = MutableStateFlow<CallAudioState?>(null)
    val audio: StateFlow<CallAudioState?> = _audio

    /** Se rellena al crearse el servicio; null si no hay llamadas. */
    @Volatile var service: TelefonoInCallService? = null

    val inCall: Boolean get() = _calls.value.isNotEmpty()

    internal fun publish(list: List<Call>, names: Map<Call, String?>, appNames: Map<String, String> = emptyMap()) {
        _calls.value = list.map { c ->
            val d = c.details
            val self = d.hasProperty(Call.Details.PROPERTY_SELF_MANAGED)
            val pkg = d.accountHandle?.componentName?.packageName
            UiCall(
                call = c,
                number = d.handle?.schemeSpecificPart.orEmpty(),
                name = d.contactDisplayName?.takeIf { it.isNotBlank() }
                    ?: names[c]
                    ?: d.callerDisplayName?.takeIf { self && it.isNotBlank() },
                state = d.state,
                connectTime = d.connectTimeMillis,
                canHold = d.can(Call.Details.CAPABILITY_HOLD) || d.can(Call.Details.CAPABILITY_SUPPORT_HOLD),
                isIncoming = d.callDirection == Call.Details.DIRECTION_INCOMING,
                selfManaged = self,
                appPackage = if (self) pkg else null,
                appName = if (self) pkg?.let { appNames[it] ?: it } else null,
            )
        }
    }

    internal fun publishAudio(state: CallAudioState?) { _audio.value = state }

    /** La llamada que se enseña en grande: la que suena, si no la activa, si no la que marca... */
    fun primary(list: List<UiCall> = _calls.value): UiCall? =
        list.firstOrNull { it.state == Call.STATE_RINGING }
            ?: list.firstOrNull { it.state == Call.STATE_ACTIVE }
            ?: list.firstOrNull { it.state == Call.STATE_DIALING || it.state == Call.STATE_CONNECTING }
            ?: list.firstOrNull { it.state == Call.STATE_HOLDING }
            ?: list.firstOrNull()

    /**
     * Llamadas de otras apps: al cogerlas desde aquí, la app (WhatsApp) abre su pantalla
     * encima. Durante unos segundos, Teléfono se vuelve a poner delante, salvo que el
     * usuario haya pulsado «Abrir WhatsApp».
     */
    @Volatile var voipAnsweredAt = 0L
    @Volatile var userOpenedVoipApp = false

    fun answer(c: Call) {
        if (c.details.hasProperty(Call.Details.PROPERTY_SELF_MANAGED)) {
            voipAnsweredAt = android.os.SystemClock.elapsedRealtime()
            userOpenedVoipApp = false
        }
        c.answer(VideoProfile.STATE_AUDIO_ONLY)
    }

    fun reject(c: Call) {
        if (endVoip(c)) return
        if (c.details.state == Call.STATE_RINGING) c.reject(false, null) else c.disconnect()
    }

    fun hangup(c: Call) {
        if (endVoip(c)) return
        c.disconnect()
    }

    /**
     * Llamadas de WhatsApp...: se cuelgan con el botón de su propia notificación, porque hay
     * versiones que no hacen caso a Android. Si a los 1,5 s sigue ahí, se pide también por Android.
     */
    private fun endVoip(c: Call): Boolean {
        val d = c.details
        if (!d.hasProperty(Call.Details.PROPERTY_SELF_MANAGED)) return false
        val ringing = d.state == Call.STATE_RINGING
        val pkg = d.accountHandle?.componentName?.packageName
        if (!CallerPhotos.endViaApp(pkg, ringing)) return false
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (_calls.value.any { it.call == c } && c.details.state != Call.STATE_DISCONNECTED) {
                if (c.details.state == Call.STATE_RINGING) c.reject(false, null) else c.disconnect()
            }
        }, 1500)
        return true
    }

    fun toggleHold(c: Call) {
        if (c.details.state == Call.STATE_HOLDING) c.unhold() else c.hold()
    }

    /** Pone en espera la activa y contesta la que entra. */
    fun holdAndAnswer(ringing: Call) {
        _calls.value.firstOrNull { it.state == Call.STATE_ACTIVE }?.call?.hold()
        answer(ringing)
    }

    /** Cambia entre la llamada activa y la que está en espera. */
    fun swap() {
        val active = _calls.value.firstOrNull { it.state == Call.STATE_ACTIVE }?.call
        val held = _calls.value.firstOrNull { it.state == Call.STATE_HOLDING }?.call ?: return
        active?.hold()
        held.unhold()
    }

    fun setMuted(muted: Boolean) { service?.setMuted(muted) }

    @Suppress("DEPRECATION")
    fun setSpeaker(on: Boolean) {
        service?.setAudioRoute(if (on) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_WIRED_OR_EARPIECE)
    }

    @Suppress("DEPRECATION")
    fun setRoute(route: Int) { service?.setAudioRoute(route) }

    fun silenceRinger() { service?.silenceRinging() }

    fun dtmf(c: Call, digit: Char) {
        c.playDtmfTone(digit)
        c.stopDtmfTone()
    }
}

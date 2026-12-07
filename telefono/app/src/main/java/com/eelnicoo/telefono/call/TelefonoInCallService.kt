package com.eelnicoo.telefono.call

import android.content.Intent
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.util.Log
import com.eelnicoo.telefono.ai.AiManager
import com.eelnicoo.telefono.data.Phonebook
import com.eelnicoo.telefono.data.Prefs
import com.eelnicoo.telefono.ring.Ringer
import com.eelnicoo.telefono.rec.CallRecorder
import com.eelnicoo.telefono.rec.ShizukuRecorder

/**
 * El corazón de la app como teléfono predeterminado: Android le pasa aquí
 * cada llamada. Declara IN_CALL_SERVICE_RINGING, así que el timbre (tono +
 * vibración tipo iPhone) lo pone la app y no el sistema.
 */
class TelefonoInCallService : InCallService() {

    private lateinit var ringer: Ringer
    private val names = HashMap<Call, String?>()
    private val callbacks = HashMap<Call, Call.Callback>()
    private val answered = HashSet<Call>()
    private var lastNotification: String? = null

    override fun onCreate() {
        super.onCreate()
        ringer = Ringer(this)
        CallManager.service = this
    }

    override fun onDestroy() {
        CallRecorder.stop(this)
        ringer.stop()
        CallManager.service = null
        CallManager.publish(emptyList(), emptyMap())
        CallNotifications.cancelCall(this)
        super.onDestroy()
    }

    /** Llamadas de otras apps (WhatsApp...) que se dejan pasar sin enseñarlas (opción apagada). */
    private val ignored = HashSet<Call>()
    private val appNames = HashMap<String, String>()

    private fun isSelfManaged(c: Call) = c.details.hasProperty(Call.Details.PROPERTY_SELF_MANAGED)

    /** Las llamadas que enseña la app: las normales, y las de otras apps si está la opción experimental. */
    private val visibleCalls get() = calls.filter { it !in ignored }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        if (isSelfManaged(call)) {
            if (!Prefs.get(this).voipCalls) { ignored += call; return }
            call.details.accountHandle?.componentName?.packageName?.let { pkg ->
                if (pkg !in appNames) appNames[pkg] = VoipCalls.appLabel(this, pkg)
            }
        }
        // Durante una llamada la IA no ocupa ni RAM ni CPU.
        AiManager.onCallStarted()
        // Si se graba con Shizuku, se arranca ya su proceso para que esté listo al descolgar.
        Prefs.get(this).let { if (it.recordCalls && it.useShizuku) ShizukuRecorder.warmUp() }
        val number = call.details.handle?.schemeSpecificPart
        names[call] = call.details.contactDisplayName?.takeIf { it.isNotBlank() }
            ?: Phonebook.lookupName(this, number)

        val cb = object : Call.Callback() {
            override fun onStateChanged(c: Call, state: Int) {
                if (state == Call.STATE_ACTIVE && answered.add(c)) {
                    maybeAutoRecord(c)
                    if (isSelfManaged(c)) keepOurScreenInFront()
                }
                refresh()
            }
            override fun onDetailsChanged(c: Call, details: Call.Details) = refresh()
        }
        callbacks[call] = cb
        call.registerCallback(cb)

        if (call.details.state == Call.STATE_RINGING) {
            val others = visibleCalls.any { it != call && it.details.state != Call.STATE_RINGING }
            if (isSelfManaged(call)) {
                // El tono y la vibración los pone la propia app (WhatsApp); aquí solo la pantalla,
                // y se intenta abrir ya para que quede por encima de la suya.
                showCallScreen()
            } else if (others) {
                callWaitingBuzz()
            } else {
                val silent = call.details.extras?.getBoolean(Call.EXTRA_SILENT_RINGING_REQUESTED) == true
                ringer.start(call.details.handle, silent)
            }
        } else {
            showCallScreen()
        }
        refresh()
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        if (ignored.remove(call)) return
        callbacks.remove(call)?.let { call.unregisterCallback(it) }
        val wasAnswered = answered.remove(call)
        val name = names.remove(call)
        val number = call.details.handle?.schemeSpecificPart.orEmpty()
        val connect = call.details.connectTimeMillis
        val seconds = if (connect > 0) (System.currentTimeMillis() - connect) / 1000 else 0
        if (wasAnswered && seconds >= 15 && Prefs.get(this).postCallNotes && !isSelfManaged(call)) {
            CallNotifications.showPostCall(this, number, name, seconds)
        }
        refresh()
        if (visibleCalls.isEmpty()) {
            CallerPhotos.clear()
            CallRecorder.stop(this)
            if (CallRecorder.active.value == null) ShizukuRecorder.release()
            lastNotification = null
            CallNotifications.cancelCall(this)
            AiManager.onCallsEnded(applicationContext)
        }
    }

    override fun onSilenceRinger() {
        ringer.silence()
    }

    @Deprecated("Sigue llegando en Android 16; es lo más simple para saber altavoz/silencio")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        CallManager.publishAudio(audioState)
    }

    override fun onBringToForeground(showDialpad: Boolean) {
        showCallScreen()
    }

    fun silenceRinging() = ringer.silence()

    /** Grabación automática según los ajustes (desconocidos / todas, menos los contactos excluidos). */
    private fun maybeAutoRecord(c: Call) {
        if (CallRecorder.active.value != null || isSelfManaged(c)) return
        val number = c.details.handle?.schemeSpecificPart.orEmpty()
        val isContact = names[c] != null || Phonebook.isContact(this, number)
        if (CallRecorder.shouldAutoRecord(this, number, isContact)) {
            CallRecorder.start(this, number, names[c], c.details.callDirection == Call.Details.DIRECTION_INCOMING, auto = true)
        }
    }

    private fun refresh() {
        CallManager.publish(visibleCalls, names, appNames)
        val list = CallManager.calls.value
        if (list.none { it.state == Call.STATE_RINGING }) ringer.stop()
        val primary = CallManager.primary(list)
        // Solo se vuelve a publicar si cambia algo visible (evita relanzar la pantalla completa).
        val key = primary?.let { "${System.identityHashCode(it.call)}|${it.state}|${it.title}|${it.connectTime}" }
        if (key == lastNotification) return
        lastNotification = key
        when {
            primary == null -> CallNotifications.cancelCall(this)
            primary.state == Call.STATE_RINGING -> CallNotifications.showIncoming(this, primary)
            else -> CallNotifications.showOngoing(this, primary)
        }
    }

    private fun showCallScreen() {
        runCatching {
            startActivity(
                Intent(this, InCallActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }.onFailure { Log.w("InCall", "No se pudo abrir la pantalla de llamada", it) }
    }

    /**
     * Tras coger una llamada de WhatsApp desde aquí, WhatsApp abre su pantalla encima:
     * se vuelve a poner la de Teléfono delante varias veces durante los primeros segundos.
     */
    private fun keepOurScreenInFront() {
        val answeredAt = CallManager.voipAnsweredAt
        if (answeredAt == 0L) return
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        // En móviles más lentos (Pixel 8) WhatsApp tarda más en abrir su pantalla
        listOf(350L, 900L, 1700L, 3000L, 4500L, 6500L).forEach { delay ->
            h.postDelayed({
                val recent = android.os.SystemClock.elapsedRealtime() - answeredAt < 8000
                if (recent && !CallManager.userOpenedVoipApp && visibleCalls.isNotEmpty()) bringToFront()
            }, delay)
        }
    }

    private fun bringToFront() {
        runCatching {
            startActivity(
                Intent(this, InCallActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            )
        }
    }

    /** Llamada en espera: dos toques suaves en vez del timbre completo. */
    private fun callWaitingBuzz() {
        val v = getSystemService(VibratorManager::class.java).defaultVibrator
        v.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 120, 150, 120), intArrayOf(0, 200, 0, 200), -1),
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_RINGTONE),
        )
    }
}

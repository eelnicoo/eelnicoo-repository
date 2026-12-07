package com.eelnicoo.telefono.call

import android.app.Notification
import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Foto de perfil de quien llama por WhatsApp (u otra app de llamadas).
 * Android no la pasa con la llamada, pero WhatsApp la pone en su notificación de
 * llamada: con «acceso a notificaciones», la app la coge de ahí. Solo mira las
 * notificaciones de llamada de las apps de llamadas; no guarda nada.
 */
object CallerPhotos {
    private val _photos = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    /** Foto por paquete de la app (com.whatsapp → foto de quien llama ahora). */
    val photos: StateFlow<Map<String, ImageBitmap>> = _photos

    internal fun put(pkg: String, bmp: ImageBitmap) { _photos.value = _photos.value + (pkg to bmp) }
    fun clear() { _photos.value = emptyMap(); callNotifs.clear() }

    /** Última notificación de llamada de cada app (clave, notificación), para colgar con su propio botón. */
    private val callNotifs = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Notification>>()

    internal fun rememberCall(sbn: StatusBarNotification) {
        val n = sbn.notification
        val e = n.extras
        val isCall = n.category == Notification.CATEGORY_CALL || e.containsKey(Notification.EXTRA_CALL_PERSON) ||
            e.containsKey(Notification.EXTRA_HANG_UP_INTENT) || e.containsKey(Notification.EXTRA_DECLINE_INTENT)
        if (isCall) callNotifs[sbn.packageName] = sbn.key to n
    }

    internal fun forget(sbn: StatusBarNotification) {
        if (callNotifs[sbn.packageName]?.first == sbn.key) callNotifs.remove(sbn.packageName)
    }

    /** Abre la pantalla de llamada de la app (lo que hace tocar su notificación de llamada). */
    fun openCallScreen(pkg: String): Boolean {
        val n = callNotifs[pkg]?.second ?: return false
        val pi = n.contentIntent ?: n.fullScreenIntent ?: return false
        return sendAllowed(pi)
    }

    private fun sendAllowed(pi: PendingIntent): Boolean {
        @Suppress("DEPRECATION")
        val opts = ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            .toBundle()
        return runCatching { pi.send(null, 0, null, null, null, null, opts); true }
            .onFailure { android.util.Log.w("CallerPhotos", "No se pudo usar la notificación de llamada", it) }
            .getOrDefault(false)
    }

    private val HANG_UP = Regex("colgar|finalizar|terminar|cortar|hang ?up|end call|^end$", RegexOption.IGNORE_CASE)
    private val DECLINE = Regex("rechazar|declinar|decline|reject|ignorar|ignore|colgar|hang ?up", RegexOption.IGNORE_CASE)

    /**
     * Cuelga (o rechaza) la llamada de otra app pulsando el botón de su propia notificación,
     * como si se pulsara «Colgar» en WhatsApp. Algunas versiones de WhatsApp no hacen caso
     * cuando Android les pide colgar, pero su botón siempre funciona. true si se ha pulsado.
     */
    fun endViaApp(pkg: String?, ringing: Boolean): Boolean {
        val n = callNotifs[pkg ?: return false]?.second ?: return false
        val keys = if (ringing) listOf(Notification.EXTRA_DECLINE_INTENT, Notification.EXTRA_HANG_UP_INTENT)
        else listOf(Notification.EXTRA_HANG_UP_INTENT, Notification.EXTRA_DECLINE_INTENT)
        val fromExtras = keys.firstNotNullOfOrNull { k ->
            runCatching { n.extras.getParcelable(k, PendingIntent::class.java) }.getOrNull()
        }
        val words = if (ringing) DECLINE else HANG_UP
        val fromAction = n.actions?.firstOrNull { a -> a.title?.let { words.containsMatchIn(it) } == true }?.actionIntent
        val pi = fromExtras ?: fromAction ?: return false
        return sendAllowed(pi)
    }

    fun accessGranted(ctx: Context): Boolean = runCatching {
        ctx.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(ctx, CallerPhotoListener::class.java))
    }.getOrDefault(false)

    private val CALL_APPS = setOf("com.whatsapp", "com.whatsapp.w4b")

    /** ¿Es una notificación de llamada de una app de llamadas que nos interesa? */
    internal fun isCallFrom(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName
        val inCall = CallManager.calls.value.any { it.selfManaged && it.appPackage == pkg }
        if (pkg !in CALL_APPS && !inCall) return false
        val n = sbn.notification
        return n.category == Notification.CATEGORY_CALL ||
            n.extras.containsKey(Notification.EXTRA_CALL_PERSON) || inCall
    }

    internal fun extract(ctx: Context, n: Notification): ImageBitmap? {
        val person = runCatching { n.extras.getParcelable(Notification.EXTRA_CALL_PERSON, Person::class.java) }.getOrNull()
        val icons: List<Icon?> = listOf(person?.icon, n.getLargeIcon())
        for (icon in icons) {
            val bmp = runCatching { icon?.loadDrawable(ctx)?.toBitmap(256, 256) }.getOrNull() ?: continue
            return bmp.asImageBitmap()
        }
        return null
    }
}

class CallerPhotoListener : NotificationListenerService() {
    override fun onListenerConnected() {
        runCatching { activeNotifications?.forEach { handle(it) } }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        handle(sbn)
        // Vibración propia de notificaciones (si está activada en Ajustes)
        runCatching { com.eelnicoo.telefono.ring.NotificationVibes.onPosted(this, sbn) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.let { CallerPhotos.forget(it) }
    }

    private fun handle(sbn: StatusBarNotification) {
        if (!CallerPhotos.isCallFrom(sbn)) return
        CallerPhotos.rememberCall(sbn)
        CallerPhotos.extract(this, sbn.notification)?.let { CallerPhotos.put(sbn.packageName, it) }
    }
}

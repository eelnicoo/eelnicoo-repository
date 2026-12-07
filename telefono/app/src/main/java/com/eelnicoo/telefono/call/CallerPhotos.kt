package com.eelnicoo.telefono.call

import android.app.Notification
import android.app.NotificationManager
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
    fun clear() { _photos.value = emptyMap() }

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

    private fun handle(sbn: StatusBarNotification) {
        if (!CallerPhotos.isCallFrom(sbn)) return
        CallerPhotos.extract(this, sbn.notification)?.let { CallerPhotos.put(sbn.packageName, it) }
    }
}

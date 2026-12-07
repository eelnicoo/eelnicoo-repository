package com.eelnicoo.telefono.call

import android.app.AppOpsManager
import android.content.Context
import android.os.Process
import com.eelnicoo.telefono.rec.ShizukuRecorder

/**
 * Experimental: que las llamadas de WhatsApp (y otras apps que avisan a Android
 * de sus llamadas) salgan con la pantalla de Teléfono.
 *
 * Android solo pasa esas llamadas a la app de teléfono si tiene el permiso
 * MANAGE_ONGOING_CALLS, que es de tipo «appop»: no se puede pedir, pero sí
 * activar con un comando de ADB. La app lo hace con Shizuku.
 */
object VoipCalls {
    private const val OP = "android:manage_ongoing_calls"
    private const val WHATSAPP = "com.whatsapp"

    enum class Integration { YES, NO, UNKNOWN }

    fun permissionGranted(ctx: Context): Boolean = runCatching {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        ops.unsafeCheckOpNoThrow(OP, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun userId() = Process.myUid() / 100000

    /** Activa o quita el permiso con Shizuku. Devuelve null si fue bien, o el error. Fuera del hilo principal. */
    fun setPermission(ctx: Context, allow: Boolean): String? {
        val mode = if (allow) "allow" else "default"
        val out = ShizukuRecorder.shell("appops set --user ${userId()} ${ctx.packageName} MANAGE_ONGOING_CALLS $mode")
            ?: return "Shizuku no está en marcha o falta darle permiso a Teléfono"
        if (allow && !permissionGranted(ctx)) return out.trim().ifEmpty { "Android no ha aceptado el permiso" }
        return null
    }

    /** ¿WhatsApp avisa a Android de sus llamadas? Se mira en «dumpsys telecom». Fuera del hilo principal. */
    fun whatsappIntegration(): Integration {
        val out = ShizukuRecorder.shell("dumpsys telecom", 15000) ?: return Integration.UNKNOWN
        if (out.isBlank()) return Integration.UNKNOWN
        return if (out.contains("ComponentInfo{$WHATSAPP/") || out.contains("$WHATSAPP/")) Integration.YES else Integration.NO
    }
}

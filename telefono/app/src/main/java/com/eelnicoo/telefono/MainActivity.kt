package com.eelnicoo.telefono

import android.Manifest
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.telecom.TelecomManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.eelnicoo.telefono.ui.AppRoot
import com.eelnicoo.telefono.ui.TelefonoTheme

class MainActivity : ComponentActivity() {

    /** Se incrementa al volver a la app para releer permisos, registro, etc. */
    val resumeTick = mutableIntStateOf(0)
    val tab = mutableIntStateOf(TAB_RECENTS)
    val dialNumber = mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Iconos de la barra (hora, batería) siempre blancos: la app es negra aunque el sistema esté en tema claro.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        handleIntent(intent)
        setContent { TelefonoTheme { AppRoot(this) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(EXTRA_CALL)?.let { placeCall(this, it); return }
        if (intent.hasExtra(EXTRA_TAB)) tab.intValue = intent.getIntExtra(EXTRA_TAB, TAB_RECENTS)
        when (intent.action) {
            Intent.ACTION_DIAL, Intent.ACTION_VIEW -> {
                val data = intent.data
                if (data?.scheme == "tel") {
                    dialNumber.value = data.schemeSpecificPart.orEmpty()
                    tab.intValue = TAB_KEYPAD
                } else if (intent.type == CallLog.Calls.CONTENT_TYPE) {
                    tab.intValue = TAB_RECENTS
                } else if (intent.action == Intent.ACTION_DIAL) {
                    tab.intValue = TAB_KEYPAD
                }
            }
        }
    }

    fun requestDialerRole(launcher: (Intent) -> Unit) {
        val rm = getSystemService(RoleManager::class.java)
        if (rm.isRoleAvailable(RoleManager.ROLE_DIALER) && !rm.isRoleHeld(RoleManager.ROLE_DIALER)) {
            launcher(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER))
        }
    }

    companion object {
        const val TAB_RECENTS = 0
        const val TAB_CONTACTS = 1
        const val TAB_KEYPAD = 2
        const val TAB_ASSISTANT = 3
        const val EXTRA_TAB = "tab"
        const val EXTRA_CALL = "call_number"

        val PERMISSIONS = arrayOf(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.WRITE_CALL_LOG,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.POST_NOTIFICATIONS,
        )

        fun isDefaultDialer(ctx: Context): Boolean =
            ctx.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)

        fun pendingIntent(ctx: Context, tab: Int): PendingIntent = PendingIntent.getActivity(
            ctx, 100 + tab,
            Intent(ctx, MainActivity::class.java).putExtra(EXTRA_TAB, tab)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        fun callIntent(ctx: Context, number: String): Intent =
            Intent(ctx, MainActivity::class.java).putExtra(EXTRA_CALL, number)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        fun placeCall(ctx: Context, number: String) {
            val clean = number.trim()
            if (clean.isEmpty()) return
            val uri = Uri.fromParts("tel", clean, null)
            if (ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(ctx, "Falta el permiso de llamadas", Toast.LENGTH_SHORT).show()
                return
            }
            runCatching { ctx.getSystemService(TelecomManager::class.java).placeCall(uri, Bundle()) }
                .onFailure {
                    runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
        }

        fun sendSms(ctx: Context, number: String, body: String = "") {
            runCatching {
                ctx.startActivity(
                    Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).putExtra("sms_body", body)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure { Toast.makeText(ctx, "No hay app de SMS", Toast.LENGTH_SHORT).show() }
        }
    }
}

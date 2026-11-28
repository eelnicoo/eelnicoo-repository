package com.eelnicoo.telefono.ui

import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.eelnicoo.telefono.MainActivity
import com.eelnicoo.telefono.R
import com.eelnicoo.telefono.data.CallEntry
import com.eelnicoo.telefono.data.Contact
import com.eelnicoo.telefono.data.Phonebook
import com.eelnicoo.telefono.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class PhoneData(val calls: List<CallEntry> = emptyList(), val contacts: List<Contact> = emptyList(), val loaded: Boolean = false)

/** Registro y contactos, que se releen solos cuando cambian. */
@Composable
fun rememberPhoneData(ctx: Context, tick: Int): PhoneData {
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { changes++ }
        }
        runCatching {
            ctx.contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, obs)
            ctx.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, obs)
        }
        onDispose { ctx.contentResolver.unregisterContentObserver(obs) }
    }
    val data by produceState(PhoneData(), tick, changes) {
        value = withContext(Dispatchers.IO) {
            PhoneData(Phonebook.recentCalls(ctx), Phonebook.contacts(ctx), true)
        }
    }
    return data
}

fun hasAllPermissions(ctx: Context) = MainActivity.PERMISSIONS.all {
    ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
}

@Composable
fun AppRoot(activity: MainActivity) {
    val tick by activity.resumeTick
    val prefs = Prefs.get(activity)
    val isDefault = remember(tick) { MainActivity.isDefaultDialer(activity) }
    val permsOk = remember(tick) { hasAllPermissions(activity) }
    var skipped by remember { mutableStateOf(prefs.onboardingDone) }

    if ((!isDefault || !permsOk) && !skipped) {
        Onboarding(activity, isDefault, permsOk, onSkip = { prefs.onboardingDone = true; skipped = true })
        return
    }
    MainScaffold(activity, tick, isDefault)
}

@Composable
private fun MainScaffold(activity: MainActivity, tick: Int, isDefault: Boolean) {
    var tab by activity.tab
    var showSettings by remember { mutableStateOf(false) }
    val data = rememberPhoneData(activity, tick)

    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(activity, isDefault, onBack = { showSettings = false })
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = androidx.compose.ui.graphics.Color.Black) {
                val items = listOf(
                    Triple(MainActivity.TAB_RECENTS, "Recientes", Icons.Filled.History),
                    Triple(MainActivity.TAB_CONTACTS, "Contactos", Icons.Filled.Contacts),
                    Triple(MainActivity.TAB_KEYPAD, "Teclado", Icons.Filled.Dialpad),
                    Triple(MainActivity.TAB_ASSISTANT, "Asistente", Icons.Filled.AutoAwesome),
                )
                items.forEach { (id, label, icon) ->
                    NavigationBarItem(
                        selected = tab == id, onClick = { tab = id },
                        icon = { Icon(icon, label) }, label = { Text(label) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (tab) {
                MainActivity.TAB_RECENTS -> RecentsScreen(data, onSettings = { showSettings = true })
                MainActivity.TAB_CONTACTS -> ContactsScreen(data, onSettings = { showSettings = true })
                MainActivity.TAB_KEYPAD -> KeypadScreen(data, activity.dialNumber)
                else -> AssistantScreen(data, onSettings = { showSettings = true })
            }
        }
    }
}

@Composable
private fun Onboarding(activity: MainActivity, isDefault: Boolean, permsOk: Boolean, onSkip: () -> Unit) {
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        activity.resumeTick.intValue++
    }
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        activity.resumeTick.intValue++
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Image(painterResource(R.drawable.logo_full), null, Modifier.size(112.dp))
        Spacer(Modifier.height(20.dp))
        Text("Teléfono", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "Tu app de llamadas, con vibración de las de verdad y un asistente que vive dentro del móvil.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Feature(Icons.Filled.Vibration, "Vibración de iPhone", "El mismo ritmo de golpes y zumbidos, al máximo del motor.")
        Feature(Icons.Filled.AutoAwesome, "IA local", "Resume tus notas y te dice a quién llamar. Se carga solo cuando hace falta.")
        Feature(Icons.Filled.Lock, "Nada sale del móvil", "Internet solo para bajar el modelo. Después le quitas el permiso de Red y todo sigue igual.")
        Spacer(Modifier.height(24.dp))
        Step(
            done = permsOk, title = "1. Permisos",
            text = "Contactos, registro de llamadas, llamar y notificaciones.",
            button = "Dar permisos",
        ) { permLauncher.launch(MainActivity.PERMISSIONS) }
        Spacer(Modifier.height(12.dp))
        Step(
            done = isDefault, title = "2. App de teléfono predeterminada",
            text = "Para que las llamadas entren por aquí y suene con tu vibración.",
            button = "Hacer predeterminada",
        ) { activity.requestDialerRole { roleLauncher.launch(it) } }
        Spacer(Modifier.height(20.dp))
        TextButton(onClick = onSkip) { Text(if (isDefault && permsOk) "Empezar" else "Ahora no") }
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Step(done: Boolean, title: String, text: String, button: String, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (done) Icon(Icons.Filled.CheckCircle, "Hecho", tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!done) {
                Spacer(Modifier.height(12.dp))
                Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Phone, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(button)
                }
            }
        }
    }
}

/** Cabecera grande de cada pestaña, con acciones a la derecha. */
@Composable
fun ScreenHeader(title: String, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, style = MaterialTheme.typography.headlineLarge)
        Row { actions() }
    }
}

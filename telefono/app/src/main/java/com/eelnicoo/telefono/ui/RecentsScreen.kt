package com.eelnicoo.telefono.ui

import android.content.Intent
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.eelnicoo.telefono.MainActivity
import com.eelnicoo.telefono.ai.Assistant
import com.eelnicoo.telefono.ai.AiJobs
import com.eelnicoo.telefono.data.CallEntry
import com.eelnicoo.telefono.data.CallGroup
import com.eelnicoo.telefono.data.Notes
import com.eelnicoo.telefono.data.Phonebook
import com.eelnicoo.telefono.data.Prefs
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val es = Locale.forLanguageTag("es-ES")

fun shortTime(t: Long): String {
    val now = Calendar.getInstance()
    val c = Calendar.getInstance().apply { timeInMillis = t }
    val sameDay = now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR)
    return if (sameDay) SimpleDateFormat("HH:mm", es).format(Date(t))
    else if (System.currentTimeMillis() - t < 6 * DateUtils.DAY_IN_MILLIS) SimpleDateFormat("EEEE", es).format(Date(t))
    else SimpleDateFormat("d/MM/yy", es).format(Date(t))
}

private fun dayHeader(t: Long): String = when {
    DateUtils.isToday(t) -> "Hoy"
    DateUtils.isToday(t + DateUtils.DAY_IN_MILLIS) -> "Ayer"
    else -> SimpleDateFormat("EEEE d 'de' MMMM", es).format(Date(t)).replaceFirstChar { it.uppercase() }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RecentsScreen(data: PhoneData, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    var filter by remember { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf<CallGroup?>(null) }
    val prefsVersion by Prefs.get(ctx).version.collectAsState()

    LaunchedEffect(data.calls.size) {
        // Al ver el registro, las perdidas dejan de ser «nuevas» (y se quita el aviso del sistema).
        runCatching { ctx.getSystemService(TelecomManager::class.java).cancelMissedCallsNotification() }
        Phonebook.markMissedAsRead(ctx)
    }

    val calls = if (filter == 0) data.calls else data.calls.filter { it.isMissed }
    val groups = remember(calls) { Phonebook.group(calls) }
    val unreturned = remember(data.calls) { Assistant.unreturned(data.calls) }
    val digest = remember(prefsVersion) { Prefs.get(ctx).aiDigest }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Recientes") {
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Ajustes") }
        }
        SingleChoiceSegmentedButtonRow(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()) {
            listOf("Todas", "Perdidas").forEachIndexed { i, label ->
                SegmentedButton(
                    selected = filter == i, onClick = { filter = i },
                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                ) { Text(label) }
            }
        }
        if (!data.loaded) return@Column
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            if (unreturned.isNotEmpty() || digest != null) {
                item { PendingCard(unreturned, digest) }
            }
            if (groups.isEmpty()) {
                item {
                    Text(
                        if (Phonebook.has(ctx, android.Manifest.permission.READ_CALL_LOG)) "No hay llamadas" else "Falta el permiso del registro de llamadas",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(32.dp),
                    )
                }
            }
            var lastHeader = ""
            groups.forEach { g ->
                val h = dayHeader(g.first.date)
                if (h != lastHeader) {
                    lastHeader = h
                    item(key = "h-$h-${g.first.id}") {
                        Text(
                            h, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                }
                item(key = g.first.id) {
                    CallRow(g, onClick = { MainActivity.placeCall(ctx, g.first.number) }, onInfo = { detail = g })
                }
            }
        }
    }

    detail?.let { g ->
        ModalBottomSheet(onDismissRequest = { detail = null }) {
            CallDetail(g, data, onClose = { detail = null })
        }
    }
}

@Composable
private fun PendingCard(unreturned: List<com.eelnicoo.telefono.ai.Unreturned>, digest: String?) {
    val ctx = LocalContext.current
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AutoAwesome, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Pendiente de devolver", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            if (digest != null) {
                Spacer(Modifier.height(8.dp))
                Text(digest, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            if (unreturned.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(unreturned) { u ->
                        val name = u.name ?: Phonebook.format(u.number)
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f))
                                .clickable { MainActivity.placeCall(ctx, u.number) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Call, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(6.dp))
                            Text(if (u.count > 1) "$name (${u.count})" else name, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CallRow(g: CallGroup, onClick: () -> Unit, onInfo: () -> Unit) {
    val c = g.first
    val missed = c.isMissed
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(c.displayName, c.photoUri, 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                c.displayName + if (g.count > 1) " (${g.count})" else "",
                style = MaterialTheme.typography.titleMedium,
                color = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    when { missed -> Icons.AutoMirrored.Filled.CallMissed; c.isOutgoing -> Icons.AutoMirrored.Filled.CallMade; else -> Icons.AutoMirrored.Filled.CallReceived },
                    null, Modifier.size(14.dp),
                    tint = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    if (c.name != null) Phonebook.format(c.number) else when { missed -> "Perdida"; c.isOutgoing -> "Saliente"; else -> "Entrante" },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
            }
        }
        Text(shortTime(c.date), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconButton(onClick = onInfo) { Icon(Icons.Filled.Info, "Detalles", tint = MaterialTheme.colorScheme.primary) }
    }
}

/** Ficha de un número: llamadas, notas, bloquear, mensaje... */
@Composable
fun CallDetail(g: CallGroup, data: PhoneData, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val c = g.first
    val number = c.number
    val notes by Notes.all.collectAsState()
    val myNotes = remember(notes, number) { Notes.forNumber(ctx, number) }
    var blocked by remember { mutableStateOf(number.isNotBlank() && Phonebook.isBlocked(ctx, number)) }
    var newNote by remember { mutableStateOf("") }
    val history = remember(data.calls, number) {
        data.calls.filter { Phonebook.key(it.number) == Phonebook.key(number) }.take(12)
    }

    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(c.displayName, c.photoUri, 84.dp)
                Spacer(Modifier.height(10.dp))
                Text(c.displayName, style = MaterialTheme.typography.headlineMedium)
                if (c.name != null) Text(Phonebook.format(number), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(onClick = { MainActivity.placeCall(ctx, number); onClose() }, enabled = number.isNotBlank()) {
                        Icon(Icons.Filled.Call, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Llamar")
                    }
                    FilledTonalButton(onClick = { MainActivity.sendSms(ctx, number) }, enabled = number.isNotBlank()) {
                        Icon(Icons.AutoMirrored.Filled.Message, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Mensaje")
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        item { SectionLabel("Llamadas") }
        items(history, key = { it.id }) { h -> HistoryLine(h) }
        item { Spacer(Modifier.height(12.dp)); SectionLabel("Notas") }
        if (myNotes.isEmpty()) item {
            Text("Sin notas todavía.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
        }
        items(myNotes, key = { "n${it.id}" }) { n -> NoteCard(n) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                OutlinedTextField(
                    newNote, { newNote = it }, Modifier.weight(1f),
                    placeholder = { Text("Añadir nota…") }, singleLine = false, maxLines = 3,
                )
                TextButton(enabled = newNote.isNotBlank(), onClick = {
                    Notes.add(ctx, number, c.name, newNote); newNote = ""
                    AiJobs.processNotesSoon(ctx)
                }) { Text("Guardar") }
            }
        }
        item {
            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            if (c.name == null && number.isNotBlank()) {
                ActionLine(Icons.Filled.PersonAdd, "Crear contacto") {
                    runCatching {
                        ctx.startActivity(
                            Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
                                .putExtra(ContactsContract.Intents.Insert.PHONE, number)
                        )
                    }
                }
            }
            if (number.isNotBlank()) {
                ActionLine(Icons.Filled.Block, if (blocked) "Desbloquear este número" else "Bloquear este número", danger = !blocked) {
                    blocked = if (blocked) !Phonebook.unblock(ctx, number) else Phonebook.block(ctx, number)
                }
            }
            ActionLine(Icons.Filled.Delete, "Borrar del historial", danger = true) {
                Phonebook.deleteCalls(ctx, g.entries.map { it.id }); onClose()
            }
        }
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text.uppercase(), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp),
    )
}

@Composable
private fun HistoryLine(c: CallEntry) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            SimpleDateFormat("d MMM, HH:mm", es).format(Date(c.date)),
            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            when {
                c.isMissed -> "Perdida"
                c.durationSec > 0 -> (if (c.isOutgoing) "Saliente · " else "Entrante · ") +
                    com.eelnicoo.telefono.call.CallNotifications.formatDuration(c.durationSec)
                c.isOutgoing -> "Sin respuesta"
                else -> "Entrante"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (c.isMissed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun NoteCard(n: com.eelnicoo.telefono.data.CallNote, showWho: Boolean = false) {
    val ctx = LocalContext.current
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (if (showWho) (n.name ?: Phonebook.format(n.number)) + " · " else "") + shortTime(n.time),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (!n.processed) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)))
                    Spacer(Modifier.width(6.dp))
                    Text("La IA lo resumirá", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { Notes.delete(ctx, n.id) }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Delete, "Borrar nota", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(n.summary ?: n.text, style = MaterialTheme.typography.bodyLarge)
            if (n.summary != null && n.summary != n.text) {
                Text("«${n.text}»", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            n.todo?.let { todo ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = n.done, onCheckedChange = { v -> Notes.update(ctx, n.id) { it.copy(done = v) } })
                    Text(
                        todo, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                        color = if (n.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(text, color = color, style = MaterialTheme.typography.bodyLarge)
    }
}


package com.eelnicoo.telefono.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.eelnicoo.telefono.MainActivity
import com.eelnicoo.telefono.ai.AiManager
import com.eelnicoo.telefono.ai.AiStatus
import com.eelnicoo.telefono.ai.AiUnavailable
import com.eelnicoo.telefono.ai.AiUse
import com.eelnicoo.telefono.ai.Assistant
import com.eelnicoo.telefono.ai.CallStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.eelnicoo.telefono.ai.AssistantAction
import com.eelnicoo.telefono.data.Notes
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private class ChatMsg(val fromUser: Boolean, text: String, val actions: List<AssistantAction> = emptyList(), val error: Boolean = false, val local: Boolean = false) {
    var text by mutableStateOf(text)
}

/** Las conversaciones solo viven en memoria: al cerrar la app, se olvidan. */
private val chat = mutableStateListOf<ChatMsg>()

private val SUGGESTIONS = listOf(
    "¿Quién me ha llamado hoy?",
    "¿A quién tengo que devolver la llamada?",
    "¿Con quién he llamado más esta semana?",
    "¿Con quién he hablado más este año?",
)

@Composable
fun AssistantScreen(data: PhoneData, onSettings: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Asistente") {
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Ajustes") }
        }
        AiStatusChip()
        SingleChoiceSegmentedButtonRow(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()) {
            listOf("Chat", "Notas", "Grabaciones").forEachIndexed { i, label ->
                SegmentedButton(selected = tab == i, onClick = { tab = i }, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text(label) }
            }
        }
        when (tab) {
            0 -> ChatPane(data, onSettings)
            1 -> NotesPane()
            else -> RecordingsPane(onSettings)
        }
    }
}

@Composable
fun AiStatusChip() {
    val st by AiManager.state.collectAsState()
    val (color, text) = when (st.status) {
        AiStatus.NO_MODEL -> MaterialTheme.colorScheme.outline to "Sin modelo · importa uno en Ajustes"
        AiStatus.UNLOADED -> MaterialTheme.colorScheme.outline to "IA en reposo · no ocupa memoria"
        AiStatus.LOADING -> Color(0xFFF2C94C) to "Cargando el modelo…"
        AiStatus.READY -> Palette.Green to "IA lista · ${st.detail.removePrefix("Lista ")}"
        AiStatus.GENERATING -> Palette.Green to "Pensando…"
        AiStatus.ERROR -> MaterialTheme.colorScheme.error to "Error: ${st.detail}"
    }
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Icon(Icons.Filled.Memory, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ChatPane(data: PhoneData, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by AiManager.state.collectAsState()
    var input by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(chat.size) { if (chat.isNotEmpty()) listState.animateScrollToItem(chat.size - 1) }

    fun send(text: String) {
        val q = text.trim()
        if (q.isEmpty() || job?.isActive == true) return
        input = ""
        chat += ChatMsg(true, q)
        // Lo sencillo (llamar a alguien) se resuelve sin despertar a la IA.
        Assistant.quickIntent(q, data.contacts)?.let { r ->
            chat += ChatMsg(false, r.text, r.actions, local = true)
            return
        }
        val answer = ChatMsg(false, "…")
        chat += answer
        // La última pregunta y respuesta, por si esta es de seguimiento («¿y el segundo?»).
        val previous = chat.dropLast(2).zipWithNext().lastOrNull { (a, b) -> a.fromUser && !b.fromUser && !b.error }
            ?.let { (a, b) -> a.text to b.text }
        job = scope.launch {
            // 1) Preguntas de datos: se calculan sobre todo el registro, sin despertar a la IA.
            val local = withContext(Dispatchers.IO) { runCatching { CallStats.localAnswer(ctx, q, data.contacts) }.getOrNull() }
            if (local != null) {
                chat[chat.indexOf(answer)] = ChatMsg(false, local.text, local.actions, local = true)
                return@launch
            }
            // 2) El resto, a la IA, con las estadísticas ya hechas.
            try {
                val (context, stats) = withContext(Dispatchers.IO) {
                    Assistant.context(ctx, data.calls, data.contacts) to CallStats.summaryForAi(ctx)
                }
                val raw = AiManager.generate(
                    system = Assistant.CHAT_SYSTEM,
                    prompt = Assistant.chatPrompt(context, stats, q, previous),
                    use = AiUse.INTERACTIVE,
                    maxTokens = 350,
                    temperature = 0.3,
                    onPartial = { partial -> answer.text = Assistant.parse(partial, data.calls, data.contacts).text.ifBlank { "…" } },
                )
                val reply = Assistant.parse(raw, data.calls, data.contacts)
                chat[chat.indexOf(answer)] = ChatMsg(false, reply.text.ifBlank { "No sé qué decirte." }, reply.actions)
            } catch (e: AiUnavailable) {
                chat[chat.indexOf(answer)] = ChatMsg(false, e.message ?: "La IA no está disponible", error = true)
            }
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        if (st.status == AiStatus.NO_MODEL) {
            Card(
                Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text("Falta el modelo de IA", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Elige uno en Ajustes y la app lo descarga sola (Qwen 3 1,7B, 977 MB, es el recomendado). " +
                            "Cuando acabe, puedes quitarle el permiso de Red: la IA funciona sin Internet.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onSettings) { Text("Descargar modelo") }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Mientras tanto ya puedes decir «llama a…»: eso no necesita IA.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f), state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (chat.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.AutoAwesome, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(10.dp))
                    Text("Pregúntame por tus llamadas", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Todo se procesa aquí, en el móvil.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                        (SUGGESTIONS + "Llama a…").forEach { s ->
                            AssistChip(onClick = { if (s.endsWith("…")) input = "Llama a " else send(s) }, label = { Text(s) })
                        }
                    }
                }
            }
            items(chat) { m -> Bubble(m) }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                input, { input = it },
                Modifier.weight(1f).onFocusChanged { if (it.isFocused) AiManager.prewarm() },
                placeholder = { Text("Escribe…") }, maxLines = 4, shape = RoundedCornerShape(24.dp),
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = { send(input) }, enabled = input.isNotBlank() && job?.isActive != true,
                modifier = Modifier.size(48.dp).clip(CircleShape)
                    .background(if (input.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send, "Enviar",
                    tint = if (input.isNotBlank()) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Bubble(m: ChatMsg) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.fromUser) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(20.dp))
                .background(
                    when {
                        m.fromUser -> MaterialTheme.colorScheme.primary
                        m.error -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                ).padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            SelectionContainer {
                Text(
                    m.text,
                    color = if (m.fromUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            m.actions.forEach { a ->
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(onClick = {
                    when (a) {
                        is AssistantAction.Dial -> MainActivity.placeCall(ctx, a.number)
                        is AssistantAction.Sms -> MainActivity.sendSms(ctx, a.number, a.body)
                    }
                }) {
                    Icon(if (a is AssistantAction.Dial) Icons.Filled.Call else Icons.AutoMirrored.Filled.Message, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(a.label)
                }
            }
        }
    }
}

@Composable
private fun NotesPane() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val notes by Notes.all.collectAsState()
    LaunchedEffect(Unit) { Notes.load(ctx) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val pending = notes.count { !it.processed }

    LazyColumn(contentPadding = PaddingValues(16.dp)) {
        item {
            Text(
                "Al colgar una llamada larga te sale una notificación para apuntar algo. La IA lo resume y saca lo que tienes que hacer.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (pending > 0) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "$pending sin resumir (se hará al cargar el móvil)",
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                    )
                    TextButton(enabled = !busy, onClick = {
                        busy = true; msg = null
                        scope.launch {
                            try {
                                for (n in Notes.pending(ctx)) {
                                    val (s, t) = Assistant.processNote(n, AiUse.INTERACTIVE)
                                    Notes.update(ctx, n.id) { it.copy(summary = s, todo = t, processed = true) }
                                }
                            } catch (e: AiUnavailable) { msg = e.message }
                            busy = false
                        }
                    }) { Text(if (busy) "Resumiendo…" else "Resumir ya") }
                }
            }
            msg?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            Spacer(Modifier.height(8.dp))
        }
        if (notes.isEmpty()) item {
            Text("Todavía no hay notas.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
        }
        items(notes, key = { it.id }) { n ->
            NoteCard(n, showWho = true)
        }
    }
}

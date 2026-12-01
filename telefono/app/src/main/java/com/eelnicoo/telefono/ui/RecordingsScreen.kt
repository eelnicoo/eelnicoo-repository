package com.eelnicoo.telefono.ui

import android.media.MediaPlayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.eelnicoo.telefono.ai.AiManager
import com.eelnicoo.telefono.ai.AiUnavailable
import com.eelnicoo.telefono.ai.AiUse
import com.eelnicoo.telefono.ai.CallStats
import com.eelnicoo.telefono.ai.ModelsProvider
import com.eelnicoo.telefono.data.Prefs
import com.eelnicoo.telefono.rec.Recording
import com.eelnicoo.telefono.rec.RecordingAnalyzer
import com.eelnicoo.telefono.rec.Recordings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pestaña «Grabaciones» del asistente. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingsPane(onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val list by Recordings.all.collectAsState()
    var openFile by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Recordings.refresh(ctx) } }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            if (!Prefs.get(ctx).recordCalls) {
                Card(
                    Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("La grabación de llamadas está apagada", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Actívala en Ajustes › Grabación de llamadas. Después la IA puede escuchar cada grabación, resumirla y contestarte preguntas sobre ella.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = onSettings) { Text("Ir a Ajustes") }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (list.isEmpty()) "Sin grabaciones" else "${list.size} grabación${if (list.size == 1) "" else "es"}",
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { ModelsProvider.open(ctx, ModelsProvider.RECORDINGS) }) {
                    Icon(Icons.Filled.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Abrir carpeta")
                }
            }
        }
        items(list, key = { it.file.name }) { r -> RecordingRow(r) { openFile = r.file.name } }
    }

    val current = list.firstOrNull { it.file.name == openFile }
    if (current != null) {
        ModalBottomSheet(
            onDismissRequest = { openFile = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) { RecordingDetail(current, onClose = { openFile = null }) }
    }
}

@Composable
private fun RecordingRow(r: Recording, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(r.title, null, 42.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(
                listOfNotNull(
                    CallStats.whenLabel(r.start),
                    CallStats.duration(r.durationMs / 1000),
                    if (r.incoming) "entrante" else "saliente",
                    if (r.auto) "automática" else null,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            )
        }
        if (r.analyzed) Icon(Icons.Filled.AutoAwesome, "Analizada", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
    }
}

private class QA(val q: String) { var a by mutableStateOf("…") }

@Composable
private fun RecordingDetail(r: Recording, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var pos by remember { mutableFloatStateOf(0f) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showTranscript by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf("") }
    val answers = remember { mutableStateListOf<QA>() }
    var audioOk by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(Unit) { audioOk = withContext(Dispatchers.IO) { AiManager.modelSupportsAudio() } }
    DisposableEffect(r.file) { onDispose { player?.release(); player = null } }
    LaunchedEffect(playing) {
        while (playing) {
            player?.let { p -> if (p.duration > 0) pos = p.currentPosition.toFloat() / p.duration }
            delay(200)
        }
    }

    fun togglePlay() {
        val p = player ?: runCatching {
            MediaPlayer().apply {
                setDataSource(r.file.absolutePath); prepare()
                setOnCompletionListener { playing = false; pos = 0f }
            }
        }.getOrNull()?.also { player = it } ?: return
        if (p.isPlaying) { p.pause(); playing = false } else { p.start(); playing = true }
    }

    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
        item {
            Text(r.title, style = MaterialTheme.typography.headlineMedium)
            Text(
                "${CallStats.whenLabel(r.start)} · ${CallStats.duration(r.durationMs / 1000)} · ${if (r.incoming) "entrante" else "saliente"}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton(onClick = { togglePlay() }) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pausa" else "Escuchar")
                }
                Slider(
                    value = pos, onValueChange = { v ->
                        pos = v; player?.let { p -> p.seekTo((v * p.duration).toInt()) }
                    },
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Borrar", tint = MaterialTheme.colorScheme.error) }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            when {
                progress != null -> {
                    Text("La IA está escuchando la llamada… ${((progress ?: 0f) * 100).toInt()} %", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { progress ?: 0f }, modifier = Modifier.fillMaxWidth())
                    Text("Puede tardar un rato con llamadas largas. Mejor con la app abierta.", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                audioOk == false -> Text(
                    "Para que la IA escuche las grabaciones hace falta un modelo que entienda audio: Gemma 4 E2B (Ajustes › IA local).",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                !r.analyzed -> Button(onClick = {
                    error = null; progress = 0f
                    scope.launch {
                        try {
                            RecordingAnalyzer.analyze(ctx, r, AiUse.INTERACTIVE) { p -> progress = p }
                        } catch (e: AiUnavailable) { error = e.message }
                        progress = null
                    }
                }) {
                    Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Que la IA la escuche")
                }
            }
            (error ?: r.analysisError?.takeIf { !r.analyzed && progress == null })?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }

        r.summary?.let { summary ->
            item {
                Spacer(Modifier.height(12.dp))
                Card(
                    Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.CheckCircle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Spacer(Modifier.width(8.dp))
                            Text("Lo que ha entendido la IA", style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.weight(1f))
                            IconButton(onClick = { copyText(ctx, "Resumen", summary) }) {
                                Icon(Icons.Filled.ContentCopy, "Copiar resumen", tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        SelectionContainer { Column {
                        summary.lines().filter { it.isNotBlank() }.forEach { line ->
                            val head = line.substringBefore(":", "")
                            if (head.isNotEmpty() && head.length < 14 && head == head.uppercase()) {
                                Text(head.lowercase().replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(top = 6.dp))
                                Text(line.substringAfter(":").trim(), color = MaterialTheme.colorScheme.onPrimaryContainer)
                            } else {
                                Text(line.trim(), color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                        } }
                    }
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                Text("Pregúntale algo de esta llamada", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        question, { question = it }, Modifier.weight(1f),
                        placeholder = { Text("¿Quedamos en algo?") }, maxLines = 3, shape = RoundedCornerShape(20.dp),
                    )
                    IconButton(enabled = question.isNotBlank(), onClick = {
                        val qa = QA(question.trim()); answers += qa; question = ""
                        scope.launch {
                            qa.a = try { RecordingAnalyzer.ask(r, qa.q) } catch (e: AiUnavailable) { e.message ?: "No disponible" }
                        }
                    }) { Icon(Icons.AutoMirrored.Filled.Send, "Preguntar") }
                }
            }
            items(answers) { qa ->
                SelectionContainer {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(qa.q, fontWeight = FontWeight.SemiBold)
                        Text(qa.a, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        r.transcript?.let { t ->
            item {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showTranscript = !showTranscript }) {
                        Text(if (showTranscript) "Ocultar transcripción" else "Ver transcripción")
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { copyText(ctx, "Transcripción", "Llamada con ${r.title} · ${CallStats.whenLabel(r.start)}\n\n$t") }) {
                        Icon(Icons.Filled.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copiar")
                    }
                }
                // Pulsación larga para seleccionar un trozo
                if (showTranscript) SelectionContainer { Text(t, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Borrar esta grabación?") },
            text = { Text("Se borra el audio y lo que sacó la IA. No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    player?.release(); player = null
                    Recordings.delete(ctx, r.file); confirmDelete = false; onClose()
                }) { Text("Borrar", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

/** Copia un texto al portapapeles (Android enseña su propio aviso de «copiado»). */
fun copyText(ctx: android.content.Context, label: String, text: String) {
    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
    cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
}

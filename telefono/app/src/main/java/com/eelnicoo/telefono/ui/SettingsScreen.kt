package com.eelnicoo.telefono.ui

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.eelnicoo.telefono.MainActivity
import com.eelnicoo.telefono.ai.AiJobs
import com.eelnicoo.telefono.ai.AiManager
import com.eelnicoo.telefono.ai.ModelCatalog
import com.eelnicoo.telefono.ai.ModelDownloads
import com.eelnicoo.telefono.ai.ModelStore
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.eelnicoo.telefono.data.Phonebook
import com.eelnicoo.telefono.data.Prefs
import com.eelnicoo.telefono.ring.Ringer
import com.eelnicoo.telefono.ring.VibrationPatterns
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(activity: MainActivity, isDefault: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = Prefs.get(ctx)
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf<Float?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var editReplies by remember { mutableStateOf(false) }
    var pickFor by remember { mutableStateOf<String?>(null) }
    var vibPreview by remember { mutableStateOf<MediaPlayer?>(null) }
    var blocked by remember { mutableStateOf(Phonebook.blockedNumbers(ctx)) }
    val downloads by remember { WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(ModelDownloads.WORK) }
        .collectAsState(initial = emptyList())

    DisposableEffect(Unit) {
        onDispose { previewPlayer?.release(); vibPreview?.release(); Ringer.stopPreview(ctx) }
    }

    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        activity.resumeTick.intValue++
    }
    val systemTone = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            if (uri != null) {
                prefs.ringtoneUri = uri.toString()
                prefs.ringtoneName = RingtoneManager.getRingtone(ctx, uri)?.getTitle(ctx) ?: "Tono del sistema"
            }
        }
    }
    val fileTone = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            prefs.ringtoneUri = uri.toString()
            prefs.ringtoneName = ModelStore.displayName(ctx, uri).substringBeforeLast('.')
        }
    }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importError = null; importing = 0f
            scope.launch {
                ModelStore.import(ctx, uri) { p -> importing = p }
                    .onFailure { importError = it.message }
                importing = null
            }
        }
    }

    fun stopPreview() { previewPlayer?.release(); previewPlayer = null }
    fun playPreview() {
        stopPreview()
        previewPlayer = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(ctx, Ringer.resolveRingtone(ctx, prefs.ringtoneUri))
                setOnCompletionListener { stopPreview() }
                prepare(); start()
            }
        }.getOrNull()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
            Text("Ajustes", style = MaterialTheme.typography.headlineMedium)
        }
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp)) {
            // --- Predeterminada ---
            item {
                Group {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (isDefault) Icons.Filled.CheckCircle else Icons.Filled.Warning, null,
                            tint = if (isDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (isDefault) "Es tu app de teléfono" else "No es tu app de teléfono", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (isDefault) "Las llamadas entran por aquí, con tu tono y tu vibración."
                                else "Hasta que no lo sea, las llamadas siguen entrando por la app del sistema.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (!isDefault) {
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = { activity.requestDialerRole { roleLauncher.launch(it) } }) { Text("Hacer predeterminada") }
                    }
                    val fsi = remember { ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() }
                    if (!fsi) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Falta el permiso de pantalla completa: sin él, con el móvil bloqueado la llamada solo sale como notificación.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = {
                            runCatching {
                                ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}")))
                            }
                        }) { Text("Dar permiso") }
                    }
                }
            }

            // --- Tono ---
            item { Header("Tono de llamada") }
            item {
                Group {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(prefs.ringtoneName, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (prefs.ringtoneUri == null) "El tono propio de la app (marimba)" else "Elegido por ti",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { if (previewPlayer == null) playPreview() else stopPreview() }) {
                            Icon(if (previewPlayer == null) Icons.Filled.PlayArrow else Icons.Filled.Stop, "Escuchar")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { prefs.ringtoneUri = null; prefs.ringtoneName = "Marimba Teléfono" }) { Text("Marimba") }
                        OutlinedButton(onClick = {
                            systemTone.launch(
                                Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
                                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            )
                        }) { Text("Del sistema") }
                        OutlinedButton(onClick = { fileTone.launch(arrayOf("audio/*")) }) { Text("Archivo…") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "¿Tienes el tono de iPhone en un archivo (.m4r, .mp3, .ogg…)? Elígelo con «Archivo…» y sonará en bucle con tu vibración.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // --- Vibración ---
            item { Header("Vibración") }
            item {
                Group {
                    Text(
                        "Dos vibraciones distintas: una cuando el móvil suena y otra cuando está en vibración.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    ModeRow(
                        "En modo sonido", VibrationPatterns.byId(prefs.vibrationPatternRing, VibrationPatterns.IPHONE_TONE).name,
                        onChange = { pickFor = "ring" },
                        onTest = {
                            vibPreview?.release()
                            vibPreview = Ringer.preview(ctx, prefs.vibrationPatternRing, prefs.vibrationIntensity, withTone = true)
                        },
                        testLabel = "Probar con tono",
                    )
                    ModeRow(
                        "En modo vibración", VibrationPatterns.byId(prefs.vibrationPatternSilent).name,
                        onChange = { pickFor = "silent" },
                        onTest = { Ringer.preview(ctx, prefs.vibrationPatternSilent, prefs.vibrationIntensity) },
                        testLabel = "Probar",
                    )
                    if (VibrationPatterns.byId(prefs.vibrationPatternRing).syncWithTone && prefs.vibrationPatternRing == "iphone_tono" &&
                        prefs.ringtoneUri == null
                    ) {
                        Text(
                            "Para que la vibración del modo sonido cuadre nota a nota, elige como tono tu audio de iPhone (Tono › «Archivo…»).",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("Intensidad: ${prefs.vibrationIntensity} %", style = MaterialTheme.typography.titleMedium)
                    var slider by remember { mutableFloatStateOf(prefs.vibrationIntensity.toFloat()) }
                    Slider(
                        value = slider, onValueChange = { slider = it },
                        onValueChangeFinished = {
                            prefs.vibrationIntensity = slider.toInt()
                            Ringer.preview(ctx, prefs.vibrationPatternSilent, prefs.vibrationIntensity)
                        },
                        valueRange = 10f..100f, steps = 8,
                    )
                    Toggle("Vibrar en modo sonido", "Suena y vibra a la vez", prefs.vibrateWhenRinging) { prefs.vibrateWhenRinging = it }
                    Toggle("Vibrar en modo vibración", "Cuando el móvil está en vibración", prefs.vibrateWhenSilent) { prefs.vibrateWhenSilent = it }
                    Toggle("Boca abajo para silenciar", "Gira el móvil mientras suena y se calla", prefs.flipToSilence) { prefs.flipToSilence = it }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Para que vibre a tope, sube también «Vibración de llamadas» en Ajustes del sistema › Sonido y vibración › Vibración y respuesta táctil.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) } }) {
                        Text("Abrir ajustes de sonido")
                    }
                }
            }

            // --- Filtro ---
            item { Header("Filtro de llamadas") }
            item {
                Group {
                    Toggle("Silenciar desconocidos", "Los números que no están en tus contactos entran sin sonar", prefs.silenceUnknown) { prefs.silenceUnknown = it }
                    Toggle("Llamadas repetidas", "Si alguien insiste en menos de 3 minutos, suena igualmente", prefs.repeatedCalls) { prefs.repeatedCalls = it }
                    Toggle("Rechazar números ocultos", "Se cuelgan solas y quedan en el registro", prefs.blockHidden) { prefs.blockHidden = it }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("Números bloqueados", style = MaterialTheme.typography.titleMedium)
                    if (blocked.isEmpty()) {
                        Text("Ninguno. Se bloquean desde la ficha de cada llamada (botón ⓘ).",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    blocked.forEach { n ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(Phonebook.format(n), Modifier.weight(1f))
                            IconButton(onClick = { Phonebook.unblock(ctx, n); blocked = Phonebook.blockedNumbers(ctx) }) {
                                Icon(Icons.Filled.Close, "Desbloquear")
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Respuestas rápidas", style = MaterialTheme.typography.titleMedium)
                            Text("Para rechazar una llamada con un SMS", style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { editReplies = true }) { Icon(Icons.Filled.Edit, "Editar") }
                    }
                }
            }

            // --- IA ---
            item { Header("IA local") }
            item {
                Group {
                    AiStatusChip()
                    Spacer(Modifier.height(10.dp))
                    val name = prefs.modelName
                    if (name != null) {
                        Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(ModelStore.sizeLabel(ctx) ?: "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                    }
                    val download = downloads.firstOrNull { !it.state.isFinished }
                    val failed = downloads.firstOrNull()?.takeIf { it.state == WorkInfo.State.FAILED }
                        ?.outputData?.getString(ModelDownloads.KEY_ERROR)
                    if (download != null) {
                        val done = download.progress.getLong(ModelDownloads.KEY_DONE, 0)
                        val total = download.progress.getLong(ModelDownloads.KEY_TOTAL, 0)
                        Text(
                            if (download.state == WorkInfo.State.ENQUEUED && done == 0L) "Esperando conexión…"
                            else "Descargando… ${done / 1_000_000} de ${total / 1_000_000} MB",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (total > 0) LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = { ModelDownloads.cancel(ctx) }) { Text("Cancelar descarga") }
                    } else {
                        Text(
                            if (name == null) "Elige un modelo y la app lo descarga (de Hugging Face, sin cuenta):" else "Cambiar de modelo:",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ModelCatalog.MODELS.forEach { m ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        m.title + if (m.recommended) "  ★" else "",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        "${m.description} ${if (m.sizeMb >= 1000) "%.1f GB".format(m.sizeMb / 1000f) else "${m.sizeMb} MB"}.",
                                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                if (m.recommended) Button(onClick = { ModelDownloads.start(ctx, m) }) { Text("Bajar") }
                                else OutlinedButton(onClick = { ModelDownloads.start(ctx, m) }) { Text("Bajar") }
                            }
                        }
                    }
                    failed?.let { Text("No se pudo descargar: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    importing?.let {
                        Spacer(Modifier.height(8.dp))
                        Text("Importando… ${(it * 100).toInt()} %", style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth())
                    }
                    importError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = importing == null && download == null, onClick = { modelPicker.launch(arrayOf("*/*")) }) {
                            Text("Importar archivo .litertlm")
                        }
                        if (name != null) TextButton(onClick = { ModelStore.remove(ctx) }) { Text("Quitar modelo") }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text("Motor", style = MaterialTheme.typography.titleMedium)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        listOf("cpu" to "CPU", "gpu" to "GPU").forEachIndexed { i, (id, label) ->
                            SegmentedButton(
                                selected = prefs.aiBackend == id,
                                onClick = { prefs.aiBackend = id; AiManager.unloadNow() },
                                shape = SegmentedButtonDefaults.itemShape(i, 2),
                            ) { Text(label) }
                        }
                    }
                    Text("CPU funciona con todos los modelos. GPU va más rápido si el modelo la admite; si falla, vuelve sola a CPU.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Text("Liberar la memoria tras", style = MaterialTheme.typography.titleMedium)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        listOf(1, 2, 5, 10).forEachIndexed { i, m ->
                            SegmentedButton(
                                selected = prefs.aiUnloadMinutes == m, onClick = { prefs.aiUnloadMinutes = m },
                                shape = SegmentedButtonDefaults.itemShape(i, 4),
                            ) { Text("$m min") }
                        }
                    }
                    Text(
                        "Cuándo se carga: al escribirle al asistente o para resumir notas. Cuándo se descarga: tras ese rato sin usarla, " +
                            "al salir de la app, si Android pide memoria y siempre que entra una llamada. " +
                            "Los resúmenes de fondo solo se hacen con el móvil cargando (o con más del 50 % de batería) y sin ahorro de energía.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Toggle("Notas después de llamar", "Tras una llamada de más de 15 s, te deja apuntar algo desde la notificación", prefs.postCallNotes) { prefs.postCallNotes = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { AiManager.unloadNow() }) { Text("Liberar memoria ya") }
                        OutlinedButton(onClick = { AiJobs.runDigestNow(ctx) }) { Text("Preparar resumen") }
                    }
                }
            }

            // --- Privacidad ---
            item { Header("Privacidad") }
            item {
                Group {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Internet solo se usa para descargar el modelo de huggingface.co. Las llamadas, contactos, notas y lo que hablas con la IA nunca salen del móvil.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Cuando tengas el modelo, quítale a la app el permiso «Red» (GrapheneOS) y todo seguirá funcionando igual. " +
                            "El modelo, las notas y los ajustes no entran en las copias de seguridad.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = {
                        runCatching {
                            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                        }
                    }) { Text("Abrir permisos de la app") }
                }
            }
        }
    }

    if (editReplies) RepliesDialog(prefs) { editReplies = false }
    pickFor?.let { mode ->
        PatternDialog(
            title = if (mode == "ring") "Vibración en modo sonido" else "Vibración en modo vibración",
            selected = if (mode == "ring") prefs.vibrationPatternRing else prefs.vibrationPatternSilent,
            onTest = { id -> Ringer.preview(ctx, id, prefs.vibrationIntensity) },
            onPick = { id ->
                if (mode == "ring") prefs.vibrationPatternRing = id else prefs.vibrationPatternSilent = id
                pickFor = null
            },
            onClose = { Ringer.stopPreview(ctx); pickFor = null },
        )
    }
}

@Composable
private fun ModeRow(title: String, value: String, onChange: () -> Unit, onTest: () -> Unit, testLabel: String) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onChange).padding(vertical = 6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onTest) { Text(testLabel) }
            TextButton(onClick = onChange) { Text("Cambiar") }
        }
    }
}

@Composable
private fun PatternDialog(title: String, selected: String, onTest: (String) -> Unit, onPick: (String) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            LazyColumn {
                items(VibrationPatterns.ALL.size) { i ->
                    val p = VibrationPatterns.ALL[i]
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(p.id) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == p.id, onClick = { onPick(p.id) })
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium)
                            Text(p.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { onTest(p.id) }) { Text("Probar") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cerrar") } },
    )
}

@Composable
private fun RepliesDialog(prefs: Prefs, onClose: () -> Unit) {
    var list by remember { mutableStateOf(prefs.quickReplies) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Respuestas rápidas") },
        text = {
            Column {
                list.forEachIndexed { i, r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(r, { v -> list = list.toMutableList().also { it[i] = v } }, Modifier.weight(1f), maxLines = 2)
                        IconButton(onClick = { list = list.toMutableList().also { it.removeAt(i) } }) { Icon(Icons.Filled.Close, "Quitar") }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                if (list.size < 6) TextButton(onClick = { list = list + "" }) { Text("Añadir") }
            }
        },
        confirmButton = {
            TextButton(onClick = { prefs.quickReplies = list.map { it.trim() }.filter { it.isNotEmpty() }; onClose() }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = { prefs.quickReplies = Prefs.DEFAULT_REPLIES; onClose() }) { Text("Restablecer") } },
    )
}

@Composable
private fun Header(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 6.dp, top = 20.dp, bottom = 6.dp),
    )
}

@Composable
private fun Group(content: @Composable () -> Unit) {
    // Cada vez que cambia un ajuste se vuelve a pintar el grupo con los valores nuevos.
    val version by Prefs.get(LocalContext.current).version.collectAsState()
    Card(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) { Column(Modifier.padding(16.dp)) { key(version) { content() } } }
}

@Composable
private fun Toggle(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

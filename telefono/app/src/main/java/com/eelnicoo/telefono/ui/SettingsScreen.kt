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
import kotlin.math.roundToInt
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
import com.eelnicoo.telefono.ai.ModelsProvider
import com.eelnicoo.telefono.rec.CallRecorder
import com.eelnicoo.telefono.rec.ShizukuRecorder
import com.eelnicoo.telefono.ai.InstalledModel
import com.eelnicoo.telefono.ring.ToneRhythms
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    var blocked by remember { mutableStateOf(Phonebook.blockedNumbers(ctx)) }
    val downloads by remember { WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(ModelDownloads.WORK) }
        .collectAsState(initial = emptyList())
    var vibPreview by remember { mutableStateOf<Ringer.Companion.Preview?>(null) }
    var toneInfo by remember { mutableStateOf<String?>(null) }
    var models by remember { mutableStateOf(ModelStore.installed(ctx)) }
    var confirmDelete by remember { mutableStateOf<InstalledModel?>(null) }
    var partials by remember { mutableStateOf(ModelStore.partials(ctx)) }
    val ringtoneUriPref = prefs.ringtoneUri

    // Analiza el tono elegido (para la vibración sincronizada) cada vez que cambia.
    LaunchedEffect(ringtoneUriPref) {
        toneInfo = "Analizando el tono…"
        val r = withContext(Dispatchers.IO) { ToneRhythms.analyze(ctx, Ringer.resolveRingtone(ctx, ringtoneUriPref)) }
        toneInfo = if (r == null || r.onsetsMs.isEmpty()) "No se han podido sacar las notas de este tono: vibrará la del vídeo."
        else "Sigue a «${prefs.ringtoneName}»: ${r.onsetsMs.size} notas en ${"%.1f".format(r.durationMs / 1000f)} s."
    }
    // Al volver (por si se borró algún modelo desde Archivos)
    LaunchedEffect(activity.resumeTick.intValue) {
        ModelStore.reconcile(ctx); models = ModelStore.installed(ctx); partials = ModelStore.partials(ctx)
    }
    LaunchedEffect(downloads.firstOrNull()?.state) { models = ModelStore.installed(ctx); partials = ModelStore.partials(ctx) }

    fun testVibration(id: String, withTone: Boolean, withVibSound: Boolean = false) {
        vibPreview?.stop()
        scope.launch {
            vibPreview = withContext(Dispatchers.IO) { Ringer.preview(ctx, id, prefs.vibrationIntensity, withTone, withVibSound) }
        }
    }

    DisposableEffect(Unit) {
        onDispose { previewPlayer?.release(); vibPreview?.stop(); Ringer.stopPreview(ctx) }
    }

    var addNever by remember { mutableStateOf(false) }
    // Fuera de los grupos: si no, se borraría al cambiar un ajuste
    var voipStatus by remember { mutableStateOf<String?>(null) }
    var voipBusy by remember { mutableStateOf(false) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) prefs.recordCalls = true
    }
    val a11yOn = remember(activity.resumeTick.intValue) { CallRecorder.accessibilityEnabled(ctx) }
    LaunchedEffect(activity.resumeTick.intValue) { runCatching { ShizukuRecorder.refresh() } }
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
                        "En modo sonido", VibrationPatterns.byId(prefs.vibrationPatternRing, VibrationPatterns.TONE).name,
                        onChange = { pickFor = "ring" },
                        onTest = { testVibration(prefs.vibrationPatternRing, withTone = true) },
                        testLabel = "Probar con tono",
                    )
                    ModeRow(
                        "En modo vibración", VibrationPatterns.byId(prefs.vibrationPatternSilent).name,
                        onChange = { pickFor = "silent" },
                        onTest = { testVibration(prefs.vibrationPatternSilent, withTone = false, withVibSound = true) },
                        testLabel = "Probar",
                    )
                    if (VibrationPatterns.byId(prefs.vibrationPatternRing).id == VibrationPatterns.TONE_ID) {
                        toneInfo?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("Intensidad: ${prefs.vibrationIntensity} %", style = MaterialTheme.typography.titleMedium)
                    var slider by remember { mutableFloatStateOf(prefs.vibrationIntensity.toFloat()) }
                    Slider(
                        value = slider, onValueChange = { slider = it },
                        onValueChangeFinished = {
                            prefs.vibrationIntensity = slider.toInt()
                            testVibration(prefs.vibrationPatternSilent, withTone = false)
                        },
                        valueRange = 10f..100f, steps = 8,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Toggle(
                        "Sonido de la vibración",
                        "En modo vibración, el altavoz acompaña muy bajito a la vibración con el zumbido del motor, para que se note más sin que parezca un tono",
                        prefs.vibrationSound,
                    ) { prefs.vibrationSound = it }
                    if (prefs.vibrationSound) {
                        Text("Volumen del zumbido: ${prefs.vibrationSoundLevel} %", style = MaterialTheme.typography.titleMedium)
                        var soundSlider by remember { mutableFloatStateOf(prefs.vibrationSoundLevel.toFloat()) }
                        Slider(
                            value = soundSlider, onValueChange = { soundSlider = it },
                            onValueChangeFinished = {
                                prefs.vibrationSoundLevel = soundSlider.roundToInt().coerceIn(1, 100)
                                testVibration(prefs.vibrationPatternSilent, withTone = false, withVibSound = true)
                            },
                            valueRange = 1f..100f,
                        )
                        Text(
                            "Sale por el altavoz con el volumen multimedia, pero siempre al mismo nivel: da igual cómo lo tengas, salvo a cero. Pruébalo con «Probar» del modo vibración.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val hdOk = remember { Ringer.supportsHd(ctx.getSystemService(android.os.VibratorManager::class.java).defaultVibrator) }
                    Toggle(
                        "Agudos y graves (experimental)",
                        if (hdOk) "Las «agudas» se notan agudas y los golpes graves. Pruébalo con «Probar»: si no vibra o se nota raro, déjalo apagado."
                        else "Este móvil no lo admite: se usa la vibración normal.",
                        prefs.hdVibration && hdOk,
                    ) { if (hdOk) prefs.hdVibration = it }
                    if (hdOk && prefs.hdVibration) {
                        val info = remember { Ringer.hdInfo(ctx.getSystemService(android.os.VibratorManager::class.java).defaultVibrator) }
                        info?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    val ringVibOff = remember(activity.resumeTick.intValue) { Ringer.systemRingVibrationOff(ctx) }
                    if (ringVibOff == true) {
                        Text(
                            "Ojo: la «Vibración de llamadas» está apagada en los ajustes del sistema, y así Android no deja vibrar a ninguna app de teléfono.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) } }) {
                            Text("Abrir Sonido y vibración")
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    // --- Notificaciones ---
                    val listenerOn = remember(activity.resumeTick.intValue) { com.eelnicoo.telefono.call.CallerPhotos.accessGranted(ctx) }
                    val sysNotifOff = remember(activity.resumeTick.intValue) { com.eelnicoo.telefono.ring.NotificationVibes.systemNotificationVibrationOff(ctx) }
                    Toggle(
                        "Vibración propia en notificaciones",
                        "Al llegar una notificación: un zumbido muy corto pero fuerte, que se corta enseguida",
                        prefs.notificationVibration,
                    ) { prefs.notificationVibration = it }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { com.eelnicoo.telefono.ring.NotificationVibes.play(ctx) }) { Text("Probar") }
                        if (prefs.notificationVibration && listenerOn) {
                            TextButton(onClick = { com.eelnicoo.telefono.ring.NotificationVibes.postTest(ctx) }) { Text("Probar con sonido") }
                        }
                    }
                    if (prefs.notificationVibration) {
                        Text("A la vez que el sonido: espera ${prefs.notificationVibrationDelay} ms", style = MaterialTheme.typography.titleMedium)
                        var delaySlider by remember { mutableFloatStateOf(prefs.notificationVibrationDelay.toFloat()) }
                        Slider(
                            value = delaySlider, onValueChange = { delaySlider = it },
                            onValueChangeFinished = {
                                prefs.notificationVibrationDelay = (delaySlider / 50).roundToInt() * 50
                                if (listenerOn) com.eelnicoo.telefono.ring.NotificationVibes.postTest(ctx)
                            },
                            valueRange = 0f..800f, steps = 15,
                        )
                        Text(
                            "Si vibra antes de que suene, súbelo; si vibra después, bájalo. Al soltar, llega una notificación de prueba. En modo vibración no espera.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!listenerOn) {
                            Text(
                                "Falta el acceso a notificaciones para que la app las vea.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                            )
                            TextButton(onClick = {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                                            Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                            android.content.ComponentName(ctx, com.eelnicoo.telefono.call.CallerPhotoListener::class.java).flattenToString(),
                                        )
                                    )
                                }.onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
                            }) { Text("Dar acceso a notificaciones") }
                        }
                        if (sysNotifOff != true) {
                            Text(
                                "Apaga «Vibración de notificaciones» en los ajustes del sistema (Sonido y vibración › Vibración y respuesta táctil); si no, vibrará dos veces: la del sistema y esta.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                            )
                            TextButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) } }) {
                                Text("Abrir Sonido y vibración")
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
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

            // --- Grabación ---
            item { Header("Grabación de llamadas") }
            item {
                Group {
                    Toggle(
                        "Grabar llamadas",
                        "Se guardan en el móvil y la IA puede escucharlas, resumirlas y contestarte preguntas",
                        prefs.recordCalls,
                    ) { on ->
                        if (on && !CallRecorder.canRecord(ctx)) micLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                        else prefs.recordCalls = on
                    }
                    if (prefs.recordCalls) {
                        Spacer(Modifier.height(6.dp))
                        // --- Shizuku: las dos voces ---
                        val shz by ShizukuRecorder.status.collectAsState()
                        Toggle(
                            "Grabar con Shizuku (las dos voces)",
                            "Graba la llamada de verdad, sin altavoz. Si Shizuku no está en marcha, se graba el micrófono.",
                            prefs.useShizuku,
                        ) { prefs.useShizuku = it }
                        if (prefs.useShizuku) {
                            val (ok, msg) = when (shz) {
                                ShizukuRecorder.Status.READY -> true to "Shizuku listo: se graban las dos voces."
                                ShizukuRecorder.Status.NO_PERMISSION -> false to "Shizuku está en marcha, pero falta darle permiso a Teléfono."
                                ShizukuRecorder.Status.NO_CAPTURE_PERMISSION -> false to "En este móvil Shizuku no tiene permiso para grabar llamadas: se usará el micrófono."
                                ShizukuRecorder.Status.NOT_RUNNING -> false to "Shizuku no está en marcha. Después de reiniciar el móvil hay que activarlo otra vez desde su app."
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning, null,
                                    tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(msg, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            }
                            val lastErr by ShizukuRecorder.lastError.collectAsState()
                            lastErr?.let {
                                Text("La última vez no pudo grabar: $it", style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error)
                            }
                            var diag by remember { mutableStateOf<String?>(null) }
                            TextButton(onClick = {
                                diag = "Probando…"
                                scope.launch { diag = withContext(Dispatchers.IO) { ShizukuRecorder.diagnose() } }
                            }) { Text("Probar Shizuku") }
                            diag?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            when (shz) {
                                ShizukuRecorder.Status.NO_PERMISSION ->
                                    TextButton(onClick = { ShizukuRecorder.requestPermission() }) { Text("Dar permiso a Teléfono") }
                                ShizukuRecorder.Status.NOT_RUNNING -> TextButton(onClick = {
                                    val i = ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                                    if (i != null) ctx.startActivity(i)
                                    else android.widget.Toast.makeText(ctx, "No encuentro la app Shizuku", android.widget.Toast.LENGTH_SHORT).show()
                                }) { Text("Abrir Shizuku") }
                                else -> Unit
                            }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 10.dp))
                        Text(
                            if (prefs.useShizuku) "Si Shizuku no está disponible (solo micrófono):" else "Grabación por micrófono:",
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (a11yOn) Icons.Filled.CheckCircle else Icons.Filled.Warning, null,
                                tint = if (a11yOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                if (a11yOn) "Servicio de accesibilidad activado: Android deja grabar durante las llamadas."
                                else "Falta activar el servicio de accesibilidad «Teléfono · grabar llamadas». Sin él, Android graba silencio.",
                                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                            )
                        }
                        if (!a11yOn) {
                            TextButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }) {
                                Text("Abrir Accesibilidad")
                            }
                            Text(
                                "Si sale atenuado y no te deja: Ajustes › Apps › Teléfono › ⋮ (arriba a la derecha) › «Permitir ajustes restringidos», y vuelve a probar.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider(Modifier.padding(vertical = 10.dp))
                        Text("Grabar automáticamente", style = MaterialTheme.typography.titleMedium)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            listOf("nunca" to "Nunca", "desconocidos" to "Desconocidos", "todas" to "Todas").forEachIndexed { i, (id, label) ->
                                SegmentedButton(
                                    selected = prefs.autoRecord == id, onClick = { prefs.autoRecord = id },
                                    shape = SegmentedButtonDefaults.itemShape(i, 3),
                                ) { Text(label) }
                            }
                        }
                        Text(
                            "En cualquier llamada puedes darle tú a «Grabar» en la pantalla de llamada.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        HorizontalDivider(Modifier.padding(vertical = 10.dp))
                        Text("Contactos que nunca se graban solos", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "A estos solo se les graba si le das tú a «Grabar» durante la llamada.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        prefs.neverRecord.forEach { (number, name) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, style = MaterialTheme.typography.bodyLarge)
                                    Text(Phonebook.format(number), style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { prefs.neverRecord = prefs.neverRecord.filterNot { it.first == number } }) {
                                    Icon(Icons.Filled.Close, "Quitar")
                                }
                            }
                        }
                        TextButton(onClick = { addNever = true }) {
                            Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Añadir contacto")
                        }
                        HorizontalDivider(Modifier.padding(vertical = 10.dp))
                        Toggle(
                            "Altavoz al grabar",
                            "Android solo deja grabar el micrófono: con el altavoz puesto se graba también a la otra persona",
                            prefs.speakerWhenRecording,
                        ) { prefs.speakerWhenRecording = it }
                        Toggle(
                            "Que la IA las escuche al cargar el móvil",
                            "Transcribe y resume cada grabación cuando cargues (necesita Gemma 4 E2B)",
                            prefs.autoAnalyzeRecordings,
                        ) { prefs.autoAnalyzeRecordings = it }
                    }
                    OutlinedButton(onClick = { ModelsProvider.open(ctx, ModelsProvider.RECORDINGS) }) {
                        Icon(Icons.Filled.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text("Abrir «Grabaciones de llamadas» en Archivos")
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
                    }
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text("Modelos instalados", style = MaterialTheme.typography.titleMedium)
                    if (models.isEmpty()) {
                        Text("Ninguno todavía.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    models.forEach { m ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    (if (m.active) "En uso · " else "") + m.sizeLabel + " · " + m.file.name,
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            if (!m.active) TextButton(onClick = { ModelStore.activate(ctx, m.file); models = ModelStore.installed(ctx) }) { Text("Usar") }
                            IconButton(onClick = { confirmDelete = m }) { Icon(Icons.Filled.Delete, "Borrar", tint = MaterialTheme.colorScheme.error) }
                        }
                    }
                    if (partials.isNotEmpty()) {
                        val mb = partials.sumOf { it.length() } / (1024 * 1024)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Descargas a medias: $mb MB", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(enabled = downloads.none { !it.state.isFinished }, onClick = {
                                ModelStore.deletePartials(ctx); partials = ModelStore.partials(ctx)
                            }) { Text("Borrar") }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "En la app Archivos salen como «Modelos de IA» (en el menú lateral, como Descargas). " +
                            "Desde ahí se pueden ver y borrar. Carpeta: ${ModelStore.folderLabel(ctx)}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = {
                        if (!ModelStore.openFolder(ctx)) {
                            android.widget.Toast.makeText(ctx, "No se pudo abrir Archivos", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(Icons.Filled.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Abrir «Modelos de IA» en Archivos")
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

            // --- Experimental ---
            item { Header("Experimental") }
            item {
                Group {
                    fun check(enable: Boolean?) {
                        voipBusy = true
                        voipStatus = "Comprobando con Shizuku…"
                        scope.launch {
                            val msg = withContext(Dispatchers.IO) {
                                val sb = StringBuilder()
                                if (enable != null) {
                                    val err = com.eelnicoo.telefono.call.VoipCalls.setPermission(ctx, enable)
                                    if (err != null && enable) sb.append("No se pudo activar el permiso: ").append(err).append("\n")
                                }
                                val perm = com.eelnicoo.telefono.call.VoipCalls.permissionGranted(ctx)
                                sb.append(if (perm) "✓ Permiso para ver llamadas de otras apps: activado" else "✗ Permiso para ver llamadas de otras apps: no activado").append("\n")
                                sb.append(
                                    when (com.eelnicoo.telefono.call.VoipCalls.whatsappIntegration()) {
                                        com.eelnicoo.telefono.call.VoipCalls.Integration.YES -> "✓ WhatsApp avisa a Android de sus llamadas: deberían salir aquí"
                                        com.eelnicoo.telefono.call.VoipCalls.Integration.NO -> "✗ WhatsApp no avisa a Android de sus llamadas: con WhatsApp no va a funcionar (con otras apps quizá sí)"
                                        com.eelnicoo.telefono.call.VoipCalls.Integration.UNKNOWN -> "? No se ha podido mirar si WhatsApp avisa a Android (¿Shizuku en marcha?)"
                                    }
                                )
                                sb.toString().trim()
                            }
                            voipStatus = msg
                            voipBusy = false
                        }
                    }
                    Toggle(
                        "Llamadas de WhatsApp con esta pantalla",
                        "Cuando te llamen por WhatsApp (u otra app que avise a Android), sale la pantalla de Teléfono por encima: deslizar para coger o colgar. Necesita Shizuku.",
                        prefs.voipCalls,
                    ) { on ->
                        prefs.voipCalls = on
                        check(on)
                    }
                    Text(
                        "Límites: la pantalla y la notificación de WhatsApp siguen debajo (Android no deja quitarlas), suena el tono de WhatsApp, y el vídeo y el resto se manejan desde WhatsApp (toca «WhatsApp» debajo del número). No se graban.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    voipStatus?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (prefs.voipCalls) {
                        TextButton(enabled = !voipBusy, onClick = { check(true) }) { Text("Comprobar otra vez") }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        val photoAccess = remember(activity.resumeTick.intValue) { com.eelnicoo.telefono.call.CallerPhotos.accessGranted(ctx) }
                        Text("Foto de perfil de WhatsApp", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (photoAccess) "✓ Activado: sale la foto de quien te llama por WhatsApp, y «Colgar» usa el botón de WhatsApp (va mejor en algunos móviles)."
                            else "Android no pasa la foto con la llamada, pero WhatsApp la pone en su notificación. Con «acceso a notificaciones», la app la coge de ahí (solo mira las de llamada de WhatsApp y no guarda nada). También hace falta para colgar bien: en algunos móviles WhatsApp solo cuelga con su propio botón.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (photoAccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!photoAccess) {
                            TextButton(onClick = {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                                            Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                            android.content.ComponentName(ctx, com.eelnicoo.telefono.call.CallerPhotoListener::class.java).flattenToString(),
                                        )
                                    )
                                }.onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
                            }) { Text("Dar acceso a notificaciones") }
                            Text(
                                "Si sale gris: Ajustes › Apps › Teléfono › ⋮ › «Permitir ajustes restringidos».",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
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
    if (addNever) NeverRecordDialog(prefs) { addNever = false }
    confirmDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("¿Borrar ${m.title}?") },
            text = { Text("Se libera ${m.sizeLabel}. Si quieres volver a usarlo, habrá que descargarlo otra vez.") },
            confirmButton = {
                TextButton(onClick = {
                    ModelStore.delete(ctx, m.file); models = ModelStore.installed(ctx); confirmDelete = null
                }) { Text("Borrar", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } },
        )
    }
    pickFor?.let { mode ->
        PatternDialog(
            title = if (mode == "ring") "Vibración en modo sonido" else "Vibración en modo vibración",
            selected = if (mode == "ring") prefs.vibrationPatternRing else prefs.vibrationPatternSilent,
            onTest = { id -> testVibration(id, withTone = false) },
            onPick = { id ->
                if (mode == "ring") prefs.vibrationPatternRing = id else prefs.vibrationPatternSilent = id
                pickFor = null
            },
            onClose = { Ringer.stopPreview(ctx); pickFor = null },
        )
    }
}

@Composable
private fun NeverRecordDialog(prefs: Prefs, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var contacts by remember { mutableStateOf<List<com.eelnicoo.telefono.data.Contact>>(emptyList()) }
    LaunchedEffect(Unit) { contacts = withContext(Dispatchers.IO) { Phonebook.contacts(ctx) } }
    val shown = remember(query, contacts) {
        val q = query.trim().lowercase()
        contacts.filter { q.isEmpty() || it.name.lowercase().contains(q) }.take(80)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Nunca grabar solos") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, placeholder = { Text("Buscar contacto") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.height(320.dp)) {
                    items(shown.size) { i ->
                        val c = shown[i]
                        val already = prefs.neverRecord.any { p -> c.numbers.any { Phonebook.key(it) == Phonebook.key(p.first) } }
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !already) {
                                prefs.neverRecord = prefs.neverRecord + c.numbers.map { it to c.name }
                                onClose()
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(c.name, c.photoUri, 32.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(c.name + if (already) "  ✓" else "", Modifier.weight(1f))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cerrar") } },
    )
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

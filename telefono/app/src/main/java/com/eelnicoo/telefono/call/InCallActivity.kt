package com.eelnicoo.telefono.call

import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eelnicoo.telefono.ai.AiJobs
import com.eelnicoo.telefono.rec.CallRecorder
import com.eelnicoo.telefono.rec.ShizukuRecorder
import com.eelnicoo.telefono.data.Notes
import com.eelnicoo.telefono.data.Phonebook
import com.eelnicoo.telefono.data.Prefs
import com.eelnicoo.telefono.ui.Avatar
import com.eelnicoo.telefono.ui.CircleAction
import com.eelnicoo.telefono.ui.Palette
import com.eelnicoo.telefono.ui.TelefonoTheme
import kotlinx.coroutines.delay

/** Pantalla de llamada: entrante, marcando y en curso. Se ve también con el móvil bloqueado. */
class InCallActivity : ComponentActivity() {

    private var proximity: PowerManager.WakeLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        // Iconos de la barra (hora, batería) siempre blancos: la app es negra aunque el sistema esté en tema claro.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        handleIntent(intent)
        proximity = getSystemService(PowerManager::class.java)
            .takeIf { it.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK) }
            ?.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "telefono:proximidad")
        setContent { TelefonoTheme(dark = true) { CallScreen(onFinished = { finish() }, onProximity = ::setProximity) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == ACTION_ANSWER) {
            CallManager.calls.value.firstOrNull { it.state == Call.STATE_RINGING }?.let {
                if (CallManager.calls.value.any { c -> c.state == Call.STATE_ACTIVE }) CallManager.holdAndAnswer(it.call)
                else CallManager.answer(it.call)
            }
        }
    }

    /** Apaga la pantalla al acercar el móvil a la oreja (solo con el auricular). */
    private fun setProximity(on: Boolean) {
        val wl = proximity ?: return
        if (on && !wl.isHeld) wl.acquire(3 * 60 * 60 * 1000L)
        if (!on && wl.isHeld) wl.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
    }

    override fun onDestroy() {
        setProximity(false)
        super.onDestroy()
    }

    /** Para abrir el SMS hay que desbloquear antes. */
    fun afterUnlock(action: () -> Unit) {
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) { action(); return }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = action()
        })
    }

    companion object {
        const val ACTION_ANSWER = "com.eelnicoo.telefono.ANSWER"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CallScreen(onFinished: () -> Unit, onProximity: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val calls by CallManager.calls.collectAsState()
    val audio by CallManager.audio.collectAsState()
    val primary = CallManager.primary(calls)
    var lastTitle by remember { mutableStateOf("") }
    var showKeypad by remember { mutableStateOf(false) }
    var showReplies by remember { mutableStateOf(false) }
    var showRemind by remember { mutableStateOf(false) }
    var showNote by remember { mutableStateOf(false) }
    var dtmfText by remember { mutableStateOf("") }

    if (primary != null) lastTitle = primary.title

    LaunchedEffect(calls.isEmpty()) {
        if (calls.isEmpty()) { delay(900); onFinished() }
    }

    val earpiece = audio?.route == CallAudioState.ROUTE_EARPIECE
    LaunchedEffect(primary?.state, earpiece) {
        onProximity(primary?.state == Call.STATE_ACTIVE && earpiece)
    }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }

    val status = when {
        primary == null -> "Llamada finalizada"
        primary.state == Call.STATE_RINGING -> when {
            calls.size > 1 -> "Llamada en espera entrante"
            primary.selfManaged -> "Llamada de voz"
            else -> "Llamada de móvil"
        }
        primary.state == Call.STATE_DIALING || primary.state == Call.STATE_CONNECTING -> "Llamando…"
        primary.state == Call.STATE_HOLDING -> "En espera"
        primary.state == Call.STATE_ACTIVE && primary.connectTime > 0 ->
            formatTimer((now - primary.connectTime) / 1000)
        primary.state == Call.STATE_DISCONNECTING || primary.state == Call.STATE_DISCONNECTED -> "Colgando…"
        else -> ""
    }

    Box(Modifier.fillMaxSize().background(callBackground())) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(48.dp))
            val ringing = primary?.state == Call.STATE_RINGING
            val pulse = rememberInfiniteTransition(label = "pulso")
            val s by pulse.animateFloat(1f, if (ringing) 1.06f else 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "s")
            // Foto de WhatsApp (si hay acceso a notificaciones) o la del contacto
            val photos by CallerPhotos.photos.collectAsState()
            val voipPhoto = primary?.takeIf { it.selfManaged }?.appPackage?.let { photos[it] }
            if (voipPhoto != null) {
                androidx.compose.foundation.Image(
                    voipPhoto, null,
                    Modifier.size(112.dp).scale(s).clip(CircleShape),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                )
            } else {
                Avatar(
                    lastTitle.ifBlank { "?" },
                    remember(primary?.number) { Phonebook.lookupPhoto(ctx, primary?.number) },
                    112.dp, Modifier.scale(s),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                lastTitle, color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Text(status, color = Color.White.copy(alpha = 0.65f), fontSize = 17.sp)
            if (primary?.name != null && primary.number.isNotBlank()) {
                Text(Phonebook.format(primary.number), color = Color.White.copy(alpha = 0.45f), fontSize = 14.sp)
            }
            // Llamada de WhatsApp...: su logo y nombre justo debajo; al tocarlo se abre su pantalla de llamada
            if (primary?.selfManaged == true) {
                Spacer(Modifier.height(10.dp))
                AppBadge(
                    primary,
                    onClick = if (primary.state == Call.STATE_RINGING) null else ({ openVoipApp(ctx, primary) }),
                )
            }
            val rec by CallRecorder.active.collectAsState()
            val silenced by CallRecorder.silenced.collectAsState()
            rec?.let { r ->
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(Palette.Red))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Grabando " + formatTimer((now - r.startedAt).coerceAtLeast(0) / 1000) +
                            (if (r.bothSides) " · las dos voces" else " · micrófono") + if (r.auto) " (automática)" else "",
                        color = Color.White, fontSize = 14.sp,
                    )
                }
                val speakerOn = audio?.route == CallAudioState.ROUTE_SPEAKER
                val shzErr by ShizukuRecorder.lastError.collectAsState()
                val hint = when {
                    r.bothSides -> if (silenced) "La grabación está llegando en silencio." else null
                    Prefs.get(ctx).useShizuku && shzErr != null -> "Shizuku no ha podido grabar: $shzErr"
                    silenced -> "Android está silenciando la grabación: activa el servicio de accesibilidad de Teléfono en Ajustes."
                    !speakerOn -> "Solo se graba tu voz. Pon el altavoz para que se grabe también la otra persona."
                    else -> null
                }
                hint?.let {
                    Text(it, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp, start = 12.dp, end = 12.dp))
                }
            }

            // Otra llamada en espera
            val held = calls.firstOrNull { it.state == Call.STATE_HOLDING && it.call != primary?.call }
            if (held != null && primary?.state == Call.STATE_ACTIVE) {
                Spacer(Modifier.height(16.dp))
                Row(
                    Modifier.clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.1f))
                        .clickable { CallManager.swap() }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Pause, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("En espera: ${held.title} · Cambiar", color = Color.White, fontSize = 14.sp)
                }
            }

            Spacer(Modifier.weight(1f))

            when {
                primary == null -> Spacer(Modifier.height(120.dp))
                primary.state == Call.STATE_RINGING -> IncomingControls(
                    otherActive = calls.any { it.state == Call.STATE_ACTIVE },
                    onAnswer = {
                        if (calls.any { it.state == Call.STATE_ACTIVE }) CallManager.holdAndAnswer(primary.call)
                        else CallManager.answer(primary.call)
                    },
                    onDecline = { CallManager.reject(primary.call) },
                    onMessage = { showReplies = true },
                    onRemind = { showRemind = true },
                )
                showKeypad -> InCallKeypad(
                    typed = dtmfText,
                    onDigit = { d -> dtmfText += d; CallManager.dtmf(primary.call, d) },
                    onHide = { showKeypad = false },
                    onHangup = { CallManager.hangup(primary.call) },
                )
                primary.selfManaged -> VoipControls(primary)
                else -> ActiveControls(
                    audio = audio,
                    call = primary,
                    onKeypad = { showKeypad = true },
                    onNote = { showNote = true },
                )
            }
            Spacer(Modifier.height(40.dp))
        }
    }

    if (showReplies && primary != null) {
        ModalBottomSheet(onDismissRequest = { showReplies = false }, containerColor = Palette.Surface) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text("Rechazar con un mensaje", color = Color.White, fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                (Prefs.get(ctx).quickReplies + "Escribir otro…").forEach { reply ->
                    Text(
                        reply, color = Color.White, fontSize = 16.sp,
                        modifier = Modifier.fillMaxWidth().clickable {
                            showReplies = false
                            val number = primary.number
                            CallManager.reject(primary.call)
                            (ctx as? InCallActivity)?.afterUnlock {
                                val body = if (reply.endsWith("…")) "" else reply
                                val pkg = primary.appPackage
                                val viaWhatsApp = primary.selfManaged && VoipCalls.isWhatsApp(pkg) &&
                                    number.any { it.isDigit() }
                                val sent = viaWhatsApp && runCatching {
                                    // Llamada de WhatsApp: el mensaje va por WhatsApp, al chat de esa persona
                                    val phone = number.filter { it.isDigit() }
                                    ctx.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$phone&text=${Uri.encode(body)}"))
                                            .setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }.isSuccess
                                if (!sent) ctx.startActivity(
                                    Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number"))
                                        .putExtra("sms_body", body).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }.padding(horizontal = 24.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }

    if (showRemind && primary != null) {
        ModalBottomSheet(onDismissRequest = { showRemind = false }, containerColor = Palette.Surface) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text("Recordármelo", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                listOf(15 to "Dentro de 15 minutos", 60 to "Dentro de 1 hora", 180 to "Dentro de 3 horas").forEach { (min, label) ->
                    Text(label, color = Color.White, fontSize = 16.sp,
                        modifier = Modifier.fillMaxWidth().clickable {
                            showRemind = false
                            AiJobs.remindCall(ctx, primary.number, primary.name, min)
                            CallManager.reject(primary.call)
                        }.padding(horizontal = 24.dp, vertical = 14.dp))
                }
            }
        }
    }

    if (showNote && primary != null) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNote = false },
            title = { Text("Nota de la llamada") },
            text = {
                OutlinedTextField(text, { text = it }, placeholder = { Text("Lo que no quieres olvidar…") }, minLines = 3)
            },
            confirmButton = {
                TextButton(onClick = {
                    if (text.isNotBlank()) {
                        Notes.add(ctx, primary.number, primary.name, text)
                        AiJobs.processNotesSoon(ctx)
                    }
                    showNote = false
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { showNote = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun IncomingControls(
    otherActive: Boolean,
    onAnswer: () -> Unit,
    onDecline: () -> Unit,
    onMessage: () -> Unit,
    onRemind: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            SmallAction(Icons.Filled.Alarm, "Recordar", onRemind)
            SmallAction(Icons.AutoMirrored.Filled.Message, "Mensaje", onMessage)
        }
        Spacer(Modifier.height(40.dp))
        SwipeToAnswer(
            acceptLabel = if (otherActive) "retener y aceptar" else "aceptar",
            onAnswer = onAnswer,
            onDecline = onDecline,
        )
    }
}

/**
 * Fondo de la pantalla de llamada: gris arriba, casi negro abajo, y el tono va
 * cambiando muy despacio (azulado, malva, verdoso...), sin llegar a ser de colores.
 */
@Composable
private fun callBackground(): Brush {
    val t = rememberInfiniteTransition(label = "fondo")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val b by t.animateFloat(0f, 1f, infiniteRepeatable(tween(9500, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    val azulado = Color(0xFF6B7380)
    val malva = Color(0xFF7A7285)
    val verdoso = Color(0xFF66787A)
    val top = lerp(lerp(azulado, malva, a), verdoso, b * 0.6f)
    val mid = lerp(top, Color(0xFF26282C), 0.55f)
    return Brush.verticalGradient(0f to top, 0.5f to mid, 1f to Color(0xFF0C0D0F))
}

/**
 * Barra para contestar deslizando: el círculo empieza en el centro.
 * A la derecha (verde) se acepta; a la izquierda (rojo) se rechaza.
 * Si se suelta antes de llegar al final, vuelve al centro (así no se coge sin querer).
 */
/** Cuánta «inercia» se le supone al gesto al soltar (en segundos de recorrido a esa velocidad). */
private const val PROJECTION_SECONDS = 0.2f

/** Ocupa [h] más a cada lado que el hueco que le dan (para llegar al borde de la pantalla). */
private fun Modifier.bleed(h: androidx.compose.ui.unit.Dp) = layout { measurable, constraints ->
    val extra = h.roundToPx() * 2
    val w = if (constraints.hasBoundedWidth) constraints.maxWidth + extra else constraints.maxWidth
    val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
    layout(constraints.maxWidth.takeIf { constraints.hasBoundedWidth } ?: placeable.width, placeable.height) {
        placeable.place(-extra / 2, 0)
    }
}

@Composable
private fun SwipeToAnswer(acceptLabel: String, onAnswer: () -> Unit, onDecline: () -> Unit) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var done by remember { mutableStateOf(false) }
    val knob = 66.dp
    val pad = 7.dp
    // Brillo que recorre los textos, invitando a deslizar
    val shimmer = rememberInfiniteTransition(label = "brillo")
    val shine by shimmer.animateFloat(0f, 1f, infiniteRepeatable(tween(2000, easing = LinearEasing)), label = "x")

    BoxWithConstraints(
        // De borde a borde de la pantalla (se sale del margen de 24 dp de la pantalla de llamada)
        Modifier.fillMaxWidth().bleed(20.dp).height(knob + pad * 2),
        contentAlignment = Alignment.Center,
    ) {
        val maxPx = with(density) { ((maxWidth - knob - pad * 2) / 2).toPx() }.coerceAtLeast(1f)
        val p = (offset.value / maxPx).coerceIn(-1f, 1f) // -1 rechazar … 0 centro … 1 aceptar
        val trackColor = when {
            p > 0 -> lerp(Color.White.copy(alpha = 0.13f), Palette.Green.copy(alpha = 0.55f), p)
            p < 0 -> lerp(Color.White.copy(alpha = 0.13f), Palette.Red.copy(alpha = 0.55f), -p)
            else -> Color.White.copy(alpha = 0.13f)
        }
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(50)).background(trackColor))

        // Extremos: rechazar a la izquierda, aceptar a la derecha
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.CallEnd, "Rechazar", tint = Palette.Red, modifier = Modifier.size(28.dp).alpha(1f - p.coerceAtLeast(0f)))
            Spacer(Modifier.weight(1f))
            Icon(Icons.Filled.Call, "Aceptar", tint = Palette.Green, modifier = Modifier.size(28.dp).alpha(1f + p.coerceAtMost(0f)))
        }
        // Textos con brillo: «‹ rechazar» y «aceptar ›»
        Row(Modifier.fillMaxWidth().padding(horizontal = 58.dp), verticalAlignment = Alignment.CenterVertically) {
            val glow = { x: Float ->
                Brush.horizontalGradient(
                    listOf(Color.White.copy(alpha = 0.4f), Color.White, Color.White.copy(alpha = 0.4f)),
                    startX = x * 600f - 200f, endX = x * 600f + 60f,
                )
            }
            Text(
                "‹ rechazar", Modifier.weight(1f).alpha((1f - kotlin.math.abs(p) * 2f).coerceIn(0f, 1f)),
                style = TextStyle(fontSize = 15.sp, brush = glow(1f - shine)), textAlign = TextAlign.Start,
            )
            Spacer(Modifier.width(knob))
            Text(
                "$acceptLabel ›", Modifier.weight(1f).alpha((1f - kotlin.math.abs(p) * 2f).coerceIn(0f, 1f)),
                style = TextStyle(fontSize = 15.sp, brush = glow(shine)), textAlign = TextAlign.End,
            )
        }

        // El círculo que se arrastra
        val knobColor = when {
            p > 0 -> lerp(Color.White, Palette.Green, p)
            p < 0 -> lerp(Color.White, Palette.Red, -p)
            else -> Color.White
        }
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .size(knob)
                .clip(CircleShape)
                .background(knobColor)
                .pointerInput(maxPx) {
                    val tracker = VelocityTracker()
                    var pos = 0f

                    /**
                     * Al soltar, como el «deslizar para apagar» del iPhone: se proyecta dónde
                     * acabaría el círculo con la velocidad que llevaba el dedo. Si esa posición
                     * llega al final, termina solo con ese impulso; si no, vuelve al centro.
                     * Hace falta haberlo movido al menos un 25 % (un roce rápido no cuenta).
                     */
                    suspend fun settle(v: Float) {
                        if (done) return
                        offset.updateBounds(-maxPx, maxPx)
                        val projected = pos + v * PROJECTION_SECONDS
                        val minTravel = maxPx * 0.25f
                        val glide = spring<Float>(dampingRatio = 1f, stiffness = Spring.StiffnessMedium)
                        when {
                            pos > minTravel && projected >= maxPx * 0.8f -> {
                                done = true
                                // El círculo termina solo el recorrido con la velocidad que llevaba
                                offset.animateTo(maxPx, glide, initialVelocity = v.coerceAtLeast(0f))
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onAnswer()
                            }
                            pos < -minTravel && projected <= -maxPx * 0.8f -> {
                                done = true
                                offset.animateTo(-maxPx, glide, initialVelocity = v.coerceAtMost(0f))
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onDecline()
                            }
                            else -> offset.animateTo(0f, spring(dampingRatio = 0.6f), initialVelocity = v)
                        }
                    }

                    detectHorizontalDragGestures(
                        onDragStart = { tracker.resetTracking(); pos = offset.value },
                        onDragEnd = {
                            val v = tracker.calculateVelocity().x
                            scope.launch { settle(v) }
                        },
                        // Si el dedo se sale por el borde de la pantalla, Android a veces «cancela» el toque
                        // en vez de soltarlo: se trata igual que soltar, para que llegar al final cuente.
                        onDragCancel = {
                            val v = runCatching { tracker.calculateVelocity().x }.getOrDefault(0f)
                            scope.launch { settle(v) }
                        },
                        onHorizontalDrag = { change, delta ->
                            change.consume()
                            if (!done) {
                                pos = (pos + delta).coerceIn(-maxPx, maxPx)
                                tracker.addPosition(change.uptimeMillis, Offset(pos, 0f))
                                scope.launch { offset.snapTo(pos) }
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            val iconTint = if (kotlin.math.abs(p) > 0.35f) Color.White else Color(0xFF2A2C31)
            Icon(
                if (p < -0.35f) Icons.Filled.CallEnd else Icons.Filled.Call,
                "Desliza: derecha para aceptar, izquierda para rechazar",
                tint = iconTint, modifier = Modifier.size(30.dp),
            )
        }
    }
}

/** Logo de la app de llamadas (WhatsApp...) y su nombre al lado; si se puede tocar, abre su pantalla de llamada. */
@Composable
private fun AppBadge(call: UiCall, onClick: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val icon = remember(call.appPackage) {
        call.appPackage?.let { pkg ->
            runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    var m = Modifier.clip(RoundedCornerShape(50))
    if (onClick != null) m = m.background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onClick)
    Row(m.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            androidx.compose.foundation.Image(icon, null, Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)))
            Spacer(Modifier.width(8.dp))
        }
        Text(call.appName ?: "Otra app", color = Color.White.copy(alpha = 0.9f), fontSize = 16.sp, fontWeight = FontWeight.Medium)
        if (onClick != null) {
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
        }
    }
}

/** Abre la pantalla de llamada de WhatsApp (o la app, si no se puede) y deja de ponerse delante. */
private fun openVoipApp(ctx: android.content.Context, call: UiCall) {
    CallManager.userOpenedVoipApp = true
    val pkg = call.appPackage ?: return
    if (CallerPhotos.openCallScreen(pkg)) return
    ctx.packageManager.getLaunchIntentForPackage(pkg)?.let {
        runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/**
 * Llamada de otra app (WhatsApp...): el audio lo lleva esa app. Como en el iPhone:
 * silenciar, altavoz y vídeo (que pasa a la pantalla de WhatsApp para encender la cámara).
 */
@Composable
private fun VoipControls(call: UiCall) {
    val ctx = LocalContext.current
    val audio by CallManager.audio.collectAsState()
    val muted = audio?.isMuted == true
    val speaker = audio?.route == CallAudioState.ROUTE_SPEAKER
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            CircleAction(Icons.Filled.MicOff, "Silenciar", active = muted) { CallManager.setMuted(!muted) }
            CircleAction(Icons.AutoMirrored.Filled.VolumeUp, "Altavoz", active = speaker) { CallManager.setSpeaker(!speaker) }
            CircleAction(Icons.Filled.Videocam, "Vídeo") { openVoipApp(ctx, call) }
        }
        Spacer(Modifier.height(36.dp))
        CircleAction(Icons.Filled.CallEnd, "", size = 78.dp, background = Palette.Red) { CallManager.hangup(call.call) }
    }
}

@Composable
private fun SmallAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
    }
}

@Composable
private fun ActiveControls(audio: CallAudioState?, call: UiCall, onKeypad: () -> Unit, onNote: () -> Unit) {
    val muted = audio?.isMuted == true
    val speaker = audio?.route == CallAudioState.ROUTE_SPEAKER
    val hasBt = (audio?.supportedRouteMask ?: 0) and CallAudioState.ROUTE_BLUETOOTH != 0
    val bt = audio?.route == CallAudioState.ROUTE_BLUETOOTH
    val held = call.state == Call.STATE_HOLDING
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            CircleAction(Icons.Filled.MicOff, "Silenciar", active = muted) { CallManager.setMuted(!muted) }
            CircleAction(Icons.Filled.Dialpad, "Teclado", onClick = onKeypad)
            CircleAction(Icons.AutoMirrored.Filled.VolumeUp, "Altavoz", active = speaker) { CallManager.setSpeaker(!speaker) }
        }
        Spacer(Modifier.height(22.dp))
        val ctx = LocalContext.current
        val recording by CallRecorder.active.collectAsState()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            CircleAction(Icons.Filled.Pause, if (held) "Reanudar" else "En espera", active = held, enabled = call.canHold) {
                CallManager.toggleHold(call.call)
            }
            CircleAction(
                Icons.Filled.FiberManualRecord, if (recording != null) "Parar" else "Grabar",
                active = recording != null,
                enabled = CallRecorder.canRecord(ctx),
                background = if (recording != null) Palette.Red else null,
            ) {
                if (recording != null) CallRecorder.stop(ctx)
                else CallRecorder.start(ctx, call.number, call.name, call.isIncoming, auto = false)
            }
            CircleAction(Icons.Filled.EditNote, "Nota", onClick = onNote)
        }
        if (hasBt) {
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(if (bt) Color.White else Color.White.copy(alpha = 0.14f))
                    .clickable {
                        CallManager.setRoute(if (bt) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_BLUETOOTH)
                    }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Bluetooth, null, tint = if (bt) Color.Black else Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Bluetooth", color = if (bt) Color.Black else Color.White, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(36.dp))
        CircleAction(Icons.Filled.CallEnd, "", size = 78.dp, background = Palette.Red) { CallManager.hangup(call.call) }
    }
}

@Composable
private fun InCallKeypad(typed: String, onDigit: (Char) -> Unit, onHide: () -> Unit, onHangup: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(typed.takeLast(16), color = Color.White, fontSize = 30.sp, modifier = Modifier.height(44.dp))
        Spacer(Modifier.height(8.dp))
        listOf("123", "456", "789", "*0#").forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                row.forEach { d ->
                    Box(
                        Modifier.padding(6.dp).size(70.dp).clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f)).clickable { onDigit(d) },
                        contentAlignment = Alignment.Center,
                    ) { Text(d.toString(), color = Color.White, fontSize = 30.sp) }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(72.dp))
            CircleAction(Icons.Filled.CallEnd, "", size = 72.dp, background = Palette.Red, onClick = onHangup)
            CircleAction(Icons.Filled.Close, "Ocultar", size = 56.dp, onClick = onHide)
        }
    }
}

private fun formatTimer(sec: Long): String {
    val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

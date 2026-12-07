package com.eelnicoo.telefono.ui

import android.media.AudioManager
import android.media.ToneGenerator
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eelnicoo.telefono.MainActivity
import com.eelnicoo.telefono.data.Phonebook
import java.text.Normalizer

private val KEYS = listOf(
    "1" to "", "2" to "ABC", "3" to "DEF",
    "4" to "GHI", "5" to "JKL", "6" to "MNO",
    "7" to "PQRS", "8" to "TUV", "9" to "WXYZ",
    "*" to "", "0" to "+", "#" to "",
)

private val T9 = mapOf(
    'a' to '2', 'b' to '2', 'c' to '2', 'd' to '3', 'e' to '3', 'f' to '3', 'g' to '4', 'h' to '4', 'i' to '4',
    'j' to '5', 'k' to '5', 'l' to '5', 'm' to '6', 'n' to '6', 'ñ' to '6', 'o' to '6', 'p' to '7', 'q' to '7', 'r' to '7',
    's' to '7', 't' to '8', 'u' to '8', 'v' to '8', 'w' to '9', 'x' to '9', 'y' to '9', 'z' to '9', ' ' to '0',
)

private fun t9(name: String) = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD)
    .replace(Regex("\\p{Mn}+"), "").map { T9[it] ?: it }.joinToString("")

/** Deja solo lo que se puede marcar: dígitos, *, # y un + al principio. */
private fun cleanNumber(raw: String): String {
    val t = raw.trim()
    val digits = t.filter { it.isDigit() || it == '*' || it == '#' }
    if (digits.isEmpty()) return ""
    return if (t.startsWith("+") || t.startsWith("00")) "+" + digits.removePrefix("00") else digits
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KeypadScreen(data: PhoneData, numberState: MutableState<String>) {
    val ctx = LocalContext.current
    val view = LocalView.current
    var number by numberState
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 70) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release() } }

    val suggestions = remember(number, data.contacts) {
        val digits = number.filter { it.isDigit() }
        if (digits.length < 2) emptyList()
        else data.contacts.filter { c ->
            c.numbers.any { it.filter(Char::isDigit).contains(digits) } ||
                t9(c.name).split("0").any { it.startsWith(digits) }
        }.take(3)
    }

    fun press(d: String) {
        number += d
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val t = when (d) {
            "*" -> ToneGenerator.TONE_DTMF_S; "#" -> ToneGenerator.TONE_DTMF_P
            "+" -> ToneGenerator.TONE_DTMF_0
            else -> ToneGenerator.TONE_DTMF_0 + (d.toIntOrNull() ?: 0)
        }
        tone?.startTone(t, 120)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        // Pulsación larga sobre el número: Copiar / Pegar
        var menu by remember { mutableStateOf(false) }
        Box(
            Modifier.fillMaxWidth().height(52.dp)
                .combinedClickable(onClick = {}, onLongClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); menu = true
                }),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                Phonebook.format(number).ifBlank { number }.ifBlank { if (menu) " " else "" },
                fontSize = if (number.length > 13) 30.sp else 38.sp, fontWeight = FontWeight.Normal,
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.StartEllipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (number.isNotEmpty()) DropdownMenuItem(
                    text = { Text("Copiar") },
                    onClick = { menu = false; copyText(ctx, "Número", number) },
                )
                // Solo se lee el portapapeles al pulsar «Pegar» (si no, Android avisa de que se ha leído)
                val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                DropdownMenuItem(
                    text = { Text("Pegar") },
                    enabled = cm.hasPrimaryClip(),
                    onClick = {
                        menu = false
                        val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                        val pasted = cleanNumber(clip)
                        if (pasted.isEmpty()) {
                            android.widget.Toast.makeText(ctx, "Lo copiado no es un número", android.widget.Toast.LENGTH_SHORT).show()
                        } else number = pasted
                    },
                )
            }
        }
        Box(Modifier.height(64.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                suggestions.forEach { c ->
                    Text(
                        "${c.name} · ${Phonebook.format(c.numbers.first())}",
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { number = c.numbers.first() }
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
        KEYS.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                row.forEach { (digit, letters) ->
                    Box(
                        Modifier.padding(7.dp).size(80.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .combinedClickable(
                                onClick = { press(digit) },
                                onLongClick = { if (digit == "0") press("+") else press(digit) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(digit, fontSize = 34.sp, fontWeight = FontWeight.Normal)
                            if (letters.isNotEmpty()) Text(
                                letters, fontSize = 10.sp, letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(80.dp))
            Box(
                Modifier.size(80.dp).clip(CircleShape).background(Palette.Green)
                    .clickable {
                        if (number.isBlank()) {
                            // Como en el iPhone: pulsar sin número recupera el último marcado.
                            data.calls.firstOrNull { it.isOutgoing }?.let { number = it.number }
                        } else {
                            MainActivity.placeCall(ctx, number)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Call, "Llamar", tint = Color.White, modifier = Modifier.size(34.dp)) }
            Box(
                Modifier.size(80.dp).clip(CircleShape)
                    .combinedClickable(
                        enabled = number.isNotEmpty(),
                        onClick = { number = number.dropLast(1) },
                        onLongClick = { number = "" },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (number.isNotEmpty()) Icon(
                    Icons.AutoMirrored.Filled.Backspace, "Borrar",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

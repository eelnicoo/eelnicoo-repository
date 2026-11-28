package com.eelnicoo.telefono.ui

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun initials(name: String): String {
    val clean = name.trim()
    if (clean.isEmpty() || clean.first().isDigit() || clean.first() == '+') return "#"
    val parts = clean.split(" ").filter { it.isNotBlank() }
    return (parts.take(2).joinToString("") { it.first().uppercase() }).ifEmpty { "#" }
}

@Composable
fun Avatar(name: String, photoUri: String?, size: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<ImageBitmap?>(null, photoUri) {
        value = if (photoUri == null) null else withContext(Dispatchers.IO) {
            runCatching {
                ctx.contentResolver.openInputStream(Uri.parse(photoUri))?.use {
                    BitmapFactory.decodeStream(it)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    Box(
        modifier.size(size).clip(CircleShape).background(Palette.avatar(name)),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(b, null, Modifier.size(size), contentScale = ContentScale.Crop)
        } else {
            Text(
                initials(name), color = Color.White, fontWeight = FontWeight.SemiBold,
                fontSize = (size.value * 0.38f).sp,
            )
        }
    }
}

/** Botón redondo con icono y texto debajo (pantalla de llamada). */
@Composable
fun CircleAction(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 72.dp,
    background: Color? = null,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val bg = background ?: if (active) Color.White else Color.White.copy(alpha = 0.14f)
        val fg = if (background != null) Color.White else if (active) Color.Black else Color.White
        Box(
            Modifier.size(size).clip(CircleShape).background(bg.copy(alpha = if (enabled) bg.alpha else 0.06f))
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = fg.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(size * 0.42f))
        }
        if (label.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                label, color = Color.White.copy(alpha = if (enabled) 0.9f else 0.4f),
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            )
        }
    }
}

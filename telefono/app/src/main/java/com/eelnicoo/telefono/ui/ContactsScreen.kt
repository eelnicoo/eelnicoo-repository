package com.eelnicoo.telefono.ui

import android.content.Intent
import android.provider.ContactsContract
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.eelnicoo.telefono.MainActivity
import com.eelnicoo.telefono.data.CallEntry
import com.eelnicoo.telefono.data.CallGroup
import com.eelnicoo.telefono.data.Contact
import com.eelnicoo.telefono.data.Phonebook
import java.text.Normalizer

private fun fold(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ContactsScreen(data: PhoneData, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var choose by remember { mutableStateOf<Contact?>(null) }
    var detail by remember { mutableStateOf<Contact?>(null) }

    val filtered = remember(data.contacts, query) {
        if (query.isBlank()) data.contacts
        else {
            val q = fold(query.trim()); val digits = query.filter { it.isDigit() }
            data.contacts.filter { c ->
                fold(c.name).contains(q) || (digits.length >= 3 && c.numbers.any { it.filter(Char::isDigit).contains(digits) })
            }
        }
    }
    val favorites = remember(data.contacts) { data.contacts.filter { it.starred } }

    fun call(c: Contact) {
        if (c.numbers.size == 1) MainActivity.placeCall(ctx, c.numbers.first()) else choose = c
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Contactos") {
            IconButton(onClick = {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)) }
            }) { Icon(Icons.Filled.Add, "Nuevo contacto") }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Ajustes") }
        }
        TextField(
            query, { query = it },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            placeholder = { Text("Buscar") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            if (query.isBlank() && favorites.isNotEmpty()) {
                item { SectionTitle("Favoritos") }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(favorites, key = { it.id }) { f ->
                            Column(
                                Modifier.width(72.dp).combinedClickable(onClick = { call(f) }, onLongClick = { detail = f }),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Avatar(f.name, f.photoUri, 60.dp)
                                Spacer(Modifier.height(6.dp))
                                Text(f.name.substringBefore(" "), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            var letter = ""
            filtered.forEach { c ->
                val l = c.name.firstOrNull()?.uppercaseChar()?.let { if (it.isLetter()) fold(it.toString()).uppercase() else "#" } ?: "#"
                if (l != letter) {
                    letter = l
                    item(key = "l-$l-${c.id}") { SectionTitle(l) }
                }
                item(key = c.id) {
                    Row(
                        Modifier.fillMaxWidth().combinedClickable(onClick = { call(c) }, onLongClick = { detail = c })
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(c.name, c.photoUri, 42.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                Phonebook.format(c.numbers.first()) + if (c.numbers.size > 1) "  +${c.numbers.size - 1}" else "",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (data.loaded && filtered.isEmpty()) item {
                Text(
                    if (query.isBlank()) "No hay contactos" else "Nada para «$query»",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(32.dp),
                )
            }
        }
    }

    choose?.let { c ->
        AlertDialog(
            onDismissRequest = { choose = null },
            title = { Text(c.name) },
            text = {
                Column {
                    c.numbers.forEach { n ->
                        TextButton(onClick = { choose = null; MainActivity.placeCall(ctx, n) }) { Text(Phonebook.format(n)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choose = null }) { Text("Cancelar") } },
        )
    }

    detail?.let { c ->
        val number = c.numbers.first()
        val entries = data.calls.filter { Phonebook.key(it.number) == Phonebook.key(number) }.ifEmpty {
            listOf(CallEntry(-1, number, c.name, 0, 0, 0, false, c.photoUri))
        }
        ModalBottomSheet(onDismissRequest = { detail = null }) {
            CallDetail(CallGroup(entries.take(1).map { it.copy(name = c.name, photoUri = c.photoUri) }), data, onClose = { detail = null })
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp),
    )
}

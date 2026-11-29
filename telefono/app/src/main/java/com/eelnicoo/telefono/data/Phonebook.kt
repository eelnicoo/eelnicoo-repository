package com.eelnicoo.telefono.data

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.BlockedNumberContract
import android.provider.CallLog
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import java.util.Locale

data class CallEntry(
    val id: Long,
    val number: String,
    val name: String?,
    val type: Int,
    val date: Long,
    val durationSec: Long,
    val isNew: Boolean,
    val photoUri: String?,
) {
    val isMissed get() = type == CallLog.Calls.MISSED_TYPE || type == CallLog.Calls.REJECTED_TYPE
    val isOutgoing get() = type == CallLog.Calls.OUTGOING_TYPE
    val displayName get() = name?.takeIf { it.isNotBlank() } ?: Phonebook.format(number).ifBlank { "Número oculto" }
}

data class CallGroup(val entries: List<CallEntry>) {
    val first get() = entries.first()
    val count get() = entries.size
}

data class Contact(
    val id: Long,
    val name: String,
    val numbers: List<String>,
    val photoUri: String?,
    val starred: Boolean,
)

/** Acceso al registro de llamadas, a los contactos y a la lista de bloqueo del sistema. */
object Phonebook {

    fun has(context: Context, perm: String) =
        context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    private val country: String
        get() = Locale.getDefault().country.ifBlank { "ES" }

    fun format(number: String?): String {
        if (number.isNullOrBlank()) return ""
        return PhoneNumberUtils.formatNumber(number, country) ?: number
    }

    /** Clave para comparar números: solo dígitos, los 9 últimos (vale para España y casi todo). */
    fun key(number: String?): String {
        val digits = number.orEmpty().filter { it.isDigit() }
        return if (digits.length > 9) digits.takeLast(9) else digits
    }

    fun recentCalls(context: Context, limit: Int = 400): List<CallEntry> = callsSince(context, 0, limit)

    /** Llamadas desde [sinceMs] (0 = todas), de la más nueva a la más vieja. */
    fun callsSince(context: Context, sinceMs: Long, limit: Int = 20000): List<CallEntry> {
        if (!has(context, Manifest.permission.READ_CALL_LOG)) return emptyList()
        val out = ArrayList<CallEntry>()
        val proj = arrayOf(
            CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE,
            CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.NEW, CallLog.Calls.CACHED_PHOTO_URI,
        )
        runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI.buildUpon()
                    .appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, limit.toString()).build(),
                proj,
                if (sinceMs > 0) "${CallLog.Calls.DATE} >= ?" else null,
                if (sinceMs > 0) arrayOf(sinceMs.toString()) else null,
                "${CallLog.Calls.DATE} DESC",
            )?.use { c ->
                while (c.moveToNext()) {
                    out += CallEntry(
                        id = c.getLong(0),
                        number = c.getString(1).orEmpty(),
                        name = c.getString(2),
                        type = c.getInt(3),
                        date = c.getLong(4),
                        durationSec = c.getLong(5),
                        isNew = c.getInt(6) == 1,
                        photoUri = c.getString(7),
                    )
                }
            }
        }
        return out
    }

    /** Agrupa llamadas seguidas del mismo número y del mismo tipo (perdidas / no perdidas) el mismo día. */
    fun group(calls: List<CallEntry>): List<CallGroup> {
        val groups = ArrayList<CallGroup>()
        var current = ArrayList<CallEntry>()
        for (c in calls) {
            val last = current.lastOrNull()
            val same = last != null && key(last.number) == key(c.number) &&
                last.isMissed == c.isMissed && sameDay(last.date, c.date)
            if (!same && current.isNotEmpty()) { groups += CallGroup(current); current = ArrayList() }
            current += c
        }
        if (current.isNotEmpty()) groups += CallGroup(current)
        return groups
    }

    private fun sameDay(a: Long, b: Long): Boolean {
        val ca = java.util.Calendar.getInstance().apply { timeInMillis = a }
        val cb = java.util.Calendar.getInstance().apply { timeInMillis = b }
        return ca.get(java.util.Calendar.YEAR) == cb.get(java.util.Calendar.YEAR) &&
            ca.get(java.util.Calendar.DAY_OF_YEAR) == cb.get(java.util.Calendar.DAY_OF_YEAR)
    }

    fun contacts(context: Context): List<Contact> {
        if (!has(context, Manifest.permission.READ_CONTACTS)) return emptyList()
        val byId = LinkedHashMap<Long, Contact>()
        val proj = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
            ContactsContract.CommonDataKinds.Phone.STARRED,
        )
        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj, null, null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} COLLATE LOCALIZED ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(1) ?: continue
                    val number = c.getString(2) ?: continue
                    val prev = byId[id]
                    if (prev == null) {
                        byId[id] = Contact(id, name, listOf(number), c.getString(3), c.getInt(4) == 1)
                    } else if (prev.numbers.none { key(it) == key(number) }) {
                        byId[id] = prev.copy(numbers = prev.numbers + number)
                    }
                }
            }
        }
        return byId.values.toList()
    }

    fun lookupName(context: Context, number: String?): String? {
        if (number.isNullOrBlank() || !has(context, Manifest.permission.READ_CONTACTS)) return null
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }

    fun lookupPhoto(context: Context, number: String?): String? {
        if (number.isNullOrBlank() || !has(context, Manifest.permission.READ_CONTACTS)) return null
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }

    fun isContact(context: Context, number: String?) = lookupName(context, number) != null

    fun deleteCalls(context: Context, ids: List<Long>) {
        if (!has(context, Manifest.permission.WRITE_CALL_LOG) || ids.isEmpty()) return
        runCatching {
            context.contentResolver.delete(
                CallLog.Calls.CONTENT_URI,
                "${CallLog.Calls._ID} IN (${ids.joinToString(",")})", null,
            )
        }
    }

    fun markMissedAsRead(context: Context) {
        if (!has(context, Manifest.permission.WRITE_CALL_LOG)) return
        runCatching {
            val v = ContentValues().apply { put(CallLog.Calls.NEW, 0); put(CallLog.Calls.IS_READ, 1) }
            context.contentResolver.update(
                CallLog.Calls.CONTENT_URI, v,
                "${CallLog.Calls.NEW} = 1 AND ${CallLog.Calls.TYPE} = ${CallLog.Calls.MISSED_TYPE}", null,
            )
        }
    }

    // --- Lista de bloqueo del sistema (la comparte Telecom, así que bloquea de verdad) ---
    fun isBlocked(context: Context, number: String): Boolean =
        runCatching { BlockedNumberContract.isBlocked(context, number) }.getOrDefault(false)

    fun block(context: Context, number: String): Boolean = runCatching {
        val v = ContentValues().apply { put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number) }
        context.contentResolver.insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI, v) != null
    }.getOrDefault(false)

    fun unblock(context: Context, number: String): Boolean =
        runCatching { BlockedNumberContract.unblock(context, number) > 0 }.getOrDefault(false)

    fun blockedNumbers(context: Context): List<String> = runCatching {
        val out = ArrayList<String>()
        context.contentResolver.query(
            BlockedNumberContract.BlockedNumbers.CONTENT_URI,
            arrayOf(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER), null, null, null,
        )?.use { c -> while (c.moveToNext()) c.getString(0)?.let { out += it } }
        out
    }.getOrDefault(emptyList())
}

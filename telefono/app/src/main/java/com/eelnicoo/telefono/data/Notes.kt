package com.eelnicoo.telefono.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Nota de una llamada. La IA rellena [summary] y [todo] cuando le toca. */
data class CallNote(
    val id: Long,
    val number: String,
    val name: String?,
    val time: Long,
    val text: String,
    val summary: String? = null,
    val todo: String? = null,
    val done: Boolean = false,
    val processed: Boolean = false,
)

/** Notas de llamadas, guardadas en un JSON dentro de la app (nunca salen del móvil). */
object Notes {
    private val lock = Any()
    private val _all = MutableStateFlow<List<CallNote>>(emptyList())
    val all: StateFlow<List<CallNote>> = _all
    private var loaded = false

    private fun file(ctx: Context) = File(ctx.filesDir, "notas.json")

    fun load(ctx: Context): List<CallNote> = synchronized(lock) {
        if (!loaded) {
            _all.value = runCatching {
                val arr = JSONArray(file(ctx).readText())
                List(arr.length()) { fromJson(arr.getJSONObject(it)) }
            }.getOrDefault(emptyList())
            loaded = true
        }
        _all.value
    }

    private fun save(ctx: Context, list: List<CallNote>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        val f = file(ctx)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(f)
        _all.value = list
    }

    fun add(ctx: Context, number: String, name: String?, text: String): CallNote = synchronized(lock) {
        load(ctx)
        val note = CallNote(System.currentTimeMillis(), number, name, System.currentTimeMillis(), text.trim())
        save(ctx, listOf(note) + _all.value)
        note
    }

    fun update(ctx: Context, id: Long, change: (CallNote) -> CallNote) = synchronized(lock) {
        load(ctx)
        save(ctx, _all.value.map { if (it.id == id) change(it) else it })
    }

    fun delete(ctx: Context, id: Long) = synchronized(lock) {
        load(ctx)
        save(ctx, _all.value.filterNot { it.id == id })
    }

    fun forNumber(ctx: Context, number: String): List<CallNote> =
        load(ctx).filter { Phonebook.key(it.number) == Phonebook.key(number) }

    fun pending(ctx: Context) = load(ctx).filter { !it.processed }

    private fun toJson(n: CallNote) = JSONObject().apply {
        put("id", n.id); put("number", n.number); put("name", n.name ?: JSONObject.NULL)
        put("time", n.time); put("text", n.text)
        put("summary", n.summary ?: JSONObject.NULL); put("todo", n.todo ?: JSONObject.NULL)
        put("done", n.done); put("processed", n.processed)
    }

    private fun fromJson(o: JSONObject) = CallNote(
        id = o.getLong("id"),
        number = o.optString("number"),
        name = o.optString("name").takeIf { !o.isNull("name") && it.isNotBlank() },
        time = o.optLong("time"),
        text = o.optString("text"),
        summary = o.optString("summary").takeIf { !o.isNull("summary") && it.isNotBlank() },
        todo = o.optString("todo").takeIf { !o.isNull("todo") && it.isNotBlank() },
        done = o.optBoolean("done"),
        processed = o.optBoolean("processed"),
    )
}

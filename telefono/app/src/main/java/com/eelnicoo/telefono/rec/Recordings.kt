package com.eelnicoo.telefono.rec

import android.content.Context
import com.eelnicoo.telefono.data.Phonebook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Una llamada grabada. Lo que saca la IA (transcripción, resumen) se guarda aparte, dentro de la app. */
data class Recording(
    val file: File,
    val number: String,
    val name: String?,
    val start: Long,
    val durationMs: Long,
    val incoming: Boolean,
    val auto: Boolean,
    val transcript: String? = null,
    val summary: String? = null,
    val analysisError: String? = null,
) {
    val title get() = name?.takeIf { it.isNotBlank() } ?: Phonebook.format(number).ifBlank { "Número oculto" }
    val analyzed get() = summary != null
}

/**
 * Las grabaciones van en `Android/media/com.eelnicoo.telefono/Grabaciones` (con
 * `.nomedia`, para que no salgan en apps de música). Se ven en Archivos como
 * «Grabaciones de llamadas». La lista se lee de la carpeta, así que si borras
 * una desde Archivos, desaparece también aquí.
 */
object Recordings {
    private val lock = Any()
    private val _all = MutableStateFlow<List<Recording>>(emptyList())
    val all: StateFlow<List<Recording>> = _all

    @Suppress("DEPRECATION")
    fun dir(ctx: Context): File {
        val d = (ctx.externalMediaDirs.firstOrNull()?.let { File(it, "Grabaciones") } ?: File(ctx.filesDir, "Grabaciones"))
        d.mkdirs()
        File(d, ".nomedia").let { if (!it.exists()) runCatching { it.createNewFile() } }
        return d
    }

    private fun metaFile(ctx: Context) = File(ctx.filesDir, "grabaciones.json")

    private fun readMeta(ctx: Context): JSONObject =
        runCatching { JSONObject(metaFile(ctx).readText()) }.getOrDefault(JSONObject())

    private fun writeMeta(ctx: Context, o: JSONObject) {
        val f = metaFile(ctx); val tmp = File(f.path + ".tmp")
        tmp.writeText(o.toString()); tmp.renameTo(f)
    }

    fun newFile(ctx: Context, number: String, name: String?, incoming: Boolean): File {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date())
        val who = (name ?: Phonebook.format(number).ifBlank { "oculto" }).replace(Regex("[\\\\/:*?\"<>|]"), "_").take(40)
        return File(dir(ctx), "$stamp · $who (${if (incoming) "entrante" else "saliente"}).m4a")
    }

    /** Apunta una grabación recién terminada. */
    fun add(ctx: Context, file: File, number: String, name: String?, start: Long, durationMs: Long, incoming: Boolean, auto: Boolean) =
        synchronized(lock) {
            val meta = readMeta(ctx)
            meta.put(file.name, JSONObject().apply {
                put("number", number); put("name", name ?: ""); put("start", start); put("duration", durationMs)
                put("incoming", incoming); put("auto", auto)
            })
            writeMeta(ctx, meta)
            refresh(ctx)
        }

    fun update(ctx: Context, file: File, transcript: String? = null, summary: String? = null, error: String? = null) =
        synchronized(lock) {
            val meta = readMeta(ctx)
            val o = meta.optJSONObject(file.name) ?: JSONObject()
            transcript?.let { o.put("transcript", it) }
            summary?.let { o.put("summary", it) }
            if (error != null) o.put("error", error) else o.remove("error")
            meta.put(file.name, o)
            writeMeta(ctx, meta)
            refresh(ctx)
        }

    fun delete(ctx: Context, file: File) {
        synchronized(lock) {
            file.delete()
            val meta = readMeta(ctx); meta.remove(file.name); writeMeta(ctx, meta)
            refresh(ctx)
        }
        runCatching { com.eelnicoo.telefono.ai.ModelsProvider.notifyChanged(ctx) }
    }

    fun refresh(ctx: Context): List<Recording> = synchronized(lock) {
        val meta = readMeta(ctx)
        val list = dir(ctx).listFiles()?.filter { it.isFile && (it.name.endsWith(".m4a") || it.name.endsWith(".aac")) }.orEmpty().map { f ->
            val o = meta.optJSONObject(f.name)
            Recording(
                file = f,
                number = o?.optString("number").orEmpty(),
                name = o?.optString("name")?.takeIf { it.isNotBlank() } ?: f.nameWithoutExtension.substringAfter(" · ", "").substringBefore(" ("),
                start = o?.optLong("start")?.takeIf { it > 0 } ?: f.lastModified(),
                durationMs = o?.optLong("duration") ?: 0,
                incoming = o?.optBoolean("incoming") ?: true,
                auto = o?.optBoolean("auto") ?: false,
                transcript = o?.optString("transcript")?.takeIf { it.isNotBlank() },
                summary = o?.optString("summary")?.takeIf { it.isNotBlank() },
                analysisError = o?.optString("error")?.takeIf { it.isNotBlank() },
            )
        }.sortedByDescending { it.start }
        _all.value = list
        list
    }

    fun forNumber(ctx: Context, number: String) =
        refresh(ctx).filter { Phonebook.key(it.number) == Phonebook.key(number) }
}

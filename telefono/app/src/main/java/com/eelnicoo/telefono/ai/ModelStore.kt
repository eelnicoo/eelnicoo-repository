package com.eelnicoo.telefono.ai

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.eelnicoo.telefono.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Importa el modelo desde un archivo que ya tengas en el móvil (la app no tiene
 * permiso de Internet, así que no puede descargar nada por su cuenta).
 */
object ModelStore {
    private val EXTENSIONS = listOf(".litertlm", ".task")

    private fun dir(ctx: Context) = File(ctx.filesDir, "modelos").apply { mkdirs() }

    fun displayName(ctx: Context, uri: Uri): String =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "modelo.litertlm"

    private fun size(ctx: Context, uri: Uri): Long =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L } ?: -1L

    /** Copia el archivo dentro de la app. [progress] va de 0 a 1. */
    suspend fun import(ctx: Context, uri: Uri, progress: (Float) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val name = displayName(ctx, uri)
            require(EXTENSIONS.any { name.lowercase().endsWith(it) }) {
                "El archivo tiene que ser un modelo .litertlm (o .task)"
            }
            val total = size(ctx, uri)
            val dest = File(dir(ctx), name)
            val tmp = File(dir(ctx), "$name.part")
            ctx.contentResolver.openInputStream(uri)!!.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 20)
                    var copied = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        copied += n
                        if (total > 0) progress(copied.toFloat() / total)
                    }
                }
            }
            // Solo un modelo a la vez: se borra el anterior para no gastar espacio.
            dir(ctx).listFiles()?.forEach { if (it != tmp) it.delete() }
            check(tmp.renameTo(dest)) { "No se pudo guardar el modelo" }
            val prefs = Prefs.get(ctx)
            prefs.modelPath = dest.absolutePath
            prefs.modelName = name
            AiManager.onModelChanged()
            dest
        }
    }

    fun remove(ctx: Context) {
        AiManager.unloadNow()
        dir(ctx).listFiles()?.forEach { it.delete() }
        Prefs.get(ctx).modelPath = null
        Prefs.get(ctx).modelName = null
        AiManager.onModelChanged()
    }

    fun sizeLabel(ctx: Context): String? {
        val f = Prefs.get(ctx).modelPath?.let(::File)?.takeIf { it.exists() } ?: return null
        val mb = f.length() / (1024 * 1024)
        return if (mb >= 1024) "%.1f GB".format(mb / 1024f) else "$mb MB"
    }
}

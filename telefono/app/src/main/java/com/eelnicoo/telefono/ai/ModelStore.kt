package com.eelnicoo.telefono.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.eelnicoo.telefono.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Un modelo que está en el móvil. */
data class InstalledModel(val file: File, val title: String, val sizeBytes: Long, val active: Boolean) {
    val sizeLabel: String get() {
        val mb = sizeBytes / (1024 * 1024)
        return if (mb >= 1024) "%.1f GB".format(mb / 1024f) else "$mb MB"
    }
}

/**
 * Dónde viven los modelos. Van en `Android/media/com.eelnicoo.telefono/modelos`,
 * una carpeta que se ve desde la app Archivos, para poder borrarlos también desde
 * ahí. (Las versiones 1.0-1.2 los guardaban dentro de la app; esos también se listan.)
 */
object ModelStore {
    private val EXTENSIONS = listOf(".litertlm", ".task")
    private const val FOLDER = "modelos"

    @Suppress("DEPRECATION")
    fun dir(ctx: Context): File =
        (ctx.externalMediaDirs.firstOrNull()?.let { File(it, FOLDER) } ?: File(ctx.filesDir, FOLDER)).apply { mkdirs() }

    private fun legacyDir(ctx: Context) = File(ctx.filesDir, FOLDER)

    private fun isModel(f: File) = f.isFile && EXTENSIONS.any { f.name.lowercase().endsWith(it) }

    fun installed(ctx: Context): List<InstalledModel> {
        val active = Prefs.get(ctx).modelPath
        return listOf(dir(ctx), legacyDir(ctx)).distinct()
            .flatMap { it.listFiles()?.toList().orEmpty() }
            .filter(::isModel)
            .map { InstalledModel(it, titleFor(it.name), it.length(), it.absolutePath == active) }
            .sortedByDescending { it.active }
    }

    /** Descargas que se quedaron a medias (archivos .part). */
    fun partials(ctx: Context): List<File> =
        listOf(dir(ctx), legacyDir(ctx)).distinct().flatMap { it.listFiles()?.toList().orEmpty() }
            .filter { it.name.endsWith(".part") }

    fun titleFor(fileName: String): String =
        ModelCatalog.MODELS.firstOrNull { it.file == fileName || it.match.containsMatchIn(fileName) }?.title
            ?: fileName.substringBeforeLast('.')

    fun activate(ctx: Context, file: File) {
        val prefs = Prefs.get(ctx)
        prefs.modelPath = file.absolutePath
        prefs.modelName = titleFor(file.name)
        AiManager.onModelChanged()
    }

    /** Borra un modelo. Si era el que se usaba, pasa a usarse otro de los que queden (si hay). */
    fun delete(ctx: Context, file: File) {
        val prefs = Prefs.get(ctx)
        val wasActive = prefs.modelPath == file.absolutePath
        if (wasActive) AiManager.unloadNow()
        file.delete()
        runCatching { ModelsProvider.notifyChanged(ctx) }
        if (wasActive) {
            val next = installed(ctx).firstOrNull()
            if (next != null) activate(ctx, next.file) else { prefs.modelPath = null; prefs.modelName = null; AiManager.onModelChanged() }
        }
    }

    fun deletePartials(ctx: Context) {
        partials(ctx).forEach { it.delete() }
        runCatching { ModelsProvider.notifyChanged(ctx) }
    }

    /** Si el modelo activo se ha borrado desde fuera (Archivos), se olvida o se usa otro. */
    fun reconcile(ctx: Context) {
        val prefs = Prefs.get(ctx)
        val path = prefs.modelPath ?: return
        if (!File(path).exists()) {
            val next = installed(ctx).firstOrNull()
            if (next != null) activate(ctx, next.file) else { prefs.modelPath = null; prefs.modelName = null; AiManager.onModelChanged() }
        }
    }

    /** Abre los modelos en la app Archivos («Modelos de IA»); si no, la carpeta tal cual. */
    fun openFolder(ctx: Context): Boolean {
        if (ModelsProvider.open(ctx)) return true
        val base = dir(ctx)
        val rel = base.absolutePath.substringAfter("/storage/emulated/0/", "")
        if (rel.isEmpty()) return false
        val doc = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$rel")
        val attempts = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(doc, DocumentsContract.Document.MIME_TYPE_DIR),
            Intent("android.provider.action.BROWSE").setData(doc),
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(DocumentsContract.EXTRA_INITIAL_URI, doc),
        )
        for (i in attempts) {
            val ok = runCatching {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }.isSuccess
            if (ok) return true
        }
        return false
    }

    /** Ruta para enseñarla en pantalla. */
    fun folderLabel(ctx: Context): String =
        dir(ctx).absolutePath.replace("/storage/emulated/0/", "Almacenamiento interno/")

    fun displayName(ctx: Context, uri: Uri): String =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "modelo.litertlm"

    private fun size(ctx: Context, uri: Uri): Long =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L } ?: -1L

    /** Copia un .litertlm que ya tengas a la carpeta de modelos y lo deja activo. [progress] va de 0 a 1. */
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
            if (dest.exists()) dest.delete()
            check(tmp.renameTo(dest)) { "No se pudo guardar el modelo" }
            activate(ctx, dest)
            dest
        }
    }

    fun remove(ctx: Context) {
        Prefs.get(ctx).modelPath?.let { delete(ctx, File(it)) }
    }

    fun sizeLabel(ctx: Context): String? =
        installed(ctx).firstOrNull { it.active }?.sizeLabel
}

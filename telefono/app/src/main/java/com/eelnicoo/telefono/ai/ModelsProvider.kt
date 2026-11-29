package com.eelnicoo.telefono.ai

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import com.eelnicoo.telefono.R
import com.eelnicoo.telefono.rec.Recordings
import java.io.File
import java.io.FileNotFoundException

/**
 * Publica dos ubicaciones en la app Archivos (menú lateral, como Descargas):
 * «Modelos de IA» y «Grabaciones de llamadas». Desde ahí se ven, se abren y se borran.
 */
class ModelsProvider : DocumentsProvider() {

    companion object {
        const val AUTHORITY = "com.eelnicoo.telefono.modelos"
        const val MODELS = "modelos"
        const val RECORDINGS = "grabaciones"

        private val ROOT_COLS = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID, Root.COLUMN_ICON, Root.COLUMN_AVAILABLE_BYTES,
        )
        private val DOC_COLS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )

        private fun title(root: String) = if (root == RECORDINGS) "Grabaciones de llamadas" else "Modelos de IA"

        /** Abre esa ubicación en la app Archivos. Devuelve false si no hay manera. */
        fun open(ctx: Context, root: String = MODELS): Boolean {
            val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            val attempts = listOf(
                Intent(Intent.ACTION_VIEW).setDataAndType(DocumentsContract.buildRootUri(AUTHORITY, root), Root.MIME_TYPE_ITEM),
                Intent(Intent.ACTION_VIEW).setDataAndType(DocumentsContract.buildDocumentUri(AUTHORITY, root), Document.MIME_TYPE_DIR),
                Intent("android.provider.action.BROWSE").setData(DocumentsContract.buildRootUri(AUTHORITY, root)),
            )
            for (i in attempts) {
                if (runCatching { ctx.startActivity(i.addFlags(flags)) }.isSuccess) return true
            }
            // Último recurso: abrir Archivos sin más; las ubicaciones salen en su menú lateral.
            return runCatching {
                ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_FILES).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
        }

        fun notifyChanged(ctx: Context) {
            listOf(MODELS, RECORDINGS).forEach {
                ctx.contentResolver.notifyChange(DocumentsContract.buildChildDocumentsUri(AUTHORITY, it), null)
            }
            ctx.contentResolver.notifyChange(DocumentsContract.buildRootsUri(AUTHORITY), null)
        }
    }

    override fun onCreate() = true

    private val ctx get() = context!!

    private fun files(root: String): List<File> = when (root) {
        RECORDINGS -> Recordings.refresh(ctx).map { it.file }
        else -> ModelStore.installed(ctx).map { it.file } + ModelStore.partials(ctx)
    }

    private fun dirOf(root: String) = if (root == RECORDINGS) Recordings.dir(ctx) else ModelStore.dir(ctx)

    private fun split(docId: String): Pair<String, String?> {
        val root = docId.substringBefore('/')
        val name = docId.substringAfter('/', "").ifEmpty { null }
        return root to name
    }

    private fun fileFor(docId: String): File {
        val (root, name) = split(docId)
        return files(root).firstOrNull { it.name == name } ?: throw FileNotFoundException(docId)
    }

    override fun queryRoots(projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: ROOT_COLS).apply {
            listOf(MODELS, RECORDINGS).forEach { root ->
                newRow().apply {
                    add(Root.COLUMN_ROOT_ID, root)
                    add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD)
                    add(Root.COLUMN_TITLE, title(root))
                    add(Root.COLUMN_SUMMARY, "Teléfono")
                    add(Root.COLUMN_DOCUMENT_ID, root)
                    add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
                    add(Root.COLUMN_AVAILABLE_BYTES, dirOf(root).usableSpace)
                }
            }
        }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: DOC_COLS).apply {
            val (root, name) = split(documentId)
            if (name == null) addRoot(this, root) else addFile(this, root, fileFor(documentId))
        }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection ?: DOC_COLS).apply {
            val root = split(parentDocumentId).first
            files(root).forEach { addFile(this, root, it) }
            setNotificationUri(ctx.contentResolver, DocumentsContract.buildChildDocumentsUri(AUTHORITY, root))
        }

    override fun isChildDocument(parentDocumentId: String, documentId: String) =
        documentId.startsWith("$parentDocumentId/")

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(fileFor(documentId), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun deleteDocument(documentId: String) {
        val (root, _) = split(documentId)
        val f = fileFor(documentId)
        when {
            root == RECORDINGS -> Recordings.delete(ctx, f)
            f.name.endsWith(".part") -> f.delete()
            else -> ModelStore.delete(ctx, f)
        }
        notifyChanged(ctx)
    }

    private fun addRoot(c: MatrixCursor, root: String) {
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, root)
            add(Document.COLUMN_DISPLAY_NAME, title(root))
            add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
            add(Document.COLUMN_FLAGS, 0)
            add(Document.COLUMN_SIZE, null)
            add(Document.COLUMN_LAST_MODIFIED, dirOf(root).lastModified())
        }
    }

    private fun addFile(c: MatrixCursor, root: String, f: File) {
        val ext = f.extension.lowercase()
        val mime = when (ext) {
            "m4a" -> "audio/mp4"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, "$root/${f.name}")
            add(Document.COLUMN_DISPLAY_NAME, f.name)
            add(Document.COLUMN_MIME_TYPE, mime)
            add(Document.COLUMN_FLAGS, Document.FLAG_SUPPORTS_DELETE)
            add(Document.COLUMN_SIZE, f.length())
            add(Document.COLUMN_LAST_MODIFIED, f.lastModified())
        }
    }
}

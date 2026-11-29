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
import java.io.File
import java.io.FileNotFoundException

/**
 * Hace que la carpeta de modelos salga en la app Archivos como una ubicación
 * más («Modelos de IA», en el menú lateral). Desde ahí se ven y se borran.
 */
class ModelsProvider : DocumentsProvider() {

    companion object {
        const val AUTHORITY = "com.eelnicoo.telefono.modelos"
        private const val ROOT_ID = "modelos"
        private const val ROOT_DOC = "root"

        private val ROOT_COLS = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID, Root.COLUMN_ICON, Root.COLUMN_AVAILABLE_BYTES,
        )
        private val DOC_COLS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )

        /** Abre «Modelos de IA» en la app Archivos. Devuelve false si no hay manera. */
        fun open(ctx: Context): Boolean {
            val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            val attempts = listOf(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(DocumentsContract.buildRootUri(AUTHORITY, ROOT_ID), Root.MIME_TYPE_ITEM),
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(DocumentsContract.buildDocumentUri(AUTHORITY, ROOT_DOC), Document.MIME_TYPE_DIR),
                Intent("android.provider.action.BROWSE").setData(DocumentsContract.buildRootUri(AUTHORITY, ROOT_ID)),
            )
            for (i in attempts) {
                if (runCatching { ctx.startActivity(i.addFlags(flags)) }.isSuccess) return true
            }
            // Último recurso: abrir Archivos sin más; «Modelos de IA» sale en su menú lateral.
            return runCatching {
                ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_FILES).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
        }

        fun notifyChanged(ctx: Context) {
            ctx.contentResolver.notifyChange(DocumentsContract.buildChildDocumentsUri(AUTHORITY, ROOT_DOC), null)
            ctx.contentResolver.notifyChange(DocumentsContract.buildRootsUri(AUTHORITY), null)
        }
    }

    override fun onCreate() = true

    private val ctx get() = context!!

    /** Los modelos (de la carpeta nueva y de la antigua, dentro de la app). id = "root/<nombre>". */
    private fun files(): List<File> =
        ModelStore.installed(ctx).map { it.file } + ModelStore.partials(ctx)

    private fun fileFor(docId: String): File {
        val name = docId.removePrefix("$ROOT_DOC/")
        return files().firstOrNull { it.name == name } ?: throw FileNotFoundException(docId)
    }

    override fun queryRoots(projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: ROOT_COLS).apply {
            newRow().apply {
                add(Root.COLUMN_ROOT_ID, ROOT_ID)
                add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD)
                add(Root.COLUMN_TITLE, "Modelos de IA")
                add(Root.COLUMN_SUMMARY, "Teléfono")
                add(Root.COLUMN_DOCUMENT_ID, ROOT_DOC)
                add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
                add(Root.COLUMN_AVAILABLE_BYTES, ModelStore.dir(ctx).usableSpace)
            }
        }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: DOC_COLS).apply {
            if (documentId == ROOT_DOC) addRoot(this) else addFile(this, fileFor(documentId))
        }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection ?: DOC_COLS).apply {
            files().forEach { addFile(this, it) }
            setNotificationUri(ctx.contentResolver, DocumentsContract.buildChildDocumentsUri(AUTHORITY, ROOT_DOC))
        }

    override fun isChildDocument(parentDocumentId: String, documentId: String) =
        parentDocumentId == ROOT_DOC && documentId.startsWith("$ROOT_DOC/")

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(fileFor(documentId), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun deleteDocument(documentId: String) {
        val f = fileFor(documentId)
        if (f.name.endsWith(".part")) f.delete() else ModelStore.delete(ctx, f)
        notifyChanged(ctx)
    }

    private fun addRoot(c: MatrixCursor) {
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, ROOT_DOC)
            add(Document.COLUMN_DISPLAY_NAME, "Modelos de IA")
            add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
            add(Document.COLUMN_FLAGS, 0)
            add(Document.COLUMN_SIZE, null)
            add(Document.COLUMN_LAST_MODIFIED, ModelStore.dir(ctx).lastModified())
        }
    }

    private fun addFile(c: MatrixCursor, f: File) {
        val ext = f.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, "$ROOT_DOC/${f.name}")
            add(Document.COLUMN_DISPLAY_NAME, f.name)
            add(Document.COLUMN_MIME_TYPE, mime)
            add(Document.COLUMN_FLAGS, Document.FLAG_SUPPORTS_DELETE)
            add(Document.COLUMN_SIZE, f.length())
            add(Document.COLUMN_LAST_MODIFIED, f.lastModified())
        }
    }
}

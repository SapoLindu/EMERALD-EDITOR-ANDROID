package com.sapolindu.emeraldeditor.map

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as D

/** Leitura de arquivos da pasta do projeto escolhida pelo usuario (SAF), com cache das listagens. */
class SafFiles(private val cr: ContentResolver, private val tree: Uri) : ProjectFiles {

    // documentId da pasta -> (nome -> (documentId, ehPasta))
    private val cache = HashMap<String, Map<String, Pair<String, Boolean>>>()

    @Synchronized
    private fun children(id: String): Map<String, Pair<String, Boolean>> = cache.getOrPut(id) {
        val out = HashMap<String, Pair<String, Boolean>>()
        val cols = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_MIME_TYPE)
        cr.query(D.buildChildDocumentsUriUsingTree(tree, id), cols, null, null, null)?.use {
            while (it.moveToNext()) {
                out[it.getString(1)] = it.getString(0) to (it.getString(2) == D.Document.MIME_TYPE_DIR)
            }
        }
        out
    }

    private fun find(path: String): String? {
        var id: String? = D.getTreeDocumentId(tree)
        for (part in path.split('/')) {
            if (part.isEmpty() || part == ".") continue
            val cur = id ?: return null
            id = children(cur)[part]?.first
        }
        return id
    }

    fun writeBytes(path: String, bytes: ByteArray) {
        val id = find(path) ?: throw MapLoadException("Não achei $path.")
        val out = cr.openOutputStream(D.buildDocumentUriUsingTree(tree, id), "wt")
            ?: throw MapLoadException("Não consegui gravar $path.")
        out.use { it.write(bytes) }
    }

    override fun readBytes(path: String): ByteArray? {
        val id = find(path) ?: return null
        return try {
            cr.openInputStream(D.buildDocumentUriUsingTree(tree, id))?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
    }
}

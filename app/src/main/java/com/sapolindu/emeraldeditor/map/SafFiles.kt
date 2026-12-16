package com.sapolindu.emeraldeditor.map

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as D

/** Leitura de arquivos da pasta do projeto escolhida pelo usuario (SAF), com cache das listagens. */
class SafFiles(private val cr: ContentResolver, private val tree: Uri) : ProjectStore {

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

    /** Filhos da pasta [path] (nome -> é pasta), ou null se ela não existir. */
    fun listDir(path: String): Map<String, Boolean>? {
        val id = find(path) ?: return null
        return children(id).mapValues { it.value.second }
    }

    /** Grava o arquivo; se ainda não existir (ex.: prefabs.json), cria na pasta certa. */
    override fun writeBytes(path: String, bytes: ByteArray) {
        val id = find(path) ?: create(path)
        val out = cr.openOutputStream(D.buildDocumentUriUsingTree(tree, id), "wt")
            ?: throw MapLoadException("Não consegui gravar $path.")
        out.use { it.write(bytes) }
    }

    override fun exists(path: String): Boolean = find(path) != null

    /** Tipo MIME que não faz o Android acrescentar uma extensão ao nome (map.bin não vira map.bin.json). */
    private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "json" -> "application/json"
        "png" -> "image/png"
        else -> "application/octet-stream"
    }

    /** Pasta [name] dentro de [parentId] (cria se não existir) e devolve o documentId. */
    private fun dir(parentId: String, name: String): String {
        children(parentId)[name]?.let { return it.first }
        val uri = D.createDocument(cr, D.buildDocumentUriUsingTree(tree, parentId), D.Document.MIME_TYPE_DIR, name)
            ?: throw MapLoadException("Não consegui criar a pasta $name.")
        synchronized(this) { cache.remove(parentId) }
        return D.getDocumentId(uri)
    }

    /** Cria o arquivo (e as pastas que faltarem no caminho). */
    private fun create(path: String): String {
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty()) throw MapLoadException("Caminho inválido: $path")
        var parentId = D.getTreeDocumentId(tree)
        for (folder in parts.dropLast(1)) parentId = dir(parentId, folder)
        val uri = D.createDocument(cr, D.buildDocumentUriUsingTree(tree, parentId), mimeOf(parts.last()), parts.last())
            ?: throw MapLoadException("Não consegui criar $path.")
        synchronized(this) { cache.remove(parentId) }
        return D.getDocumentId(uri)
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

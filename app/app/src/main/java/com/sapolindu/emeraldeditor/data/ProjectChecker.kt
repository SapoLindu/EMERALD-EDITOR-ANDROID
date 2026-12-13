package com.sapolindu.emeraldeditor.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

/**
 * Valida a pasta escolhida. Mesma regra do Project::sanityCheck() do Porymap:
 * basta existir UM destes arquivos (caminhos relativos a raiz do projeto).
 */
object ProjectChecker {

    val KEY_FILES = listOf(
        "data/maps/map_groups.json",
        "data/layouts/layouts.json",
        "src/data/tilesets/headers.h",
        "include/global.fieldmap.h",
    )

    sealed interface Result {
        data class Valid(val name: String) : Result
        data class Invalid(val reason: String) : Result
    }

    private data class Child(val id: String, val mime: String?)

    /** Chamar fora da thread principal (faz consultas ao ContentResolver). */
    fun check(context: Context, treeUri: Uri): Result {
        return try {
            val resolver = context.contentResolver
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)

            if (KEY_FILES.none { fileExists(resolver, treeUri, rootId, it) }) {
                Result.Invalid(
                    "Essa pasta não parece ser um projeto pokeemerald: não achei " +
                        "data/maps/map_groups.json nem os outros arquivos-chave. " +
                        "Escolha a pasta que contém src, data e include."
                )
            } else {
                Result.Valid(readName(resolver, treeUri, rootId))
            }
        } catch (e: SecurityException) {
            Result.Invalid("Sem permissão para ler essa pasta.")
        } catch (e: Exception) {
            Result.Invalid("Não consegui ler a pasta (${e.javaClass.simpleName}).")
        }
    }

    private fun fileExists(resolver: ContentResolver, treeUri: Uri, rootId: String, path: String): Boolean {
        var parentId = rootId
        val parts = path.split('/')
        for ((i, part) in parts.withIndex()) {
            val child = findChild(resolver, treeUri, parentId, part) ?: return false
            val isDir = child.mime == Document.MIME_TYPE_DIR
            if (i == parts.lastIndex) return !isDir
            if (!isDir) return false
            parentId = child.id
        }
        return false
    }

    private fun findChild(resolver: ContentResolver, treeUri: Uri, parentId: String, name: String): Child? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val projection = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
        )
        resolver.query(childrenUri, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name) return Child(c.getString(0), c.getString(2))
            }
        }
        return null
    }

    private fun readName(resolver: ContentResolver, treeUri: Uri, rootId: String): String {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        resolver.query(docUri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getString(0)
                if (!name.isNullOrBlank()) return name
            }
        }
        return "pokeemerald"
    }
}

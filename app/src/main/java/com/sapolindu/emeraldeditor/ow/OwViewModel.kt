package com.sapolindu.emeraldeditor.ow

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract as D
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Estado da aba Sprites OW: lista de OWs do projeto e o "+ Add OW". */
class OwViewModel(app: Application) : AndroidViewModel(app), OwSource {
    private val cr = app.contentResolver
    private var tree: Uri? = null

    var entries by mutableStateOf(listOf<OwEntry>()); private set
    var tables by mutableStateOf(listOf<String>()); private set
    var oamOk by mutableStateOf(List(OW_TYPES.size) { true }); private set
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf("")
    var messageIsError by mutableStateOf(false)
    var warnings by mutableStateOf(listOf<String>()); private set
    val loaded: Boolean get() = entries.isNotEmpty()

    // ---------------------------------------------------------------- SAF

    private fun doc(id: String) = D.buildDocumentUriUsingTree(tree!!, id)

    /** nome -> (documentId, ehPasta) */
    private fun children(id: String): Map<String, Pair<String, Boolean>> {
        val out = linkedMapOf<String, Pair<String, Boolean>>()
        val cols = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_MIME_TYPE)
        cr.query(D.buildChildDocumentsUriUsingTree(tree!!, id), cols, null, null, null)?.use {
            while (it.moveToNext()) out[it.getString(1)] = it.getString(0) to (it.getString(2) == D.Document.MIME_TYPE_DIR)
        }
        return out
    }

    private fun find(path: String): String? =
        path.split('/').fold(D.getTreeDocumentId(tree!!) as String?) { id, n -> id?.let { children(it)[n]?.first } }

    private fun readId(id: String) = cr.openInputStream(doc(id))!!.use { it.readBytes() }
    private fun writeId(id: String, b: ByteArray) = cr.openOutputStream(doc(id), "wt")!!.use { it.write(b) }

    override fun read(rel: String): ByteArray? = find(rel)?.let { readId(it) }
    override fun exists(rel: String): Boolean = find(rel) != null

    /** Cria as pastas que faltarem e devolve o id da última. */
    private fun ensureDir(path: String): String {
        var id = D.getTreeDocumentId(tree!!)
        for (seg in path.split('/').filter { it.isNotEmpty() }) {
            val child = children(id)[seg]
            id = if (child != null && child.second) child.first
            else D.getDocumentId(D.createDocument(cr, doc(id), D.Document.MIME_TYPE_DIR, seg) ?: error("Não consegui criar a pasta $seg."))
        }
        return id
    }

    /** Grava (cria ou sobrescreve) um arquivo. Devolve o id e se foi criado agora. */
    private fun putFile(rel: String, data: ByteArray): Pair<String, Boolean> {
        val dirId = ensureDir(rel.substringBeforeLast('/', ""))
        val name = rel.substringAfterLast('/')
        children(dirId)[name]?.let { if (!it.second) { writeId(it.first, data); return it.first to false } }
        val mime = if (name.endsWith(".png")) "image/png" else "application/octet-stream"
        val uri = D.createDocument(cr, doc(dirId), mime, name) ?: error("Não consegui criar $name.")
        val id = D.getDocumentId(uri)
        writeId(id, data)
        return id to true
    }

    private fun work(block: suspend () -> Unit) {
        busy = true
        viewModelScope.launch {
            try { block() } catch (e: Exception) { fail(e.message ?: e.javaClass.simpleName) }
            busy = false
        }
    }

    private fun fail(m: String) { message = m; messageIsError = true }
    private fun ok(m: String) { message = m; messageIsError = false }

    // ---------------------------------------------------------------- carregar

    fun load(uri: Uri) {
        if (tree == uri && loaded) return
        tree = uri
        reload()
    }

    fun reload() {
        if (tree == null) return
        work {
            val r = withContext(Dispatchers.IO) { scan() }
            entries = r.entries
            tables = r.tables
            oamOk = r.oamOk
            warnings = buildList {
                if (r.entries.isEmpty()) add("Nenhum OW encontrado em $OW_POINTERS.")
                if (r.notFound > 0) add("${r.notFound} OW(s) sem struct (gObjectEventGraphicsInfo_*) em $OW_DIR.")
            }
            thumbs.clear()
            picDirs.clear()
        }
    }

    private fun scan(): OwScanResult {
        val dir = find(OW_DIR) ?: error("Pasta $OW_DIR não encontrada.")
        val files = children(dir).filter { !it.value.second && it.key.endsWith(".h") }
        if ("object_event_graphics_info_pointers.h" !in files) error("Não achei $OW_POINTERS.")
        val texts = files.mapValues { String(readId(it.value.first)) }
        // sOamTables/gObjectEventBaseOam também podem estar no event_object_movement.c
        val extra = listOfNotNull(find("src/event_object_movement.c")?.let { String(readId(it)) })
        return scanOw(texts, extra)
    }

    // ---------------------------------------------------------------- validação do nome

    fun checkName(check: NameCheck): String? = nameProblem(check, entries) { rel ->
        val dirId = find(rel.substringBeforeLast('/'))
        dirId != null && rel.substringAfterLast('/') in children(dirId)
    }

    // ---------------------------------------------------------------- imagem escolhida

    /** Lê a imagem escolhida (PNG/WebP...) como ARGB. null = não consegui ler. */
    suspend fun loadImage(uri: Uri): OwImg? = withContext(Dispatchers.IO) {
        runCatching { decodeImage(uri) }.getOrNull()
    }

    private fun decodeImage(uri: Uri): OwImg? {
        val opt = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bmp = cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opt) } ?: return null
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val out = OwImg(bmp.width, bmp.height, px)
        bmp.recycle()
        return out
    }

    // ---------------------------------------------------------------- + Add OW

    /**
     * Monta tudo em memória, faz backup dos arquivos que existem em .ow_backup/<data>/ e grava.
     * Se a gravação falhar no meio, desfaz o que já tinha gravado.
     */
    fun addOw(job: OwAddJob, onDone: (Boolean) -> Unit = {}) {
        if (busy) return
        work {
            var success = false
            try {
                val text = withContext(Dispatchers.IO) { commitAdd(job) }
                ok(text)
                success = true
                // os arquivos já foram gravados: se reler a lista falhar, a mensagem de sucesso continua
                runCatching { withContext(Dispatchers.IO) { scan() } }.getOrNull()?.let { r ->
                    entries = r.entries
                    tables = r.tables
                    oamOk = r.oamOk
                }
            } finally {
                onDone(success)
            }
        }
    }

    private fun commitAdd(job: OwAddJob): String {
        val plan = planAddOw(this, job)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val bak = ".ow_backup/$stamp"
        try {
            for (f in plan.files) f.orig?.let { putFile("$bak/${f.rel}", it) }
        } catch (e: Exception) {
            throw OwException("não consegui criar o backup; nada foi alterado (${e.message})")
        }
        val done = ArrayList<Triple<OwFileOut, String, Boolean>>() // arquivo, id, criado agora
        for (f in plan.files) {
            try {
                val (id, created) = putFile(f.rel, f.data)
                done += Triple(f, id, created)
            } catch (e: Exception) {
                for ((g, id, created) in done.asReversed()) runCatching {
                    if (created) D.deleteDocument(cr, doc(id)) else writeId(id, g.orig!!)
                }
                throw OwException("falha ao gravar ${f.rel}; desfiz o que já tinha gravado (${e.message})")
            }
        }
        thumbs.clear()
        return "✓ OBJ_EVENT_GFX_${job.upper} gravado · ${job.frames.size} frame(s) · ${plan.info}. " +
            "Backup em $bak. Rode o make no projeto."
    }

    // ---------------------------------------------------------------- miniaturas

    private val thumbs = ConcurrentHashMap<String, ImageBitmap>()
    private val picDirs = ConcurrentHashMap<String, Map<String, Pair<String, Boolean>>>()
    private val gate = Semaphore(3)

    /** 1º frame do sprite do OW (a cor do canto vira transparente), ou null. */
    suspend fun thumb(e: OwEntry): ImageBitmap? {
        val path = e.pngPath ?: return null
        val key = "$path ${e.width}x${e.height}"
        thumbs[key]?.let { return it }
        if (tree == null || e.width <= 0 || e.height <= 0) return null
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                runCatching { decodeThumb(path, e) }.getOrNull()?.also { thumbs[key] = it }
            }
        }
    }

    private fun decodeThumb(path: String, e: OwEntry): ImageBitmap? {
        var id: String? = D.getTreeDocumentId(tree!!)
        for (seg in path.split('/')) {
            val cur = id ?: return null
            id = picDirs.getOrPut(cur) { children(cur) }[seg]?.first
        }
        val bytes = readId(id ?: return null)
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val w = minOf(e.width, src.width)
        val h = minOf(e.height, src.height)
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val bg = px[0]
        for (i in px.indices) if (px[i] == bg) px[i] = 0
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

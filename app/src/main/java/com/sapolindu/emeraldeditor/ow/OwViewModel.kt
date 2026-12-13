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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Sprite de um OW para o visualizador: [img] indexado (com [pal]) ou, se colorido, [rgb]. */
class OwVisual(val img: OwIndexed?, val pal: IntArray, val note: String, val rgb: OwImg? = null)

/** Resize/Remove calculado, esperando confirmação. */
class OwPending(val title: String, val button: String, val change: OwChange, val suffix: String, val done: String)

/** Estado da aba Sprites OW: lista de OWs, visualizador, "+ Add OW", Resize e Remove. */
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
            visualFiles = null
            revision++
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
        val bak = write(plan.files, "")
        return "✓ OBJ_EVENT_GFX_${job.upper} gravado · ${job.frames.size} frame(s) · ${plan.info}. " +
            "Backup em $bak. Rode o make no projeto."
    }

    /** Backup dos originais em .ow_backup/<data>/ e gravação; se uma falhar, desfaz as anteriores. */
    private fun write(files: List<OwFileOut>, suffix: String): String {
        val bak = ".ow_backup/" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + suffix
        try {
            for (f in files) f.orig?.let { putFile("$bak/${f.rel}", it) }
        } catch (e: Exception) {
            throw OwException("não consegui criar o backup; nada foi alterado (${e.message})")
        }
        val done = ArrayList<Pair<OwFileOut, Boolean>>() // arquivo, criado agora
        for (f in files) {
            try {
                val data = f.data
                if (data == null) {
                    D.deleteDocument(cr, doc(find(f.rel) ?: error("arquivo não encontrado")))
                    done += f to false
                } else {
                    done += f to putFile(f.rel, data).second
                }
            } catch (e: Exception) {
                for ((g, created) in (done + (f to false)).asReversed()) runCatching {
                    if (created) D.deleteDocument(cr, doc(find(g.rel)!!)) else g.orig?.let { putFile(g.rel, it) }
                }
                throw OwException("falha ao gravar ${f.rel}; desfiz o que já tinha gravado (${e.message})")
            }
        }
        thumbs.clear()
        picDirs.clear()
        visualFiles = null
        revision++
        return bak
    }

    // ---------------------------------------------------------------- visualizar

    /** Muda a cada gravação/recarga, para a tela do OW reler o sprite. */
    var revision by mutableStateOf(0); private set

    @Volatile private var visualFiles: Map<String, ByteArray>? = null

    suspend fun visual(e: OwEntry): OwVisual = withContext(Dispatchers.IO) {
        runCatching { loadVisual(e) }.getOrElse { OwVisual(null, IntArray(0), "Não consegui ler o sprite: ${it.message}") }
    }

    private fun loadVisual(e: OwEntry): OwVisual {
        val files = visualFiles ?: run {
            val dir = find(OW_DIR) ?: error("Pasta $OW_DIR não encontrada.")
            val m = LinkedHashMap<String, ByteArray>()
            for ((name, v) in children(dir)) if (!v.second && name.endsWith(".h")) m["$OW_DIR/$name"] = readId(v.first)
            read("src/event_object_movement.c")?.let { m["src/event_object_movement.c"] = it }
            m.also { visualFiles = it }
        }
        val paths = findVisualPaths(files, e.images, e.paletteTag)
        val png = paths.png ?: return OwVisual(null, IntArray(0), "PNG não encontrado (images = ${e.images})")
        val bytes = read(png) ?: return OwVisual(null, IntArray(0), "PNG não existe no disco: $png")
        var note = "png: $png"
        var pal = IntArray(0)
        paths.pal?.let { p ->
            read(p)?.let {
                pal = if (p.endsWith(".png")) decodeIndexedPng(it)?.pal ?: IntArray(0) else parseJasc(String(it))
                if (pal.isNotEmpty()) note += "\npal: $p"
            }
        }
        val img = decodeIndexedPng(bytes)
        if (img != null && pal.isEmpty()) {
            pal = img.pal.copyOf(minOf(img.pal.size, 16))
            note += "\n.pal não encontrado, usando a paleta do PNG"
        }
        if (img != null) return OwVisual(img, pal, "$note (${img.w}x${img.h})")
        // PNG colorido: sem índices, mostra como está
        val rgb = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: return OwVisual(null, IntArray(0), "Não consegui abrir $png")
        val px = IntArray(rgb.width * rgb.height)
        rgb.getPixels(px, 0, rgb.width, 0, 0, rgb.width, rgb.height)
        return OwVisual(null, pal, "$note (${rgb.width}x${rgb.height})", OwImg(rgb.width, rgb.height, px))
    }

    // ---------------------------------------------------------------- resize / remover

    /** Alteração já calculada, esperando o "confirmar" da tela. */
    var pending by mutableStateOf<OwPending?>(null); private set
    var progress by mutableStateOf(""); private set

    fun cancelPending() { pending = null }

    /** .h/.c de src/ e include/ que falam de object events (Resize e Remove precisam ver todos). */
    private suspend fun sources(): Map<String, ByteArray> = withContext(Dispatchers.IO) {
        progress = "Listando src/ e include/..."
        val list = listFiles("src", setOf("h", "c")) + listFiles("include", setOf("h", "c"))
        readMatching(list) { t -> "ObjectEvent" in t || "sPicTable_" in t || "OBJ_EVENT_" in t }
    }

    private fun listFiles(root: String, ext: Set<String>): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>() // caminho, documentId
        val queue = ArrayDeque<Pair<String, String>>()
        queue += root to (find(root) ?: return out)
        while (queue.isNotEmpty()) {
            val (path, id) = queue.removeFirst()
            for ((name, v) in children(id)) {
                if (v.second) queue += "$path/$name" to v.first
                else if (name.substringAfterLast('.') in ext) out += "$path/$name" to v.first
            }
        }
        return out
    }

    private suspend fun readMatching(list: List<Pair<String, String>>, keep: (String) -> Boolean): Map<String, ByteArray> = coroutineScope {
        val gate = Semaphore(8)
        val done = java.util.concurrent.atomic.AtomicInteger()
        list.map { (rel, id) ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    val bytes = readId(id)
                    val n = done.incrementAndGet()
                    if (n % 50 == 0) progress = "Lendo arquivos: $n de ${list.size}"
                    if (keep(String(bytes, Charsets.ISO_8859_1))) rel to bytes else null
                }
            }
        }.awaitAll().filterNotNull().toMap()
    }

    fun prepareResize(job: OwResizeJob) {
        if (busy) return
        message = ""
        work {
            try {
                val files = sources()
                progress = "Conferindo..."
                val change = withContext(Dispatchers.IO) { planResizeOw(this@OwViewModel, files, job) }
                pending = OwPending("Aplicar Resize em ${job.structName}?", "Aplicar", change, "_resize", "✓ Resize de ${job.structName} gravado.")
            } finally {
                progress = ""
            }
        }
    }

    fun prepareRemove(e: OwEntry) {
        if (busy) return
        message = ""
        work {
            try {
                val files = sources()
                progress = "Procurando usos em data/..."
                val needle = "OBJ_EVENT_GFX_${e.id}"
                val data = withContext(Dispatchers.IO) {
                    readMatching(listFiles("data", setOf("json", "inc", "pory", "s", "c", "h", "txt"))) { needle in it }
                }
                progress = "Conferindo..."
                val change = withContext(Dispatchers.IO) { planRemoveOw(this@OwViewModel, files, data, e.id) }
                pending = OwPending("Remover $needle do projeto?", "Remover", change, "_remove", "✓ $needle removido.")
            } finally {
                progress = ""
            }
        }
    }

    fun applyPending(onDone: () -> Unit = {}) {
        val p = pending ?: return
        if (busy) return
        pending = null
        work {
            val bak = withContext(Dispatchers.IO) {
                // alguém mexeu no projeto enquanto a confirmação estava aberta?
                for (f in p.change.files) {
                    val now = read(f.rel)
                    if (if (f.orig == null) now != null else now == null || !now.contentEquals(f.orig))
                        throw OwException("${f.rel} mudou no disco; nada foi alterado. Tente de novo.")
                }
                write(p.change.files, p.suffix)
            }
            ok("${p.done} Backup em $bak. Rode o make no projeto.")
            runCatching { withContext(Dispatchers.IO) { scan() } }.getOrNull()?.let { r ->
                entries = r.entries
                tables = r.tables
                oamOk = r.oamOk
            }
            onDone()
        }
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

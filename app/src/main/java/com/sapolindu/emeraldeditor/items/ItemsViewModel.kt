package com.sapolindu.emeraldeditor.items

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract as D
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val ITEMS_PATH = "src/data/items.h"
private const val CONST_PATH = "include/constants/items.h"
private const val ICONS_PATH = "src/data/graphics/items.h"

/** Ícone já lido: PNG indexado do projeto, paleta de 16 cores, e quem mais usa o mesmo PNG. */
class IconView(val rel: String, val palRel: String, val png: IconPng, val pal16: IntArray, val sharedWith: List<String>) {
    val argb: IntArray get() = iconArgb(png, pal16)
}

/** Estado da tela de Items: lista de itens + edições ainda não gravadas. */
class ItemsViewModel(app: Application) : AndroidViewModel(app) {
    private val cr = app.contentResolver
    private var tree: Uri? = null

    var file by mutableStateOf<ItemFile?>(null); private set
    /** Só os itens alterados (id -> valor editado). */
    var edits by mutableStateOf(mapOf<String, ItemEdit>()); private set
    var openId by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf("")
    var warnings by mutableStateOf(listOf<String>()); private set

    var nameLen by mutableStateOf(20); private set
    /** IDs na ordem do jogo (menor número primeiro). */
    var order by mutableStateOf(listOf<String>()); private set
    var numbers by mutableStateOf(mapOf<String, Int>()); private set
    var holdEffects by mutableStateOf(listOf<String>()); private set
    var pockets by mutableStateOf(listOf<String>()); private set
    var useTypes by mutableStateOf(listOf<String>()); private set
    var battleUsages by mutableStateOf(listOf<String>()); private set
    var fieldFuncs by mutableStateOf(listOf<String>()); private set
    var sortTypes by mutableStateOf(listOf<String>()); private set
    var widths by mutableStateOf(mapOf<String, Int>()); private set
    /** Itens criados pelo editor (os únicos que podem ser apagados). */
    var created by mutableStateOf(setOf<String>()); private set

    /** Ícone do item aberto (null = ainda não carregado ou sem ícone; o motivo fica em [iconError]). */
    var icon by mutableStateOf<IconView?>(null); private set
    var iconError by mutableStateOf(""); private set
    private var iconPaths = IconPaths(emptyMap(), emptyMap())

    val loaded: Boolean get() = file != null
    private var loadedText = ""

    // ---------------------------------------------------------------- SAF

    private fun doc(id: String) = D.buildDocumentUriUsingTree(tree!!, id)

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

    private fun read(id: String) = cr.openInputStream(doc(id))!!.use { it.readBytes() }
    private fun write(id: String, b: ByteArray) = cr.openOutputStream(doc(id), "wt")!!.use { it.write(b) }

    /** UTF-8 estrito: não regravar um arquivo que seria corrompido. */
    private fun strict(b: ByteArray) = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString()

    private fun textAt(path: String) = find(path)?.let { runCatching { String(read(it)) }.getOrNull() }.orEmpty()

    /** Guarda uma cópia .bak na primeira vez que o arquivo é gravado pelo app. */
    private fun backupOnce(path: String, old: ByteArray) {
        val dirId = find(path.substringBeforeLast('/')) ?: return
        val bak = path.substringAfterLast('/') + ".bak"
        if (bak in children(dirId)) return
        val id = D.getDocumentId(D.createDocument(cr, doc(dirId), "application/octet-stream", bak)!!)
        write(id, old)
    }

    private fun launchWork(work: suspend () -> Unit) {
        busy = true
        viewModelScope.launch {
            try { work() } catch (e: Exception) { message = e.message ?: e.javaClass.simpleName }
            busy = false
        }
    }

    // ---------------------------------------------------------------- carregar

    fun load(uri: Uri) {
        if (tree == uri && loaded) return
        tree = uri
        loadAll()
    }

    fun reload() { if (tree != null && edits.isEmpty()) loadAll() }

    private fun loadAll() = launchWork { message = ""; doLoad(null) }

    private suspend fun doLoad(keepOpen: String?) {
        val r = withContext(Dispatchers.IO) { readProject() }
        file = r.file
        loadedText = r.text
        nameLen = r.nameLen
        numbers = r.numbers
        order = r.order
        holdEffects = r.hold
        pockets = r.pockets
        useTypes = r.types
        battleUsages = r.battle
        fieldFuncs = r.field
        sortTypes = r.sort
        widths = r.widths
        iconPaths = r.icons
        icon = null
        iconError = ""
        created = createdItems(r.text)
        warnings = r.warnings
        edits = emptyMap()
        openId = keepOpen?.takeIf { r.file.byId.containsKey(it) }
    }

    private class Loaded(
        val file: ItemFile, val text: String, val nameLen: Int, val numbers: Map<String, Int>, val order: List<String>,
        val hold: List<String>, val pockets: List<String>, val types: List<String>, val battle: List<String>,
        val field: List<String>, val sort: List<String>, val widths: Map<String, Int>, val warnings: List<String>,
        val icons: IconPaths,
    )

    private fun readProject(): Loaded {
        val warn = mutableListOf<String>()
        val id = find(ITEMS_PATH) ?: error("Não achei $ITEMS_PATH.")
        // CRLF vira LF aqui; na gravação o arquivo volta ao formato que tinha
        val text = strict(read(id)).replace("\r\n", "\n")
        val f = parseItems(text)

        val nameLen = Regex("""#define\s+ITEM_NAME_LENGTH\s+(\d+)""").find(textAt("include/constants/global.h"))?.groupValues?.get(1)?.toInt() ?: 20

        val constText = textAt(CONST_PATH)
        val nums = itemNumbers(constText)
        if (nums.isEmpty()) warn += "Não consegui ler os números dos itens em $CONST_PATH: a lista fica na ordem do arquivo."
        // menor número primeiro; sem número, na ordem do arquivo (depois dos numerados)
        val pos = f.items.withIndex().associate { it.value.id to it.index }
        val order = f.items.map { it.id }.sortedWith(compareBy({ nums[it] ?: Int.MAX_VALUE }, { pos.getValue(it) }))

        val hold = symbolList(textAt("include/constants/hold_effects.h"), "HOLD_EFFECT_")
        if (hold.isEmpty()) warn += "Não consegui ler include/constants/hold_effects.h: a lista de efeitos ao segurar ficou vazia."
        val pockets = symbolList(textAt("include/constants/item.h"), "POCKET_", setOf("POCKET_DUMMY"))
        val types = symbolList(constText, "ITEM_USE_")
        val battle = symbolList(constText, "EFFECT_ITEM_")
        val field = functionList(textAt("include/item_use.h"), "ItemUseOutOfBattle_")
        val sort = symbolList(textAt("include/item.h"), "ITEM_TYPE_")

        val widths = mutableMapOf<String, Int>()
        runCatching {
            val o = JSONObject(textAt("tools/poryscript/font_config.json"))
            val fonts = o.getJSONObject("fonts")
            val fo = fonts.optJSONObject(o.optString("defaultFontId")) ?: fonts.getJSONObject(fonts.keys().next())
            val w = fo.getJSONObject("widths")
            val ks = w.keys()
            while (ks.hasNext()) { val k = ks.next(); widths[k] = w.getInt(k) }
        }
        return Loaded(f, text, nameLen, nums, order, hold, pockets, types, battle, field, sort, widths, warn, parseIconPaths(textAt(ICONS_PATH)))
    }

    // ---------------------------------------------------------------- edição

    fun current(id: String): ItemEdit? = edits[id] ?: file?.byId?.get(id)?.orig

    fun open(id: String?) { openId = id; message = "" }

    /** Troca o valor de um item; se voltar a ser igual ao original, deixa de contar como alterado. */
    fun update(id: String, e: ItemEdit) {
        val o = file?.byId?.get(id)?.orig ?: return
        edits = if (e == o) edits - id else edits + (id to e)
    }

    fun revert(id: String) { edits = edits - id }

    fun discardAll() { edits = emptyMap() }

    private fun rules() = ItemRules(nameLen)

    /** Problema de um item já editado (para mostrar no editor), ou null. */
    fun problem(id: String): String? {
        val f = file ?: return null
        val e = edits[id] ?: return null
        return itemProblem(f.byId.getValue(id).orig, e, rules())
    }

    fun save(onDone: () -> Unit = {}) {
        val f = file ?: return
        if (busy || edits.isEmpty()) return
        val snapshot = edits
        val keep = openId
        busy = true
        viewModelScope.launch {
            try {
                val msg = withContext(Dispatchers.IO) {
                    val id = find(ITEMS_PATH) ?: error("Não achei $ITEMS_PATH.")
                    val old = read(id)
                    val raw = strict(old)
                    if (raw.replace("\r\n", "\n") != loadedText) error("O items.h mudou depois que foi aberto. Recarregue antes de salvar.")
                    // monta tudo antes de gravar: se algo não servir, nada é gravado
                    val newText = applyItemEdits(raw, f, snapshot, rules())
                    backupOnce(ITEMS_PATH, old)
                    write(id, newText.toByteArray())
                    "Salvo: ${snapshot.size} item(ns)."
                }
                doLoad(keep)
                message = msg
                onDone()
            } catch (e: Exception) {
                message = (e.message ?: e.javaClass.simpleName) + " Nada foi gravado."
            }
            busy = false
        }
    }

    // ---------------------------------------------------------------- ícone

    private fun iconRel(id: String): Pair<String, String> {
        val it = file?.byId?.get(id) ?: throw ItemException("Item não encontrado.")
        if (it.iconSym.isEmpty()) throw ItemException("Este item não declara .iconPic no items.h (TMs/HMs usam o ícone do tipo do golpe): não há PNG para editar.")
        val rel = iconPaths.png[it.iconSym] ?: throw ItemException("Não achei o PNG de ${it.iconSym} em $ICONS_PATH.")
        return rel to (iconPaths.pal[it.paletteSym].orEmpty())
    }

    /** Lê o ícone do item [id] (PNG + paleta). Usa o PNG atual do projeto. */
    private fun readIcon(id: String): IconView {
        val (rel, palRel) = iconRel(id)
        val pid = find(rel) ?: throw ItemException("O arquivo $rel não existe no projeto.")
        val png = decodeIconPng(read(pid))
        if (iconMaxIndex(png) > 15) throw ItemException("O PNG usa índice de cor acima de 15; ícones têm 16 cores.")
        val palText = if (palRel.isEmpty()) null else find(palRel)?.let { String(read(it)) }
        val shared = file!!.items.filter { x -> x.id != id && x.iconSym.isNotEmpty() && iconPaths.png[x.iconSym] == rel }.map { it.id }
        return IconView(rel, palRel, png, iconPalette16(palText, png), shared)
    }

    fun loadIcon(id: String) {
        viewModelScope.launch {
            try {
                icon = withContext(Dispatchers.IO) { readIcon(id) }
                iconError = ""
            } catch (e: Exception) {
                icon = null
                iconError = e.message ?: e.javaClass.simpleName
            }
        }
    }

    /** Troca os índices do PNG do item pelos do PNG escolhido (a paleta e a profundidade do item ficam). Grava na hora, com .bak. */
    fun importIcon(id: String, uri: Uri) {
        if (busy) return
        busyWork {
            val name = withContext(Dispatchers.IO) {
                val cur = readIcon(id)
                val inp = decodeIconPng(cr.openInputStream(uri)?.use { it.readBytes() } ?: throw ItemException("Não consegui abrir o arquivo escolhido."))
                val bytes = importIconBytes(cur.png, inp, cur.pal16)
                val pid = find(cur.rel) ?: throw ItemException("O arquivo ${cur.rel} não existe no projeto.")
                backupOnce(cur.rel, read(pid))
                write(pid, bytes)
                cur.rel
            }
            icon = withContext(Dispatchers.IO) { readIcon(id) }
            iconError = ""
            "Ícone importado e gravado em $name (índices de cor; a paleta do item foi mantida). Rode make para compilar."
        }
    }

    /** Grava o ícone atual (com a paleta do item) como PNG indexado no arquivo escolhido. */
    fun exportIcon(id: String, uri: Uri) {
        if (busy) return
        busyWork {
            withContext(Dispatchers.IO) {
                val cur = readIcon(id)
                val bytes = exportIconBytes(cur.png, cur.pal16)
                (cr.openOutputStream(uri, "wt") ?: throw ItemException("Não consegui gravar no arquivo escolhido.")).use { it.write(bytes) }
            }
            "Ícone exportado."
        }
    }

    // ---------------------------------------------------------------- criar / apagar

    private fun busyWork(done: suspend () -> String) {
        busy = true
        viewModelScope.launch {
            try { message = done() } catch (e: Exception) { message = (e.message ?: e.javaClass.simpleName) + " Nada foi gravado." }
            busy = false
        }
    }

    /** Cria [id]; [base] vazio = item vazio, senão cópia do bloco de [base]. Abre o item criado. */
    fun createItem(base: String, id: String, name: String) {
        if (busy) return
        if (edits.isNotEmpty()) { message = "Salve ou descarte as alterações antes de criar um item."; return }
        busyWork {
            withContext(Dispatchers.IO) {
                val dataId = find(ITEMS_PATH) ?: error("Não achei $ITEMS_PATH.")
                val constId = find(CONST_PATH) ?: error("Não achei $CONST_PATH.")
                val oldData = read(dataId)
                val oldConst = read(constId)
                val rawData = strict(oldData)
                if (rawData.replace("\r\n", "\n") != loadedText) error("O items.h mudou depois que foi aberto. Recarregue antes.")
                val (c2, d2) = createItemTexts(strict(oldConst), rawData, base, id, name, nameLen)
                backupOnce(ITEMS_PATH, oldData)
                backupOnce(CONST_PATH, oldConst)
                // constante primeiro: sem bloco ela é inofensiva
                write(constId, c2.toByteArray())
                try { write(dataId, d2.toByteArray()) } catch (e: Exception) { write(constId, oldConst); throw e }
            }
            doLoad(id)
            "Criado $id" + (if (base.isBlank()) "" else " (cópia de $base)") + ". Rode make para compilar."
        }
    }

    /** Apaga um item criado pelo editor, se nada mais o usa. */
    fun deleteItem(id: String) {
        if (busy) return
        if (edits.isNotEmpty()) { message = "Salve ou descarte as alterações antes de apagar um item."; return }
        busyWork {
            withContext(Dispatchers.IO) {
                val dataId = find(ITEMS_PATH) ?: error("Não achei $ITEMS_PATH.")
                val constId = find(CONST_PATH) ?: error("Não achei $CONST_PATH.")
                val oldData = read(dataId)
                val oldConst = read(constId)
                val rawData = strict(oldData)
                if (rawData.replace("\r\n", "\n") != loadedText) error("O items.h mudou depois que foi aberto. Recarregue antes.")
                val (c2, d2) = deleteItemTexts(strict(oldConst), rawData, id)
                findUse(id)?.let { error("$id ainda é usado em $it.") }
                backupOnce(ITEMS_PATH, oldData)
                backupOnce(CONST_PATH, oldConst)
                write(dataId, d2.toByteArray())
                try { write(constId, c2.toByteArray()) } catch (e: Exception) { write(dataId, oldData); throw e }
            }
            doLoad(null)
            "$id apagado."
        }
    }

    /** Primeiro arquivo (em src, data/scripts e data/maps) que menciona [id]; null se ninguém usa. */
    private fun findUse(id: String): String? {
        val re = Regex("\\b$id\\b")
        fun walk(dirId: String, path: String): String? {
            for ((name, v) in children(dirId)) {
                val p = "$path/$name"
                if (v.second) { walk(v.first, p)?.let { return it }; continue }
                if (p == ITEMS_PATH) continue
                if (listOf(".h", ".c", ".inc", ".party", ".json", ".pory", ".s", ".txt").none { name.endsWith(it) }) continue
                val b = read(v.first)
                if (b.size < 8_000_000 && re.containsMatchIn(String(b))) return p
            }
            return null
        }
        for (root in listOf("src", "data/scripts", "data/maps")) {
            val d = find(root) ?: continue
            walk(d, root)?.let { return it }
        }
        return null
    }
}

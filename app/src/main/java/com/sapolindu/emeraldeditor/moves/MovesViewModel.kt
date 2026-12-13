package com.sapolindu.emeraldeditor.moves

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract as D
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sapolindu.emeraldeditor.species.typeConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val MOVES_PATH = "src/data/moves_info.h"
private const val CONST_PATH = "include/constants/moves.h"

/** Estado da tela de Moves: lista de golpes + edições ainda não gravadas. */
class MovesViewModel(app: Application) : AndroidViewModel(app) {
    private val cr = app.contentResolver
    private var tree: Uri? = null

    var file by mutableStateOf<MoveFile?>(null); private set
    /** Só os golpes alterados (id -> valor editado). */
    var edits by mutableStateOf(mapOf<String, MoveEdit>()); private set
    var openId by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf("")
    var warnings by mutableStateOf(listOf<String>()); private set

    var nameLen by mutableStateOf(16); private set
    var effects by mutableStateOf(listOf<String>()); private set
    var anims by mutableStateOf(listOf<String>()); private set
    var addEffects by mutableStateOf(listOf<String>()); private set
    var types by mutableStateOf(listOf<String>()); private set
    var targets by mutableStateOf(listOf<String>()); private set
    var widths by mutableStateOf(mapOf<String, Int>()); private set
    /** Golpes criados pelo editor (os únicos que podem ser apagados). */
    var created by mutableStateOf(setOf<String>()); private set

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
        effects = r.effects
        anims = r.anims
        addEffects = r.addEffects
        types = r.types
        targets = r.targets
        widths = r.widths
        created = createdMoves(r.text)
        warnings = r.warnings
        edits = emptyMap()
        openId = keepOpen?.takeIf { r.file.byId.containsKey(it) }
    }

    private class Loaded(
        val file: MoveFile, val text: String, val nameLen: Int, val effects: List<String>, val anims: List<String>,
        val addEffects: List<String>, val types: List<String>, val targets: List<String>,
        val widths: Map<String, Int>, val warnings: List<String>,
    )

    private fun readProject(): Loaded {
        val warn = mutableListOf<String>()
        val id = find(MOVES_PATH) ?: error("Não achei $MOVES_PATH.")
        // CRLF vira LF aqui; na gravação o arquivo volta ao formato que tinha
        val text = strict(read(id)).replace("\r\n", "\n")
        val f = parseMoves(text)

        var nameLen = 16
        for (p in listOf("include/constants/global.h", "include/constants/moves.h")) {
            val m = Regex("""#define\s+MOVE_NAME_LENGTH\s+(\d+)""").find(textAt(p))
            if (m != null) { nameLen = m.groupValues[1].toInt(); break }
        }

        // só efeitos declarados no enum, na ordem do arquivo
        val effText = textAt("include/constants/battle_move_effects.h")
        val a = effText.indexOf('{')
        val b = effText.indexOf("};")
        val effects = if (a >= 0 && b > a)
            Regex("""(?m)^[ \t]*(EFFECT_[A-Z0-9_]+)""").findAll(effText.substring(a, b)).map { it.groupValues[1] }.distinct().toList()
        else emptyList()
        if (effects.isEmpty()) warn += "Não consegui ler include/constants/battle_move_effects.h: a lista de efeitos ficou vazia."

        // animações declaradas no .h (as que só existem no .s não compilam no moves_info.h)
        var anims = Regex("""gBattleAnimMove_[A-Za-z0-9_]+(?=\s*\[)""").findAll(textAt("include/battle_anim_scripts.h")).map { it.value }.distinct().toList()
        if (anims.isEmpty()) {
            anims = Regex("""(?m)^(gBattleAnimMove_[A-Za-z0-9_]+)::""").findAll(textAt("data/battle_anim_scripts.s")).map { it.groupValues[1] }.distinct().toList()
            if (anims.isEmpty()) warn += "Não consegui ler as animações (include/battle_anim_scripts.h)."
        }
        anims = anims.sorted()

        // efeitos adicionais conhecidos: os já usados nos golpes + os do battle.h
        val add = linkedSetOf<String>()
        Regex("""\.moveEffect\s*=\s*((?:MOVE_EFFECT|STAT_CHANGE_EFFECT)_[A-Z0-9_]+)""").findAll(text).forEach { add += it.groupValues[1] }
        Regex("""(?m)^[ \t]*(?:#define\s+)?(MOVE_EFFECT_[A-Z0-9_]+)\b""").findAll(textAt("include/constants/battle.h")).forEach { add += it.groupValues[1] }
        add += "STAT_CHANGE_EFFECT_PLUS"
        add += "STAT_CHANGE_EFFECT_MINUS"

        val types = typeConstants(textAt("include/constants/pokemon.h")).filter { it != "TYPE_NONE" }
        val targets = f.moves.mapNotNull { it.orig.fields["target"] }.filter { Regex("TARGET_[A-Z0-9_]+").matches(it) }.distinct().sorted()

        val widths = mutableMapOf<String, Int>()
        runCatching {
            val o = JSONObject(textAt("tools/poryscript/font_config.json"))
            val fonts = o.getJSONObject("fonts")
            val fo = fonts.optJSONObject(o.optString("defaultFontId")) ?: fonts.getJSONObject(fonts.keys().next())
            val w = fo.getJSONObject("widths")
            val ks = w.keys()
            while (ks.hasNext()) { val k = ks.next(); widths[k] = w.getInt(k) }
        }
        return Loaded(f, text, nameLen, effects, anims, add.sorted(), types, targets, widths, warn)
    }

    // ---------------------------------------------------------------- edição

    fun current(id: String): MoveEdit? = edits[id] ?: file?.byId?.get(id)?.orig

    fun open(id: String?) { openId = id; message = "" }

    /** Troca o valor de um golpe; se voltar a ser igual ao original, deixa de contar como alterado. */
    fun update(id: String, e: MoveEdit) {
        val o = file?.byId?.get(id)?.orig ?: return
        edits = if (e == o) edits - id else edits + (id to e)
    }

    fun revert(id: String) { edits = edits - id }

    fun discardAll() { edits = emptyMap() }

    private fun rules() = SaveRules(
        nameLen,
        effects.toSet().ifEmpty { file!!.moves.mapNotNull { it.orig.effect }.toSet() },
        anims.toSet().ifEmpty { file!!.moves.mapNotNull { it.orig.anim }.toSet() },
    )

    /** Problema de um golpe já editado (para mostrar no editor), ou null. */
    fun problem(id: String): String? {
        val f = file ?: return null
        val e = edits[id] ?: return null
        return editProblem(f.byId.getValue(id).orig, e, rules())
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
                    val id = find(MOVES_PATH) ?: error("Não achei $MOVES_PATH.")
                    val old = read(id)
                    val raw = strict(old)
                    if (raw.replace("\r\n", "\n") != loadedText) error("O moves_info.h mudou depois que foi aberto. Recarregue antes de salvar.")
                    // monta tudo antes de gravar: se algo não servir, nada é gravado
                    val newText = applyEdits(raw, f, snapshot, rules())
                    backupOnce(MOVES_PATH, old)
                    write(id, newText.toByteArray())
                    "Salvo: ${snapshot.size} move(s)."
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

    // ---------------------------------------------------------------- criar / apagar

    private fun busyWork(done: suspend () -> String) {
        busy = true
        viewModelScope.launch {
            try { message = done() } catch (e: Exception) { message = (e.message ?: e.javaClass.simpleName) + " Nada foi gravado." }
            busy = false
        }
    }

    /** Cria [id] como cópia de [base] (nome novo). Abre o golpe criado. */
    fun createMove(base: String, id: String, name: String) {
        if (busy) return
        if (edits.isNotEmpty()) { message = "Salve ou descarte as alterações antes de criar um move."; return }
        busyWork {
            withContext(Dispatchers.IO) {
                val infoId = find(MOVES_PATH) ?: error("Não achei $MOVES_PATH.")
                val constId = find(CONST_PATH) ?: error("Não achei $CONST_PATH.")
                val oldInfo = read(infoId)
                val oldConst = read(constId)
                val rawInfo = strict(oldInfo)
                if (rawInfo.replace("\r\n", "\n") != loadedText) error("O moves_info.h mudou depois que foi aberto. Recarregue antes.")
                val (c2, i2) = createMoveTexts(strict(oldConst), rawInfo, base, id, name, nameLen)
                backupOnce(MOVES_PATH, oldInfo)
                backupOnce(CONST_PATH, oldConst)
                write(infoId, i2.toByteArray())
                try { write(constId, c2.toByteArray()) } catch (e: Exception) { write(infoId, oldInfo); throw e }
            }
            doLoad(id)
            "Criado $id (cópia de $base). Rode make para compilar."
        }
    }

    /** Apaga um golpe criado pelo editor, se nada mais o usa. */
    fun deleteMove(id: String) {
        if (busy) return
        if (edits.isNotEmpty()) { message = "Salve ou descarte as alterações antes de apagar um move."; return }
        busyWork {
            withContext(Dispatchers.IO) {
                val infoId = find(MOVES_PATH) ?: error("Não achei $MOVES_PATH.")
                val constId = find(CONST_PATH) ?: error("Não achei $CONST_PATH.")
                val oldInfo = read(infoId)
                val oldConst = read(constId)
                val rawInfo = strict(oldInfo)
                if (rawInfo.replace("\r\n", "\n") != loadedText) error("O moves_info.h mudou depois que foi aberto. Recarregue antes.")
                val (c2, i2) = deleteMoveTexts(strict(oldConst), rawInfo, id)
                findUse(id)?.let { error("$id ainda é usado em $it.") }
                backupOnce(MOVES_PATH, oldInfo)
                backupOnce(CONST_PATH, oldConst)
                write(infoId, i2.toByteArray())
                try { write(constId, c2.toByteArray()) } catch (e: Exception) { write(infoId, oldInfo); throw e }
            }
            doLoad(null)
            "$id apagado."
        }
    }

    /** Primeiro arquivo (em src/data e data/scripts) que menciona [id]; null se ninguém usa. */
    private fun findUse(id: String): String? {
        val re = Regex("\\b$id\\b")
        fun walk(dirId: String, path: String): String? {
            for ((name, v) in children(dirId)) {
                val p = "$path/$name"
                if (v.second) { walk(v.first, p)?.let { return it }; continue }
                if (p == MOVES_PATH) continue
                if (listOf(".h", ".c", ".inc", ".party", ".json", ".pory", ".s", ".txt").none { name.endsWith(it) }) continue
                val b = read(v.first)
                if (b.size < 8_000_000 && re.containsMatchIn(String(b))) return p
            }
            return null
        }
        for (root in listOf("src/data", "data/scripts")) {
            val d = find(root) ?: continue
            walk(d, root)?.let { return it }
        }
        return null
    }
}

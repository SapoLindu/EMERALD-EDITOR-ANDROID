package com.sapolindu.emeraldeditor.items

import com.sapolindu.emeraldeditor.moves.balanced
import com.sapolindu.emeraldeditor.moves.braceBlock

/*
 * Leitura e gravação do src/data/items.h. Porta do itemspage.cpp do Emerald Editor do PC.
 * Sem dependência do Android (dá para testar na JVM).
 * Regra de ouro (igual ao PC): campo em formato que o app não entende fica somente leitura, e só se grava o que mudou.
 */

class ItemException(msg: String) : Exception(msg)

/**
 * O que o app consegue editar num item. Texto `null` = formato não suportado (somente leitura).
 * [fields]: campo -> valor ("" = o campo não existe no bloco). Só entram os campos editáveis neste item.
 */
data class ItemEdit(
    val name: String?,
    val desc: String?,
    /** .pluralName; null se o item não tem ou o formato não é suportado. */
    val plural: String?,
    val fields: Map<String, String>,
)

class Item(
    val id: String,
    val orig: ItemEdit,
    /** descrição que não é COMPOUND_STRING (símbolo compartilhado), só para mostrar. */
    val descSym: String,
    val iconSym: String,
    val paletteSym: String,
    /** bloco repetido no arquivo (ex.: dentro de #if/#else): nada é editável. */
    val locked: Boolean,
)

class ItemFile(val items: List<Item>) {
    val byId: Map<String, Item> = items.associateBy { it.id }
}

/** Campos de uma linha só (".campo = valor,") que o app edita. */
val ITEM_FIELDS = listOf(
    "price", "pocket", "type", "sortType", "fieldUseFunc", "battleUsage",
    "holdEffect", "holdEffectParam", "importance", "flingPower", "notConsumed",
)
/** Esses dois não podem ser removidos do bloco. */
val ITEM_REQUIRED = setOf("pocket", "type")

private val ML = RegexOption.MULTILINE
private val HEADER_RE = Regex("""^[ \t]*\[(ITEM_[A-Za-z0-9_]+)\][ \t]*=""", ML)
private val NAME_RE = Regex("""\.name\s*=\s*(?:ITEM_NAME|_)\(\s*"((?:[^"\\]|\\.)*)"\s*\)""")
private val PLURAL_RE = Regex("""\.pluralName\s*=\s*(?:ITEM_PLURAL_NAME|ITEM_NAME|_)\(\s*"((?:[^"\\]|\\.)*)"\s*\)""")
private val DESC_RE = Regex("""\.description\s*=\s*COMPOUND_STRING\(((?:\s*"(?:[^"\\]|\\.)*")+)\s*\)""")
private val DESC_SYM_RE = Regex("""\.description\s*=\s*([A-Za-z_]\w*)\s*,""")
private val ONE_LITERAL = Regex(""""((?:[^"\\]|\\.)*)"""")
private val ICON_RE = Regex("""\.iconPic\s*=\s*(\w+)""")
private val PAL_RE = Regex("""\.iconPalette\s*=\s*(\w+)""")

// ------------------------------------------------------------------ utilidades

private fun indentOf(s: String) = s.takeWhile { it == ' ' || it == '\t' }

/** Profundidade de #if no bloco [b] até a posição [pos]. */
private fun ppDepth(b: String, pos: Int): Int {
    var d = 0
    var i = 0
    while (i < pos) {
        var nl = b.indexOf('\n', i)
        if (nl < 0 || nl > pos) nl = pos
        val ln = b.substring(i, nl).trim()
        if (ln.startsWith("#")) {
            val w = ln.substring(1).trim()
            if (w.startsWith("if")) d++ else if (w.startsWith("endif")) d--
        }
        i = nl + 1
    }
    return d
}

private fun decodeDesc(lits: String): String? {
    val raw = ONE_LITERAL.findAll(lits).joinToString("") { it.groupValues[1] }
    val t = raw.replace("\\n", "\n")
    return if ('\\' in t) null else t
}

private fun findBlock(text: String, id: String): Pair<Int, Int> {
    val h = Regex("^[ \\t]*\\[" + Regex.escape(id) + "\\][ \\t]*=", ML).find(text)
    return (h?.let { braceBlock(text, it.range.last + 1) }) ?: throw ItemException("$id: bloco não encontrado")
}

// ------------------------------------------------------------------ campos simples (.price, .pocket...)

private class XL(
    var count: Int = 0, var line: Int = -1, var inIf: Boolean = false, var simple: Boolean = true,
    var v: String = "", var comment: String = "",
)

private val KV_RE = Regex("""^\s*\.(\w+)\s*=\s*(.*)$""")

/** Varre as linhas do bloco: só campos do nível principal; conta repetições e marca os dentro de #if. Devolve também a linha de ancoragem para campos novos (antes de .description; senão .name; senão o fecha-chaves). */
private fun scanFields(lines: List<String>): Pair<Map<String, XL>, Int> {
    val out = linkedMapOf<String, XL>()
    var depth = 0
    var pp = 0
    var nameLine = -1
    var descLine = -1
    var closeLine = -1
    for (i in lines.indices) {
        val ln = lines[i].trimEnd('\r')
        val t = ln.trim()
        if (t.startsWith("#")) {
            if (t.startsWith("#if")) pp++ else if (t.startsWith("#endif") && pp > 0) pp--
            continue
        }
        if (depth == 1) {
            if (t.startsWith("}")) closeLine = i
            val m = KV_RE.find(ln)
            if (m != null) {
                val key = m.groupValues[1]
                var rest = m.groupValues[2]
                var comment = ""
                val c = rest.indexOf("//")
                if (c >= 0) { comment = rest.substring(c).trim(); rest = rest.substring(0, c) }
                rest = rest.trim()
                var simple = rest.endsWith(",")
                if (simple) rest = rest.dropLast(1)
                rest = rest.trim()
                if ('{' in rest) simple = false
                val x = out.getOrPut(key) { XL() }
                if (x.count == 0) { x.line = i; x.v = rest; x.comment = comment }
                x.count++
                x.inIf = x.inIf || pp > 0
                x.simple = x.simple && simple
                if (key == "name" && pp == 0 && nameLine < 0) nameLine = i
                if (key == "description" && pp == 0 && descLine < 0) descLine = i
            }
        }
        var inStr = false
        var k = 0
        while (k < ln.length) {
            val ch = ln[k]
            if (inStr) {
                if (ch == '\\') k++ else if (ch == '"') inStr = false
            } else if (ch == '"') inStr = true
            else if (ch == '/' && k + 1 < ln.length && ln[k + 1] == '/') break
            else if (ch == '{') depth++
            else if (ch == '}') depth--
            k++
        }
    }
    return out to (if (descLine >= 0) descLine else if (nameLine >= 0) nameLine else closeLine)
}

private fun parseFields(blk: String): Map<String, String> {
    val s = scanFields(blk.split('\n')).first
    val r = linkedMapOf<String, String>()
    for (k in ITEM_FIELDS) {
        val x = s[k]
        if (x == null) { r[k] = ""; continue }
        if (!(x.count == 1 && !x.inIf && x.simple)) continue
        // preço só se for número (expressões como "(I_X >= GEN_8) ? 80 : 20" ficam somente leitura)
        if (k == "price" && !Regex("""\d{1,7}""").matches(x.v)) continue
        if (k == "notConsumed" && x.v !in setOf("TRUE", "FALSE", "1", "0")) continue
        r[k] = x.v
    }
    return r
}

private val SYM_RE = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
private val SAFE_VALUE = Regex("""^[A-Za-z0-9_ ?:<>=!&|()+*/.\-]+$""")

/** Mensagem de erro de um valor de campo, ou null se pode gravar. */
fun fieldProblem(k: String, v: String): String? {
    if (v.isEmpty()) return if (k in ITEM_REQUIRED) "$k não pode ficar vazio" else null
    return when (k) {
        "price" -> if (!Regex("""\d{1,7}""").matches(v)) "preço precisa ser um número de até 7 dígitos" else null
        "flingPower" -> if (!Regex("""\d{1,3}""").matches(v) || v.toInt() > 255) "poder de arremesso vai de 0 a 255" else null
        "importance" -> when {
            Regex("""\d+""").matches(v) -> if (v.toInt() > 3) "importância vai de 0 a 3 (ou um símbolo)" else null
            SYM_RE.matches(v) -> null
            else -> "importância inválida"
        }
        "notConsumed" -> if (v != "TRUE" && v != "FALSE") "notConsumed é TRUE ou FALSE" else null
        "holdEffectParam" -> when {
            !SAFE_VALUE.matches(v) || "//" in v || "/*" in v -> "parâmetro com vírgula, ponto e vírgula, aspas, chaves ou comentário"
            !balanced(v) -> "parâmetro com parênteses desbalanceados"
            else -> null
        }
        else -> if (!SYM_RE.matches(v)) "$k precisa ser um símbolo (letras, números e _)" else null
    }
}

private fun applyFields(text: String, id: String, chg: Map<String, String>): String {
    val (bs, be) = findBlock(text, id)
    val lines = text.substring(bs, be).split('\n').toMutableList()
    val (s, anchor) = scanFields(lines)
    val add = mutableListOf<String>()
    val drop = mutableSetOf<Int>()
    val ind = if (anchor >= 0) indentOf(lines[anchor]) else "        "
    for ((k, v) in chg) {
        val x = s[k] ?: XL()
        if (x.count > 1 || (x.count == 1 && (x.inIf || !x.simple))) throw ItemException("$id: .$k em formato não suportado")
        if (v.isEmpty()) {
            if (x.count == 1) drop += x.line
            continue
        }
        if (x.count == 0) add += "$ind.$k = $v,"
        else lines[x.line] = indentOf(lines[x.line]) + ".$k = $v," + (if (x.comment.isNotEmpty()) " ${x.comment}" else "")
    }
    if (add.isNotEmpty() && anchor < 0) throw ItemException("$id: não achei onde inserir os campos novos")
    val r = mutableListOf<String>()
    for (i in lines.indices) {
        if (i == anchor) r += add
        if (i in drop) continue
        r += lines[i]
    }
    return text.substring(0, bs) + r.joinToString("\n") + text.substring(be)
}

// ------------------------------------------------------------------ leitura

fun parseItems(text: String): ItemFile {
    val list = mutableListOf<Item>()
    val index = HashMap<String, Int>()
    val start = text.indexOf("gItemsInfo[").let { if (it < 0) 0 else it }
    for (h in HEADER_RE.findAll(text, start)) {
        val id = h.groupValues[1]
        val (bs, be) = braceBlock(text, h.range.last + 1) ?: continue
        val blk = text.substring(bs, be)
        val icon = ICON_RE.find(blk)?.groupValues?.get(1).orEmpty()
        val pal = PAL_RE.find(blk)?.groupValues?.get(1).orEmpty()

        val prev = index[id]
        if (prev != null) {
            val p = list[prev]
            list[prev] = Item(id, ItemEdit(null, null, null, emptyMap()), p.descSym, p.iconSym, p.paletteSym, locked = true)
            continue
        }

        fun count(re: String) = Regex(re).findAll(blk).count()
        fun only(re: Regex, anyPat: String): MatchResult? {
            if (count(anyPat) != 1) return null
            val m = re.findAll(blk).toList().singleOrNull() ?: return null
            return if (ppDepth(blk, m.range.first) == 0) m else null
        }
        val name = only(NAME_RE, """\.name\s*=""")?.groupValues?.get(1)?.takeIf { '\\' !in it }
        val plural = only(PLURAL_RE, """\.pluralName\s*=""")?.groupValues?.get(1)?.takeIf { '\\' !in it }
        val desc = only(DESC_RE, """\.description\s*=""")?.let { decodeDesc(it.groupValues[1]) }
        val descSym = if (desc == null) DESC_SYM_RE.find(blk)?.groupValues?.get(1).orEmpty() else ""

        index[id] = list.size
        list += Item(id, ItemEdit(name, desc, plural, parseFields(blk)), descSym, icon, pal, locked = false)
    }
    if (list.isEmpty()) throw ItemException("Nenhum item encontrado em items.h")
    return ItemFile(list)
}

/** ITEM_X = número, do include/constants/items.h (só os que têm número escrito). */
fun itemNumbers(constH: String): Map<String, Int> {
    val m = linkedMapOf<String, Int>()
    for (x in Regex("""(?m)^\s*(ITEM_[A-Za-z0-9_]+)\s*=\s*(\d+)\s*,""").findAll(constH)) m.putIfAbsent(x.groupValues[1], x.groupValues[2].toInt())
    return m
}

/** Lista de símbolos de um enum: linhas "PREFIXO_X," ou "PREFIXO_X = n,". */
fun symbolList(t: String, prefix: String, skip: Set<String> = emptySet()): List<String> =
    Regex("""(?m)^\s*(${Regex.escape(prefix)}[A-Za-z0-9_]+)\s*(?:=[^,\n]*)?,""").findAll(t)
        .map { it.groupValues[1] }.filter { it !in skip }.distinct().toList()

/** Nomes de funções "PREFIXO_x(" num .h. */
fun functionList(t: String, prefix: String): List<String> =
    Regex("""\b(${Regex.escape(prefix)}[A-Za-z0-9_]+)\s*\(""").findAll(t).map { it.groupValues[1] }.distinct().toList()

// ------------------------------------------------------------------ gravação

class ItemRules(val nameLen: Int)

private val BAD_TEXT = Regex("[\"\\\\\\u0000-\\u0008\\u000b-\\u001f]")

/** Mensagem de erro de um item editado, ou null se pode gravar. */
fun itemProblem(o: ItemEdit, e: ItemEdit, rules: ItemRules): String? {
    if (e.name != o.name) {
        val n = e.name ?: ""
        if (o.name == null) return "nome não editável"
        if (n.isBlank()) return "nome vazio"
        if (n.length > rules.nameLen) return "nome com mais de ${rules.nameLen} caracteres"
        if (BAD_TEXT.containsMatchIn(n) || '\n' in n) return "nome com aspas, barra ou caractere inválido"
    }
    if (e.plural != o.plural) {
        val n = e.plural ?: ""
        if (o.plural == null) return "plural não editável"
        if (n.isBlank()) return "o nome no plural não pode ficar vazio"
        if (n.length > rules.nameLen + 2) return "plural com mais de ${rules.nameLen + 2} caracteres"
        if (BAD_TEXT.containsMatchIn(n) || '\n' in n) return "plural com aspas, barra ou caractere inválido"
    }
    if (e.desc != o.desc) {
        if (o.desc == null) return "descrição não editável"
        if (Regex("[\"\\\\]").containsMatchIn(e.desc ?: "")) return "descrição com aspas ou barra invertida"
    }
    for ((k, v) in e.fields) {
        if (o.fields[k] == v) continue
        if (!o.fields.containsKey(k)) return "campo .$k não editável neste item"
        fieldProblem(k, v)?.let { return it }
    }
    return null
}

private class Rep(val s: Int, val l: Int, val v: String)

private fun applyBlock(text: String, id: String, o: ItemEdit, e: ItemEdit): String {
    val (bs, be) = findBlock(text, id)
    var blk = text.substring(bs, be)
    val reps = mutableListOf<Rep>()
    fun one(re: Regex, novo: String?, tipo: String) {
        if (novo == null) return
        val ms = re.findAll(blk).toList()
        if (ms.size != 1) throw ItemException("$id: campo $tipo não é único/esperado")
        val g = ms[0].groups[1]!!
        reps += Rep(g.range.first, g.value.length, novo)
    }
    val d = if (e.desc != o.desc) {
        val dl = Regex("""(?m)^([ \t]*)\.description\b""").find(blk)
        val ind = (dl?.groupValues?.get(1) ?: "        ") + "    "
        e.desc!!.split('\n').let { ln ->
            ln.indices.joinToString("") { i -> "\n" + ind + "\"" + ln[i] + (if (i + 1 < ln.size) "\\n" else "") + "\"" }
        }
    } else null
    one(NAME_RE, if (e.name != o.name) e.name else null, "name")
    one(PLURAL_RE, if (e.plural != o.plural) e.plural else null, "pluralName")
    one(DESC_RE, d, "description")
    for (r in reps.sortedByDescending { it.s }) blk = blk.replaceRange(r.s, r.s + r.l, r.v)
    return text.substring(0, bs) + blk + text.substring(be)
}

/** Aplica todas as edições sobre o texto do arquivo. Lança ItemException e não grava nada se algo não servir. */
fun applyItemEdits(source: String, file: ItemFile, edits: Map<String, ItemEdit>, rules: ItemRules): String {
    for ((id, e) in edits) {
        val it = file.byId[id] ?: throw ItemException("$id: não existe")
        if (it.locked) throw ItemException("$id: bloco repetido no arquivo, não editável")
        itemProblem(it.orig, e, rules)?.let { p -> throw ItemException("$id: $p") }
    }
    val crlf = "\r\n" in source
    var text = source.replace("\r\n", "\n")
    for ((id, e) in edits) text = applyBlock(text, id, file.byId.getValue(id).orig, e)
    for ((id, e) in edits) {
        val o = file.byId.getValue(id).orig
        val chg = e.fields.filter { (k, v) -> o.fields.containsKey(k) && o.fields[k] != v }
        if (chg.isNotEmpty()) text = applyFields(text, id, chg)
    }
    return if (crlf) text.replace("\n", "\r\n") else text
}

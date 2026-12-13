package com.sapolindu.emeraldeditor.moves

/*
 * Leitura e gravação do src/data/moves_info.h. Porta do moveseditor.cpp do Emerald Editor do PC.
 * Sem dependência do Android (dá para testar na JVM). No Android/Java as chaves das regex precisam de escape.
 */

class MoveException(msg: String) : Exception(msg)

/** Uma linha de .additionalEffects: .moveEffect, .chance e o resto (ex.: ".self = TRUE"). */
data class AddFx(val effect: String = "", val chance: String = "", val other: String = "")

/** O que o app consegue editar num golpe. Campo `null` = formato não suportado (somente leitura). */
data class MoveEdit(
    val name: String?,
    val desc: String?,
    val anim: String?,
    val effect: String?,
    /** conteúdo de .argument = { ... }; "" se o golpe não tem; null = não suportado. */
    val arg: String?,
    /** linhas de .additionalEffects; vazio se não tem; null = não suportado. */
    val addfx: List<AddFx>?,
    /** campo -> valor (flags: "TRUE" ou ""). Só entram os campos editáveis neste golpe. */
    val fields: Map<String, String>,
)

class Move(val id: String, val orig: MoveEdit)

class MoveFile(val moves: List<Move>) {
    val byId: Map<String, Move> = moves.associateBy { it.id }
}

val FIELD_VALUES = listOf("type", "category", "target", "power", "accuracy", "pp", "priority", "criticalHitStage", "strikeCount")
val FIELD_OPTIONAL = listOf("criticalHitStage", "strikeCount")
val FIELD_FLAGS = listOf(
    "makesContact", "ignoresProtect", "ignoresSubstitute", "magicCoatAffected", "snatchAffected",
    "healingMove", "soundMove", "punchingMove", "bitingMove", "pulseMove", "slicingMove", "windMove", "ballisticMove", "danceMove",
    "mirrorMoveBanned", "metronomeBanned", "copycatBanned", "assistBanned", "instructBanned", "sleepTalkBanned",
)

private val ML = RegexOption.MULTILINE
private val NAME_RE = Regex("""\.name\s*=\s*COMPOUND_STRING\(\s*"((?:[^"\\]|\\.)*)"\s*\)""")
private val DESC_RE = Regex("""\.description\s*=\s*COMPOUND_STRING\(((?:\s*"(?:[^"\\]|\\.)*")+)\s*\)""")
private val ANIM_RE = Regex("""\.battleAnimScript\s*=\s*([A-Za-z_][A-Za-z0-9_]*)""")
private val EFF_RE = Regex("""\.effect\s*=\s*(EFFECT_[A-Z0-9_]+)""")
private val ARG_RE = Regex("""\.argument\s*=\s*\{\s*([^{}]*?)\s*\}""")
private val ADD_RE = Regex("""\.additionalEffects\s*=\s*ADDITIONAL_EFFECTS\((\{[\s\S]*?\})\),""")
private val ARG_LINE_RE = Regex("""^[ \t]*\.argument\s*=\s*\{[^{}]*\},?[ \t]*\n?""", ML)
private val ADD_LINE_RE = Regex("""^[ \t]*\.additionalEffects\s*=\s*ADDITIONAL_EFFECTS\(\{[\s\S]*?\}\),?[ \t]*\n?""", ML)
private val HEADER_RE = Regex("""^[ \t]*\[(MOVE_[A-Za-z0-9_]+)\][ \t]*=""", ML)
private val COMMENT_RE = Regex("""//[^\n]*|/\*[\s\S]*?\*/""")
private val ONE_LITERAL = Regex(""""((?:[^"\\]|\\.)*)"""")

// ------------------------------------------------------------------ utilidades de texto

/** '{' ... '}' do bloco a partir de [from], ignorando strings e comentários. Devolve (início, fim exclusivo). */
internal fun braceBlock(t: String, from: Int): Pair<Int, Int>? {
    var i = t.indexOf('{', from)
    if (i < 0) return null
    val bs = i
    var depth = 0
    val n = t.length
    while (i < n) {
        val c = t[i]
        if (c == '"') {
            i++
            while (i < n && t[i] != '"') { if (t[i] == '\\') i++; i++ }
        } else if (c == '/' && i + 1 < n && t[i + 1] == '/') {
            while (i < n && t[i] != '\n') i++
        } else if (c == '/' && i + 1 < n && t[i + 1] == '*') {
            i += 2
            while (i + 1 < n && !(t[i] == '*' && t[i + 1] == '/')) i++
            i++
        } else if (c == '{') {
            depth++
        } else if (c == '}') {
            depth--
            if (depth == 0) return bs to (i + 1)
        }
        i++
    }
    return null
}

/** Decodifica "a\n" "b" -> "a\nb" (quebra real). null se houver outro escape. */
private fun decodeDesc(lits: String): String? {
    val raw = ONE_LITERAL.findAll(lits).joinToString("") { it.groupValues[1] }
    val t = raw.replace("\\n", "\n")
    return if ('\\' in t) null else t
}

internal fun splitTop(s: String, sep: Char): List<String> {
    val out = mutableListOf<String>()
    var d = 0
    var st = 0
    for (i in s.indices) {
        val ch = s[i]
        if (ch == '{' || ch == '(') d++
        else if (ch == '}' || ch == ')') d--
        else if (ch == sep && d == 0) { out += s.substring(st, i); st = i + 1 }
    }
    out += s.substring(st)
    return out
}

/** Chaves e parênteses balanceados, sem ; nem aspas. */
fun balanced(s: String): Boolean {
    var b = 0
    var p = 0
    for (ch in s) {
        when (ch) {
            '{' -> b++
            '}' -> if (--b < 0) return false
            '(' -> p++
            ')' -> if (--p < 0) return false
            ';', '"' -> return false
        }
    }
    return b == 0 && p == 0
}

// ------------------------------------------------------------------ .additionalEffects

/** Comentários saem das linhas lidas (o texto original só é reescrito se você mexer nos efeitos). */
fun parseAddFx(block: String): List<AddFx> = splitTop(block.replace(COMMENT_RE, ""), ',').mapNotNull { raw ->
    var piece = raw.trim()
    if (piece.isEmpty()) return@mapNotNull null
    if (piece.startsWith("{")) piece = piece.substring(1)
    if (piece.endsWith("}")) piece = piece.dropLast(1)
    var eff = ""
    var chance = ""
    val others = mutableListOf<String>()
    for (f0 in splitTop(piece, ',')) {
        val f = f0.trim()
        if (f.isEmpty()) continue
        val k = f.indexOf('=')
        val key = if (k > 0) f.substring(0, k).trim() else ""
        val v = if (k > 0) f.substring(k + 1).trim() else ""
        when (key) {
            ".moveEffect" -> eff = v
            ".chance" -> chance = v
            else -> others += f
        }
    }
    AddFx(eff, chance, others.joinToString(", "))
}

private fun serializeAddFx(rows: List<AddFx>): String = rows.joinToString(", ") { r ->
    buildString {
        append("{\n")
        if (r.effect.isNotEmpty()) append("            .moveEffect = ${r.effect},\n")
        if (r.chance.isNotEmpty()) append("            .chance = ${r.chance},\n")
        for (f in splitTop(r.other, ',')) if (f.isNotBlank()) append("            ${f.trim()},\n")
        append("        }")
    }
}

/** Mensagem de erro, ou null se as linhas podem ser gravadas. */
fun addFxProblem(rows: List<AddFx>): String? {
    for (r in rows) {
        if (r.effect.isBlank() && r.other.isBlank()) return "toda linha precisa de um Efeito (ou de outro campo)"
        val txt = "${r.effect} ${r.chance} ${r.other}"
        if (!balanced(txt)) return "chaves/parênteses desbalanceados, ou ; ou aspas"
        if (r.effect.isNotBlank() && !Regex("[A-Za-z0-9_]+").matches(r.effect.trim())) return "efeito '${r.effect}' inválido"
        if (r.chance.contains(',')) return "chance com vírgula"
    }
    return null
}

// ------------------------------------------------------------------ campos simples (.power, .type, flags...)

private class XL(var count: Int = 0, var line: Int = -1, var inIf: Boolean = false, var simple: Boolean = true, var v: String = "")

private val KV_RE = Regex("""^\s*\.(\w+)\s*=\s*(.*)$""")
private val BEFORE = setOf("contestEffect", "contestCategory", "contestComboStarterId", "contestComboMoves", "additionalEffects", "argument", "battleAnimScript")

/** Varre as linhas do bloco: só campos do nível principal; conta repetições e marca os dentro de #if. */
private fun scanFields(lines: List<String>): Pair<Map<String, XL>, Int> {
    val out = linkedMapOf<String, XL>()
    var depth = 0
    var pp = 0
    var firstBefore = -1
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
                val c = rest.indexOf("//")
                if (c >= 0) rest = rest.substring(0, c)
                rest = rest.trim()
                var simple = rest.endsWith(",")
                if (simple) rest = rest.dropLast(1)
                rest = rest.trim()
                if ('{' in rest) simple = false
                val x = out.getOrPut(key) { XL() }
                if (x.count == 0) { x.line = i; x.v = rest }
                x.count++
                x.inIf = x.inIf || pp > 0
                x.simple = x.simple && simple
                if (pp == 0 && firstBefore < 0 && key in BEFORE) firstBefore = i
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
    return out to (if (firstBefore >= 0) firstBefore else closeLine)
}

private fun parseFields(blk: String): Map<String, String> {
    val s = scanFields(blk.split('\n')).first
    val r = linkedMapOf<String, String>()
    for (k in FIELD_VALUES) {
        val x = s[k]
        if (x == null) { if (k in FIELD_OPTIONAL) r[k] = ""; continue }
        if (x.count == 1 && !x.inIf && x.simple) r[k] = x.v
    }
    for (k in FIELD_FLAGS) {
        val x = s[k]
        if (x == null) { r[k] = ""; continue }
        if (x.count == 1 && !x.inIf && x.simple && (x.v == "TRUE" || x.v == "FALSE")) r[k] = if (x.v == "TRUE") "TRUE" else ""
    }
    return r
}

private val SAFE_VALUE = Regex("""^[A-Za-z0-9_ ?:<>=!&|()+*/.\-]+$""")

private fun indentOf(s: String) = s.takeWhile { it == ' ' || it == '\t' }

private fun applyFields(text: String, id: String, chg: Map<String, String>): String {
    val (bs, be) = findBlock(text, id)
    val lines = text.substring(bs, be).split('\n').toMutableList()
    val (s, anchor) = scanFields(lines)
    val add = mutableListOf<String>()
    val drop = mutableSetOf<Int>()
    for ((k, v) in chg) {
        val flag = k in FIELD_FLAGS
        if (!flag && k !in FIELD_VALUES) throw MoveException("$id: campo .$k desconhecido")
        val x = s[k] ?: XL()
        if (x.count > 1 || (x.count == 1 && (x.inIf || !x.simple))) throw MoveException("$id: .$k em formato não suportado")
        if (flag) {
            if (v == "TRUE") {
                if (x.count == 0) add += "        .$k = TRUE," else lines[x.line] = indentOf(lines[x.line]) + ".$k = TRUE,"
            } else if (x.count == 1) drop += x.line
            continue
        }
        if (v.isEmpty()) {
            if (k !in FIELD_OPTIONAL) throw MoveException("$id: .$k não pode ficar vazio")
            if (x.count == 1) drop += x.line
            continue
        }
        if (!SAFE_VALUE.matches(v)) throw MoveException("$id: valor inválido em .$k (sem vírgula, ponto e vírgula, aspas ou chaves)")
        if (x.count == 0) add += "        .$k = $v," else lines[x.line] = indentOf(lines[x.line]) + ".$k = $v,"
    }
    if (add.isNotEmpty() && anchor < 0) throw MoveException("$id: não achei onde inserir os campos novos")
    val r = mutableListOf<String>()
    for (i in lines.indices) {
        if (i == anchor) r += add
        if (i in drop) continue
        r += lines[i]
    }
    return text.substring(0, bs) + r.joinToString("\n") + text.substring(be)
}

private fun findBlock(text: String, id: String): Pair<Int, Int> {
    val h = Regex("^[ \\t]*\\[" + Regex.escape(id) + "\\][ \\t]*=", ML).find(text)
    return (h?.let { braceBlock(text, it.range.last + 1) }) ?: throw MoveException("$id: bloco não encontrado")
}

// ------------------------------------------------------------------ leitura

/** Apaga (com espaços, mantendo as posições) o miolo de .additionalEffects. */
private fun maskAddFx(blk: String): String = ADD_LINE_RE.replace(blk) { m -> m.value.replace(Regex("[^\\n]"), " ") }

fun parseMoves(text: String): MoveFile {
    val list = mutableListOf<Move>()
    val seen = HashSet<String>()
    for (h in HEADER_RE.findAll(text)) {
        val id = h.groupValues[1]
        if (!seen.add(id)) continue
        val (bs, be) = braceBlock(text, h.range.last + 1) ?: continue
        val blk = text.substring(bs, be)
        fun only(re: Regex, src: String = blk) = re.findAll(src).take(2).toList().singleOrNull()?.groupValues?.get(1)
        val name = only(NAME_RE)?.takeIf { '\\' !in it }
        val desc = only(DESC_RE)?.let { decodeDesc(it) }
        val anim = only(ANIM_RE)
        val eff = only(EFF_RE)
        // .argument só no nível do golpe: o que está dentro de additionalEffects não conta
        val top = maskAddFx(blk)
        val arg = only(ARG_RE, top) ?: if (".argument" in top) null else ""
        // com #if dentro, reescrever as linhas quebraria a condição: somente leitura
        val add = only(ADD_RE)?.let { b -> if (Regex("""(?m)^\s*#""").containsMatchIn(b)) null else parseAddFx(b) }
            ?: if (".additionalEffects" in blk) null else emptyList()
        list += Move(id, MoveEdit(name, desc, anim, eff, arg, add, parseFields(blk)))
    }
    if (list.isEmpty()) throw MoveException("Nenhum move encontrado em moves_info.h")
    return MoveFile(list)
}

// ------------------------------------------------------------------ gravação

class SaveRules(val nameLen: Int, val effects: Set<String>, val anims: Set<String>)

/** Mensagem de erro de um golpe editado, ou null se pode gravar. */
fun editProblem(o: MoveEdit, e: MoveEdit, rules: SaveRules): String? {
    val bad = Regex("[\"\\\\\\u0000-\\u0008\\u000b-\\u001f]")
    if (e.name != o.name) {
        val n = e.name ?: ""
        if (o.name == null) return "nome não editável"
        if (n.isBlank()) return "nome vazio"
        if (n.length > rules.nameLen) return "nome com mais de ${rules.nameLen} caracteres"
        if (bad.containsMatchIn(n) || '\n' in n) return "nome com aspas, barra ou caractere inválido"
    }
    if (e.desc != o.desc) {
        if (o.desc == null) return "descrição não editável"
        if (Regex("[\"\\\\]").containsMatchIn(e.desc ?: "")) return "descrição com aspas ou barra invertida"
    }
    if (e.effect != o.effect && (o.effect == null || e.effect !in rules.effects)) return "efeito '${e.effect}' não existe em battle_move_effects.h"
    if (e.arg != o.arg) {
        if (o.arg == null || (!e.arg.isNullOrEmpty() && !balanced(e.arg))) return "argumento com chaves/parênteses desbalanceados (ou este move não permite editar o argumento)"
    }
    if (e.addfx != o.addfx) {
        if (o.addfx == null) return "efeitos adicionais não editáveis neste move"
        addFxProblem(e.addfx ?: emptyList())?.let { return "efeitos adicionais: $it" }
    }
    if (e.anim != o.anim && (o.anim == null || e.anim !in rules.anims)) return "animação '${e.anim}' não existe"
    return null
}

private class Rep(val s: Int, val l: Int, val v: String)

private fun applyBlock(text: String, id: String, o: MoveEdit, e: MoveEdit): String {
    val (bs, be) = findBlock(text, id)
    var blk = text.substring(bs, be)
    val reps = mutableListOf<Rep>()
    fun one(re: Regex, novo: String?, tipo: String) {
        if (novo == null) return
        val ms = re.findAll(blk).toList()
        if (ms.size != 1) throw MoveException("$id: campo $tipo não é único/esperado")
        val g = ms[0].groups[1]!!
        reps += Rep(g.range.first, g.value.length, novo)
    }
    val d = if (e.desc != o.desc) e.desc!!.split('\n').let { ln ->
        ln.indices.joinToString("") { i -> "\n            \"" + ln[i] + (if (i + 1 < ln.size) "\\n" else "") + "\"" }
    } else null
    one(NAME_RE, if (e.name != o.name) e.name else null, "name")
    one(DESC_RE, d, "description")
    one(ANIM_RE, if (e.anim != o.anim) e.anim else null, "battleAnimScript")
    one(EFF_RE, if (e.effect != o.effect) e.effect else null, "effect")
    for (r in reps.sortedByDescending { it.s }) blk = blk.replaceRange(r.s, r.s + r.l, r.v)

    val newArg = if (e.arg != o.arg) e.arg ?: "" else null
    val newAdd = if (e.addfx != o.addfx) e.addfx ?: emptyList() else null
    if (newArg != null || newAdd != null) {
        val t = blk.trim()
        val withBraces = t.startsWith("{") && t.endsWith("}")
        fun insert(line: String) {
            val cm = Regex("""^[ \t]*\.(contestEffect|contestCategory|contestComboStarterId|contestComboMoves|battleAnimScript)\b""", ML).find(blk)
            var pos: Int
            if (cm != null) {
                pos = cm.range.first
            } else {
                pos = if (withBraces) blk.lastIndexOf('}') else blk.length
                if (pos < 0) pos = blk.length
                while (pos > 0 && (blk[pos - 1] == ' ' || blk[pos - 1] == '\t')) pos--
                if (pos > 0 && blk[pos - 1] != '\n') { blk = blk.substring(0, pos) + "\n" + blk.substring(pos); pos++ }
            }
            blk = blk.substring(0, pos) + line + "\n" + blk.substring(pos)
        }
        fun swap(re: Regex, label: String, body: String?, topLevelOnly: Boolean) {
            // .argument dentro de .additionalEffects não é o do golpe: procura numa cópia com o miolo apagado
            val view = if (topLevelOnly) maskAddFx(blk) else blk
            val ms = re.findAll(view).toList()
            if (ms.size > 1) throw MoveException("$id: $label não é único")
            if (ms.isEmpty()) {
                if (body != null) {
                    if (".$label" in view) throw MoveException("$id: .$label em formato não suportado")
                    insert("        .$label = $body,")
                }
            } else {
                val m = ms[0]
                val nv = if (body == null) "" else indentOf(m.value) + ".$label = $body," + (if (m.value.endsWith("\n")) "\n" else "")
                blk = blk.replaceRange(m.range.first, m.range.last + 1, nv)
            }
        }
        if (newArg != null) swap(ARG_LINE_RE, "argument", if (newArg.isEmpty()) null else "{ $newArg }", true)
        if (newAdd != null) swap(ADD_LINE_RE, "additionalEffects", if (newAdd.isEmpty()) null else "ADDITIONAL_EFFECTS(" + serializeAddFx(newAdd) + ")", false)
    }
    return text.substring(0, bs) + blk + text.substring(be)
}

/** Aplica todas as edições sobre o texto do arquivo. Lança MoveException e não grava nada se algo não servir. */
fun applyEdits(source: String, file: MoveFile, edits: Map<String, MoveEdit>, rules: SaveRules): String {
    for ((id, e) in edits) {
        val o = file.byId[id]?.orig ?: throw MoveException("$id: não existe")
        editProblem(o, e, rules)?.let { throw MoveException("$id: $it") }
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

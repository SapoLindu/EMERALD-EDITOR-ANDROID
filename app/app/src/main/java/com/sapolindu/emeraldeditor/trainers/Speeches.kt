package com.sapolindu.emeraldeditor.trainers

/*
 * Falas dos trainers: o mesmo parse_script_file / phrases_for / save_phrase do editor desktop.
 * So funcoes de texto, sem Android; quem le e grava os arquivos e o TrainersViewModel.
 * Todo texto aqui ja vem com fim de linha "\n".
 */

/** Uma chamada trainerbattle_* e a posicao de cada argumento no texto. */
data class PhCall(val kind: String, val trainer: String, val start: Int, val args: List<IntRange>, val argText: List<String>)

/** Bloco de texto de um label: `text X { }` (pory) ou linhas .string (inc). [start, end) e o trecho regravado. */
data class PhDef(val pory: Boolean, val start: Int, val end: Int, val raw: String)

data class PhFile(val calls: List<PhCall>, val defs: Map<String, PhDef>)

enum class PhMode { INLINE, LABEL, UNKNOWN }

/** Uma fala de uma chamada. [key] identifica o que sera regravado (label repetido = mesma chave). */
data class PhField(
    val intro: Boolean, val mode: PhMode, val key: String, val text: String = "",
    val label: String = "", val labelFile: String = "", val shared: Int = 1,
)

data class PhCard(val file: String, val kind: String, val ordinal: Int, val start: Int, val fields: List<PhField>)

private val CALL = Regex("""\btrainerbattle_(\w+)""")
private val TRAINER = Regex("""TRAINER_\w+""")
private val PORY = Regex("""\btext\s*(?:\([^)]*\))?\s+(\w+)\s*\{""")
private val LABEL = Regex("""^(\w+)::?[ \t]*$""", RegexOption.MULTILINE)
private val LITERAL = Regex(""""([^"\\]*+(?:\\.[^"\\]*+)*+)"""")
private val WORD = Regex("""\w+""")

/** Posicao do } que fecha o bloco aberto antes de [from] (ignora o que esta entre aspas). */
private fun findClose(t: String, from: Int): Int {
    var depth = 1
    var k = from
    var quoted = false
    while (k < t.length) {
        val c = t[k]
        if (quoted) {
            if (c == '\\') k++ else if (c == '"') quoted = false
        } else if (c == '"') quoted = true
        else if (c == '{') depth++
        else if (c == '}' && --depth == 0) return k
        k++
    }
    return -1
}

/** Argumentos de uma chamada a partir de [from]: com parenteses (pory) ou ate o fim da linha (asm). */
private fun parseArgs(t: String, from: Int): List<IntRange>? {
    var j = from
    while (j < t.length && (t[j] == ' ' || t[j] == '\t')) j++
    val paren = j < t.length && t[j] == '('
    val base = if (paren) 1 else 0
    var depth = base
    var k = if (paren) j + 1 else j
    var start = k
    var quoted = false
    val args = mutableListOf<IntRange>()
    fun push(from: Int, to: Int) {
        var s = from
        var e = to
        while (s < e && t[s] in " \t\n") s++
        while (e > s && t[e - 1] in " \t\n") e--
        args += s until e
    }
    while (k < t.length) {
        val c = t[k]
        if (quoted) {
            if (c == '\\') k++ else if (c == '"') quoted = false
        } else if (c == '"') quoted = true
        else if (paren && c == '(') depth++
        else if (paren && c == ')') {
            if (--depth == 0) { push(start, k); return args }
        } else if (c == ',' && depth == base) {
            push(start, k)
            start = k + 1
        } else if (c == '\n' && !paren) {
            push(start, k)
            return args
        }
        k++
    }
    if (paren) return null
    push(start, minOf(k, t.length))
    return args
}

fun phParse(t: String): PhFile {
    val calls = mutableListOf<PhCall>()
    val defs = linkedMapOf<String, PhDef>()
    if ("trainerbattle_" in t) for (m in CALL.findAll(t)) {
        val args = parseArgs(t, m.range.last + 1) ?: continue
        val argText = args.map { t.substring(it.first, it.last + 1) }
        val first = argText.firstOrNull() ?: continue
        if (TRAINER.matches(first)) calls += PhCall(m.groupValues[1], first, m.range.first, args, argText)
    }
    if ("text" in t) for (m in PORY.findAll(t)) {
        val close = findClose(t, m.range.last + 1)
        val limit = if (close > 0) close else t.length
        var first = -1
        var end = -1
        val raw = StringBuilder()
        for (x in LITERAL.findAll(t, m.range.last + 1)) {
            if (x.range.last + 1 > limit) break
            if (first < 0) first = x.range.first
            end = x.range.last + 1
            raw.append(x.groupValues[1])
        }
        if (first >= 0) defs[m.groupValues[1]] = PhDef(true, first, end, raw.toString())
    }
    if (".string" in t) for (m in LABEL.findAll(t)) {
        var pos = m.range.last + 2 // pula o \n depois do label
        var first = -1
        var end = -1
        val raw = StringBuilder()
        while (pos < t.length) {
            val eol = t.indexOf('\n', pos).let { if (it < 0) t.length else it }
            val line = t.substring(pos, eol)
            if (!line.trim().startsWith(".string")) break
            val lit = LITERAL.find(line)?.groupValues?.get(1) ?: break
            if (first < 0) first = pos
            end = eol
            raw.append(lit)
            pos = eol + 1
            if (lit.endsWith('$')) break
        }
        if (first >= 0) defs[m.groupValues[1]] = PhDef(false, first, end, raw.toString().removeSuffix("$"))
    }
    return PhFile(calls, defs)
}

/** Quais argumentos sao (intro, derrota). As variantes no_intro nao tem intro. */
private fun textArgs(kind: String): Pair<Int, Int> = if ("no_intro" in kind) -1 to 1 else 1 to 2

/** Arquivos que valem: todo .pory, e o .inc so quando nao existe o .pory dele. */
fun phScriptFiles(paths: Collection<String>): List<String> {
    val all = paths.toHashSet()
    return paths.filter { it.endsWith(".pory") || (it.endsWith(".inc") && it.removeSuffix("inc") + "pory" !in all) }.sorted()
}

/** Monta os cartoes do trainer. [files] = caminho -> conteudo ja analisado, em ordem de caminho. */
fun phCards(files: Map<String, PhFile>, trainer: String): List<PhCard> {
    val defs = hashMapOf<String, Pair<String, PhDef>>()
    val refs = hashMapOf<String, Int>()
    for ((path, f) in files) {
        for ((name, def) in f.defs) if (name !in defs) defs[name] = path to def
        for (c in f.calls) {
            val (i, d) = textArgs(c.kind)
            for (n in listOf(i, d)) c.argText.getOrNull(n)?.let { if (WORD.matches(it)) refs[it] = (refs[it] ?: 0) + 1 }
        }
    }
    return files.flatMap { (path, f) ->
        f.calls.filter { it.trainer == trainer }.mapIndexed { ordinal, c ->
            val (i, d) = textArgs(c.kind)
            val fields = listOf(true to i, false to d).mapNotNull { (intro, n) ->
                val arg = c.argText.getOrNull(n) ?: return@mapNotNull null
                val inline = LITERAL.matchAt(arg, 0)
                val def = defs[arg]
                val here = "$path|$ordinal|$intro"
                when {
                    inline != null -> PhField(intro, PhMode.INLINE, here, inline.groupValues[1])
                    def != null -> PhField(
                        intro, PhMode.LABEL, "label:$arg", def.second.raw,
                        label = arg, labelFile = def.first, shared = refs[arg] ?: 1,
                    )
                    else -> PhField(intro, PhMode.UNKNOWN, here, arg.take(60))
                }
            }
            PhCard(path, c.kind, ordinal, c.start, fields)
        }
    }
}

/** Enter vira \n e aspas soltas ganham barra. */
fun phEscape(text: String): String {
    val s = text.replace("\r", "").replace("\n", "\\n")
    return buildString {
        s.forEachIndexed { i, c -> if (c == '"' && (i == 0 || s[i - 1] != '\\')) append("\\\"") else append(c) }
    }
}

/** Quebra depois de cada \n, \l e \p: uma linha no arquivo por pedaco. */
private fun segments(raw: String): List<String> {
    val out = mutableListOf<String>()
    var last = 0
    for (p in 2 until raw.length) {
        if (raw[p - 2] == '\\' && raw[p - 1] in "nlp") {
            out += raw.substring(last, p)
            last = p
        }
    }
    out += raw.substring(last)
    return out
}

private const val CHANGED = "O arquivo mudou fora do app. Toque em Recarregar."

/** Texto novo de um arquivo com o argumento inline trocado. [old] = o que a tela mostrava. */
fun phReplaceInline(t: String, start: Int, trainer: String, intro: Boolean, old: String, new: String): String {
    val call = phParse(t).calls.firstOrNull { it.start == start && it.trainer == trainer }
    checkNotNull(call) { CHANGED }
    val (i, d) = textArgs(call.kind)
    val n = if (intro) i else d
    val arg = call.argText.getOrNull(n)
    check(arg != null && LITERAL.matchAt(arg, 0)?.groupValues?.get(1) == old) { CHANGED }
    val r = call.args[n]
    return t.substring(0, r.first) + "\"" + phEscape(new) + "\"" + t.substring(r.last + 1)
}

/** Texto novo de um arquivo com o bloco do label trocado. */
fun phReplaceLabel(t: String, label: String, old: String, new: String): String {
    val def = phParse(t).defs[label]
    check(def != null && def.raw == old) { CHANGED }
    val parts = segments(phEscape(new))
    val body = if (def.pory) {
        val lineStart = if (def.start > 0) t.lastIndexOf('\n', def.start - 1) + 1 else 0
        val before = t.substring(lineStart, def.start)
        val indent = if (before.isBlank()) before else before.takeWhile { it.isWhitespace() } + "\t"
        parts.joinToString("\n$indent") { "\"$it\"" }
    } else {
        parts.mapIndexed { i, s -> "\t.string \"" + s + (if (i == parts.lastIndex) "$" else "") + "\"" }.joinToString("\n")
    }
    return t.substring(0, def.start) + body + t.substring(def.end)
}

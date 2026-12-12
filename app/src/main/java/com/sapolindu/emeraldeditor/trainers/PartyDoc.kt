package com.sapolindu.emeraldeditor.trainers

/** Um bloco "=== ID ===" do .party. parts[0] = dados do trainer; o resto = um Pokemon por item. */
data class Block(
    val file: String, val pos: Int, val id: String,
    val raw: List<String>, val parts: List<List<String>>, val locked: Boolean,
)

private val HEAD = Regex("""^===\s*(.+?)\s*===\s*$""")

private class Span(val id: String, val start: Int, val end: Int, val locked: Boolean)

private fun spans(lines: List<String>): List<Span> {
    var inComment = false
    // true = linha de comentario ou #diretiva
    val meta = BooleanArray(lines.size)
    lines.forEachIndexed { i, l ->
        val s = l.trim()
        meta[i] = inComment || s.startsWith("#") || "/*" in l
        var p = 0
        while (true) {
            val j = l.indexOf(if (inComment) "*/" else "/*", p)
            if (j < 0) break
            inComment = !inComment
            p = j + 2
        }
    }
    val heads = lines.indices.filter { !meta[it] && HEAD.matches(lines[it]) }
    return heads.mapIndexed { k, h ->
        var end = heads.getOrElse(k + 1) { lines.size }
        // brancos e comentarios finais ficam fora do bloco (preservados)
        while (end > h + 1 && (meta[end - 1] || lines[end - 1].isBlank())) end--
        Span(HEAD.find(lines[h])!!.groupValues[1], h, end, (h until end).any { meta[it] })
    }
}

fun parseParty(file: String, text: String): List<Block> {
    val lines = text.replace("\r\n", "\n").split("\n")
    return spans(lines).mapIndexed { pos, s ->
        val raw = lines.subList(s.start, s.end).toList()
        val parts = mutableListOf<MutableList<String>>(mutableListOf())
        raw.drop(1).forEach {
            if (it.isNotBlank()) parts.last().add(it)
            else if (parts.last().isNotEmpty()) parts.add(mutableListOf())
        }
        Block(file, pos, s.id, raw, parts, s.locked)
    }
}

/** Troca so este bloco no texto. Falha se o arquivo mudou desde a leitura ou se o time for invalido. */
fun applyBlock(text: String, b: Block): String {
    check(!b.locked) { "Bloco com comentário ou #if: edite direto no .party." }
    check(b.parts[0].get("Pic").isNotBlank()) { "O campo Pic é obrigatório." }
    check(b.parts.size <= 7) { "Máximo de 6 Pokémon." }
    check(b.parts.drop(1).all { it.head.species.isNotBlank() }) { "Há um Pokémon sem espécie." }
    val lines = text.replace("\r\n", "\n").split("\n")
    val s = spans(lines).getOrNull(b.pos)
    check(s != null && s.id == b.id && lines.subList(s.start, s.end) == b.raw) {
        "O arquivo mudou fora do app. Toque em Recarregar."
    }
    val out = (lines.subList(0, s.start) + blockText(b) + lines.subList(s.end, lines.size)).joinToString("\n")
    return if ("\r\n" in text) out.replace("\n", "\r\n") else out
}

/** As linhas do bloco como vao para o arquivo: cabecalho, dados do trainer e um Pokemon por paragrafo. */
fun blockText(b: Block): List<String> = listOf(b.raw[0]) + b.parts.flatMapIndexed { i, p ->
    (if (i == 0) emptyList() else listOf("")) + p.map { it.trimEnd() }
}

private const val CHANGED = "O arquivo mudou fora do app. Toque em Recarregar."

/** Insere blocos novos logo depois de [anchor]; sem ancora, no fim do arquivo. */
fun insertBlocks(text: String, anchor: Block?, news: List<Block>): String {
    val lines = text.replace("\r\n", "\n").split("\n").toMutableList()
    var add = news.flatMap { listOf("") + blockText(it) }
    if (anchor != null) {
        val s = spans(lines).getOrNull(anchor.pos)
        check(s != null && s.id == anchor.id && lines.subList(s.start, s.end) == anchor.raw) { CHANGED }
        lines.addAll(s.end, add)
    } else {
        while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeAt(lines.lastIndex)
        if (lines.isEmpty()) add = add.drop(1)
        lines.addAll(add)
        lines.add("")
    }
    val out = lines.joinToString("\n")
    return if ("\r\n" in text) out.replace("\n", "\r\n") else out
}

/** Remove esses blocos (e a linha em branco que os separava do proximo). Falha se o arquivo mudou. */
fun removeBlocks(text: String, bs: List<Block>): String {
    val lines = text.replace("\r\n", "\n").split("\n")
    val all = spans(lines)
    val out = lines.toMutableList()
    for (b in bs.sortedByDescending { it.pos }) {
        val s = all.getOrNull(b.pos)
        check(s != null && s.id == b.id && lines.subList(s.start, s.end) == b.raw) { CHANGED }
        var k = s.end
        while (k < out.size && out[k].isBlank()) k++
        // so leva os brancos se ainda vem conteudo depois (nao come a quebra final do arquivo)
        out.subList(s.start, if (k < out.size) k else s.end).clear()
    }
    val res = out.joinToString("\n")
    return if ("\r\n" in text) res.replace("\n", "\r\n") else res
}

/** Campos que Facil e Dificil herdam do Medio (iguais ao desktop). */
val SHARED_KEYS = listOf(
    "Name", "Class", "Pic", "Back Pic", "Gender", "Music", "Battle Type",
    "Double Battle", "Mugshot", "Starting Status", "Multi Party",
)

/** Depois de gravar o Medio, copia os campos compartilhados para as outras dificuldades do mesmo trainer. */
fun syncShared(text: String, file: String, saved: Block): String {
    if (saved.difficulty() != "Normal") return text
    var out = text
    val others = parseParty(file, text).filter { it.id == saved.id && it.difficulty() != "Normal" && !it.locked }
    for (o in others) {
        var h = o.parts[0]
        for (k in SHARED_KEYS) h = h.set(k, saved.parts[0].get(k))
        if (h == o.parts[0]) continue
        val cur = parseParty(file, out).first { it.id == o.id && it.difficulty() == o.difficulty() }
        out = applyBlock(out, cur.copy(parts = listOf(h) + cur.parts.drop(1)))
    }
    return out
}

private fun List<String>.keyIndex(k: String) = indexOfFirst { it.startsWith("$k:", ignoreCase = true) }

fun List<String>.get(k: String): String =
    keyIndex(k).let { if (it < 0) "" else this[it].substring(k.length + 1).removePrefix(" ") }

fun List<String>.set(k: String, v: String): List<String> {
    val out = toMutableList()
    val i = keyIndex(k)
    when {
        v.isEmpty() && k != "Name" -> if (i >= 0) out.removeAt(i)
        i >= 0 -> out[i] = "$k: $v"
        else -> out.add(indexOfFirst { it.startsWith("-") }.let { if (it < 0) size else it }, "$k: $v")
    }
    return out
}

/** Primeira linha: "Apelido (Especie) (F) @ Item". */
data class Head(val species: String = "", val nick: String = "", val gender: String = "", val item: String = "")

private val GENDER = Regex("""^(.*) \((M|F)\)$""")
private val NICK = Regex("""^(.*?) \(([^()]*)\)$""")

val List<String>.head: Head get() {
    var left = first().substringBefore(" @ ")
    var gender = ""
    GENDER.find(left)?.let { left = it.groupValues[1]; gender = it.groupValues[2] }
    val n = NICK.find(left)
    return Head(n?.groupValues?.get(2) ?: left, n?.groupValues?.get(1) ?: "", gender, first().substringAfter(" @ ", ""))
}

fun List<String>.setHead(h: Head): List<String> {
    var line = if (h.nick.isEmpty()) h.species else "${h.nick} (${h.species})"
    if (h.gender.isNotEmpty()) line += " (${h.gender})"
    if (h.item.isNotEmpty()) line += " @ ${h.item}"
    return listOf(line) + drop(1)
}

private val NATURE = Regex("""^(\S*) Nature$""")
val List<String>.nature get() = drop(1).firstNotNullOfOrNull { NATURE.find(it)?.groupValues?.get(1) } ?: get("Nature")
fun List<String>.setNature(v: String): List<String> {
    val clean = filterIndexed { i, l -> i == 0 || !(NATURE.matches(l) || l.startsWith("Nature:")) }
    return if (v.isBlank()) clean else clean.toMutableList().apply {
        add(indexOfFirst { it.startsWith("-") }.let { if (it < 0) size else it }, "${v.trim()} Nature")
    }
}

val List<String>.moves get() = filter { it.startsWith("-") }.map { it.drop(1).removePrefix(" ") }
fun List<String>.setMove(i: Int, v: String): List<String> {
    val m = moves.toMutableList()
    if (i < m.size) m[i] = v else m.add(v)
    return filterNot { it.startsWith("-") } + m.filter { it.isNotEmpty() }.map { "- $it" }
}

/** "ITEM_SUPER_POTION" -> "Super Potion", a partir dos #define e enums do header. */
fun constNames(header: String, prefix: String): List<String> =
    Regex("""^\s*(?:#define\s+)?${prefix}([A-Z0-9_]+)\b(?!\()""", RegexOption.MULTILINE)
        .findAll(header).map { it.groupValues[1] }
        .filterNot { it == "NONE" || it.endsWith("COUNT") }
        .map { n -> n.split('_').joinToString(" ") { it.take(1) + it.drop(1).lowercase() } }
        .distinct().toList()

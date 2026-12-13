package com.sapolindu.emeraldeditor.moves

/*
 * Criar e apagar golpes. Um golpe novo é uma cópia de um golpe existente:
 *  - include/constants/moves.h: MOVE_X entra no enum, logo antes de MOVES_COUNT_GEN9 (os Z/Max moves só andam uma posição);
 *  - src/data/moves_info.h: o bloco [MOVE_X] entra no fim da tabela, depois de um comentário-marcador.
 * Só golpes com o marcador podem ser apagados. Sem dependência do Android.
 */

fun createMarker(id: String) = "// editor: novo move $id"

/** IDs dos golpes criados pelo editor (os que têm o marcador). */
fun createdMoves(infoH: String): Set<String> =
    Regex("""(?m)^[ \t]*// editor: novo move (MOVE_[A-Z0-9_]+)[ \t]*\r?$""").findAll(infoH).map { it.groupValues[1] }.toSet()

private class Text(raw: String) {
    val crlf = "\r\n" in raw
    var s: String = raw.replace("\r\n", "\n")
    fun out() = if (crlf) s.replace("\n", "\r\n") else s
}

private val ID_RE = Regex("MOVE_[A-Z0-9_]+")
private val NAME_FIELD = Regex("""\.name\s*=\s*COMPOUND_STRING\(\s*"((?:[^"\\]|\\.)*)"\s*\)""")
private val GEN9_RE = Regex("""(?m)^[ \t]*MOVES_COUNT_GEN9\s*,[^\n]*$""")

/** Problema com o ID/nome pedidos, ou null. */
fun newMoveProblem(id: String, name: String, nameLen: Int, existing: Set<String>): String? = when {
    !ID_RE.matches(id) || id == "MOVE_" -> "ID inválido: use MOVE_ seguido de letras maiúsculas, números e _."
    id in existing -> "$id já existe."
    name.isBlank() -> "Dê um nome ao move."
    name.length > nameLen -> "Nome com mais de $nameLen caracteres."
    name.any { it == '"' || it == '\\' || it == '\n' || it.code < 32 } -> "Nome com aspas, barra ou caractere inválido."
    else -> null
}

/** Devolve (novo moves.h, novo moves_info.h). Lança MoveException se algo não servir; nada é alterado nesse caso. */
fun createMoveTexts(movesH: String, infoH: String, baseId: String, id: String, name: String, nameLen: Int): Pair<String, String> {
    val info = Text(infoH)
    val mh = Text(movesH)
    val existing = Regex("""(?m)^[ \t]*\[(MOVE_[A-Za-z0-9_]+)\][ \t]*=""").findAll(info.s).map { it.groupValues[1] }.toSet()
    newMoveProblem(id, name, nameLen, existing)?.let { throw MoveException(it) }
    if (Regex("\\b$id\\b").containsMatchIn(mh.s)) throw MoveException("$id já existe em moves.h.")

    // bloco da base, com a vírgula final
    val h = Regex("^[ \\t]*\\[" + Regex.escape(baseId) + "\\][ \\t]*=", RegexOption.MULTILINE).find(info.s)
        ?: throw MoveException("Não achei o bloco de $baseId em moves_info.h.")
    val (_, be) = braceBlock(info.s, h.range.last + 1) ?: throw MoveException("O bloco de $baseId está incompleto.")
    val end = if (info.s.getOrNull(be) == ',') be + 1 else be
    var block = info.s.substring(h.range.first, end)
    val ifs = Regex("(?m)^[ \\t]*#\\s*if").findAll(block).count()
    val endifs = Regex("(?m)^[ \\t]*#\\s*endif").findAll(block).count()
    if (ifs != endifs) throw MoveException("O bloco de $baseId tem #if incompleto; escolha outro move como base.")
    block = block.replaceFirst("[$baseId]", "[$id]")
    val nm = NAME_FIELD.findAll(block).toList()
    if (nm.size != 1) throw MoveException("O nome de $baseId está em formato não suportado; escolha outro move como base.")
    val g = nm[0].groups[1]!!
    block = block.replaceRange(g.range.first, g.range.last + 1, name)

    val close = info.s.lastIndexOf("\n};")
    if (close < 0) throw MoveException("Não achei o fim da tabela em moves_info.h.")
    info.s = info.s.substring(0, close) + "\n\n    " + createMarker(id) + "\n" + block + info.s.substring(close)

    val gm = GEN9_RE.find(mh.s) ?: throw MoveException("Não achei MOVES_COUNT_GEN9 em moves.h.")
    mh.s = mh.s.substring(0, gm.range.first) + "    $id,\n" + mh.s.substring(gm.range.first)
    return mh.out() to info.out()
}

/** Remove um golpe criado pelo editor. Lança MoveException se ele não tem o marcador. */
fun deleteMoveTexts(movesH: String, infoH: String, id: String): Pair<String, String> {
    val info = Text(infoH)
    val mh = Text(movesH)
    val mk = Regex("(?m)^[ \\t]*" + Regex.escape(createMarker(id)) + "[ \\t]*\\n").find(info.s)
        ?: throw MoveException("$id não foi criado pelo editor: só dá para apagar os criados aqui.")
    val h = Regex("^[ \\t]*\\[" + Regex.escape(id) + "\\][ \\t]*=", RegexOption.MULTILINE).find(info.s, mk.range.last)
    if (h == null || info.s.substring(mk.range.last + 1, h.range.first).isNotBlank()) throw MoveException("Não achei o bloco de $id logo depois do marcador.")
    val (_, be) = braceBlock(info.s, h.range.last + 1) ?: throw MoveException("O bloco de $id está incompleto.")
    var end = if (info.s.getOrNull(be) == ',') be + 1 else be
    if (info.s.getOrNull(end) == '\n') end++
    var start = mk.range.first
    // leva junto a linha em branco que o editor deixou antes do marcador
    if (start >= 2 && info.s[start - 1] == '\n' && info.s[start - 2] == '\n') start--
    info.s = info.s.removeRange(start, end)

    val line = Regex("(?m)^[ \\t]*" + Regex.escape(id) + "[ \\t]*,[ \\t]*\\n").findAll(mh.s).toList()
    if (line.size != 1) throw MoveException("Não achei a linha $id, em moves.h (ou ela está num formato diferente).")
    mh.s = mh.s.removeRange(line[0].range)
    return mh.out() to info.out()
}

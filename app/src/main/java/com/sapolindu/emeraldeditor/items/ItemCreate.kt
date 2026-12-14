package com.sapolindu.emeraldeditor.items

import com.sapolindu.emeraldeditor.moves.braceBlock

/*
 * Criar e apagar itens. Porta do createNewItem do itemspage.cpp do PC.
 *  - include/constants/items.h: ITEM_X = próximo número, logo depois do último ITEM_X = n antes de ITEMS_COUNT;
 *  - src/data/items.h: o bloco [ITEM_X] entra no fim da tabela, depois de um comentário-marcador.
 * Sem base, o item nasce "vazio" (ícone de interrogação). Com base, é uma cópia do bloco dela.
 * Só itens com o marcador podem ser apagados. Sem dependência do Android.
 */

fun itemMarker(id: String) = "// editor: novo item $id"

/** IDs dos itens criados pelo editor (os que têm o marcador). */
fun createdItems(itemsH: String): Set<String> =
    Regex("""(?m)^[ \t]*// editor: novo item (ITEM_[A-Z0-9_]+)[ \t]*\r?$""").findAll(itemsH).map { it.groupValues[1] }.toSet()

private class Text(raw: String) {
    val crlf = "\r\n" in raw
    var s: String = raw.replace("\r\n", "\n")
    fun out() = if (crlf) s.replace("\n", "\r\n") else s
}

private val ID_RE = Regex("ITEM_[A-Z0-9_]+")
private val NAME_FIELD = Regex("""\.name\s*=\s*(?:ITEM_NAME|_)\(\s*"((?:[^"\\]|\\.)*)"\s*\)""")
private val PLURAL_LINE = Regex("""(?m)^[ \t]*\.pluralName\s*=[^\n]*\n""")

/** Problema com o ID/nome pedidos, ou null. */
fun newItemProblem(id: String, name: String, nameLen: Int, existing: Set<String>): String? = when {
    !ID_RE.matches(id) || id == "ITEM_" -> "ID inválido: use ITEM_ seguido de letras maiúsculas, números e _."
    id in existing -> "$id já existe."
    name.isBlank() -> "Dê um nome ao item."
    name.length > nameLen -> "Nome com mais de $nameLen caracteres."
    name.any { it == '"' || it == '\\' || it == '\n' || it.code < 32 } -> "Nome com aspas, barra ou caractere inválido."
    else -> null
}

/** Sugestão de ID a partir do nome: sem acento, maiúsculas, _ no lugar de tudo que não é letra/número. */
fun suggestItemId(name: String): String {
    val d = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    val s = d.uppercase().replace(Regex("[^A-Z0-9]+"), "_").trim('_')
    return "ITEM_$s"
}

private fun defaultBlock(id: String, name: String) = listOf(
    "    [$id] =",
    "    {",
    "        .name = ITEM_NAME(\"$name\"),",
    "        .price = 0,",
    "        .description = COMPOUND_STRING(",
    "            \"New item.\"),",
    "        .pocket = POCKET_ITEMS,",
    "        .sortType = ITEM_TYPE_UNCATEGORIZED,",
    "        .type = ITEM_USE_BAG_MENU,",
    "        .fieldUseFunc = ItemUseOutOfBattle_CannotUse,",
    "        .iconPic = gItemIcon_QuestionMark,",
    "        .iconPalette = gItemIconPalette_QuestionMark,",
    "    },",
).joinToString("\n")

/**
 * Devolve (novo constants/items.h, novo data/items.h). [baseId] vazio = item vazio.
 * Lança ItemException se algo não servir; nada é alterado nesse caso.
 */
fun createItemTexts(constH: String, dataH: String, baseId: String, id: String, name: String, nameLen: Int): Pair<String, String> {
    val ct = Text(constH)
    val dt = Text(dataH)
    val existing = Regex("""(?m)^[ \t]*\[(ITEM_[A-Za-z0-9_]+)\][ \t]*=""").findAll(dt.s).map { it.groupValues[1] }.toSet()
    newItemProblem(id, name, nameLen, existing)?.let { throw ItemException(it) }
    if (Regex("\\b$id\\b").containsMatchIn(ct.s)) throw ItemException("$id já existe em include/constants/items.h.")

    // próximo número e onde entra a constante
    val ends = Regex("""(?m)^[ \t]*ITEMS_COUNT,[ \t]*$""").findAll(ct.s).toList()
    if (ends.size != 1) throw ItemException("Não achei uma única linha 'ITEMS_COUNT,' em include/constants/items.h.")
    val endPos = ends[0].range.first
    var maxId = -1
    var lastEnd = -1
    for (m in Regex("""(?m)^[ \t]*ITEM_[A-Z0-9_]+[ \t]*=[ \t]*(\d+)[ \t]*,""").findAll(ct.s.substring(0, endPos))) {
        maxId = maxOf(maxId, m.groupValues[1].toInt())
        lastEnd = m.range.last + 1
    }
    val lineEnd = if (lastEnd < 0) -1 else ct.s.indexOf('\n', lastEnd)
    if (maxId < 0 || lineEnd < 0 || lineEnd + 1 > endPos) throw ItemException("Não achei o último ITEM_X = número antes de ITEMS_COUNT.")
    val newId = maxId + 1
    if (newId > 0xFFFE) throw ItemException("ID acima do limite de 16 bits.")
    val padded = if (id.length < 26) id.padEnd(26) else "$id "
    ct.s = ct.s.substring(0, lineEnd + 1) + "    ${padded}= $newId,\n" + ct.s.substring(lineEnd + 1)

    // bloco novo
    val block = if (baseId.isBlank()) defaultBlock(id, name) else copyBlock(dt.s, baseId, id, name)

    // fim da tabela: o "};" que vem logo antes de "#undef ITEM_NAME"
    val tag = "#undef ITEM_NAME"
    val undef = dt.s.indexOf(tag)
    if (undef < 0 || dt.s.indexOf(tag, undef + 1) >= 0) throw ItemException("Não achei um único '#undef ITEM_NAME' em src/data/items.h.")
    val close = dt.s.lastIndexOf("};", undef)
    if (close < 0 || dt.s.substring(close + 2, undef).isNotBlank()) throw ItemException("Não achei o '};' que fecha a tabela antes de '#undef ITEM_NAME'.")
    dt.s = dt.s.substring(0, close) + "\n    " + itemMarker(id) + "\n" + block + "\n" + dt.s.substring(close)
    return ct.out() to dt.out()
}

private fun copyBlock(info: String, baseId: String, id: String, name: String): String {
    val h = Regex("^[ \\t]*\\[" + Regex.escape(baseId) + "\\][ \\t]*=", RegexOption.MULTILINE).find(info)
        ?: throw ItemException("Não achei o bloco de $baseId em items.h.")
    val (_, be) = braceBlock(info, h.range.last + 1) ?: throw ItemException("O bloco de $baseId está incompleto.")
    val end = if (info.getOrNull(be) == ',') be + 1 else be
    var block = info.substring(h.range.first, end)
    val ifs = Regex("(?m)^[ \\t]*#\\s*if").findAll(block).count()
    val endifs = Regex("(?m)^[ \\t]*#\\s*endif").findAll(block).count()
    if (ifs != endifs) throw ItemException("O bloco de $baseId tem #if incompleto; escolha outro item como base.")
    block = block.replaceFirst("[$baseId]", "[$id]")
    val nm = NAME_FIELD.findAll(block).toList()
    if (nm.size != 1) throw ItemException("O nome de $baseId está em formato não suportado; escolha outro item como base.")
    val g = nm[0].groups[1]!!
    block = block.replaceRange(g.range.first, g.range.last + 1, name)
    // o plural do item base não serve para o novo
    block = block.replace(PLURAL_LINE, "")
    return if (block.endsWith(",")) block else "$block,"
}

/** Remove um item criado pelo editor. Lança ItemException se ele não tem o marcador. */
fun deleteItemTexts(constH: String, dataH: String, id: String): Pair<String, String> {
    val dt = Text(dataH)
    val ct = Text(constH)
    val mk = Regex("(?m)^[ \\t]*" + Regex.escape(itemMarker(id)) + "[ \\t]*\\n").find(dt.s)
        ?: throw ItemException("$id não foi criado pelo editor: só dá para apagar os criados aqui.")
    val h = Regex("^[ \\t]*\\[" + Regex.escape(id) + "\\][ \\t]*=", RegexOption.MULTILINE).find(dt.s, mk.range.last)
    if (h == null || dt.s.substring(mk.range.last + 1, h.range.first).isNotBlank()) throw ItemException("Não achei o bloco de $id logo depois do marcador.")
    val (_, be) = braceBlock(dt.s, h.range.last + 1) ?: throw ItemException("O bloco de $id está incompleto.")
    var end = if (dt.s.getOrNull(be) == ',') be + 1 else be
    if (dt.s.getOrNull(end) == '\n') end++
    var start = mk.range.first
    // leva junto a linha em branco que o editor deixou antes do marcador
    if (start >= 2 && dt.s[start - 1] == '\n' && dt.s[start - 2] == '\n') start--
    dt.s = dt.s.removeRange(start, end)

    val line = Regex("(?m)^[ \\t]*" + Regex.escape(id) + "[ \\t]*=[ \\t]*\\d+[ \\t]*,[ \\t]*\\n").findAll(ct.s).toList()
    if (line.size != 1) throw ItemException("Não achei a linha $id = número em include/constants/items.h (ou ela está em formato diferente).")
    ct.s = ct.s.removeRange(line[0].range)
    return ct.out() to dt.out()
}

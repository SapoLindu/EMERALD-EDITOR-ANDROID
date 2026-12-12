package com.sapolindu.emeraldeditor.trainers

/*
 * Novo, duplicar e excluir trainer: so funcoes de texto, sem acesso a arquivos.
 * Novo e duplicar seguem o desktop (readOpponents, registerTrainerConst, newTrainer).
 * Excluir nao existe no desktop: tira os blocos do .party e libera o slot em opponents.h.
 */

/** O que interessa de include/constants/opponents*.h. */
class OppInfo(
    val error: String = "",
    val count: Int = 0,
    val maxCount: Int = 0,
    val countName: String = "",
    val nums: Map<String, Int> = emptyMap(),
    val alias: Map<String, String> = emptyMap(),
    val anyName: Set<String> = emptySet(),
    val freeSlots: List<Int> = emptyList(),
) {
    val ok get() = error.isEmpty()
}

private fun reserved(n: String) =
    n.startsWith("TRAINER_CLASS_") || n.startsWith("TRAINER_PIC_") || n.startsWith("TRAINER_FLAG")

private fun countDefine(t: String) =
    Regex("""#define\s+TRAINERS_COUNT_EMERALD[ \t]+(\d+)""").find(t)
        ?: Regex("""#define\s+TRAINERS_COUNT[ \t]+(\d+)""").find(t)

private val DEF = Regex(
    """^[ \t]*#define[ \t]+(TRAINER_\w+)[ \t]+(\w+)[ \t]*(?://.*|/\*.*)?$""",
    RegexOption.MULTILINE,
)
private val NUM_DEF = Regex("""^[ \t]*#define[ \t]+(TRAINER_\w+)[ \t]+(\d+)[ \t]*$""", RegexOption.MULTILINE)
private val TOKEN = Regex("""(?<![A-Za-z0-9_])TRAINER_[A-Za-z0-9_]+""")

/** [opponents] = texto de opponents.h; [all] = texto de todos os opponents*.h juntos. */
fun readOpponents(opponents: String, all: String): OppInfo {
    val t = opponents.replace("\r\n", "\n")
    val m = countDefine(t) ?: return OppInfo(error = "não achei TRAINERS_COUNT numérico em opponents.h")
    val count = m.groupValues[1].toInt()
    val name = if ("_EMERALD" in m.value) "TRAINERS_COUNT_EMERALD" else "TRAINERS_COUNT"
    val max = Regex("""#define\s+MAX_$name\s+(\d+)""").find(t)?.groupValues?.get(1)?.toInt() ?: 0
    val nums = linkedMapOf<String, Int>()
    val alias = linkedMapOf<String, String>()
    val used = HashSet<Int>()
    for (d in DEF.findAll(t)) {
        val n = d.groupValues[1]
        val v = d.groupValues[2]
        if (reserved(n)) continue
        val iv = v.toIntOrNull()
        if (iv != null) { nums[n] = iv; used += iv } else if (v.startsWith("TRAINER_")) alias[n] = v
    }
    val free = (1 until count).filter { it !in used }
    val any = TOKEN.findAll(all).map { it.value }.toSet()
    return OppInfo("", count, max, name, nums, alias, any, free)
}

/**
 * Registra a constante do trainer: reaproveita o menor slot livre (ou sobe TRAINERS_COUNT).
 * Devolve o texto novo e um resumo. Lanca erro se nao der.
 */
fun registerConst(opponents: String, tid: String, o: OppInfo): Pair<String, String> {
    if (tid in o.anyName) return opponents to "a constante já existia em opponents.h (slot reaproveitado)"
    val crlf = "\r\n" in opponents
    val t = opponents.replace("\r\n", "\n")
    val m = countDefine(t) ?: error("não achei TRAINERS_COUNT numérico em opponents.h")
    val n = m.groupValues[1].toInt()
    val defLine = "#define " + tid.padEnd(40)
    val out: String
    val info: String
    if (o.freeSlots.isNotEmpty()) {
        val i = o.freeSlots.first()
        var pos = m.range.first
        var bestV = -1
        for (d in NUM_DEF.findAll(t)) {
            val v = d.groupValues[2].toInt()
            if (i < v && v < n && !reserved(d.groupValues[1]) && (bestV < 0 || v < bestV)) {
                bestV = v
                pos = d.range.first
            }
        }
        out = t.substring(0, pos) + defLine + i + "\n" + t.substring(pos)
        info = "slot $i reaproveitado (restam ${o.freeSlots.size - 1} livres)"
    } else {
        if (o.maxCount > 0 && n + 1 > o.maxCount) {
            error("${o.countName} já está no máximo (${o.maxCount}) e não há slot livre; libere um slot (excluir trainer) ou aumente o MAX em opponents.h")
        }
        val newCount = "#define " + o.countName.padEnd(26) + (n + 1)
        out = t.substring(0, m.range.first) + defLine + n + "\n" + newCount + t.substring(m.range.last + 1)
        info = "número $n (${o.countName} passou para ${n + 1})"
    }
    return (if (crlf) out.replace("\n", "\r\n") else out) to info
}

/** Tira o #define do trainer; o numero vira slot livre (TRAINERS_COUNT nao muda). */
fun unregisterConst(opponents: String, tid: String, o: OppInfo): String {
    o.alias.entries.firstOrNull { it.value == tid }?.let {
        error("${it.key} é alias de $tid em opponents.h; remova o alias antes de excluir.")
    }
    if (tid !in o.nums) return opponents
    val crlf = "\r\n" in opponents
    val t = opponents.replace("\r\n", "\n")
    val rx = Regex("""(?m)^[ \t]*#define[ \t]+${Regex.escape(tid)}[ \t]+\d+[^\n]*\n?""")
    val out = rx.replaceFirst(t, "")
    return if (crlf) out.replace("\n", "\r\n") else out
}

/** ID da copia: numero final +1 (mantem zeros a esquerda); sem numero, acrescenta _1. Pula os ja usados. */
fun suggestDupId(from: String, taken: (String) -> Boolean): String {
    val m = Regex("""^(.*?)(\d+)$""").find(from)
    val base: String
    val width: Int
    var num: Long
    if (m != null && m.groupValues[2].length <= 15) {
        base = m.groupValues[1]
        width = m.groupValues[2].length
        num = m.groupValues[2].toLong() + 1
    } else {
        base = "${from}_"
        width = 0
        num = 1
    }
    fun cand() = base + num.toString().padStart(width, '0')
    var guard = 0
    while (guard++ < 5000 && taken(cand())) num++
    return cand()
}

/** Resultado da validacao de um ID novo: [ok] libera o botao; [text] vai embaixo do campo. */
class IdCheck(val ok: Boolean, val text: String)

fun checkNewId(id: String, o: OppInfo?, existing: Set<String>): IdCheck {
    var sug = id.uppercase().replace(Regex("[^A-Z0-9_]+"), "_").trim('_')
    if (!sug.startsWith("TRAINER_")) sug = "TRAINER_$sug"
    val badChars = id.filter { !(it in 'A'..'Z' || it in '0'..'9' || it == '_') }.toSet().joinToString("")
    return when {
        id.isEmpty() || id == "TRAINER_" -> IdCheck(false, "Digite o ID. Use MAIÚSCULAS, números e _ (ex: TRAINER_FOO_1).")
        !id.startsWith("TRAINER_") -> IdCheck(false, "Formato inválido: tem que começar com TRAINER_. Sugestão: $sug")
        badChars.isNotEmpty() -> IdCheck(false, "Formato inválido: caractere(s) não permitido(s): $badChars. Use só MAIÚSCULAS, números e _. Sugestão: $sug")
        reserved(id) -> IdCheck(false, "Prefixo reservado (TRAINER_CLASS_, TRAINER_PIC_ e TRAINER_FLAG são de outras constantes). Escolha outro ID.")
        id in existing -> IdCheck(false, "Já usado: $id já existe no .party.")
        o == null -> IdCheck(false, "Lendo opponents.h…")
        !o.ok -> IdCheck(false, o.error)
        id in o.alias -> IdCheck(false, "Já usado: $id é um alias de ${o.alias[id]} em opponents.h.")
        id in o.anyName ->
            if (id in o.nums) IdCheck(true, "OK: a constante já existe em opponents.h (valor ${o.nums[id]}) sem bloco no .party; vou reaproveitar esse slot.")
            else IdCheck(false, "Já usado: $id aparece em opponents*.h mas não como #define numérico de opponents.h. Escolha outro ID.")
        o.freeSlots.isEmpty() && o.maxCount > 0 && o.count + 1 > o.maxCount ->
            IdCheck(false, "Sem slot livre: ${o.countName} = ${o.count} já está no máximo (MAX = ${o.maxCount}). Exclua um trainer ou aumente o MAX em opponents.h (gasta espaço do saveblock).")
        o.freeSlots.isNotEmpty() ->
            IdCheck(true, "OK: ID livre. Vai usar o slot livre ${o.freeSlots.first()} (restam ${o.freeSlots.size - 1} depois deste).")
        else -> IdCheck(true, "OK: ID livre. Vai ser o número ${o.count} e ${o.countName} sobe para ${o.count + 1}.")
    }
}

/** Bloco Normal de um trainer novo: Pic e Class iniciais so servem de espaco reservado. */
fun newTrainerBlock(id: String, cls: String, pic: String) = Block(
    "", 0, id, listOf("=== $id ==="),
    listOf(
        listOf("Name:", "Class: $cls", "Pic: $pic", "Gender: Male", "Music: Male"),
        listOf("Abra", "Level: 5"),
    ),
    false,
)

/** Copia de um bloco para outro ID (mesmos dados, mesma dificuldade). */
fun Block.copyTo(newId: String) = copy(id = newId, raw = listOf("=== $newId ==="), pos = 0)

/** Facil/Dificil novos nascem como copia do Medio, com Difficulty trocado. */
fun Block.asDifficulty(diff: String) = copy(
    raw = listOf(raw[0]), pos = 0, locked = false,
    parts = listOf(parts[0].set("Difficulty", diff)) + parts.drop(1),
)

/** Nome da dificuldade na tela. */
fun diffLabel(d: String) = when (d) { "Easy" -> "Fácil"; "Normal" -> "Médio"; "Hard" -> "Difícil"; else -> d }

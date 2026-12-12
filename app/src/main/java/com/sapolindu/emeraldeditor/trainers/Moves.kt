package com.sapolindu.emeraldeditor.trainers

val STATS = listOf("HP", "Atk", "Def", "SpA", "SpD", "Spe")

fun parseStats(s: String): Map<String, Int> = s.split('/').mapNotNull { part ->
    val p = part.trim().split(Regex("\\s+"))
    val key = STATS.firstOrNull { it.equals(p.getOrNull(1), ignoreCase = true) }
    val n = p[0].toIntOrNull()
    if (key == null || n == null) null else key to n
}.toMap()

fun formatStats(m: Map<String, Int>) = STATS.filter { it in m }.joinToString(" / ") { "${m[it]} $it" }

private fun moveName(c: String) = c.split('_').joinToString(" ") { it.take(1) + it.drop(1).lowercase() }

/** "sVulpixAlolaLevelUpLearnset" -> "vulpixalola" -> [(nivel, golpe)]. Teachable entra com nivel 0. */
fun parseLearnsets(text: String, kind: String): Map<String, List<Pair<Int, String>>> {
    val move = if (kind == "LevelUp") Regex("""LEVEL_UP_MOVE\(\s*(\d+)\s*,\s*MOVE_(\w+)""") else Regex("""()MOVE_(\w+)""")
    return Regex("""\bs(\w+?)${kind}Learnset\[\]\s*=\s*\{(.*?)\};""", RegexOption.DOT_MATCHES_ALL).findAll(text).associate { m ->
        m.groupValues[1].lowercase() to move.findAll(m.groupValues[2])
            .filter { it.groupValues[2] != "UNAVAILABLE" }
            .map { (it.groupValues[1].toIntOrNull() ?: 0) to moveName(it.groupValues[2]) }.toList()
    }
}

/** Formas sem learnset proprio usam o da especie base. */
fun <T> Map<String, T>.forSpecies(species: String): T? {
    val w = species.removePrefix("SPECIES_").lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    return (w.size downTo 1).firstNotNullOfOrNull { this[w.take(it).joinToString("")] }
}

/** Como o jogo: os ultimos 4 golpes aprendidos por nivel ate o nivel atual. */
fun defaultMoves(learn: List<Pair<Int, String>>, level: Int) =
    learn.filter { it.first in 1..level }.map { it.second }.asReversed().distinct().take(4).asReversed()

/** Ajustes de um Pokemon editado, antes de gravar: IVs completos e golpes vazios preenchidos. */
fun finishMon(m: List<String>, learn: List<Pair<Int, String>>): List<String> {
    var out = m
    val ivs = parseStats(m.get("IVs"))
    if (ivs.isNotEmpty()) out = out.set("IVs", formatStats(STATS.associateWith { ivs[it] ?: 31 }))
    // sem nenhum golpe o proprio jogo ja usa o padrao
    if (out.moves.isEmpty()) return out
    val extra = defaultMoves(learn, m.get("Level").toIntOrNull() ?: 100).filter { it !in out.moves }
    extra.takeLast(4 - out.moves.size).forEach { out = out.setMove(out.moves.size, it) }
    return out
}

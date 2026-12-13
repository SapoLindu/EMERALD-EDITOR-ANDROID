package com.sapolindu.emeraldeditor.trainers

/*
 * Import/Export no formato do Pokemon Showdown: mesma logica do desktop (parseMon, serializeMon,
 * importShowdown e sdxMonToShowdown). Um Pokemon no app e a lista de linhas do bloco .party.
 */

private class ShowdownMon {
    var nick = ""; var species = ""; var gender = ""; var item = ""; var level = ""
    var ability = ""; var nature = ""; var ball = ""; var happiness = ""; var shiny = ""
    var dynamax = ""; var gmax = ""; var tera = ""
    var ivs = mapOf<String, Int>()
    var evs = mapOf<String, Int>()
    val moves = mutableListOf<String>()
    var ignored = 0 // linhas nao reconhecidas
}

private val STAT_ALIAS = STATS.associateBy { it.lowercase() } + mapOf("spatk" to "SpA", "spdef" to "SpD", "speed" to "Spe")
private val STAT = Regex("""^\s*(\d{1,4})\s+([A-Za-z]+)\s*$""")
private val GENDER_END = Regex("""\s*\((M|F)\)\s*$""")
private val NICKNAME = Regex("""^(.*?)\s*\(([^()]+)\)\s*$""")
private val KEY_VALUE = Regex("""^([A-Za-z][A-Za-z ]*?)\s*:\s*(.*)$""")
private val NATURE_LINE = Regex("""^(\S+)\s+Nature$""", RegexOption.IGNORE_CASE)
private val TITLE = Regex("""^\s*===.*===\s*$""")
private val TRAINER_HEADER = Regex(
    "^(Name|Class|Pic|Back Pic|Gender|Music|Items|Battle Type|Double Battle|AI|Mugshot|Starting Status|" +
        """Difficulty|Party Size|Multi Party)\s*:""",
    RegexOption.IGNORE_CASE,
)

private fun stats(s: String) = s.split('/').mapNotNull { part ->
    val m = STAT.find(part) ?: return@mapNotNull null
    val key = STAT_ALIAS[m.groupValues[2].lowercase()] ?: return@mapNotNull null
    key to m.groupValues[1].toInt()
}.toMap()

/** [lines] = um Pokemon, sem linhas em branco. */
private fun parseMon(lines: List<String>): ShowdownMon {
    val m = ShowdownMon()
    var left = lines.first()
    val at = left.indexOf(" @ ")
    if (at >= 0) {
        m.item = left.substring(at + 3).trim()
        left = left.substring(0, at)
    } else left = left.removeSuffix("@").trim()
    GENDER_END.find(left)?.let { m.gender = it.groupValues[1]; left = left.substring(0, it.range.first) }
    left = left.trim()
    NICKNAME.find(left)?.takeIf { it.groupValues[1].isNotEmpty() }?.let {
        m.nick = it.groupValues[1].trim()
        left = it.groupValues[2].trim()
    }
    m.species = left
    for (s in lines.drop(1)) {
        if (s.startsWith("-")) {
            s.drop(1).trim().let { if (it.isNotEmpty()) m.moves += it }
            continue
        }
        val kv = KEY_VALUE.find(s)
        if (kv == null) {
            val nature = NATURE_LINE.find(s)
            if (nature != null) m.nature = nature.groupValues[1] else m.ignored++
            continue
        }
        val v = kv.groupValues[2].trim()
        when (kv.groupValues[1].lowercase()) {
            "level" -> m.level = v
            "ability" -> m.ability = v
            "ivs" -> m.ivs = stats(v)
            "evs" -> m.evs = stats(v)
            "ball" -> m.ball = v
            "happiness" -> m.happiness = v
            "shiny" -> m.shiny = v
            "dynamax level" -> m.dynamax = v
            "gigantamax" -> m.gmax = v
            "tera type" -> m.tera = v
            "nature" -> m.nature = v
            else -> m.ignored++
        }
    }
    return m
}

private fun firstLine(m: ShowdownMon, species: String, item: String): String {
    var line = if (m.nick.isEmpty()) species else "${m.nick} ($species)"
    if (m.gender.isNotEmpty()) line += " (${m.gender})"
    if (item.isNotEmpty()) line += " @ $item"
    return line
}

/** Linhas do .party, na mesma ordem que o desktop grava. */
private fun partyLines(m: ShowdownMon): List<String> {
    val out = mutableListOf(firstLine(m, m.species, m.item))
    fun add(k: String, v: String) { if (v.isNotEmpty()) out += "$k: $v" }
    add("Level", m.level)
    add("Ability", m.ability)
    add("Ball", m.ball)
    add("Happiness", m.happiness)
    add("Shiny", m.shiny)
    add("Dynamax Level", m.dynamax)
    add("Gigantamax", m.gmax)
    add("Tera Type", m.tera)
    add("EVs", formatStats(m.evs))
    if (m.nature.isNotEmpty()) out += "${m.nature} Nature"
    add("IVs", formatStats(m.ivs))
    m.moves.forEach { out += "- $it" }
    return out
}

/** "Mr. Mime" -> "SPECIES_MR_MIME". */
fun speciesConst(species: String): String {
    var s = species.trim()
    if (s.isEmpty()) return ""
    if (!s.startsWith("SPECIES_")) {
        s = s.filterNot { it == '\'' || it == '’' || it == '.' }.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')
        if (s.isEmpty()) return ""
        s = "SPECIES_" + s.uppercase()
    }
    return s.replace(Regex("[^A-Z0-9_]"), "")
}

class ShowdownImport(val team: List<List<String>>, val notes: List<String>)

/**
 * Le um export do Showdown (ou blocos de um .party). [known] = SPECIES_ do projeto (vazio = nao confere);
 * [level] entra em quem nao tem Level.
 */
fun parseShowdown(text: String, known: Set<String>, level: Int): ShowdownImport {
    val groups = mutableListOf<List<String>>()
    var group = mutableListOf<String>()
    for (line in text.replace("\r", "").split('\n') + "") {
        if (TITLE.matches(line)) continue
        if (line.isNotBlank()) group.add(line.trim())
        else if (group.isNotEmpty()) {
            groups.add(group)
            group = mutableListOf()
        }
    }
    val team = mutableListOf<List<String>>()
    val notes = mutableListOf<String>()
    for (g in groups) {
        if (TRAINER_HEADER.containsMatchIn(g.first())) continue // cabecalho de bloco .party
        val m = parseMon(g)
        if (m.species.isEmpty()) continue
        val const = speciesConst(m.species)
        if (const.isEmpty() || (known.isNotEmpty() && const !in known)) {
            notes += "espécie desconhecida ignorada: ${m.species}"
            continue
        }
        if (m.ignored > 0) notes += "${m.ignored} linha(s) ignorada(s) em ${m.species}"
        if (m.level.isEmpty() && level > 0) m.level = level.toString()
        team += partyLines(m)
    }
    return ShowdownImport(team, notes)
}

/** "SUPER_POTION" -> "Super Potion". */
private fun constTitle(name: String) =
    name.split('_').filter { it.isNotEmpty() }.joinToString(" ") { it.lowercase().replaceFirstChar(Char::uppercase) }

private fun showName(s: String, prefix: String) = if (s.startsWith(prefix)) constTitle(s.removePrefix(prefix)) else s

private fun showdownMon(lines: List<String>): String? {
    val clean = lines.map { it.trim() }.filter { it.isNotEmpty() }
    if (clean.isEmpty()) return null
    val m = parseMon(clean)
    if (m.species.isEmpty()) return null
    var species = m.species
    if (species.startsWith("SPECIES_")) species = showName(species, "SPECIES_").replace(' ', '-')
    val out = mutableListOf(firstLine(m, species, showName(m.item, "ITEM_")))
    if (m.ability.isNotEmpty()) out += "Ability: " + showName(m.ability, "ABILITY_")
    if (m.level.isNotEmpty() && m.level != "100") out += "Level: ${m.level}"
    if (m.shiny.isNotEmpty()) out += "Shiny: ${m.shiny}"
    if (m.happiness.isNotEmpty()) out += "Happiness: ${m.happiness}"
    if (m.tera.isNotEmpty()) out += "Tera Type: " + showName(m.tera, "TYPE_")
    if (m.evs.isNotEmpty()) out += "EVs: " + formatStats(m.evs)
    if (m.nature.isNotEmpty()) out += showName(m.nature, "NATURE_") + " Nature"
    if (m.ivs.isNotEmpty()) out += "IVs: " + formatStats(m.ivs)
    m.moves.forEach { out += "- " + showName(it, "MOVE_") }
    return out.joinToString("\n")
}

/** O time no formato do Showdown, e quantos Pokemon sairam. */
fun toShowdown(team: List<List<String>>): Pair<String, Int> {
    val parts = team.mapNotNull(::showdownMon)
    return (if (parts.isEmpty()) "" else parts.joinToString("\n\n") + "\n") to parts.size
}

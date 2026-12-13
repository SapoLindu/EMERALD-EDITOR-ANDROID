package com.sapolindu.emeraldeditor.species

/*
 * Leitura e gravação de species_info (src/data/pokemon/species_info/gen_*_families.h),
 * golpes por nível (level_up_learnsets/gen_9.h) e texto da Pokédex.
 * Porta do speciesdata.cpp do Emerald Editor do PC. Sem dependência do Android.
 *
 * Regra de ouro (igual ao PC): só mexe nas linhas que mudaram, confere que o arquivo ainda
 * está como foi lido e, se algo não bate, lança erro SEM gravar nada.
 */

val STAT_KEYS = listOf("baseHP", "baseAttack", "baseDefense", "baseSpAttack", "baseSpDefense", "baseSpeed")
val STAT_LABELS = listOf("HP", "Ataque", "Defesa", "Atq. Esp.", "Def. Esp.", "Velocidade")
val EV_KEYS = listOf("evYield_HP", "evYield_Attack", "evYield_Defense", "evYield_SpAttack", "evYield_SpDefense", "evYield_Speed")
val EV_LABELS = listOf("EV HP", "EV Ataque", "EV Defesa", "EV Atq. Esp.", "EV Def. Esp.", "EV Velocidade")

val EGG_GROUPS = listOf(
    "EGG_GROUP_NONE", "EGG_GROUP_MONSTER", "EGG_GROUP_WATER_1", "EGG_GROUP_BUG", "EGG_GROUP_FLYING",
    "EGG_GROUP_FIELD", "EGG_GROUP_FAIRY", "EGG_GROUP_GRASS", "EGG_GROUP_HUMAN_LIKE", "EGG_GROUP_WATER_3",
    "EGG_GROUP_MINERAL", "EGG_GROUP_AMORPHOUS", "EGG_GROUP_WATER_2", "EGG_GROUP_DITTO", "EGG_GROUP_DRAGON",
    "EGG_GROUP_NO_EGGS_DISCOVERED",
)
val GROWTH_RATES = listOf(
    "GROWTH_MEDIUM_FAST", "GROWTH_ERRATIC", "GROWTH_FLUCTUATING", "GROWTH_MEDIUM_SLOW", "GROWTH_FAST", "GROWTH_SLOW",
)

data class EvoCond(val type: String, val args: List<String>)
data class Evo(val method: String, val param: String, val species: String, val conds: List<EvoCond> = emptyList())
data class LvlMove(val level: Int, val move: String)

/** Pokédex: categoria, altura (decímetros), peso (hectogramas) e descrição (linhas separadas por \n). */
data class Dex(
    val category: String, val height: Int, val weight: Int, val desc: String,
    val catEd: Boolean, val hEd: Boolean, val wEd: Boolean, val descEd: Boolean,
    val note: String,
)

/**
 * Uma espécie. [f] guarda os campos simples como texto, pela chave do .h (baseHP, catchRate, type1,
 * ability1, genderRatio...). [ed] = chaves que o editor consegue regravar com segurança.
 */
data class Species(
    val id: String, val file: String, val name: String, val index: Int,
    val dexSym: String, val dexNum: Int,
    val f: Map<String, String>, val ed: Set<String>,
    val evos: List<Evo>, val evoNote: String, val evoTrailComma: Boolean,
    val locked: String,
    val lvlName: String = "", val lvl: List<LvlMove>? = null, val lvlNote: String = "",
    val dex: Dex? = null,
) {
    fun stat(i: Int) = f[STAT_KEYS[i]]?.toIntOrNull() ?: 0
    val total: Int get() = STAT_KEYS.indices.sumOf { stat(it) }
    val type1: String get() = f["type1"].orEmpty()
    val type2: String get() = f["type2"].orEmpty()
}

// ---------------------------------------------------------------- utilidades

private fun norm(t: String) = t.replace("\r\n", "\n")

private fun parenDelta(l: String): Int {
    val s = l.substringBefore("//")
    return s.count { it == '(' } - s.count { it == ')' }
}

private fun splitTop(s: String): List<String> {
    val out = mutableListOf<String>()
    var depth = 0
    var from = 0
    for (i in s.indices) {
        when (s[i]) {
            '(', '{' -> depth++
            ')', '}' -> depth--
            ',' -> if (depth == 0) {
                out += s.substring(from, i).trim()
                from = i + 1
            }
        }
    }
    val last = s.substring(from).trim()
    if (last.isNotEmpty()) out += last
    return out
}

/** enum { PREFIX_A = n, PREFIX_B, ... } -> nome -> valor, como o C calcularia. */
fun parseEnum(text: String, startRe: Regex, prefix: String): Map<String, Int> {
    val out = LinkedHashMap<String, Int>()
    val itemRe = Regex("^($prefix\\w+)\\s*(?:=\\s*([^,]+?))?\\s*,?\\s*$")
    var inside = false
    var next = 0
    for (raw in norm(text).split('\n')) {
        val line = raw.substringBefore("//")
        if (!inside) {
            if (startRe.containsMatchIn(line)) inside = true
            continue
        }
        if ("};" in line) break
        val m = itemRe.find(line.trim()) ?: continue
        val v = m.groupValues[2].trim()
        if (v.isNotEmpty()) {
            val n = v.toIntOrNull() ?: if (v.startsWith("0x")) v.drop(2).toIntOrNull(16) else null
            if (n != null) next = n else out[v]?.let { next = it }
        }
        out[m.groupValues[1]] = next
        next++
    }
    return out
}

/** Constantes PREFIXO_* na ordem do arquivo, sem repetir. */
fun constList(text: String, prefix: String): List<String> {
    val re = Regex("^\\s*($prefix[A-Z0-9_]+)\\s*(?:=|,)")
    val seen = LinkedHashSet<String>()
    for (raw in norm(text).split('\n')) re.find(raw.substringBefore("//"))?.let { seen += it.groupValues[1] }
    return seen.toList()
}

/** Corpo de "enum NOME { ... };" */
fun enumBody(text: String, name: String): String {
    val t = norm(text)
    val s = Regex("\\benum\\s+$name\\b").find(t) ?: return ""
    val e = t.indexOf("};", s.range.last)
    return if (e < 0) "" else t.substring(s.range.last + 1, e)
}

fun typeConstants(pokemonH: String): List<String> {
    val out = mutableListOf<String>()
    var inside = false
    for (raw in norm(pokemonH).split('\n')) {
        val line = raw.substringBefore("//")
        if (!inside) {
            if (Regex("^\\s*TYPE_NONE\\b").containsMatchIn(line)) inside = true else continue
        }
        if ("NUMBER_OF_MON_TYPES" in line) break
        Regex("^\\s*(TYPE_\\w+)\\b").find(line)?.let { if (it.groupValues[1] !in out) out += it.groupValues[1] }
    }
    if (out.size < 2) {
        return listOf(
            "NONE", "NORMAL", "FIGHTING", "FLYING", "POISON", "GROUND", "ROCK", "BUG", "GHOST", "STEEL",
            "MYSTERY", "FIRE", "WATER", "GRASS", "ELECTRIC", "PSYCHIC", "ICE", "DRAGON", "DARK", "FAIRY", "STELLAR",
        ).map { "TYPE_$it" }
    }
    return out
}

// ---------------------------------------------------------------- bloco de uma espécie

internal class Blk(val s: Int, val e: Int)

private val ANY_START = Regex("^\\s*\\[SPECIES_\\w+]\\s*=")
private val BLK_END = Regex("^    \\},?\\s*$")

internal fun findBlock(lines: List<String>, id: String): Blk? {
    val startRe = Regex("^\\s*\\[" + Regex.escape(id) + "]\\s*=")
    val starts = lines.indices.filter { startRe.containsMatchIn(lines[it]) }
    if (starts.size != 1) return null
    val s = starts[0]
    for (i in s + 1 until lines.size) {
        if (BLK_END.containsMatchIn(lines[i])) return Blk(s, i)
        if (ANY_START.containsMatchIn(lines[i])) return null
    }
    return null
}

// ---------------------------------------------------------------- leitura

private val START = Regex("^\\s*\\[(SPECIES_\\w+)]\\s*=")
private val FIELD = Regex("""^\s*\.(\w+)\s*=\s*(.*?)\s*,\s*(?://.*)?$""")
private val EVO_START = Regex("""^\s*\.evolutions\s*=""")
private val TYPES_RE = Regex("""^MON_TYPES\(\s*(TYPE_\w+)\s*(?:,\s*(TYPE_\w+)\s*)?\)$""")
private val NAME_RE = Regex("""^_\("((?:[^"\\]|\\.)*)"\)$""")
private val EGG_RE = Regex("""^MON_EGG_GROUPS\(\s*(EGG_GROUP_\w+)\s*(?:,\s*(EGG_GROUP_\w+)\s*)?\)$""")
private val GENDER_RE = Regex("""^(?:MON_MALE|MON_FEMALE|MON_GENDERLESS|PERCENT_FEMALE\(\s*[0-9]+(?:\.[0-9]+)?\s*\))$""")
private val ABIL_RE = Regex("""^\{\s*(ABILITY_\w+)\s*,\s*(ABILITY_\w+)\s*(?:,\s*(ABILITY_\w+)\s*)?\}$""")

fun parseSpeciesFile(file: String, text: String, idx: Map<String, Int>, dexMap: Map<String, Int>): List<Species> {
    val lines = norm(text).split('\n')
    val out = mutableListOf<Species>()
    var inBlock = false
    var id = ""
    var fields = mutableListOf<Pair<String, String>>()
    var evoText = StringBuilder()
    var evoDepth = 0
    var evoCount = 0
    var evoOpen = false

    for (line in lines) {
        val sm = START.find(line)
        if (sm != null) {
            // espécie definida por macro numa linha só (Unown, Arceus...): não tem bloco para editar
            val rest = line.substring(sm.range.last + 1).trim()
            if (rest.isNotEmpty() && !rest.startsWith("{")) { inBlock = false; continue }
            inBlock = true
            id = sm.groupValues[1]
            fields = mutableListOf()
            evoText = StringBuilder()
            evoDepth = 0; evoCount = 0; evoOpen = false
            continue
        }
        if (!inBlock) continue
        if (BLK_END.containsMatchIn(line)) {
            out += build(file, id, fields, evoText.toString(), evoCount, evoOpen, idx, dexMap)
            inBlock = false
            continue
        }
        if (evoOpen) {
            evoText.append('\n').append(line)
            evoDepth += parenDelta(line)
            if (evoDepth <= 0) evoOpen = false
            continue
        }
        if (EVO_START.containsMatchIn(line)) {
            evoCount++
            evoText = StringBuilder(line)
            evoDepth = parenDelta(line)
            evoOpen = evoDepth > 0
            continue
        }
        FIELD.find(line)?.let { fields += it.groupValues[1] to it.groupValues[2] }
    }

    // ids repetidos (por #if/#else): fica o primeiro, travado
    val cnt = out.groupingBy { it.id }.eachCount()
    val seen = HashSet<String>()
    val result = mutableListOf<Species>()
    for (sp in out) {
        if (!seen.add(sp.id)) continue
        val n = cnt.getValue(sp.id)
        result += if (n > 1) sp.copy(
            ed = emptySet(),
            locked = "${sp.id} aparece $n vezes nos .h (por #if/#else): edite direto no .h.",
        ) else sp
    }
    return result
}

private fun build(
    file: String, id: String, fields: List<Pair<String, String>>,
    evoText: String, evoCount: Int, evoOpen: Boolean,
    idx: Map<String, Int>, dexMap: Map<String, Int>,
): Species {
    val tot = HashMap<String, Int>()
    val nums = HashMap<String, Int>()
    val first = HashMap<String, String>()
    for ((k, v) in fields) {
        tot[k] = (tot[k] ?: 0) + 1
        if (v.isNotEmpty() && v.all { it.isDigit() }) nums[k] = (nums[k] ?: 0) + 1
        if (k !in first) first[k] = v
    }
    val f = LinkedHashMap<String, String>()
    val ed = HashSet<String>()

    fun numeric(key: String, absentOk: Boolean = false) {
        val t = tot[key] ?: 0
        when {
            t == 1 && (nums[key] ?: 0) == 1 -> { f[key] = first.getValue(key); ed += key }
            t == 0 && absentOk -> { f[key] = "0"; ed += key }
            else -> f[key] = first[key].orEmpty()
        }
    }
    STAT_KEYS.forEach { numeric(it) }
    numeric("catchRate"); numeric("expYield")
    EV_KEYS.forEach { numeric(it, absentOk = true) }
    numeric("eggCycles")

    // friendship aceita número ou constante (STANDARD_FRIENDSHIP)
    f["friendship"] = first["friendship"].orEmpty()
    if (tot["friendship"] == 1 && Regex("^\\w+$").matches(f.getValue("friendship"))) ed += "friendship"

    f["growthRate"] = first["growthRate"].orEmpty()
    if (tot["growthRate"] == 1 && Regex("^GROWTH_\\w+$").matches(f.getValue("growthRate"))) ed += "growthRate"

    f["genderRatio"] = first["genderRatio"].orEmpty()
    if (tot["genderRatio"] == 1 && GENDER_RE.matches(f.getValue("genderRatio"))) ed += "genderRatio"

    val egg = EGG_RE.find(first["eggGroups"].orEmpty())
    if (tot["eggGroups"] == 1 && egg != null) {
        f["eggGroup1"] = egg.groupValues[1]
        f["eggGroup2"] = egg.groupValues[2].ifEmpty { egg.groupValues[1] }
        ed += "eggGroup1"; ed += "eggGroup2"
    } else {
        f["eggGroup1"] = ""; f["eggGroup2"] = ""
    }

    for (k in listOf("itemCommon", "itemRare")) {
        val t = tot[k] ?: 0
        val v = first[k].orEmpty()
        when {
            t == 1 && Regex("^ITEM_\\w+$").matches(v) -> { f[k] = v; ed += k }
            t == 0 -> { f[k] = "ITEM_NONE"; ed += k }
            else -> f[k] = v
        }
    }

    val ab = ABIL_RE.find(first["abilities"].orEmpty())
    if (tot["abilities"] == 1 && ab != null) {
        f["ability1"] = ab.groupValues[1]
        f["ability2"] = ab.groupValues[2]
        f["hiddenAbility"] = ab.groupValues[3].ifEmpty { "ABILITY_NONE" }
        ed += "ability1"; ed += "ability2"; ed += "hiddenAbility"
    } else {
        f["ability1"] = ""; f["ability2"] = ""; f["hiddenAbility"] = ""
    }

    val ty = TYPES_RE.find(first["types"].orEmpty())
    if (tot["types"] == 1 && ty != null) {
        f["type1"] = ty.groupValues[1]
        f["type2"] = ty.groupValues[2].ifEmpty { "TYPE_NONE" }
        ed += "type1"; ed += "type2"
    } else {
        f["type1"] = ""; f["type2"] = ""
    }

    val (evos, note, comma) = parseEvolutions(evoText, evoCount, evoOpen)
    if (note.isEmpty()) ed += "evos"

    val dexSym = first["natDexNum"]?.takeIf { it.startsWith("NATIONAL_DEX_") }.orEmpty()
    val name = first["speciesName"]?.let { NAME_RE.find(it)?.groupValues?.get(1) ?: it }
        ?.takeIf { it.isNotEmpty() } ?: id.removePrefix("SPECIES_")
    return Species(
        id = id, file = file, name = name, index = idx[id] ?: -1,
        dexSym = dexSym, dexNum = if (dexSym.isEmpty()) -1 else dexMap[dexSym] ?: -1,
        f = f, ed = ed, evos = evos, evoNote = note, evoTrailComma = comma, locked = "",
    )
}

// ---------------------------------------------------------------- evoluções

private fun parseEvoEntry(text: String): Evo? {
    val p = splitTop(text)
    if (p.size < 3 || p.size > 4) return null
    if (!p[0].startsWith("EVO_")) return null
    val conds = mutableListOf<EvoCond>()
    if (p.size == 4) {
        val c = p[3]
        if (!c.startsWith("CONDITIONS(")) return null
        val a = c.indexOf('(')
        val b = c.lastIndexOf(')')
        if (b <= a) return null
        for (one in splitTop(c.substring(a + 1, b))) {
            if (!one.startsWith("{") || !one.endsWith("}")) return null
            val q = splitTop(one.substring(1, one.length - 1))
            if (q.isEmpty() || !q[0].startsWith("IF_")) return null
            conds += EvoCond(q[0], q.drop(1))
        }
    }
    return Evo(p[0], p[1], p[2], conds)
}

/** (evoluções, motivo de não conseguir ler ("" = ok), havia vírgula depois da última entrada) */
private fun parseEvolutions(raw: String, count: Int, open: Boolean): Triple<List<Evo>, String, Boolean> {
    if (count == 0) return Triple(emptyList(), "", false)
    if (count > 1) return Triple(emptyList(), ".evolutions aparece $count vezes neste bloco.", false)
    if (open) return Triple(emptyList(), "o bloco .evolutions não fechou.", false)
    val lines = raw.split('\n')
    if (lines.any { it.trim().startsWith("#") }) {
        return Triple(emptyList(), "há #if/#endif no meio das evoluções: edite direto no .h.", false)
    }
    val body = lines.joinToString("\n") { it.substringBefore("//") }
    val s = body.indexOf("EVOLUTION(")
    if (s < 0) return Triple(emptyList(), "não achei EVOLUTION( no bloco.", false)
    val rest = body.substring(s + 10)
    val evos = mutableListOf<Evo>()
    var brace = 0
    var done = false
    var bad = false
    var comma = false
    val cur = StringBuilder()
    for (c in rest) {
        if (brace == 0) {
            when {
                c == '{' -> { brace = 1; cur.clear(); comma = false }
                c == ')' -> { done = true }
                c == ',' -> { if (evos.isNotEmpty()) comma = true }
                c.isWhitespace() -> {}
                else -> bad = true
            }
        } else {
            if (c == '{') brace++
            if (c == '}') {
                brace--
                if (brace == 0) {
                    val e = parseEvoEntry(cur.toString().trim())
                    if (e == null) bad = true else evos += e
                    continue
                }
            }
            cur.append(c)
        }
        if (bad || done) break
    }
    if (bad || brace != 0 || !done) {
        return Triple(emptyList(), "formato fora do padrão (macro desconhecida ou texto solto).", false)
    }
    return Triple(evos, "", comma)
}

private fun evoLine(e: Evo): String {
    val param = e.param.trim().ifEmpty { "0" }
    val sb = StringBuilder("{${e.method.trim()}, $param, ${e.species.trim()}")
    if (e.conds.isNotEmpty()) {
        sb.append(", CONDITIONS(")
        sb.append(e.conds.joinToString(", ") { c -> "{" + (listOf(c.type.trim()) + c.args.map { it.trim() }).joinToString(", ") + "}" })
        sb.append(")")
    }
    return sb.append("}").toString()
}

// ---------------------------------------------------------------- gravação do bloco da espécie

private fun scalarRe(key: String) = Regex("^(\\s*\\.$key\\s*=\\s*)(.*?)(\\s*,\\s*(?://.*)?)$")

/**
 * Devolve o texto do .h com as mudanças de [old] para [new] aplicadas na espécie.
 * Lança [IllegalStateException] (nada é gravado) se o arquivo não estiver como foi lido.
 */
fun applySpecies(text: String, old: Species, new: Species): String {
    check(new.locked.isEmpty()) { new.locked }
    val crlf = "\r\n" in text
    val lines = norm(text).split('\n').toMutableList()
    val blk = findBlock(lines, new.id)
        ?: error("${new.id}: bloco achado 0x ou mais de 1x em ${new.file}. Nada foi gravado.")
    val start = blk.s
    var end = blk.e
    val changedMsg = "${new.id}: o .h mudou fora do app. Toque em Recarregar. Nada foi gravado."

    fun hits(re: Regex) = (start..end).filter { re.containsMatchIn(lines[it]) }

    fun changed(key: String) = key in new.ed && new.f[key] != old.f[key]

    fun insertAfter(vararg anchors: Pair<Regex, Boolean>, line: (String) -> String): Boolean {
        // Boolean = true usa a ÚLTIMA ocorrência, false a primeira
        for ((re, last) in anchors) {
            val h = hits(re)
            if (h.isEmpty()) continue
            val at = if (last) h.last() else h.first()
            val indent = re.find(lines[at])!!.groupValues[1]
            lines.add(at + 1, line(indent))
            end++
            return true
        }
        return false
    }

    fun setScalar(key: String) {
        if (!changed(key)) return
        val re = scalarRe(key)
        val h = hits(re)
        val newV = new.f.getValue(key)
        if (h.size == 1) {
            val m = re.find(lines[h[0]])!!
            check(m.groupValues[2].trim() == old.f[key]) { changedMsg }
            lines[h[0]] = m.groupValues[1] + newV + m.groupValues[3]
        } else if (h.isEmpty() && (key.startsWith("evYield_") || key == "itemCommon" || key == "itemRare")) {
            if (newV == "0" || newV == "ITEM_NONE") return
            val ok = insertAfter(
                *buildList {
                    if (key == "itemRare") add(Regex("^(\\s*)\\.itemCommon\\s*=") to false)
                    add(Regex("^(\\s*)\\.evYield_\\w+\\s*=") to true)
                    add(Regex("^(\\s*)\\.expYield\\s*=") to false)
                }.toTypedArray(),
            ) { ind -> "$ind.$key = $newV," }
            check(ok) { "${new.id}: [$key] sem onde inserir. Nada foi gravado." }
        } else {
            error("${new.id}: [$key] achado ${h.size}x (esperado 1). Nada foi gravado.")
        }
    }

    for (k in STAT_KEYS) setScalar(k)
    for (k in listOf("catchRate", "expYield", "eggCycles", "friendship", "growthRate", "genderRatio")) setScalar(k)
    for (k in EV_KEYS) setScalar(k)
    for (k in listOf("itemCommon", "itemRare")) setScalar(k)

    // grupos de ovo: uma linha para os dois
    if (changed("eggGroup1") || changed("eggGroup2")) {
        val re = Regex("^(\\s*\\.eggGroups\\s*=\\s*)MON_EGG_GROUPS\\(\\s*(EGG_GROUP_\\w+)\\s*(?:,\\s*(EGG_GROUP_\\w+)\\s*)?\\)(\\s*,.*)$")
        val h = hits(re)
        check(h.size == 1) { "${new.id}: [eggGroups] achado ${h.size}x (esperado 1). Nada foi gravado." }
        val m = re.find(lines[h[0]])!!
        check(m.groupValues[2] == old.f["eggGroup1"] && m.groupValues[3].ifEmpty { m.groupValues[2] } == old.f["eggGroup2"]) { changedMsg }
        lines[h[0]] = m.groupValues[1] + "MON_EGG_GROUPS(${new.f["eggGroup1"]}, ${new.f["eggGroup2"]})" + m.groupValues[4]
    }

    // habilidades: uma linha para as três
    if (changed("ability1") || changed("ability2") || changed("hiddenAbility")) {
        val re = Regex("^(\\s*\\.abilities\\s*=\\s*)\\{([^}]*)}(\\s*,.*)$")
        val h = hits(re)
        check(h.size == 1) { "${new.id}: [abilities] achado ${h.size}x (esperado 1). Nada foi gravado." }
        val m = re.find(lines[h[0]])!!
        val cur = m.groupValues[2].split(',').map { it.trim() }
        check(
            cur.getOrElse(0) { "" } == old.f["ability1"] && cur.getOrElse(1) { "" } == old.f["ability2"] &&
                cur.getOrElse(2) { "ABILITY_NONE" } == old.f["hiddenAbility"],
        ) { changedMsg }
        lines[h[0]] = m.groupValues[1] + "{ ${new.f["ability1"]}, ${new.f["ability2"]}, ${new.f["hiddenAbility"]} }" + m.groupValues[3]
    }

    if (changed("type1") || changed("type2")) {
        val re = Regex("^(\\s*\\.types\\s*=\\s*MON_TYPES\\()([^)]*)(\\)\\s*,.*)$")
        val h = hits(re)
        check(h.size == 1) { "${new.id}: [.types] achado ${h.size}x (esperado 1). Nada foi gravado." }
        val m = re.find(lines[h[0]])!!
        val oldT = if (old.type2.isEmpty() || old.type2 == "TYPE_NONE") old.type1 else "${old.type1}, ${old.type2}"
        check(m.groupValues[2].trim() == oldT) { changedMsg }
        val one = new.type2.isEmpty() || new.type2 == "TYPE_NONE"
        lines[h[0]] = m.groupValues[1] + (if (one) new.type1 else "${new.type1}, ${new.type2}") + m.groupValues[3]
    }

    // evoluções: regrava o bloco inteiro quando mudou
    if ("evos" in new.ed && (new.evos != old.evos)) {
        for (e in new.evos) {
            check(e.method.isNotBlank() && e.species.isNotBlank()) { "${new.id}: preencha método e espécie de todas as evoluções. Nada foi gravado." }
            for (c in e.conds) {
                check(c.type.isNotBlank()) { "${new.id}: condição sem tipo. Nada foi gravado." }
                check(c.args.all { it.isNotBlank() }) { "${new.id}: condição ${c.type} com argumento vazio. Nada foi gravado." }
            }
        }
        val h = hits(EVO_START)
        check(h.size <= 1) { "${new.id}: .evolutions aparece ${h.size}x. Nada foi gravado." }
        var a = -1
        var b = -1
        var indent = "        "
        if (h.size == 1) {
            a = h[0]
            var depth = 0
            b = a
            for (i in a..end) {
                depth += parenDelta(lines[i])
                b = i
                if (depth <= 0) break
            }
            val (cur, note, _) = parseEvolutions(lines.subList(a, b + 1).joinToString("\n"), 1, false)
            check(note.isEmpty() && cur == old.evos) { changedMsg }
            indent = lines[a].takeWhile { it.isWhitespace() }
        }
        val nl = mutableListOf<String>()
        if (new.evos.isNotEmpty()) {
            nl += "$indent.evolutions = EVOLUTION("
            new.evos.forEachIndexed { i, e ->
                val comma = i + 1 < new.evos.size || new.evoTrailComma
                nl += "$indent    " + evoLine(e) + if (comma) "," else ""
            }
            nl += "$indent),"
        }
        if (h.size == 1) {
            for (k in b downTo a) lines.removeAt(k)
            lines.addAll(a, nl)
            end += nl.size - (b - a + 1)
        } else if (nl.isNotEmpty()) {
            lines.addAll(end, nl)
            end += nl.size
        }
    }
    return lines.joinToString(if (crlf) "\r\n" else "\n")
}

// ---------------------------------------------------------------- golpes por nível

private class LvlTbl(val h: Int, val end: Int, val moves: List<LvlMove>, val lock: String)

private val LVL_MOVE = Regex("""^LEVEL_UP_MOVE\(\s*(\d+)\s*,\s*(MOVE_\w+)\s*\)\s*,?$""")

private fun parseLvlTable(lines: List<String>, name: String): LvlTbl? {
    val head = Regex("^\\s*static\\s+const\\s+struct\\s+LevelUpMove\\s+" + Regex.escape(name) + "\\s*\\[]\\s*=\\s*\\{\\s*$")
    val hs = lines.indices.filter { head.containsMatchIn(lines[it]) }
    if (hs.size != 1) return null
    val h = hs[0]
    val moves = mutableListOf<LvlMove>()
    var lock = ""
    var sawEnd = false
    for (j in h + 1 until lines.size) {
        val s = lines[j].trim()
        if (s == "};") return if (lock.isEmpty()) LvlTbl(h, j, moves, "") else LvlTbl(h, -1, emptyList(), lock)
        if (s.isEmpty() || lock.isNotEmpty()) continue
        if (s == "LEVEL_UP_END" || s == "LEVEL_UP_END,") { sawEnd = true; continue }
        val m = LVL_MOVE.find(s)
        if (m == null) { lock = "linha fora do padrão na tabela (comentário, #if ou macro): ${s.take(50)}"; continue }
        if (sawEnd) { lock = "há golpes depois do LEVEL_UP_END."; continue }
        moves += LvlMove(m.groupValues[1].toInt(), m.groupValues[2])
    }
    return LvlTbl(h, -1, emptyList(), "não achei o fim da tabela (};).")
}

/** Nome da tabela de golpes (sXLevelUpLearnset) da espécie, ou o motivo de não dar para editar. */
fun lvlNameOf(speciesText: String, id: String): Pair<String, String> {
    val lines = norm(speciesText).split('\n')
    val b = findBlock(lines, id) ?: return "" to "não achei o bloco da espécie."
    val re = Regex("^\\s*\\.levelUpLearnset\\s*=\\s*(s\\w+LevelUpLearnset)\\s*,")
    var name = ""
    var matches = 0
    var mentions = 0
    for (i in b.s..b.e) {
        if ("levelUpLearnset" in lines[i]) mentions++
        re.find(lines[i])?.let { matches++; name = it.groupValues[1] }
    }
    if (matches != 1 || mentions != 1) return "" to "a espécie não tem um .levelUpLearnset simples (ou vem de macro)."
    return name to ""
}

/** Lê a tabela [name] do gen_9.h. Devolve (golpes, motivo de bloqueio). */
fun loadLvl(gen9Text: String, name: String): Pair<List<LvlMove>?, String> {
    val t = parseLvlTable(norm(gen9Text).split('\n'), name)
        ?: return null to "a tabela $name não foi achada (ou aparece mais de uma vez) no gen_9.h."
    return if (t.lock.isNotEmpty()) null to t.lock else t.moves to ""
}

fun applyLvl(gen9Text: String, name: String, old: List<LvlMove>, new: List<LvlMove>): String {
    for (m in new) {
        check(m.move.startsWith("MOVE_")) { "$name: escolha um golpe em todas as linhas. Nada foi gravado." }
        check(m.level in 0..100) { "$name: nível fora de 0 a 100. Nada foi gravado." }
    }
    val crlf = "\r\n" in gen9Text
    val lines = norm(gen9Text).split('\n').toMutableList()
    val t = parseLvlTable(lines, name) ?: error("$name: tabela não achada (ou repetida) no gen_9.h. Nada foi gravado.")
    check(t.lock.isEmpty() && t.end >= 0) { "$name: a tabela no .h está fora do padrão (${t.lock}). Nada foi gravado." }
    check(t.moves == old) { "$name: o arquivo mudou desde que foi lido. Toque em Recarregar. Nada foi gravado." }
    val body = new.sortedBy { it.level }.map { "    LEVEL_UP_MOVE(${it.level.toString().padStart(2)}, ${it.move})," } + "    LEVEL_UP_END"
    for (k in t.end - 1 downTo t.h + 1) lines.removeAt(k)
    lines.addAll(t.h + 1, body)
    return lines.joinToString(if (crlf) "\r\n" else "\n")
}

// ---------------------------------------------------------------- Pokédex

private fun unesc(s: String): String {
    val o = StringBuilder()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '\\' && i + 1 < s.length) {
            val n = s[i + 1]
            if (n == 'n') { o.append('\n'); i += 2; continue }
            if (n == '"' || n == '\\') { o.append(n); i += 2; continue }
        }
        o.append(c); i++
    }
    return o.toString()
}

private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

private val CAT_RE = Regex("""^(\s*\.categoryName\s*=\s*_\(\s*)"((?:[^"\\]|\\.)*)"(\s*\)\s*,.*)$""")
private fun numRe(key: String) = Regex("^(\\s*\\.$key\\s*=\\s*)(\\d+)(\\s*,.*)$")

/** COMPOUND_STRING("..." "...") a partir da linha j. Devolve (linha do ')' final, texto). */
private fun parseDesc(lines: List<String>, j: Int): Pair<Int, String>? {
    val p = lines[j].indexOf("COMPOUND_STRING(")
    if (p < 0) return null
    var depth = 1
    var inStr = false
    val cur = StringBuilder()
    val all = StringBuilder()
    var i = j
    while (i < lines.size && i - j <= 40) {
        val l = lines[i]
        var c = if (i == j) p + 16 else 0
        while (c < l.length) {
            val ch = l[c]
            if (inStr) {
                if (ch == '\\' && c + 1 < l.length) { cur.append(ch).append(l[c + 1]); c += 2; continue }
                if (ch == '"') { inStr = false; all.append(cur); cur.clear(); c++; continue }
                cur.append(ch); c++
                continue
            }
            if (ch == '"') inStr = true
            else if (ch == '(') depth++
            else if (ch == ')') {
                depth--
                if (depth == 0) return i to unesc(all.toString())
            } else if (ch == '/' && c + 1 < l.length && l[c + 1] == '/') break
            else if (!ch.isWhitespace()) return null
            c++
        }
        if (inStr) return null
        i++
    }
    return null
}

private fun keyLine(lines: List<String>, b: Blk, key: String): Pair<Int, String> {
    val re = Regex("^\\s*\\.$key\\s*=")
    val h = (b.s..b.e).filter { re.containsMatchIn(lines[it]) }
    return when {
        h.isEmpty() -> -1 to "a espécie não define .$key no próprio bloco."
        h.size > 1 -> -1 to ".$key aparece mais de uma vez no bloco."
        else -> h[0] to ""
    }
}

fun loadDex(speciesText: String, id: String): Dex {
    val lines = norm(speciesText).split('\n')
    val b = findBlock(lines, id) ?: return Dex("", 0, 0, "", false, false, false, false, "não achei o bloco da espécie.")
    val notes = mutableListOf<String>()
    var category = ""; var catEd = false
    var height = 0; var hEd = false
    var weight = 0; var wEd = false
    var desc = ""; var descEd = false

    val (ci, cWhy) = keyLine(lines, b, "categoryName")
    if (ci >= 0) {
        val m = CAT_RE.find(lines[ci])
        if (m != null) { category = unesc(m.groupValues[2]); catEd = true } else notes += "categoria em formato não suportado."
    } else notes += cWhy
    for (key in listOf("height", "weight")) {
        val (li, why) = keyLine(lines, b, key)
        if (li < 0) { notes += why; continue }
        val m = numRe(key).find(lines[li])
        if (m == null) { notes += ".$key não é um número simples."; continue }
        if (key == "height") { height = m.groupValues[2].toInt(); hEd = true } else { weight = m.groupValues[2].toInt(); wEd = true }
    }
    val (di, dWhy) = keyLine(lines, b, "description")
    if (di >= 0) {
        val r = parseDesc(lines, di)
        if (r != null) { desc = r.second; descEd = true } else {
            val sh = Regex("^\\s*\\.description\\s*=\\s*(\\w+)\\s*,").find(lines[di])
            notes += if (sh != null) "a descrição usa o texto compartilhado ${sh.groupValues[1]} (somente leitura)." else "descrição em formato não suportado."
        }
    } else notes += dWhy
    return Dex(category, height, weight, desc, catEd, hEd, wEd, descEd, notes.joinToString(" "))
}

fun applyDex(text: String, id: String, old: Dex, new: Dex): String {
    if (old == new) return text
    val crlf = "\r\n" in text
    var lines = norm(text).split('\n').toMutableList()
    val b = findBlock(lines, id) ?: error("$id: bloco da espécie não achado. Nada foi gravado.")
    val msg = "$id: a Pokédex mudou fora do app. Toque em Recarregar. Nada foi gravado."
    if (new.catEd && new.category != old.category) {
        val (ci, why) = keyLine(lines, b, "categoryName")
        check(ci >= 0) { "$id: $why Nada foi gravado." }
        val m = CAT_RE.find(lines[ci]) ?: error("$id: categoria em formato inesperado. Nada foi gravado.")
        check(unesc(m.groupValues[2]) == old.category) { msg }
        lines[ci] = m.groupValues[1] + "\"" + esc(new.category) + "\"" + m.groupValues[3]
    }
    for (key in listOf("height", "weight")) {
        val ed = if (key == "height") new.hEd else new.wEd
        val ov = if (key == "height") old.height else old.weight
        val nv = if (key == "height") new.height else new.weight
        if (!ed || ov == nv) continue
        val (li, why) = keyLine(lines, b, key)
        check(li >= 0) { "$id: $why Nada foi gravado." }
        val m = numRe(key).find(lines[li]) ?: error("$id: .$key em formato inesperado. Nada foi gravado.")
        check(m.groupValues[2].toInt() == ov) { msg }
        lines[li] = m.groupValues[1] + nv + m.groupValues[3]
    }
    if (new.descEd && new.desc != old.desc) {
        val (di, why) = keyLine(lines, b, "description")
        check(di >= 0) { "$id: $why Nada foi gravado." }
        val (k, cur) = parseDesc(lines, di) ?: error("$id: descrição em formato inesperado. Nada foi gravado.")
        check(cur == old.desc) { msg }
        val indent = lines[di].takeWhile { it.isWhitespace() }
        val nl = mutableListOf<String>()
        if (new.desc.isEmpty()) {
            nl += "$indent.description = COMPOUND_STRING(\"\"),"
        } else {
            nl += "$indent.description = COMPOUND_STRING("
            val parts = new.desc.split('\n')
            parts.forEachIndexed { i, p ->
                nl += "$indent    \"" + esc(p) + (if (i == parts.lastIndex) "\")," else "\\n\"")
            }
        }
        lines = (lines.subList(0, di) + nl + lines.subList(k + 1, lines.size)).toMutableList()
    }
    return lines.joinToString(if (crlf) "\r\n" else "\n")
}

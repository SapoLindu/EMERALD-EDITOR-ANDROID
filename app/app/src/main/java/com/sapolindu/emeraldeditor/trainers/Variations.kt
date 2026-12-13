package com.sapolindu.emeraldeditor.trainers

/**
 * Aba Variações (porta de varmon_* do desktop).
 * Variação = Pokémon completo que substitui o slot N do time quando a condição (var op valor [E var2 op2 valor2]) bate.
 * Grava em src/data/trainer_var_mons.json (fonte) e src/data/trainer_var_mons.h (gerado) no MESMO formato do editor de PC.
 * Este arquivo não usa nada do Android: o que dá pra testar na JVM está aqui.
 */
class VarError(message: String) : Exception(message)

val VAR_OPS = listOf("==", "!=", "<", "<=", ">", ">=")
private val VAR_OPS_C = listOf("TVM_EQ", "TVM_NE", "TVM_LT", "TVM_LE", "TVM_GT", "TVM_GE")
const val VAR_TOTAL = 25
val VAR_DIFFS = listOf("Easy", "Normal", "Hard")
val VAR_DIFF_LABELS = mapOf("Easy" to "Fácil", "Normal" to "Médio", "Hard" to "Difícil")
val VAR_NAMES = (1..VAR_TOTAL).map { "VAR_TRAINER_MON_%02d".format(it) }
private val VAR_TYPES = ("Normal Fighting Flying Poison Ground Rock Bug Ghost Steel Fire Water Grass Electric " +
    "Psychic Ice Dragon Dark Fairy Stellar").split(" ")
val VAR_NATURES = ("Hardy Lonely Brave Adamant Naughty Bold Docile Relaxed Impish Lax Timid Hasty Serious " +
    "Jolly Naive Modest Mild Quiet Bashful Rash Calm Gentle Sassy Careful Quirky").split(" ")

/** Dificuldade de um bloco .party: vazio = Normal. */
fun normDifficulty(v: String): String = when (v.trim().lowercase()) {
    "easy" -> "Easy"
    "normal", "medium", "" -> "Normal"
    "hard" -> "Hard"
    else -> v.trim()
}

fun Block.difficulty(): String = normDifficulty(parts[0].get("Difficulty"))

data class VarEntry(
    val enabled: Boolean = true,
    val replaces: Int = 0,
    val varA: String = "",
    val opA: String = "==",
    val valueA: Int = 0,
    val varB: String = "",
    val opB: String = "==",
    val valueB: Int = 0,
    /** Pokémon completo, nas mesmas linhas do .party (o mesmo formato que a aba Time edita). */
    val mon: List<String> = listOf(""),
)

/** Estado de leitura da aba: tried = já tentou ler; error = motivo de edição/gravação bloqueadas. */
data class VarInfo(
    val tried: Boolean = false,
    val error: String = "",
    val defined: List<String> = emptyList(),
    val existing: List<String> = emptyList(),
)

/** dificuldade -> variações, na ordem de prioridade (a primeira que bater vale). */
typealias VarTrainer = Map<String, List<VarEntry>>
/** TRAINER_ID -> variações */
typealias VarData = Map<String, VarTrainer>

// ---------------------------------------------------------------- JSON mínimo (sem org.json)

object Json {
    fun parse(text: String): Any? {
        val p = Reader(text)
        p.ws()
        val v = p.value()
        p.ws()
        if (p.i != text.length) p.fail("texto sobrando")
        return v
    }

    private class Reader(val s: String) {
        var i = 0
        fun fail(why: String): Nothing = throw IllegalArgumentException("$why na posição $i")
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            if (i >= s.length) fail("fim inesperado")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) num() else fail("caractere inesperado '$c'")
            }
        }
        fun lit(w: String, v: Any?): Any? {
            if (!s.startsWith(w, i)) fail("valor inválido")
            i += w.length
            return v
        }
        fun num(): Any {
            val st = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            val t = s.substring(st, i)
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: fail("número inválido")
        }
        fun str(): String {
            i++
            val b = StringBuilder()
            while (true) {
                if (i >= s.length) fail("texto sem fim")
                val c = s[i++]
                when (c) {
                    '"' -> return b.toString()
                    '\\' -> {
                        if (i >= s.length) fail("escape sem fim")
                        when (val e = s[i++]) {
                            'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r')
                            'b' -> b.append('\b'); 'f' -> b.append('\u000C')
                            'u' -> {
                                if (i + 4 > s.length) fail("\\u inválido")
                                b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4
                            }
                            else -> b.append(e)
                        }
                    }
                    else -> b.append(c)
                }
            }
        }
        fun arr(): List<Any?> {
            i++
            val out = mutableListOf<Any?>()
            ws()
            if (s.getOrNull(i) == ']') { i++; return out }
            while (true) {
                ws(); out += value(); ws()
                when (s.getOrNull(i++)) { ',' -> continue; ']' -> return out; else -> fail("esperava , ou ]") }
            }
        }
        fun obj(): Map<String, Any?> {
            i++
            val out = linkedMapOf<String, Any?>()
            ws()
            if (s.getOrNull(i) == '}') { i++; return out }
            while (true) {
                ws()
                if (s.getOrNull(i) != '"') fail("esperava chave")
                val k = str(); ws()
                if (s.getOrNull(i++) != ':') fail("esperava :")
                ws(); out[k] = value(); ws()
                when (s.getOrNull(i++)) { ',' -> continue; '}' -> return out; else -> fail("esperava , ou }") }
            }
        }
    }

    /** indent = 0 -> compacto. Chaves em ordem alfabética, como o QJsonDocument do editor de PC. */
    fun write(v: Any?, indent: Int = 4): String = StringBuilder().also { put(it, v, indent, 0) }.toString()

    private fun quote(b: StringBuilder, s: String) {
        b.append('"')
        for (c in s) when {
            c == '"' -> b.append("\\\"")
            c == '\\' -> b.append("\\\\")
            c == '\n' -> b.append("\\n")
            c == '\r' -> b.append("\\r")
            c == '\t' -> b.append("\\t")
            c < ' ' -> b.append("\\u%04x".format(c.code))
            else -> b.append(c)
        }
        b.append('"')
    }

    private fun put(b: StringBuilder, v: Any?, ind: Int, level: Int) {
        val nl = if (ind > 0) "\n" + " ".repeat(ind * (level + 1)) else ""
        val end = if (ind > 0) "\n" + " ".repeat(ind * level) else ""
        when (v) {
            null -> b.append("null")
            is String -> quote(b, v)
            is Boolean -> b.append(v)
            is Double -> b.append(if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString())
            is Number -> b.append(v.toString())
            is Map<*, *> -> {
                if (v.isEmpty()) { b.append("{}"); return }
                b.append('{')
                v.entries.sortedBy { it.key.toString() }.forEachIndexed { n, e ->
                    if (n > 0) b.append(',')
                    b.append(nl); quote(b, e.key.toString()); b.append(if (ind > 0) ": " else ":")
                    put(b, e.value, ind, level + 1)
                }
                b.append(end).append('}')
            }
            is List<*> -> {
                if (v.isEmpty()) { b.append("[]"); return }
                b.append('[')
                v.forEachIndexed { n, x ->
                    if (n > 0) b.append(',')
                    b.append(nl); put(b, x, ind, level + 1)
                }
                b.append(end).append(']')
            }
            else -> quote(b, v.toString())
        }
    }
}

@Suppress("UNCHECKED_CAST")
private fun asMap(x: Any?): Map<String, Any?>? = x as? Map<String, Any?>
private fun jStr(x: Any?): String = when (x) { is String -> x; is Number -> x.toInt().toString(); else -> "" }
private fun jInt(x: Any?): Int = (x as? Number)?.toInt() ?: 0

// ---------------------------------------------------------------- Pokémon <-> JSON (mesmos campos do PartyMon do PC)

private val KV = Regex("""^([A-Za-z][A-Za-z ]*?)\s*:\s*(.*)$""")
private val KNOWN_KEYS = setOf("level", "ability", "ivs", "evs", "ball", "happiness", "shiny", "dynamax level", "gigantamax", "tera type", "nature")
private val NATURE_LINE = Regex("""^(\S+)\s+Nature$""", RegexOption.IGNORE_CASE)

/** Linhas que a aba Time não entende: ficam guardadas (como o "extra" do PC) e voltam iguais. */
private fun extraLines(m: List<String>): List<String> = m.drop(1).map { it.trim() }.filter { l ->
    when {
        l.isEmpty() || l.startsWith("-") -> false
        else -> {
            val kv = KV.find(l)
            if (kv != null) kv.groupValues[1].lowercase() !in KNOWN_KEYS else !NATURE_LINE.matches(l)
        }
    }
}

fun monToJson(mon: List<String>): Map<String, Any?> {
    val m = mon.ifEmpty { listOf("") }
    val h = m.head
    val mv = m.moves.toMutableList()
    while (mv.size < 4) mv += ""
    return mapOf(
        "nick" to h.nick, "species" to h.species, "gender" to h.gender, "item" to h.item,
        "level" to m.get("Level").trim(), "ability" to m.get("Ability").trim(), "nature" to m.nature.trim(),
        "ball" to m.get("Ball").trim(), "happiness" to m.get("Happiness").trim(), "shiny" to m.get("Shiny").trim(),
        "dynamax" to m.get("Dynamax Level").trim(), "gmax" to m.get("Gigantamax").trim(), "tera" to m.get("Tera Type").trim(),
        "moves" to mv, "extra" to extraLines(m),
        "ivs" to parseStats(m.get("IVs")), "evs" to parseStats(m.get("EVs")),
    )
}

private fun statsFrom(x: Any?): Map<String, Int> =
    asMap(x).orEmpty().mapValues { jInt(it.value) }.filterKeys { it in STATS }

fun monFromJson(o: Map<String, Any?>): List<String> {
    fun s(k: String) = jStr(o[k]).trim()
    val out = listOf("").setHead(Head(species = s("species"), nick = s("nick"), gender = s("gender"), item = s("item"))).toMutableList()
    fun add(k: String, v: String) { if (v.isNotEmpty()) out += "$k: $v" }
    add("Level", s("level")); add("Ability", s("ability")); add("Ball", s("ball")); add("Happiness", s("happiness"))
    add("Shiny", s("shiny")); add("Dynamax Level", s("dynamax")); add("Gigantamax", s("gmax")); add("Tera Type", s("tera"))
    val evs = formatStats(statsFrom(o["evs"]))
    if (evs.isNotEmpty()) out += "EVs: $evs"
    if (s("nature").isNotEmpty()) out += "${s("nature")} Nature"
    val ivs = formatStats(statsFrom(o["ivs"]))
    if (ivs.isNotEmpty()) out += "IVs: $ivs"
    (o["extra"] as? List<*>).orEmpty().map { jStr(it).trim() }.filter { it.isNotEmpty() }.forEach { out += it }
    (o["moves"] as? List<*>).orEmpty().map { jStr(it).trim() }.filter { it.isNotEmpty() }.forEach { out += "- $it" }
    return out
}

private fun entryToJson(e: VarEntry): Map<String, Any?> = mapOf(
    "enabled" to e.enabled, "replaces" to e.replaces,
    "var" to e.varA, "op" to e.opA, "value" to e.valueA,
    "var2" to e.varB, "op2" to e.opB, "value2" to e.valueB,
    "mon" to monToJson(e.mon),
)

private fun entryFromJson(o: Map<String, Any?>) = VarEntry(
    enabled = (o["enabled"] as? Boolean) ?: true,
    replaces = jInt(o["replaces"]),
    varA = jStr(o["var"]), opA = jStr(o["op"]).ifEmpty { "==" }, valueA = jInt(o["value"]),
    varB = jStr(o["var2"]), opB = jStr(o["op2"]).ifEmpty { "==" }, valueB = jInt(o["value2"]),
    mon = monFromJson(asMap(o["mon"]).orEmpty()),
)

private fun trainerToJson(tr: VarTrainer): Map<String, Any?> =
    tr.filterValues { it.isNotEmpty() }.mapValues { (_, l) -> l.map(::entryToJson) }

/** Texto compacto e canônico, usado só para saber se algo mudou. */
fun varTrainerKey(tr: VarTrainer?): String = Json.write(trainerToJson(tr.orEmpty()), 0)

fun varDataToJson(data: VarData): String {
    val root = linkedMapOf<String, Any?>()
    for ((tid, tr) in data) { val j = trainerToJson(tr); if (j.isNotEmpty()) root[tid] = j }
    return Json.write(root, 4) + "\n"
}

fun parseVarJson(text: String): VarData {
    val root = try { asMap(Json.parse(text)) } catch (e: Exception) {
        throw VarError("trainer_var_mons.json inválido (${e.message}).")
    } ?: throw VarError("trainer_var_mons.json inválido (não é um objeto).")
    val out = linkedMapOf<String, VarTrainer>()
    for ((tid, dd) in root) {
        val tr = linkedMapOf<String, List<VarEntry>>()
        for ((d, arr) in asMap(dd).orEmpty()) {
            val list = arr as? List<*>
                ?: throw VarError("trainer_var_mons.json está no formato antigo ($tid/$d); abra uma vez no Python para migrar.")
            val entries = list.map { entryFromJson(asMap(it).orEmpty()) }
            if (entries.isNotEmpty()) tr[d] = entries
        }
        if (tr.isNotEmpty()) out[tid] = tr
    }
    return out
}

// ---------------------------------------------------------------- vars.h

fun varsDefined(text: String): List<String> =
    VAR_NAMES.filter { Regex("#define\\s+$it\\b").containsMatchIn(text) }

/** Vars do jogo que podem ser usadas como condição (só leitura: faixa 0x4000..0x7FFF, fora as nossas). */
fun varsExisting(text: String): List<String> {
    val out = mutableListOf<String>()
    val rx = Regex("(?m)^[ \\t]*#define[ \\t]+(VAR_\\w+)[ \\t]+(0x[0-9A-Fa-f]+)\\b")
    for (m in rx.findAll(text)) {
        val n = m.groupValues[1]
        val v = m.groupValues[2].substring(2).toLongOrNull(16) ?: continue
        if (n in VAR_NAMES || n in out || "UNUSED" in n || n.startsWith("VAR_TEMP_")) continue
        if (v in 0x4000 until 0x8000) out += n
    }
    return out
}

private fun hex(v: Long) = "0x%04X".format(v)

/** Cria VAR_TRAINER_MON_01..25 antes de VARS_END e sobe o VARS_END. Devolve (novo texto, log). */
fun varsCreateText(text: String, allInclude: () -> String): Pair<String, List<String>> {
    val crlf = "\r\n" in text
    val t = text.replace("\r\n", "\n")
    val need = VAR_NAMES.filter { it !in varsDefined(t) }
    if (need.isEmpty()) return text to listOf("[ok] as 25 vars já existem")
    val mm = Regex("(?m)^([ \\t]*#define[ \\t]+VARS_END[ \\t]+)(0x[0-9A-Fa-f]+)([^\\n]*)$").find(t)
        ?: throw VarError("VARS_END não está em formato hexadecimal - nada foi alterado")
    val end = mm.groupValues[2].substring(2).toLong(16)
    val all = allInclude()
    val lim = Regex("#define[ \\t]+SPECIAL_VARS_START[ \\t]+(0x[0-9A-Fa-f]+)").find(all)
        ?.groupValues?.get(1)?.substring(2)?.toLong(16) ?: 0x8000L
    val count = Regex("#define[ \\t]+VARS_COUNT[ \\t]+([^\\n]+)").find(all)
    if (count == null || "VARS_END" !in count.groupValues[1]) {
        throw VarError("VARS_COUNT não é derivado de VARS_END (${count?.groupValues?.get(1)?.trim() ?: "não achei"}) - nada foi alterado")
    }
    val newEnd = end + need.size
    if (newEnd >= lim) throw VarError("sem espaço: ${hex(newEnd)} bateria em SPECIAL_VARS_START (${hex(lim)})")
    for (v in end + 1..newEnd) {
        if (Regex("#define[ \\t]+VAR_\\w+[ \\t]+${hex(v)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(all)) {
            throw VarError("${hex(v)} já está em uso por outra VAR_ - nada foi alterado")
        }
    }
    val lines = need.withIndex().joinToString("") { (k, n) -> "#define ${n.padEnd(34)} ${hex(end + 1 + k)}\n" }
    val nt = t.substring(0, mm.range.first) + lines + mm.groupValues[1] + hex(newEnd) + mm.groupValues[3] + t.substring(mm.range.last + 1)
    val log = need.withIndex().map { (k, n) -> "[ok] $n = ${hex(end + 1 + k)}" } +
        "[ok] VARS_END ${hex(end)} -> ${hex(newEnd)} (SaveBlock1 cresceu ${2 * need.size} bytes)"
    return (if (crlf) nt.replace("\n", "\r\n") else nt) to log
}

// ---------------------------------------------------------------- struct TrainerMon / constantes

class VarConsts(
    val species: Set<String>, val items: Set<String>, val moves: Set<String>,
    val abilities: Set<String>, val natures: Set<String>,
    /** corpo de "struct TrainerMon { ... };" lido de include/ */
    val tmonBody: String,
    val hasSymbol: (String) -> Boolean,
)

val TMON_REGEX = Regex("struct\\s+TrainerMon\\s*\\n?\\s*\\{(.*?)\\n\\};", RegexOption.DOT_MATCHES_ALL)

private fun statConst(k: String) = when (k) {
    "HP" -> "STAT_HP"; "Atk" -> "STAT_ATK"; "Def" -> "STAT_DEF"; "Spe" -> "STAT_SPEED"; "SpA" -> "STAT_SPATK"; else -> "STAT_SPDEF"
}
private fun yes(s: String) = s.trim().lowercase().let { it == "yes" || it == "true" || it == "1" }
private val DIGITS = Regex("^[0-9]+$")

/** Porta de varmon_c_mon: o Pokémon da variação como corpo de um "static const struct TrainerMon". */
fun varCMon(c: VarConsts, mon: List<String>, where: String, warns: MutableList<String>): String {
    if (c.tmonBody.isEmpty()) throw VarError("não achei struct TrainerMon em include/ - não sei quais campos existem")
    val m = mon.ifEmpty { listOf("") }
    val h = m.head
    val out = StringBuilder()
    fun has(f: String) = Regex("\\b$f\\b").containsMatchIn(c.tmonBody)
    fun isPtr(f: String) = Regex("\\*\\s*$f\\b").containsMatchIn(c.tmonBody)
    fun isArr(f: String) = Regex("\\b$f\\s*\\[").containsMatchIn(c.tmonBody)
    fun put(f: String, v: String) {
        if (has(f)) out.append("    .$f = $v,\n") else warns += "campo .$f não existe em struct TrainerMon - ignorado"
    }
    fun cst(value: String, prefix: String, set: Set<String>, what: String): String {
        var s = value.trim()
        if (s.isEmpty()) return ""
        if (!s.startsWith(prefix)) {
            s = prefix + s.replace("'", "").replace("\u2019", "").uppercase().replace(Regex("[^A-Z0-9]+"), "_").trim('_')
        }
        if (s !in set) throw VarError("$where: $what '$s' não existe nas constantes do projeto")
        return s
    }

    val species = cst(h.species, "SPECIES_", c.species, "species")
    if (species.isEmpty()) throw VarError("$where: Pokémon sem species")
    put("species", species)
    val nick = h.nick.trim().replace("\\", "").replace("\"", "")
    if (nick.isNotEmpty()) put("nickname", "COMPOUND_STRING(\"$nick\")")
    when (h.gender.trim().uppercase()) {
        "M", "F" -> {
            val sym = if (h.gender.trim().uppercase() == "M") "TRAINER_MON_MALE" else "TRAINER_MON_FEMALE"
            if (c.hasSymbol(sym)) put("gender", sym) else warns += "$sym não existe - gender ignorado"
        }
    }
    val item = cst(h.item, "ITEM_", c.items, "item")
    if (item.isNotEmpty()) put("heldItem", item)
    val lv = m.get("Level").trim().ifEmpty { "100" }
    if (!DIGITS.matches(lv) || (lv.toIntOrNull() ?: 0) !in 1..100) throw VarError("$where: level inválido ($lv)")
    put("lvl", lv)
    val mvs = m.moves.filter { it.isNotBlank() }.map { cst(it, "MOVE_", c.moves, "move") }
    if (mvs.isNotEmpty()) put("moves", "{" + mvs.joinToString(", ") + "}")
    val ability = cst(m.get("Ability"), "ABILITY_", c.abilities, "ability")
    if (ability.isNotEmpty()) put("ability", ability)
    val nature = cst(m.nature, "NATURE_", c.natures, "nature")
    if (nature.isNotEmpty()) put("nature", nature)
    var ball = m.get("Ball").trim()
    if (ball.isNotEmpty()) {
        if (!ball.startsWith("ITEM_") && !ball.startsWith("BALL_")) {
            val up = ball.uppercase().replace(Regex("[^A-Z0-9]+"), "_").trim('_')
            ball = "ITEM_" + if (up.endsWith("_BALL")) up else up + "_BALL"
        }
        if (ball.startsWith("ITEM_") && ball !in c.items) throw VarError("$where: ball '$ball' não existe nas constantes")
        put("ball", ball)
    }
    val happy = m.get("Happiness").trim()
    if (DIGITS.matches(happy)) put("friendship", happy)
    if (yes(m.get("Shiny"))) put("isShiny", "TRUE")
    var tt = m.get("Tera Type").trim().uppercase().replace(' ', '_')
    if (tt.startsWith("TYPE_")) tt = tt.substring(5)
    if (tt.isNotEmpty()) {
        if (VAR_TYPES.none { it.uppercase() == tt }) throw VarError("$where: Tera Type '${m.get("Tera Type")}' inválido")
        put("teraType", "TYPE_$tt")
    }
    val dmax = m.get("Dynamax Level").trim()
    if (DIGITS.matches(dmax)) put("dynamaxLevel", dmax)
    if (yes(m.get("Gigantamax"))) put("gigantamaxFactor", "TRUE")
    fun stats(f: String, d: Map<String, Int>, dflt: Int) {
        if (d.isEmpty()) return
        if (!has(f)) { warns += "campo .$f não existe em struct TrainerMon - ignorado"; return }
        val v = STATS.joinToString(", ") { "[${statConst(it)}] = ${d[it] ?: dflt}" }
        when {
            isPtr(f) -> put(f, "(const u8[NUM_STATS]){$v}")
            isArr(f) -> put(f, "{$v}")
            else -> warns += "campo .$f não é ponteiro nem array - ignorado"
        }
    }
    stats("ev", parseStats(m.get("EVs")), 0)
    stats("iv", parseStats(m.get("IVs")), 31)
    if (extraLines(m).isNotEmpty()) warns += "linhas não reconhecidas do Pokémon foram ignoradas"
    return out.toString()
}

// ---------------------------------------------------------------- trainer_var_mons.h

private const val HDR_HEAD = """// AUTO-GERADO por trainer_tool_web.py - nao edite a mao (use a aba Variacoes).
// Variacao = Pokemon completo que substitui o slot monIndex do time quando a condicao bate.
// Condicao: (var op value) E, se var2 != 0, (var2 op2 value2). A primeira que bater vale.
#ifndef GUARD_TRAINER_VAR_MONS_H
#define GUARD_TRAINER_VAR_MONS_H

#include "global.h"
#include "data.h"
#include "constants/opponents.h"
#include "constants/species.h"
#include "constants/items.h"
#include "constants/moves.h"
#include "constants/abilities.h"
#include "constants/pokemon.h"
#include "constants/trainers.h"
#include "constants/vars.h"
#include "event_data.h"

enum { TVM_EQ, TVM_NE, TVM_LT, TVM_LE, TVM_GT, TVM_GE };

"""
private const val HDR_MID = """struct TrainerVarMon
{
    u16 trainerId;
    u8 difficulty;
    u8 monIndex;
    u16 var;
    u8 op;
    u16 value;
    u16 var2;
    u8 op2;
    u16 value2;
    const struct TrainerMon *mon;
};

static const struct TrainerVarMon sTrainerVarMons[] =
{
"""
private const val HDR_TAIL = """    { TRAINER_NONE, 0, 0, 0, 0, 0, 0, 0, 0, NULL }, // sentinela
};

static inline bool32 TrainerVarMonCmp(u16 a, u8 op, u16 b)
{
    switch (op)
    {
    case TVM_NE: return a != b;
    case TVM_LT: return a < b;
    case TVM_LE: return a <= b;
    case TVM_GT: return a > b;
    case TVM_GE: return a >= b;
    default: return a == b;
    }
}

static inline const struct TrainerVarMon *FindTrainerVarMon(u16 trainerId, u8 difficulty, u8 monIndex)
{
    u32 i;
    for (i = 0; i < ARRAY_COUNT(sTrainerVarMons); i++)
    {
        const struct TrainerVarMon *e = &sTrainerVarMons[i];
        if (e->trainerId == trainerId && e->difficulty == difficulty && e->monIndex == monIndex
         && e->mon != NULL && TrainerVarMonCmp(VarGet(e->var), e->op, e->value)
         && (e->var2 == 0 || TrainerVarMonCmp(VarGet(e->var2), e->op2, e->value2)))
            return e;
    }
    return NULL;
}

// devolve o Pokemon completo da variacao (ou o original se nenhuma bater)
static inline const struct TrainerMon *GetTrainerVarMon(u16 trainerId, u8 difficulty, u8 monIndex, const struct TrainerMon *orig)
{
    const struct TrainerVarMon *e = FindTrainerVarMon(trainerId, difficulty, monIndex);
    return e ? e->mon : orig;
}

// compatibilidade com o hook antigo: so a species
static inline u16 GetTrainerVarMonSpecies(u16 trainerId, u8 difficulty, u8 monIndex, u16 species)
{
    const struct TrainerVarMon *e = FindTrainerVarMon(trainerId, difficulty, monIndex);
    return e ? e->mon->species : species;
}

#endif // GUARD_TRAINER_VAR_MONS_H
"""

private fun opC(op: String) = VAR_OPS.indexOf(op).let { if (it < 0) "TVM_EQ" else VAR_OPS_C[it] }

/** Devolve (texto do .h, quantas variações entraram). Variação inválida é pulada com aviso no log. */
fun varGenHeader(c: VarConsts, data: VarData, log: MutableList<String>): Pair<String, Int> {
    val mons = StringBuilder()
    val rows = StringBuilder()
    var n = 0
    for ((tid, tr) in data.toSortedMap()) {
        for (d in VAR_DIFFS) {
            for (e in tr[d].orEmpty()) {
                if (!(e.enabled && e.varA.isNotEmpty())) continue
                val warns = mutableListOf<String>()
                val body = try {
                    varCMon(c, e.mon, "$tid ($d)", warns)
                } catch (x: VarError) {
                    log += "[aviso] variação ignorada: ${x.message}"
                    continue
                }
                warns.forEach { log += "[aviso] $tid: $it" }
                val idx = "%03d".format(n)
                mons.append("static const struct TrainerMon sTVMon_$idx =\n{\n$body};\n\n")
                val two = e.varB.isNotEmpty()
                rows.append("    { $tid, DIFFICULTY_${d.uppercase()}, ${e.replaces}, ${e.varA}, ${opC(e.opA)}, ${e.valueA}, ")
                rows.append("${if (two) e.varB else "0"}, ${if (two) opC(e.opB) else "TVM_EQ"}, ${if (two) e.valueB else 0}, &sTVMon_$idx },\n")
                n++
            }
        }
    }
    return HDR_HEAD + mons + HDR_MID + rows + HDR_TAIL to n
}

// ---------------------------------------------------------------- validação (varmon_prepare)

/** Valida e normaliza as variações de um trainer. monCount(dificuldade) = quantos Pokémon o time dessa dificuldade tem. */
fun varValidate(c: VarConsts, work: VarTrainer, names: Set<String>, monCount: (String) -> Int): VarTrainer {
    val out = linkedMapOf<String, List<VarEntry>>()
    for (d in VAR_DIFFS) {
        val lst = work[d].orEmpty()
        if (lst.isEmpty()) continue
        val nm = monCount(d)
        out[d] = lst.mapIndexed { k, src ->
            val where = "Variação #${k + 1} ($d)"
            val species = src.mon.ifEmpty { listOf("") }.head.species
            if (species.isBlank()) throw VarError("$where: escolha a species do Pokémon")
            if (src.replaces < 0 || src.replaces >= nm) throw VarError("$where: o Pokémon substituído não existe no time $d")
            var e = src.copy(varA = src.varA.trim(), varB = src.varB.trim())
            if (e.varA !in names) throw VarError("$where: escolha uma var válida para A (definida em vars.h)")
            if (e.varB.isNotEmpty() && e.varB !in names) throw VarError("$where: var B '${e.varB}' não existe em vars.h")
            if (e.varB.isNotEmpty() && e.varB == e.varA) throw VarError("$where: A e B são a mesma var")
            if (e.opA !in VAR_OPS || (e.varB.isNotEmpty() && e.opB !in VAR_OPS)) throw VarError("$where: operador inválido")
            if (e.valueA !in 0..65535 || e.valueB !in 0..65535) throw VarError("$where: valor deve ficar entre 0 e 65535")
            if (e.varB.isEmpty()) e = e.copy(opB = "==", valueB = 0)
            varCMon(c, e.mon, where, mutableListOf())
            e
        }
    }
    return out
}

// ---------------------------------------------------------------- uso das vars / textos

/** var -> quem usa ("TRAINER variação #k (dificuldade)"). Considera o que está no disco e o que está em edição. */
fun varUsageOf(disk: VarData, work: VarData): Map<String, List<String>> {
    val out = linkedMapOf<String, MutableList<String>>()
    for (tid in (disk.keys + work.keys).toSortedSet()) {
        val tr = work[tid] ?: disk[tid].orEmpty()
        for ((d, list) in tr) list.forEachIndexed { k, e ->
            if (!e.enabled) return@forEachIndexed
            val label = "$tid variação #${k + 1} ($d)"
            if (e.varA.isNotEmpty()) out.getOrPut(e.varA) { mutableListOf() } += label
            if (e.varB.isNotEmpty()) out.getOrPut(e.varB) { mutableListOf() } += label
        }
    }
    return out
}

fun varUsers(l: List<String>): String = when {
    l.isEmpty() -> "ninguém mais"
    l.size <= 6 -> l.joinToString(", ")
    else -> l.take(6).joinToString(", ") + " ... (+${l.size - 6})"
}

fun varMonTitle(mon: List<String>): String {
    val m = mon.ifEmpty { listOf("") }
    val sp = m.head.species.trim().ifEmpty { "?" }
    val lv = m.get("Level").trim()
    return if (lv.isEmpty()) sp else "$sp Lv$lv"
}

/** "#1 Vulpix Lv20" para listas de escolha do time. */
fun varSlotLabel(team: List<List<String>>, i: Int) =
    if (i in team.indices) "#${i + 1} ${varMonTitle(team[i])}" else "#${i + 1} (não existe no time)"

fun varTitle(e: VarEntry, team: List<List<String>>): String {
    val sub = if (e.replaces in team.indices) team[e.replaces].head.species.trim().ifEmpty { "?" } else "(inexistente)"
    var s = "${varMonTitle(e.mon)}  —  ${e.varA.ifEmpty { "?" }} ${e.opA} ${e.valueA}"
    if (e.varB.isNotEmpty()) s += " E ${e.varB} ${e.opB} ${e.valueB}"
    return s + "  →  substitui #${e.replaces + 1} $sub"
}

/** Nova variação: copia a condição da última, ou escolhe a primeira var livre. Começa como cópia do Pokémon #1. */
fun varNewEntry(list: List<VarEntry>, usage: Map<String, List<String>>, defined: List<String>, first: List<String>): VarEntry {
    val last = list.lastOrNull()
    return if (last != null) {
        VarEntry(varA = last.varA, opA = last.opA, valueA = last.valueA, mon = first)
    } else {
        VarEntry(varA = defined.firstOrNull { usage[it].isNullOrEmpty() } ?: defined.firstOrNull().orEmpty(),
            opA = ">=", valueA = 1, mon = first)
    }
}

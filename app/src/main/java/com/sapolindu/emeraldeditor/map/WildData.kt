package com.sapolindu.emeraldeditor.map

import com.sapolindu.emeraldeditor.species.parseEnum

/** Um slot da tabela: min_level, max_level e species (campos extras do JSON ficam em [extra] e voltam ao salvar). */
data class WildMon(val min: Int, val max: Int, val species: String, val extra: Map<String, Any?> = emptyMap())

/** Uma tabela de um grupo (land_mons, water_mons...): encounter_rate + um WildMon por slot. */
data class WildInfo(val rate: Int, val mons: List<WildMon>, val extra: Map<String, Any?> = emptyMap())

/** Um grupo (base_label) do mapa. [tables] só tem as tabelas que existem (as "ativas" do Porymap). */
data class WildGroup(val label: String, val tables: Map<String, WildInfo>, val extra: Map<String, Any?> = emptyMap())

/** Um tipo de encontro do cabeçalho "fields": nome, chance de cada slot e subgrupos (ex.: old_rod, good_rod). */
data class WildField(
    val name: String,
    val rates: List<Int>,
    val groups: Map<String, List<Int>>,
    /** Outras chaves do objeto do tipo no JSON (voltam ao salvar, como o customData do Porymap). */
    val extra: Map<String, Any?> = emptyMap(),
)

data class WildDoc(
    val fields: List<WildField>,
    /** constante do mapa (MAP_ROUTE101) -> grupos, como estão no arquivo. */
    val byMap: Map<String, List<WildGroup>>,
    val minLevel: Int,
    val maxLevel: Int,
    /** MAX_ENCOUNTER_RATE / 16 (o jogo multiplica o valor por 16). */
    val maxRate: Int,
    /** Valor de encounter_rate mais comum de cada tipo: padrão de tabela nova. */
    val defaultRate: Map<String, Int>,
    /** SPECIES_... do projeto (para a lista de escolha), sem os marcadores START/END/COUNT. */
    val species: List<String> = emptyList(),
)

/** Leitura e gravação de src/data/wild_encounters.json, como o Porymap (Project::readWildMonData / saveWildMonData). */
object WildData {
    const val PATH = "src/data/wild_encounters.json"
    const val EMPTY_SPECIES = "SPECIES_NONE"

    private fun int(v: Any?): Int = when (v) {
        is Number -> v.toInt()
        is String -> v.toIntOrNull() ?: 0
        else -> 0
    }

    @Suppress("UNCHECKED_CAST")
    private fun obj(v: Any?): Map<String, Any?> = (v as? Map<String, Any?>) ?: emptyMap()

    @Suppress("UNCHECKED_CAST")
    private fun arr(v: Any?): List<Any?> = (v as? List<Any?>) ?: emptyList()

    private fun root(text: String): Map<String, Any?> {
        val r = MiniJson.parse(text)
        if (r !is Map<*, *>) throw MapLoadException("wild_encounters.json não é um objeto JSON.")
        return obj(r)
    }

    /** Posição e conteúdo do grupo com "for_maps": true (o Porymap só mexe nesse). */
    private fun mapsGroup(root: Map<String, Any?>): Pair<Int, Map<String, Any?>> {
        for ((i, g) in arr(root["wild_encounter_groups"]).withIndex()) {
            val m = obj(g)
            if (m["for_maps"] == true) return i to m
        }
        throw MapLoadException("Não achei o grupo \"for_maps\": true em wild_encounters.json.")
    }

    private fun fieldsOf(g: Map<String, Any?>): List<WildField> = arr(g["fields"]).map { f ->
        val fo = obj(f)
        WildField(
            fo["type"] as? String ?: "",
            arr(fo["encounter_rates"]).map { int(it) },
            obj(fo["groups"]).mapValues { (_, v) -> arr(v).map { int(it) } },
            fo.filterKeys { it != "type" && it != "encounter_rates" && it != "groups" },
        )
    }

    private fun define(text: String, name: String): Int? =
        Regex("""#[ \t]*define[ \t]+$name[ \t]+\(?[ \t]*(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull()

    /** Lê o JSON e os limites (MIN_LEVEL, MAX_LEVEL, MAX_ENCOUNTER_RATE) do projeto. */
    fun load(f: ProjectFiles): WildDoc {
        val text = f.readText(PATH) ?: throw MapLoadException("Não achei $PATH.")
        val pk = f.readText("include/constants/pokemon.h").orEmpty()
        val wc = f.readText("src/wild_encounter.c").orEmpty()
        val lo = define(pk, "MIN_LEVEL") ?: 1
        val hi = define(pk, "MAX_LEVEL") ?: 100
        val rate = define(wc, "MAX_ENCOUNTER_RATE")?.div(16) ?: (2880 / 16)
        return parse(text, minOf(lo, hi), maxOf(lo, hi), rate, speciesOf(f.readText("include/constants/species.h")))
    }

    /**
     * Todas as espécies de species.h (formas incluídas), menos NONE/EGG e marcadores (START/END/COUNT/TAG).
     * O expansion novo declara tudo num "enum Species { SPECIES_NONE = 0, SPECIES_BULBASAUR, ... }"; o antigo usa
     * "#define SPECIES_X n". Lê o enum primeiro e, se ele não existir ou vier vazio, cai para os #define.
     */
    fun speciesOf(text: String?): List<String> {
        if (text == null) return emptyList()
        val skip = Regex("""SPECIES_(\w+_)?(START|END|COUNT)""")
        fun ok(n: String) = n != EMPTY_SPECIES && n != "SPECIES_EGG" && !skip.matches(n) &&
            !n.endsWith("_TAG") && n != "SPECIES_WILD_NONE"
        val fromEnum = parseEnum(text, Regex("""^\s*enum\b.*\bSpecies\b"""), "SPECIES_").keys.filter { ok(it) }
        if (fromEnum.isNotEmpty()) return fromEnum.distinct()
        return Regex("""(?m)^[ \t]*#[ \t]*define[ \t]+(SPECIES_\w+)[ \t]+\S""").findAll(text)
            .map { it.groupValues[1] }
            .filter { ok(it) }
            .distinct().toList()
    }

    fun parse(text: String, minLevel: Int, maxLevel: Int, maxRate: Int, species: List<String> = emptyList()): WildDoc {
        val r = root(text)
        val g = mapsGroup(r).second
        val fields = fieldsOf(g)
        val names = fields.map { it.name }.toSet()
        val byMap = LinkedHashMap<String, MutableList<WildGroup>>()
        val freq = HashMap<String, HashMap<Int, Int>>()
        for (e in arr(g["encounters"])) {
            val eo = obj(e)
            val map = eo["map"] as? String ?: continue
            val label = eo["base_label"] as? String ?: continue
            val tables = LinkedHashMap<String, WildInfo>()
            for (f in fields) {
                val raw = eo[f.name] ?: continue
                val to = obj(raw)
                var mons = arr(to["mons"]).map { m ->
                    val mo = obj(m)
                    WildMon(
                        int(mo["min_level"]), int(mo["max_level"]),
                        mo["species"] as? String ?: EMPTY_SPECIES,
                        mo.filterKeys { it != "min_level" && it != "max_level" && it != "species" },
                    )
                }
                // faltou slot no arquivo: completa com o padrão (como o Porymap)
                if (mons.size < f.rates.size) mons = mons + List(f.rates.size - mons.size) { WildMon(5, 5, EMPTY_SPECIES) }
                val rate = int(to["encounter_rate"])
                freq.getOrPut(f.name) { HashMap() }.merge(rate, 1, Int::plus)
                tables[f.name] = WildInfo(rate, mons, to.filterKeys { it != "encounter_rate" && it != "mons" })
            }
            val extra = eo.filterKeys { it != "map" && it != "base_label" && it !in names }
            byMap.getOrPut(map) { ArrayList() }.add(WildGroup(label, tables, extra))
        }
        val defaults = fields.associate { f -> f.name to (freq[f.name]?.maxByOrNull { it.value }?.key ?: 1) }
        return WildDoc(fields, byMap, minLevel, maxLevel, maxRate, defaults, species)
    }

    // ------------------------------------------------------------------ edição

    /** Tabela nova de um tipo: um slot SPECIES_NONE por chance, com o encounter_rate mais comum do projeto. */
    fun newInfo(f: WildField, d: WildDoc): WildInfo {
        val lv = 5.coerceIn(d.minLevel, d.maxLevel)
        return WildInfo(d.defaultRate[f.name] ?: 1, List(f.rates.size) { WildMon(lv, lv, EMPTY_SPECIES) })
    }

    /** Troca (ou, com null, tira) a tabela [name] do grupo, mantendo as tabelas na ordem dos fields. */
    fun withTable(g: WildGroup, d: WildDoc, name: String, info: WildInfo?): WildGroup {
        val t = LinkedHashMap<String, WildInfo>()
        for (f in d.fields) {
            val v = if (f.name == name) info else g.tables[f.name]
            if (v != null) t[f.name] = v
        }
        for ((k, v) in g.tables) if (k !in t && k != name) t[k] = v // tipos que não estão em "fields": não perde
        return g.copy(tables = t)
    }

    /** Colar: o encounter_rate e os slots copiados, cortados ou completados ao tamanho do tipo (Porymap: combineEncounters). */
    fun paste(f: WildField, d: WildDoc, from: WildInfo): WildInfo {
        val base = newInfo(f, d)
        val n = f.rates.size
        val mons = if (from.mons.size >= n) from.mons.take(n) else from.mons + base.mons.drop(from.mons.size)
        return base.copy(rate = from.rate, mons = mons)
    }

    /** Chance de cada slot (0..1): relativa ao total do subgrupo (ex.: good_rod) ou do tipo inteiro. */
    fun percents(f: WildField): List<Double> {
        val out = DoubleArray(f.rates.size)
        if (f.groups.isNotEmpty()) {
            for ((_, slots) in f.groups) {
                val total = slots.sumOf { f.rates.getOrElse(it) { 0 } }
                if (total != 0) for (s in slots) if (s in out.indices) out[s] = f.rates[s].toDouble() / total
            }
        } else {
            val total = f.rates.sum()
            if (total != 0) for (s in out.indices) out[s] = f.rates[s].toDouble() / total
        }
        return out.toList()
    }

    /** Nome do subgrupo (old_rod, good_rod...) de cada slot; vazio se o tipo não tem subgrupos. */
    fun groupName(f: WildField, slot: Int): String = f.groups.entries.firstOrNull { slot in it.value }?.key.orEmpty()

    // ------------------------------------------------------------------ tipos (Configure JSON)

    /**
     * Ajusta as tabelas de [list] aos tipos de [d]: tira a tabela de tipo que não existe mais e corta ou completa
     * os slots ao tamanho do tipo (Porymap: updateEncounterFields). Devolve a mesma lista se nada mudou.
     */
    fun conform(list: List<WildGroup>, d: WildDoc): List<WildGroup> {
        val lv = 5.coerceIn(d.minLevel, d.maxLevel)
        val sizes = d.fields.associate { it.name to it.rates.size }
        var changed = false
        val out = list.map { g ->
            val keep = LinkedHashMap<String, WildInfo>()
            var gc = false
            for ((k, info) in g.tables) {
                val n = sizes[k]
                if (n == null) { gc = true; continue }
                if (info.mons.size == n) { keep[k] = info; continue }
                gc = true
                val mons = if (info.mons.size > n) info.mons.take(n)
                else info.mons + List(n - info.mons.size) { WildMon(lv, lv, EMPTY_SPECIES) }
                keep[k] = info.copy(mons = mons)
            }
            if (gc) { changed = true; g.copy(tables = keep) } else g
        }
        return if (changed) out else list
    }

    /** Documento com os tipos novos e todos os mapas já ajustados a eles. */
    fun withFields(d: WildDoc, fields: List<WildField>): WildDoc {
        val nd = d.copy(fields = fields)
        val dr = HashMap(d.defaultRate)
        for (f in fields) if (f.name !in dr) dr[f.name] = 1
        return nd.copy(byMap = d.byMap.mapValues { (_, l) -> conform(l, nd) }, defaultRate = dr)
    }

    /** Soma dos valores de [rates] do tipo (ou de cada subgrupo): o que o Configure JSON mostra embaixo. */
    fun totals(f: WildField): List<Pair<String, Int>> =
        if (f.groups.isEmpty()) listOf("" to f.rates.sum())
        else f.groups.map { (g, slots) -> g to slots.sumOf { f.rates.getOrElse(it) { 0 } } }

    // ------------------------------------------------------------------ sumário e busca

    /** Quanto cada espécie ocupa de um subgrupo: chance total e chance por nível (somando os slots repetidos). */
    class SpeciesStat(val species: String, val chance: Double, val levels: Map<Int, Double>)

    /** Chance de cada espécie e de cada nível em [info]; [group] "" = tipo sem subgrupos. Chaves em ordem de aparição. */
    fun stats(f: WildField, info: WildInfo): Map<String, Map<String, SpeciesStat>> {
        val pct = percents(f)
        val out = LinkedHashMap<String, LinkedHashMap<String, SpeciesStat>>()
        val groupNames = if (f.groups.isEmpty()) listOf("") else f.groups.keys.toList()
        for (g in groupNames) out[g] = LinkedHashMap()
        for ((i, m) in info.mons.withIndex()) {
            val g = groupName(f, i)
            val bucket = out[g] ?: continue
            val c = pct.getOrElse(i) { 0.0 }
            val lv = HashMap<Int, Double>(bucket[m.species]?.levels ?: emptyMap())
            if (m.min <= m.max) {
                val n = m.max - m.min + 1
                for (l in m.min..m.max) lv[l] = (lv[l] ?: 0.0) + c / n
            }
            bucket[m.species] = SpeciesStat(m.species, (bucket[m.species]?.chance ?: 0.0) + c, lv)
        }
        return out
    }

    /** Um resultado da busca por espécie: onde ela aparece. */
    class SearchHit(
        val map: String, val group: String, val field: String,
        val slots: List<Int>, val chance: Double, val minLevel: Int, val maxLevel: Int,
    )

    /** Todas as ocorrências de [species] nos grupos [all] (mapa -> grupos), uma linha por tabela em que ela aparece. */
    fun search(all: List<Pair<String, List<WildGroup>>>, d: WildDoc, species: String): List<SearchHit> {
        val out = ArrayList<SearchHit>()
        val pcts = d.fields.associate { it.name to percents(it) }
        for ((map, groups) in all) for (g in groups) for (f in d.fields) {
            val info = g.tables[f.name] ?: continue
            val idx = info.mons.indices.filter { info.mons[it].species == species }
            if (idx.isEmpty()) continue
            val p = pcts[f.name].orEmpty()
            out += SearchHit(
                map, g.label, f.name, idx,
                idx.sumOf { p.getOrElse(it) { 0.0 } },
                idx.minOf { info.mons[it].min }, idx.maxOf { info.mons[it].max },
            )
        }
        return out
    }

    // ------------------------------------------------------------------ gravação

    private fun entry(map: String, g: WildGroup, d: List<String>): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["map"] = map
        m["base_label"] = g.label
        for (name in d) {
            val info = g.tables[name] ?: continue
            m[name] = tableJson(info)
        }
        for ((k, info) in g.tables) if (k !in d) m[k] = tableJson(info)
        m.putAll(g.extra)
        return m
    }

    private fun tableJson(info: WildInfo): Map<String, Any?> {
        val t = LinkedHashMap<String, Any?>()
        t["encounter_rate"] = info.rate
        t["mons"] = info.mons.map { w ->
            val o = LinkedHashMap<String, Any?>()
            o["min_level"] = w.min
            o["max_level"] = w.max
            o["species"] = w.species
            o.putAll(w.extra)
            o
        }
        t.putAll(info.extra)
        return t
    }

    private fun fieldJson(f: WildField): Map<String, Any?> {
        val o = LinkedHashMap<String, Any?>()
        o["type"] = f.name
        o["encounter_rates"] = f.rates
        if (f.groups.isNotEmpty()) o["groups"] = LinkedHashMap(f.groups.mapValues { (_, v) -> v.sorted() })
        o.putAll(f.extra)
        return o
    }

    /** Entrada do arquivo que não foi editada, mas precisa acompanhar os tipos novos (tipo apagado, slots a mais/menos). */
    private fun conformEntry(e: Any?, oldNames: Set<String>, sizes: Map<String, Int>, lv: Int): Any? {
        val eo = obj(e)
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in eo) {
            if (k in oldNames && k !in sizes) continue // tipo apagado
            val n = sizes[k]
            if (n != null && v is Map<*, *>) {
                val t = obj(v)
                val mons = arr(t["mons"])
                if (mons.size != n) {
                    val nm = if (mons.size > n) mons.take(n)
                    else mons + List(n - mons.size) { linkedMapOf<String, Any?>("min_level" to lv, "max_level" to lv, "species" to EMPTY_SPECIES) }
                    out[k] = LinkedHashMap(t).also { it["mons"] = nm }
                    continue
                }
            }
            out[k] = v
        }
        return out
    }

    /**
     * Devolve o texto novo do wild_encounters.json com os grupos de cada mapa em [edits] (constante MAP_... -> grupos)
     * no lugar dos antigos. O resto do arquivo (outros mapas, grupos que não são "for_maps", campos extras) fica como está.
     * Grupos antigos de um mapa são trocados na posição do primeiro; mapa sem grupo antes entra no fim da lista.
     * Com [newFields] (Configure JSON) grava também a lista "fields" e ajusta os mapas não editados aos tipos novos.
     */
    fun apply(text: String, edits: Map<String, List<WildGroup>>, newFields: List<WildField>? = null, lv: Int = 5): String {
        val r = root(text)
        val (gi, g) = mapsGroup(r)
        val oldFields = fieldsOf(g)
        val names = (newFields ?: oldFields).map { it.name }
        var encs: List<Any?> = arr(g["encounters"])
        if (newFields != null) {
            val oldNames = oldFields.map { it.name }.toSet()
            val sizes = newFields.associate { it.name to it.rates.size }
            encs = encs.map { conformEntry(it, oldNames, sizes, lv) }
        }
        for ((map, list) in edits) {
            val out = ArrayList<Any?>()
            var placed = false
            for (e in encs) {
                if (obj(e)["map"] == map) {
                    if (!placed) { for (gr in list) out.add(entry(map, gr, names)); placed = true }
                } else out.add(e)
            }
            if (!placed) for (gr in list) out.add(entry(map, gr, names))
            encs = out
        }
        val newG = LinkedHashMap(g)
        newG["encounters"] = encs
        if (newFields != null) newG["fields"] = newFields.map { fieldJson(it) }
        val groups = ArrayList(arr(r["wild_encounter_groups"]))
        groups[gi] = newG
        val newRoot = LinkedHashMap(r)
        newRoot["wild_encounter_groups"] = groups
        val nl = if (text.contains("\r\n")) "\r\n" else "\n"
        val sb = StringBuilder()
        MapEvents.write(newRoot, "", nl, sb)
        if (text.endsWith("\n")) sb.append(nl)
        return sb.toString()
    }
}

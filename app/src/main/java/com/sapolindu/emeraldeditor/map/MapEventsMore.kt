package com.sapolindu.emeraldeditor.map

/*
 * Eventos do mapa além dos Objects: warp, trigger, weather trigger, sign, hidden item, secret base
 * (map.json: warp_events / coord_events / bg_events) e heal location (src/data/heal_locations.json).
 * Mesmo formato e mesma ordem de campos do Porymap (events.cpp). Sem dependência do Android.
 */

enum class EvType(val title: String, val group: String, val json: String?) {
    WARP("Warp", "warp_events", null),
    TRIGGER("Trigger", "coord_events", "trigger"),
    WEATHER("Weather Trigger", "coord_events", "weather"),
    SIGN("Sign", "bg_events", "sign"),
    HIDDEN("Hidden Item", "bg_events", "hidden_item"),
    SECRET("Secret Base", "bg_events", "secret_base"),
    HEAL("Heal Location", "heal_locations", null),
    OTHER("Outro", "", null);

    companion object {
        fun ofTitle(t: String): EvType? = values().firstOrNull { it != OTHER && it.title == t }
    }
}

/** Opções do porymap.project.cfg que mudam os campos. */
data class EvCfg(
    val hiddenQty: Boolean = false,
    val hiddenUnderfoot: Boolean = false,
    val healRespawn: Boolean = false,
)

/**
 * Um evento que não é Object. [vals] = campos de texto (o que aparece no painel);
 * [numeric] = campos que no arquivo eram número (continuam número ao gravar, se o texto for número);
 * [extra] = campos que o editor não conhece (atributos custom), gravados como vieram;
 * [raw] = entrada de tipo desconhecido, gravada exatamente como veio.
 */
data class GEvent(
    val type: EvType,
    val x: Int,
    val y: Int,
    val z: Int = 0,
    val vals: Map<String, String> = emptyMap(),
    val numeric: Set<String> = emptySet(),
    val extra: Map<String, Any?> = emptyMap(),
    val raw: Map<String, Any?>? = null,
    val group: String = type.group,
) {
    val editable: Boolean get() = raw == null
    fun get(key: String): String = vals[key].orEmpty()
    fun set(key: String, value: String): GEvent = copy(vals = vals + (key to value))
}

/** Listas de constantes do projeto para os seletores (vars, itens, clima, bases secretas, direção das placas). */
class EventLists(
    val vars: List<String>,
    val items: List<String>,
    val weather: List<String>,
    val secretBases: List<String>,
    val facing: List<String>,
) {
    companion object {
        private val DEFINE = Regex("(?m)^[ \\t]*#[ \\t]*define[ \\t]+(\\w+)")
        private val BASE = Regex("SECRET_BASE_\\w+_\\d+")

        private fun defs(text: String?): List<String> =
            if (text == null) emptyList() else DEFINE.findAll(text).map { it.groupValues[1] }.distinct().toList()

        fun load(f: ProjectFiles) = EventLists(
            vars = defs(f.readText("include/constants/vars.h")).filter { it.startsWith("VAR_") },
            items = defs(f.readText("include/constants/items.h")).filter {
                it.startsWith("ITEM_") && !it.startsWith("ITEM_USE_") && !it.startsWith("ITEM_B_USE_")
            },
            weather = defs(f.readText("include/constants/weather.h")).filter { it.startsWith("COORD_EVENT_WEATHER_") },
            secretBases = defs(f.readText("include/constants/secret_bases.h")).filter { BASE.matches(it) },
            facing = defs(f.readText("include/constants/event_bg.h")).filter { it.startsWith("BG_EVENT_PLAYER_FACING_") },
        )
    }
}

object MapEventsMore {
    val GROUPS = listOf("warp_events", "coord_events", "bg_events")
    private val ORDER = GROUPS + "heal_locations"

    private enum class K { S, I, B }
    private class F(val key: String, val kind: K = K.S)

    private fun schema(t: EvType, c: EvCfg): List<F> = when (t) {
        EvType.WARP -> listOf(F("dest_map"), F("dest_warp_id"))
        EvType.TRIGGER -> listOf(F("var"), F("var_value"), F("script"))
        EvType.WEATHER -> listOf(F("weather"))
        EvType.SIGN -> listOf(F("player_facing_dir"), F("script"))
        EvType.HIDDEN -> buildList {
            add(F("item")); add(F("flag"))
            if (c.hiddenQty) add(F("quantity", K.I))
            if (c.hiddenUnderfoot) add(F("underfoot", K.B))
        }
        EvType.SECRET -> listOf(F("secret_base_id"))
        EvType.HEAL -> if (c.healRespawn) listOf(F("respawn_map"), F("respawn_npc")) else emptyList()
        EvType.OTHER -> emptyList()
    }

    /** Ordem dos grupos no mapa: warp, coord, bg, heal. */
    fun rank(e: GEvent): Int = ORDER.indexOf(e.group).let { if (it < 0) ORDER.size else it }

    private fun intOf(v: Any?): Int = when (v) {
        is Double -> v.toInt()
        is Int -> v
        is String -> v.trim().toIntOrNull() ?: 0
        else -> 0
    }

    private fun strOf(v: Any?): String = when (v) {
        null -> ""
        is String -> v
        is Double -> if (v == Math.floor(v) && !v.isInfinite()) v.toLong().toString() else v.toString()
        else -> v.toString()
    }

    // ------------------------------------------------------------------ leitura

    private fun build(type: EvType, o: Map<String, Any?>, cfg: EvCfg): GEvent {
        val fs = schema(type, cfg)
        val known = HashSet<String>(listOf("x", "y", "type"))
        when (type) {
            EvType.HEAL -> { known += "id"; known += "map" }
            EvType.WARP -> { known += "elevation"; known += "warp_id" }
            else -> known += "elevation"
        }
        val vals = LinkedHashMap<String, String>()
        val numeric = HashSet<String>()
        fun take(k: String) {
            val v = o[k]
            vals[k] = strOf(v)
            if (v is Double || v is Int) numeric += k
        }
        if (type == EvType.HEAL) { take("id"); take("map") }
        if (type == EvType.WARP) take("warp_id")
        for (f in fs) {
            known += f.key
            if (f.kind == K.S) take(f.key) else vals[f.key] = strOf(o[f.key])
        }
        return GEvent(
            type, intOf(o["x"]), intOf(o["y"]), intOf(o["elevation"]),
            vals, numeric, o.filterKeys { it !in known },
        )
    }

    private fun parseOne(group: String, o: Map<String, Any?>, cfg: EvCfg): GEvent {
        val t = o["type"] as? String
        val type = when (group) {
            "warp_events" -> if (t == null || t == "warp") EvType.WARP else EvType.OTHER
            "coord_events" -> when (t) { "trigger" -> EvType.TRIGGER; "weather" -> EvType.WEATHER; else -> EvType.OTHER }
            else -> when (t) { "sign" -> EvType.SIGN; "hidden_item" -> EvType.HIDDEN; "secret_base" -> EvType.SECRET; else -> EvType.OTHER }
        }
        return if (type == EvType.OTHER) GEvent(EvType.OTHER, intOf(o["x"]), intOf(o["y"]), raw = o, group = group)
        else build(type, o, cfg)
    }

    /** Lê warp_events, coord_events e bg_events de um map.json já interpretado (nessa ordem). */
    fun parse(json: Map<String, Any?>, cfg: EvCfg): List<GEvent> {
        val out = ArrayList<GEvent>()
        for (g in GROUPS) json[g].asList()?.forEach { el -> el.asObj()?.let { out += parseOne(g, it, cfg) } }
        return out
    }

    /** Lê src/data/heal_locations.json (null = arquivo não existe). Lança exceção se estiver inválido. */
    fun parseHeal(text: String?, cfg: EvCfg): List<GEvent> {
        if (text == null) return emptyList()
        val o = MiniJson.parse(text).asObj() ?: throw MapLoadException("heal_locations.json inválido.")
        return o["heal_locations"].asList()?.mapNotNull { el ->
            el.asObj()?.let { h ->
                if ("map" in h) build(EvType.HEAL, h, cfg)
                else GEvent(EvType.OTHER, intOf(h["x"]), intOf(h["y"]), raw = h, group = "heal_locations")
            }
        } ?: emptyList()
    }

    fun healOf(all: List<GEvent>, mapConst: String): List<GEvent> =
        all.filter { it.type == EvType.HEAL && it.get("map") == mapConst }

    // ------------------------------------------------------------------ gravação

    /** Campos na ordem do Porymap (buildEventJson de cada tipo). */
    fun fields(e: GEvent, cfg: EvCfg): Map<String, Any?> {
        e.raw?.let { return it }
        val m = LinkedHashMap<String, Any?>()
        if (e.type == EvType.HEAL) {
            m["id"] = e.get("id")
            m["map"] = e.get("map")
            m["x"] = e.x
            m["y"] = e.y
        } else {
            e.type.json?.let { m["type"] = it }
            if (e.type == EvType.WARP && e.get("warp_id").isNotEmpty()) m["warp_id"] = e.get("warp_id")
            m["x"] = e.x
            m["y"] = e.y
            m["elevation"] = e.z
        }
        for (f in schema(e.type, cfg)) {
            val s = e.get(f.key)
            m[f.key] = when (f.kind) {
                K.I -> s.trim().toIntOrNull() ?: 0
                K.B -> s.trim().let { it == "true" || it == "1" }
                K.S -> if (f.key in e.numeric && s.trim().toIntOrNull() != null) s.trim().toInt() else s
            }
        }
        for ((k, v) in e.extra) if (k !in m) m[k] = v
        return m
    }

    fun groupEntries(evs: List<GEvent>, group: String, cfg: EvCfg): List<Map<String, Any?>> =
        evs.filter { it.group == group }.map { fields(it, cfg) }

    private fun arraySpan(text: String, key: String): Pair<Int, Int>? {
        val m = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\\[").find(text) ?: return null
        val open = m.range.last
        var depth = 0
        var i = open
        var inStr = false
        while (i < text.length) {
            val c = text[i]
            if (inStr) {
                if (c == '\\') i++ else if (c == '"') inStr = false
            } else when (c) {
                '"' -> inStr = true
                '[' -> depth++
                ']' -> { depth--; if (depth == 0) return open to i }
            }
            i++
        }
        return null
    }

    private fun arrayText(entries: List<Map<String, Any?>>, ind: String, nl: String): String {
        val sb = StringBuilder("[")
        entries.forEachIndexed { n, o ->
            if (n > 0) sb.append(',')
            sb.append(nl).append(ind).append("  ")
            MapEvents.write(o, "$ind  ", nl, sb)
        }
        if (entries.isNotEmpty()) sb.append(nl).append(ind)
        return sb.append(']').toString()
    }

    /** Troca só o array [key] do JSON; o resto do arquivo fica como estava. Se o array não existe, cria no fim. */
    fun replaceArray(text: String, key: String, entries: List<Map<String, Any?>>): String {
        val nl = if (text.contains("\r\n")) "\r\n" else "\n"
        val span = arraySpan(text, key)
        if (span == null) {
            if (entries.isEmpty()) return text
            val end = text.lastIndexOf('}')
            if (end < 0) throw MapLoadException("JSON sem \"}\" final; não dá para criar \"$key\".")
            val head = text.substring(0, end).trimEnd()
            val sep = if (head.endsWith("{")) "" else ","
            return head + sep + nl + "  " + MapEvents.quote(key) + ": " + arrayText(entries, "  ", nl) + nl + text.substring(end)
        }
        val (open, close) = span
        val lineStart = text.lastIndexOf('\n', open) + 1
        val ind = text.substring(lineStart).takeWhile { it == ' ' || it == '\t' }
        return text.substring(0, open) + arrayText(entries, ind, nl) + text.substring(close + 1)
    }

    /** Regrava só os arrays do map.json que mudaram entre [before] e [after] (heal location não entra aqui). */
    fun writeMapEvents(text: String, before: List<GEvent>, after: List<GEvent>, cfg: EvCfg): String {
        var out = text
        for (g in GROUPS) {
            val a = groupEntries(before, g, cfg)
            val b = groupEntries(after, g, cfg)
            if (a != b) out = replaceArray(out, g, b)
        }
        return out
    }

    fun writeHeal(text: String?, list: List<GEvent>, cfg: EvCfg): String =
        replaceArray(text ?: "{\n  \"heal_locations\": []\n}\n", "heal_locations", list.map { fields(it, cfg) })

    /**
     * Junta as edições de heal locations (por constante de mapa) na lista global: o editado fica no lugar
     * (casado pelo id), o apagado some, o novo vai para o fim. Os outros mapas não mudam.
     */
    fun mergeHeal(all: List<GEvent>, edits: Map<String, List<GEvent>>): List<GEvent> {
        val out = ArrayList<GEvent>()
        val used = HashSet<String>()
        for (e in all) {
            val list = if (e.type == EvType.HEAL) edits[e.get("map")] else null
            if (list == null) { out += e; continue }
            val i = list.indices.firstOrNull { "${e.get("map")}#$it" !in used && list[it].get("id") == e.get("id") }
            if (i != null) { used += "${e.get("map")}#$i"; out += list[i] }
        }
        for ((m, list) in edits) list.forEachIndexed { i, e -> if ("$m#$i" !in used) out += e }
        return out
    }

    // ------------------------------------------------------------------ eventos novos

    private fun defineCase(s: String) =
        s.replace(Regex("([a-z])([A-Z])"), "\$1_\$2").replace(Regex("_+"), "_").uppercase()

    /** Evento novo com os padrões do Porymap (setDefaultValues de cada tipo). */
    fun newEvent(
        type: EvType, x: Int, y: Int, mapConst: String, mapName: String,
        lists: EventLists?, flags: List<String>, healIds: Set<String>,
    ): GEvent {
        val v = LinkedHashMap<String, String>()
        when (type) {
            EvType.WARP -> { v["dest_map"] = mapConst; v["dest_warp_id"] = "0" }
            EvType.TRIGGER -> { v["script"] = "NULL"; v["var"] = lists?.vars?.firstOrNull() ?: "0"; v["var_value"] = "0" }
            EvType.WEATHER -> v["weather"] = lists?.weather?.firstOrNull() ?: "0"
            EvType.SIGN -> { v["player_facing_dir"] = lists?.facing?.firstOrNull() ?: "0"; v["script"] = "NULL" }
            EvType.HIDDEN -> {
                v["item"] = lists?.items?.firstOrNull() ?: "0"
                v["flag"] = flags.firstOrNull() ?: "0"
                v["quantity"] = "1"
                v["underfoot"] = "false"
            }
            EvType.SECRET -> v["secret_base_id"] = lists?.secretBases?.firstOrNull() ?: "0"
            EvType.HEAL -> {
                val base = "HEAL_LOCATION_" + defineCase(mapName)
                var id = base
                var n = 2
                while (id in healIds) id = base + "_" + n++
                v["id"] = id; v["map"] = mapConst; v["respawn_map"] = mapConst; v["respawn_npc"] = "1"
            }
            EvType.OTHER -> {}
        }
        return GEvent(type, x, y, 0, v)
    }
}

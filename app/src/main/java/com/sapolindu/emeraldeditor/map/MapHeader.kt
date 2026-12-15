package com.sapolindu.emeraldeditor.map

/**
 * Campos do cabeçalho do mapa (nível raiz do map.json), os mesmos do Header do Porymap de PC.
 * [floor] só existe em alguns projetos (enable_floor_number).
 */
data class MapHeader(
    val song: String = "",
    val section: String = "",
    val requiresFlash: Boolean = false,
    val weather: String = "",
    val type: String = "",
    val battleScene: String = "",
    val showName: Boolean = true,
    val allowRunning: Boolean = false,
    val allowBiking: Boolean = false,
    val allowEscaping: Boolean = false,
    val floor: Int = 0,
)

/** Listas de constantes do projeto para os seletores do Header. */
class HeaderLists(
    val songs: List<String>,
    val sections: List<String>,
    val weather: List<String>,
    val types: List<String>,
    val battleScenes: List<String>,
) {
    companion object {
        private val DEFINE = Regex("(?m)^[ \\t]*#[ \\t]*define[ \\t]+(\\w+)")

        private fun defs(text: String?): List<String> =
            if (text == null) emptyList() else DEFINE.findAll(text).map { it.groupValues[1] }.distinct().toList()

        fun load(f: ProjectFiles): HeaderLists {
            val songs = defs(f.readText("include/constants/songs.h"))
                .filter { it.startsWith("SE_") || it.startsWith("MUS_") }
                .sorted()
            val sections = f.readText("src/data/region_map/region_map_sections.json")?.let { text ->
                MiniJson.parse(text).asObj()?.get("map_sections").asList()
                    ?.mapNotNull { (it.asObj()?.get("id") ?: it.asObj()?.get("map_section")) as? String }
                    ?.filter { it.startsWith("MAPSEC_") }
            }.orEmpty().distinct().sorted()
            val weather = defs(f.readText("include/constants/weather.h")).filter { it.startsWith("WEATHER_") }
            val mapTypes = f.readText("include/constants/map_types.h")
            return HeaderLists(
                songs = songs,
                sections = sections,
                weather = weather,
                types = defs(mapTypes).filter { it.startsWith("MAP_TYPE_") },
                battleScenes = defs(mapTypes).filter { it.startsWith("MAP_BATTLE_SCENE_") },
            )
        }
    }
}

object MapHeaders {
    private const val K_SONG = "music"
    private const val K_SECTION = "region_map_section"
    private const val K_FLASH = "requires_flash"
    private const val K_WEATHER = "weather"
    private const val K_TYPE = "map_type"
    private const val K_BATTLE = "battle_scene"
    private const val K_SHOW = "show_map_name"
    private const val K_RUN = "allow_running"
    private const val K_BIKE = "allow_cycling"
    private const val K_ESC = "allow_escaping"
    private const val K_FLOOR = "floor_number"

    /** Lê o cabeçalho de um map.json já interpretado. Campos ausentes ficam no padrão. */
    fun parse(json: Map<String, Any?>): MapHeader {
        fun s(k: String) = json[k] as? String ?: ""
        fun b(k: String, def: Boolean) = when (val v = json[k]) {
            is Boolean -> v
            is Double -> v != 0.0
            is String -> v == "1" || v.equals("true", true)
            else -> def
        }
        return MapHeader(
            song = s(K_SONG),
            section = s(K_SECTION),
            requiresFlash = b(K_FLASH, false),
            weather = s(K_WEATHER),
            type = s(K_TYPE),
            battleScene = s(K_BATTLE),
            showName = b(K_SHOW, true),
            allowRunning = b(K_RUN, false),
            allowBiking = b(K_BIKE, false),
            allowEscaping = b(K_ESC, false),
            floor = (json[K_FLOOR] as? Double)?.toInt() ?: 0,
        )
    }

    /** Posição do valor de uma chave de nível raiz: (início, fim exclusivo) do valor, e o fim do último valor raiz. */
    internal class Top(val values: Map<String, IntRange>, val order: List<String>)

    internal fun scanTop(text: String): Top {
        val values = LinkedHashMap<String, IntRange>()
        var i = text.indexOf('{')
        if (i < 0) throw MapLoadException("map.json inválido.")
        i++
        val n = text.length
        fun skipWs() { while (i < n && text[i].isWhitespace()) i++ }
        fun skipString(): Int {
            val st = i
            i++
            while (i < n && text[i] != '"') { if (text[i] == '\\') i++; i++ }
            i++
            return st
        }
        fun skipValue() {
            skipWs()
            if (i >= n) return
            when (text[i]) {
                '"' -> skipString()
                '{', '[' -> {
                    var depth = 0
                    while (i < n) {
                        val c = text[i]
                        if (c == '"') { skipString(); continue }
                        if (c == '{' || c == '[') depth++
                        if (c == '}' || c == ']') { depth--; if (depth == 0) { i++; break } }
                        i++
                    }
                }
                else -> while (i < n && text[i] != ',' && text[i] != '}' && !text[i].isWhitespace()) i++
            }
        }
        while (true) {
            skipWs()
            if (i >= n || text[i] == '}') break
            if (text[i] == ',') { i++; continue }
            if (text[i] != '"') break
            val ks = skipString()
            val key = text.substring(ks + 1, i - 1)
            skipWs()
            if (i < n && text[i] == ':') i++
            skipWs()
            val vs = i
            skipValue()
            values[key] = vs until i
        }
        return Top(values, values.keys.toList())
    }

    private fun lit(v: Any): String = when (v) {
        is String -> MapEvents.quote(v)
        else -> v.toString()
    }

    /**
     * Grava só os campos do cabeçalho que mudaram entre [before] e [after], trocando o valor no lugar
     * (sem reformatar o arquivo). Campo que não existia no arquivo é inserido depois de "layout".
     */
    fun write(text: String, before: MapHeader, after: MapHeader): String {
        val changes = ArrayList<Pair<String, Any>>()
        fun diff(k: String, a: Any, b: Any) { if (a != b) changes += k to b }
        diff(K_SONG, before.song, after.song)
        diff(K_SECTION, before.section, after.section)
        diff(K_FLASH, before.requiresFlash, after.requiresFlash)
        diff(K_WEATHER, before.weather, after.weather)
        diff(K_TYPE, before.type, after.type)
        diff(K_BATTLE, before.battleScene, after.battleScene)
        diff(K_SHOW, before.showName, after.showName)
        diff(K_RUN, before.allowRunning, after.allowRunning)
        diff(K_BIKE, before.allowBiking, after.allowBiking)
        diff(K_ESC, before.allowEscaping, after.allowEscaping)
        diff(K_FLOOR, before.floor, after.floor)
        var out = text
        val crlf = out.contains("\r\n")
        val nl = if (crlf) "\r\n" else "\n"
        for ((k, v) in changes) {
            val top = scanTop(out)
            val r = top.values[k]
            if (r != null) {
                out = out.replaceRange(r.first, r.last + 1, lit(v))
            } else {
                // insere depois de "layout" (ou do primeiro campo), com a mesma indentação
                val anchor = top.values["layout"] ?: top.values[top.order.firstOrNull() ?: ""]
                    ?: throw MapLoadException("Não achei onde gravar $k no map.json.")
                val lineStart = out.lastIndexOf('\n', anchor.first) + 1
                val ind = out.substring(lineStart).takeWhile { it == ' ' || it == '\t' }
                val at = anchor.last + 1
                out = out.substring(0, at) + "," + nl + ind + MapEvents.quote(k) + ": " + lit(v) + out.substring(at)
            }
        }
        return out
    }
}

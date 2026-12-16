package com.sapolindu.emeraldeditor.map

import com.sapolindu.emeraldeditor.ow.encodePng4
import com.sapolindu.emeraldeditor.ow.palText

/** Arquivos do projeto com leitura e gravação (Android: SafFiles). */
interface ProjectStore : ProjectFiles {
    fun writeBytes(path: String, bytes: ByteArray)
    fun exists(path: String): Boolean
}

/** Valores do cabeçalho de um mapa novo (constantes do projeto). */
class NewHeader(val song: String, val section: String, val weather: String, val type: String, val battleScene: String)

/** Layout a criar. [folder]: pasta em data/layouts (padrão: o nome). */
class NewLayoutSpec(
    val name: String,
    val id: String,
    val width: Int,
    val height: Int,
    val primary: String,
    val secondary: String,
    folder: String? = null,
) {
    val folder: String = folder ?: name
}

/**
 * Operações do menu File: mapa, layout e tileset novos, e duplicar mapa/layout.
 * Porta do Project::createNewMap / createNewLayout / createNewTileset / saveMap do Porymap.
 * Sem dependência do Android. Tudo é validado antes de gravar, para um erro não deixar o projeto pela metade.
 */
object ProjectOps {
    const val GROUPS = "data/maps/map_groups.json"
    const val LAYOUTS = "data/layouts/layouts.json"
    private const val EVENT_SCRIPTS = "data/event_scripts.s"

    fun u16(d: IntArray): ByteArray {
        val out = ByteArray(d.size * 2)
        d.forEachIndexed { i, b ->
            out[i * 2] = b.toByte()
            out[i * 2 + 1] = (b shr 8).toByte()
        }
        return out
    }

    // ───────────── nomes ─────────────

    private fun snakeUpper(name: String) = name.replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase()
    fun mapConst(name: String) = "MAP_" + snakeUpper(name)
    fun layoutId(name: String) = "LAYOUT_" + snakeUpper(name)

    private val IDENT = Regex("[A-Za-z_][A-Za-z0-9_]*")

    private fun checkIdent(what: String, s: String) {
        if (!IDENT.matches(s)) throw MapLoadException("O nome $what só pode ter letras, números e _ (sem espaço), e não começar com número.")
    }

    // ───────────── opções do porymap.project.cfg ─────────────

    private class Opts(val cfg: ProjectCfg, raw: String?) {
        private val kv = HashMap<String, String>()
        init {
            raw?.lineSequence()?.forEach { l ->
                val k = l.substringBefore('=', "").trim()
                if (k.isNotEmpty() && !k.startsWith("#")) kv[k] = l.substringAfter('=', "").trim()
            }
        }
        fun bool(k: String, def: Boolean) = kv[k]?.let { it == "1" || it.equals("true", true) } ?: def
        fun int(k: String, def: Int) = kv[k]?.let { parseNum(it) } ?: def
        val poryscript get() = bool("use_poryscript", false)
        val textFile get() = bool("create_map_text_file", cfg.version != "pokeemerald")
        val allowFlags get() = bool("enable_map_allow_flags", cfg.version != "pokeruby")
        val floor get() = bool("enable_floor_number", cfg.firered)
        val block: Int
            get() = (int("default_metatile", 1) and 0x3FF) or ((int("default_collision", 0) and 3) shl 10) or ((int("default_elevation", 3) and 15) shl 12)
        val border: IntArray
            get() {
                val l = kv["new_map_border_metatiles"]?.split(',')?.mapNotNull { parseNum(it.trim()) }
                if (l != null && l.size == 4) return l.toIntArray()
                return if (cfg.firered) intArrayOf(0x14, 0x15, 0x1C, 0x1D) else intArrayOf(0x1D4, 0x1D5, 0x1DC, 0x1DD)
            }

        private fun parseNum(s: String): Int? =
            if (s.startsWith("0x", true)) s.substring(2).toIntOrNull(16) else s.toIntOrNull()
    }

    // ───────────── edição de JSON preservando o texto ─────────────

    /** Posição do ']' que fecha o '[' em [open] (ignora o que está dentro de strings). */
    private fun matchClose(t: String, open: Int): Int {
        var depth = 0
        var inStr = false
        var i = open
        while (i < t.length) {
            val c = t[i]
            if (inStr) {
                if (c == '\\') i++ else if (c == '"') inStr = false
            } else when (c) {
                '"' -> inStr = true
                '[', '{' -> depth++
                ']', '}' -> { depth--; if (depth == 0) return i }
            }
            i++
        }
        throw MapLoadException("JSON incompleto.")
    }

    /** Põe [item] no fim do array "[key]" do JSON, sem mexer no resto do arquivo. */
    private fun appendItem(text: String, key: String, item: String, indent: String): String {
        val m = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\\[").find(text) ?: throw MapLoadException("Não achei \"$key\" no JSON.")
        val open = m.range.last
        val close = matchClose(text, open)
        val inner = text.substring(open + 1, close)
        if (inner.isBlank()) return text.substring(0, open + 1) + "\n" + indent + item + "\n  " + text.substring(close)
        var end = close - 1
        while (text[end].isWhitespace()) end--
        return text.substring(0, end + 1) + ",\n" + indent + item + text.substring(end + 1)
    }

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun layoutEntry(id: String, name: String, w: Int, h: Int, p: String, s: String, folder: String) = """{
      "id": ${q(id)},
      "name": ${q(name)},
      "width": $w,
      "height": $h,
      "primary_tileset": ${q(p)},
      "secondary_tileset": ${q(s)},
      "border_filepath": ${q("data/layouts/$folder/border.bin")},
      "blockdata_filepath": ${q("data/layouts/$folder/map.bin")}
    }"""

    private fun text(f: ProjectStore, p: String) = f.readText(p) ?: throw MapLoadException("Não achei $p.")

    // ───────────── layout ─────────────

    private fun checkLayoutSpec(layouts: Map<String, LayoutInfo>, s: NewLayoutSpec, f: ProjectStore) {
        checkIdent("do layout", s.name)
        checkIdent("da pasta do layout", s.folder)
        if (!Regex("LAYOUT_[A-Za-z0-9_]+").matches(s.id)) throw MapLoadException("O ID do layout precisa começar com LAYOUT_ (ex.: LAYOUT_MEU_MAPA).")
        if (layouts.containsKey(s.id)) throw MapLoadException("Já existe o layout ${s.id}.")
        if (layouts.values.any { it.name.equals(s.name, true) }) throw MapLoadException("Já existe um layout chamado ${s.name}.")
        if (s.width < 1 || s.height < 1) throw MapLoadException("O tamanho do layout precisa ser pelo menos 1×1.")
        // limite do Porymap: (largura + 15) × (altura + 14) <= 10240
        if ((s.width + 15) * (s.height + 14) > 10240) throw MapLoadException("Layout grande demais (limite: (largura+15)×(altura+14) ≤ 10240).")
        if (s.primary.isBlank() || s.secondary.isBlank()) throw MapLoadException("Escolha os dois tilesets.")
        if (f.exists("data/layouts/${s.folder}")) throw MapLoadException("A pasta data/layouts/${s.folder} já existe.")
    }

    private fun writeLayout(f: ProjectStore, s: NewLayoutSpec, blocks: ByteArray, border: ByteArray) {
        f.writeBytes("data/layouts/${s.folder}/map.bin", blocks)
        f.writeBytes("data/layouts/${s.folder}/border.bin", border)
        f.writeBytes(LAYOUTS, appendItem(text(f, LAYOUTS), "layouts",
            layoutEntry(s.id, s.name, s.width, s.height, s.primary, s.secondary, s.folder), "    ").toByteArray())
    }

    fun createLayout(f: ProjectStore, layouts: Map<String, LayoutInfo>, s: NewLayoutSpec, cfg: ProjectCfg, cfgRaw: String?) {
        checkLayoutSpec(layouts, s, f)
        val o = Opts(cfg, cfgRaw)
        writeLayout(f, s, u16(IntArray(s.width * s.height) { o.block }), u16(o.border))
    }

    fun duplicateLayout(
        f: ProjectStore, layouts: Map<String, LayoutInfo>, src: LayoutInfo, name: String, id: String,
        blocks: ByteArray, border: ByteArray, cfg: ProjectCfg, cfgRaw: String?,
    ) {
        val s = NewLayoutSpec(name, id, src.width, src.height, src.primary, src.secondary)
        checkLayoutSpec(layouts, s, f)
        writeLayout(f, s, blocks, border)
    }

    // ───────────── mapa ─────────────

    private fun checkMap(f: ProjectStore, groups: List<MapGroup>, name: String, group: String) {
        checkIdent("do mapa", name)
        if (groups.none { it.label == group }) throw MapLoadException("Escolha um grupo de mapas.")
        if (groups.any { g -> g.maps.any { it.equals(name, true) } } || f.exists("data/maps/$name"))
            throw MapLoadException("Já existe um mapa chamado $name.")
    }

    private fun mapJson(name: String, id: String, layout: String, h: NewHeader, o: Opts): String {
        val sb = StringBuilder("{\n")
        fun field(k: String, v: String) = sb.append("  ").append(q(k)).append(": ").append(v).append(",\n")
        field("id", q(id)); field("name", q(name)); field("layout", q(layout))
        field("music", q(h.song)); field("region_map_section", q(h.section)); field("requires_flash", "false")
        field("weather", q(h.weather)); field("map_type", q(h.type))
        if (o.allowFlags) { field("allow_cycling", "false"); field("allow_escaping", "false"); field("allow_running", "false") }
        field("show_map_name", "true")
        if (o.floor) field("floor_number", "0")
        field("battle_scene", q(h.battleScene))
        field("connections", "null")
        field("object_events", "[]"); field("warp_events", "[]"); field("coord_events", "[]")
        sb.append("  \"bg_events\": []\n}\n")
        return sb.toString()
    }

    /** scripts.inc / text.inc e a linha em event_scripts.s, como o Porymap faz num mapa novo. */
    private fun writeScripts(f: ProjectStore, name: String, o: Opts) {
        val ext = if (o.poryscript) ".pory" else ".inc"
        val dir = "data/maps/$name"
        f.writeBytes("$dir/scripts$ext", (if (o.poryscript) "mapscripts ${name}_MapScripts {}\n" else "${name}_MapScripts::\n\t.byte 0\n").toByteArray())
        if (o.textFile) f.writeBytes("$dir/text$ext", "\n".toByteArray())
        var add = "\n\t.include \"$dir/scripts.inc\"\n"
        if (o.textFile) add += "\t.include \"$dir/text.inc\"\n"
        val old = f.readText(EVENT_SCRIPTS) ?: ""
        f.writeBytes(EVENT_SCRIPTS, (old + add).toByteArray())
    }

    private fun addToGroup(f: ProjectStore, group: String, name: String) {
        f.writeBytes(GROUPS, appendItem(text(f, GROUPS), group, q(name), "    ").toByteArray())
    }

    /** Mapa novo. [newLayout] cria também o layout; senão usa o [layoutId] que já existe. */
    fun createMap(
        f: ProjectStore, groups: List<MapGroup>, layouts: Map<String, LayoutInfo>, name: String, group: String,
        header: NewHeader, newLayout: NewLayoutSpec?, layoutId: String?, cfg: ProjectCfg, cfgRaw: String?,
    ) {
        checkMap(f, groups, name, group)
        val o = Opts(cfg, cfgRaw)
        val lid: String
        if (newLayout != null) {
            checkLayoutSpec(layouts, newLayout, f)
            lid = newLayout.id
        } else {
            if (layoutId == null || !layouts.containsKey(layoutId)) throw MapLoadException("Escolha um layout.")
            lid = layoutId
        }
        // tudo certo: grava
        if (newLayout != null) writeLayout(f, newLayout, u16(IntArray(newLayout.width * newLayout.height) { o.block }), u16(o.border))
        f.writeBytes("data/maps/$name/map.json", mapJson(name, mapConst(name), lid, header, o).toByteArray())
        writeScripts(f, name, o)
        addToGroup(f, group, name)
    }

    /**
     * Copia o map.json (cabeçalho, conexões e eventos) de [src] para um mapa novo. Com [withLayout], também
     * cria um layout próprio a partir de [blocks]/[border]; sem, o mapa novo usa o mesmo layout do original.
     */
    fun duplicateMap(
        f: ProjectStore, groups: List<MapGroup>, layouts: Map<String, LayoutInfo>, src: String, name: String, group: String,
        withLayout: Boolean, srcLayout: LayoutInfo?, blocks: ByteArray?, border: ByteArray?, cfg: ProjectCfg, cfgRaw: String?,
    ) {
        checkMap(f, groups, name, group)
        val o = Opts(cfg, cfgRaw)
        var json = text(f, "data/maps/$src/map.json")
        var spec: NewLayoutSpec? = null
        if (withLayout) {
            val l = srcLayout ?: throw MapLoadException("Layout do mapa original não encontrado.")
            spec = NewLayoutSpec(name + "_Layout", layoutId(name), l.width, l.height, l.primary, l.secondary, name)
            checkLayoutSpec(layouts, spec, f)
            json = MapParsers.setJsonString(json, "layout", spec.id)
        }
        json = MapParsers.setJsonString(json, "id", mapConst(name))
        json = MapParsers.setJsonString(json, "name", name)
        if (spec != null) writeLayout(f, spec, blocks ?: throw MapLoadException("Sem os blocos do layout."), border ?: u16(o.border))
        f.writeBytes("data/maps/$name/map.json", json.toByteArray())
        writeScripts(f, name, o)
        addToGroup(f, group, name)
    }

    // ───────────── tileset ─────────────

    /** Tileset novo e vazio: tiles.png em branco, 16 paletas, metatiles e atributos zerados, e as entradas nos .h. */
    fun createTileset(f: ProjectStore, existing: List<String>, label: String, secondary: Boolean, cfg: ProjectCfg, checkerboard: Boolean = true) {
        if (!label.startsWith("gTileset_") || label.length <= 9) throw MapLoadException("O nome do tileset precisa começar com gTileset_ (ex.: gTileset_MeuTileset).")
        checkIdent("do tileset", label)
        if (existing.any { it.equals(label, true) }) throw MapLoadException("Já existe o tileset $label.")
        val base = label.removePrefix("gTileset_")
        val dir = "data/tilesets/" + (if (secondary) "secondary" else "primary") + "/" + base.replace(Regex("([a-z])([A-Z0-9])"), "$1_$2").lowercase()
        if (f.exists(dir)) throw MapLoadException("A pasta $dir já existe.")
        val headersP = "src/data/tilesets/headers.h"
        val graphicsP = "src/data/tilesets/graphics.h"
        val metaP = "src/data/tilesets/metatiles.h"
        val headers = f.readText(headersP) ?: throw MapLoadException("Não achei $headersP.")
        val graphics = f.readText(graphicsP) ?: throw MapLoadException("Não achei $graphicsP.")
        val metaH = f.readText(metaP) ?: throw MapLoadException("Não achei $metaP.")

        val tiles = if (secondary) 1024 - cfg.primaryTiles else cfg.primaryTiles
        val metatiles = if (secondary) 1024 - cfg.primaryMetatiles else cfg.primaryMetatiles
        val tpm = cfg.tilesPerMetatile
        val pal0 = IntArray(16).also { it[1] = 0xFF00FF }
        val png = encodePng4(128, (tiles / 16) * 8, ByteArray(128 * (tiles / 16) * 8), pal0)
        val meta = IntArray(metatiles * tpm) { i ->
            if (!checkerboard) 0 else {
                val m = i / tpm
                val t = if ((m / 8) % 2 == 0) (if (m % 2 == 0) 1 else 2) else (if (m % 2 == 1) 1 else 2)
                t + (if (secondary) cfg.primaryTiles else 0)
            }
        }
        val attrBytes = if (cfg.firered) 4 else 2

        f.writeBytes("$dir/tiles.png", png)
        for (i in 0 until 16) f.writeBytes("$dir/palettes/%02d.pal".format(i), palText(if (i == 0) pal0 else IntArray(16)).toByteArray())
        f.writeBytes("$dir/metatiles.bin", u16(meta))
        f.writeBytes("$dir/metatile_attributes.bin", ByteArray(metatiles * attrBytes))

        val sec = if (secondary) "TRUE" else "FALSE"
        val h = StringBuilder("\nconst struct Tileset $label =\n{\n")
        if (headers.contains(".isCompressed")) h.append("    .isCompressed = TRUE,\n")
        h.append("    .isSecondary = $sec,\n    .tiles = gTilesetTiles_$base,\n    .palettes = gTilesetPalettes_$base,\n")
        h.append("    .metatiles = gMetatiles_$base,\n    .metatileAttributes = gMetatileAttributes_$base,\n")
        if (headers.contains(".callback")) h.append("    .callback = NULL,\n")
        h.append("};\n")
        f.writeBytes(headersP, (headers + h).toByteArray())

        val g = StringBuilder("\nconst u16 gTilesetPalettes_$base[][16] =\n{\n")
        for (i in 0 until 16) g.append("    INCBIN_U16(\"$dir/palettes/%02d.gbapal\"),\n".format(i))
        g.append("};\n\nconst u32 gTilesetTiles_$base[] = INCBIN_U32(\"$dir/tiles.4bpp.lz\");\n")
        f.writeBytes(graphicsP, (graphics + g).toByteArray())

        val bits = attrBytes * 8
        f.writeBytes(metaP, (metaH + "\nconst u16 gMetatiles_$base[] = INCBIN_U16(\"$dir/metatiles.bin\");\n" +
            "const u$bits gMetatileAttributes_$base[] = INCBIN_U$bits(\"$dir/metatile_attributes.bin\");\n").toByteArray())
    }
}

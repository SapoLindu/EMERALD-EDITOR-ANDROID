package com.sapolindu.emeraldeditor.map

import com.sapolindu.emeraldeditor.ow.decodeIndexedPng

/** Acesso de leitura aos arquivos do projeto (caminhos relativos a raiz). Android: SafFiles. */
interface ProjectFiles {
    fun readBytes(path: String): ByteArray?
    fun readText(path: String): String? = readBytes(path)?.toString(Charsets.UTF_8)
}

class MapLoadException(message: String) : Exception(message)

/** Opcoes do projeto (porymap.project.cfg) que mudam como os metatiles sao lidos. */
class ProjectCfg(val tripleLayer: Boolean, val firered: Boolean) {
    val primaryTiles get() = if (firered) 640 else 512
    val primaryMetatiles get() = if (firered) 640 else 512
    val primaryPals get() = if (firered) 7 else 6
    val tilesPerMetatile get() = if (tripleLayer) 12 else 8

    companion object {
        fun parse(text: String?): ProjectCfg {
            var triple = false
            var firered = false
            text?.lineSequence()?.forEach { line ->
                val k = line.substringBefore('=', "").trim()
                val v = line.substringAfter('=', "").trim()
                if (k == "enable_triple_layer_metatiles") triple = v == "1" || v.equals("true", true)
                if (k == "base_game_version") firered = v == "pokefirered"
            }
            return ProjectCfg(triple, firered)
        }
    }
}

class MapGroup(val label: String, val maps: List<String>) {
    val title: String get() = label.removePrefix("gMapGroup_")
}

class LayoutInfo(
    val id: String,
    val name: String,
    val width: Int,
    val height: Int,
    val primary: String,
    val secondary: String,
    val border: String,
    val blockdata: String,
)

object MapParsers {
    fun mapGroups(text: String): List<MapGroup> {
        val root = MiniJson.parse(text).asObj() ?: throw MapLoadException("map_groups.json inválido")
        val order = root["group_order"].asList()?.mapNotNull { it as? String } ?: root.keys.toList()
        return order.map { g ->
            MapGroup(g, root[g].asList()?.mapNotNull { it as? String } ?: emptyList())
        }
    }

    fun layouts(text: String): Map<String, LayoutInfo> {
        val root = MiniJson.parse(text).asObj() ?: throw MapLoadException("layouts.json inválido")
        val out = LinkedHashMap<String, LayoutInfo>()
        root["layouts"].asList()?.forEach { e ->
            val o = e.asObj() ?: return@forEach
            val id = o["id"] as? String ?: return@forEach
            out[id] = LayoutInfo(
                id = id,
                name = o["name"] as? String ?: id,
                width = (o["width"] as? Double)?.toInt() ?: 0,
                height = (o["height"] as? Double)?.toInt() ?: 0,
                primary = o["primary_tileset"] as? String ?: "",
                secondary = o["secondary_tileset"] as? String ?: "",
                border = o["border_filepath"] as? String ?: "",
                blockdata = o["blockdata_filepath"] as? String ?: "",
            )
        }
        return out
    }

    /** map.bin / border.bin: u16 little-endian por bloco. Arquivo curto demais completa com zeros. */
    fun blocks(bytes: ByteArray?, count: Int): IntArray = IntArray(count) { i ->
        val p = i * 2
        if (bytes == null || p + 1 >= bytes.size) 0
        else (bytes[p].toInt() and 255) or ((bytes[p + 1].toInt() and 255) shl 8)
    }
}

/** Um tileset ja lido: pixels (indices) do tiles.png, paletas e metatiles. */
class Tileset(
    val label: String,
    val tilesW: Int,
    val tilesH: Int,
    private val tilePx: IntArray,
    val palettes: List<IntArray?>,
    val metatiles: IntArray,
    val tilesPerMetatile: Int,
) {
    val metatileCount: Int get() = metatiles.size / tilesPerMetatile
    val tileCount: Int get() = (tilesW / 8) * (tilesH / 8)

    fun pixel(tile: Int, x: Int, y: Int): Int {
        val perRow = tilesW / 8
        val px = (tile % perRow) * 8 + x
        val py = (tile / perRow) * 8 + y
        if (py >= tilesH || px >= tilesW) return 0
        return tilePx[py * tilesW + px] and 0xF
    }
}

/**
 * Acha os arquivos de cada tileset do mesmo jeito que o Porymap:
 * headers.h (struct Tileset) -> simbolos -> graphics.h / metatiles.h (INCBIN) -> caminhos.
 */
class TilesetLoader(private val files: ProjectFiles, private val cfg: ProjectCfg) {
    private val cache = HashMap<String, Tileset>()
    private val headers by lazy { files.readText("src/data/tilesets/headers.h") ?: "" }
    private val graphics by lazy { files.readText("src/data/tilesets/graphics.h") ?: "" }
    private val metatilesH by lazy { files.readText("src/data/tilesets/metatiles.h") ?: "" }

    @Synchronized
    fun load(label: String, secondary: Boolean): Tileset {
        if (label.isBlank()) throw MapLoadException("O layout não informa o tileset.")
        cache[label]?.let { return it }
        val t = read(label, secondary)
        cache[label] = t
        return t
    }

    private fun read(label: String, secondary: Boolean): Tileset {
        val members = HashMap<String, String>()
        Regex("struct\\s+Tileset\\s+" + Regex.escape(label) + "\\s*=\\s*\\{(.*?)\\}\\s*;", RegexOption.DOT_MATCHES_ALL)
            .find(headers)?.groupValues?.get(1)?.let { body ->
                Regex("\\.(\\w+)\\s*=\\s*([^,\\n}]+)").findAll(body).forEach {
                    members[it.groupValues[1]] = it.groupValues[2].trim()
                }
            }

        val stripped = label.removePrefix("gTileset_")
        val dir = "data/tilesets/" + (if (secondary) "secondary" else "primary") + "/" +
            stripped.replace(Regex("([a-z])([A-Z0-9])"), "$1_$2").lowercase()

        val tilesSym = members["tiles"]
        val palsSym = members["palettes"]
        val metaSym = members["metatiles"]

        var tilesPath = tilesSym?.let { incbin(graphics, it) }
        val palPaths = palsSym?.let { incbinArray(graphics, it) } ?: emptyList()
        var metaPath = metaSym?.let { incbin(metatilesH, it) }

        tilesPath = if (tilesPath != null) swapExt(tilesPath, "png") else "$dir/tiles.png"
        metaPath = metaPath ?: "$dir/metatiles.bin"
        val palFiles = if (palPaths.isNotEmpty()) palPaths.map { swapExt(it, "pal") }
        else (0 until 16).map { "$dir/palettes/%02d.pal".format(it) }

        val pngBytes = files.readBytes(tilesPath)
            ?: throw MapLoadException("Não achei $tilesPath (tileset $label).")
        val png = decodeIndexedPng(pngBytes)
            ?: throw MapLoadException("$tilesPath não é um PNG indexado (tileset $label).")

        val metaBytes = files.readBytes(metaPath)
            ?: throw MapLoadException("Não achei $metaPath (tileset $label).")
        val tpm = cfg.tilesPerMetatile
        val count = metaBytes.size / (2 * tpm)
        val meta = IntArray(count * tpm) { i ->
            (metaBytes[i * 2].toInt() and 255) or ((metaBytes[i * 2 + 1].toInt() and 255) shl 8)
        }

        val pals = palFiles.map { p -> files.readText(p)?.let(::jasc) }
        return Tileset(label, png.w, png.h, png.idx, pals, meta, tpm)
    }

    private fun incbin(text: String, symbol: String): String? =
        Regex("\\b" + Regex.escape(symbol) + "\\s*\\[\\s*\\]\\s*=\\s*(?:INCBIN|INCGFX)_[US]\\d+\\(\\s*\"([^\"]+)\"")
            .find(text)?.groupValues?.get(1)

    private fun incbinArray(text: String, symbol: String): List<String> {
        val body = Regex("\\b" + Regex.escape(symbol) + "\\s*\\[[^\\]]*\\]\\s*\\[[^\\]]*\\]\\s*=\\s*\\{(.*?)\\}\\s*;", RegexOption.DOT_MATCHES_ALL)
            .find(text)?.groupValues?.get(1) ?: return emptyList()
        return Regex("\"([^\"]+)\"").findAll(body).map { it.groupValues[1] }.toList()
    }

    /** tiles.4bpp.lz -> tiles.png, 00.gbapal -> 00.pal */
    private fun swapExt(path: String, ext: String): String {
        val slash = path.lastIndexOf('/')
        val dir = if (slash >= 0) path.substring(0, slash + 1) else ""
        val name = path.substring(slash + 1).substringBefore('.')
        return "$dir$name.$ext"
    }

    /** Paleta JASC-PAL -> 16 cores ARGB. */
    private fun jasc(text: String): IntArray? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 4 || lines[0] != "JASC-PAL") return null
        val out = IntArray(16)
        for (i in 0 until 16) {
            val parts = lines.getOrNull(3 + i)?.split(Regex("\\s+")) ?: break
            if (parts.size < 3) break
            val r = parts[0].toIntOrNull() ?: 0
            val g = parts[1].toIntOrNull() ?: 0
            val b = parts[2].toIntOrNull() ?: 0
            out[i] = (0xFF shl 24) or ((r and 255) shl 16) or ((g and 255) shl 8) or (b and 255)
        }
        return out
    }
}

class RenderedChunk(val bx: Int, val by: Int, val wPx: Int, val hPx: Int, val pixels: IntArray)

class RenderedSheet(val pixels: IntArray, val wPx: Int, val hPx: Int, val cols: Int, val total: Int)

/** Desenha metatiles e mapas em arrays ARGB (sem Android). */
class MapRenderer(val cfg: ProjectCfg, val primary: Tileset?, val secondary: Tileset?) {
    private val pals: Array<IntArray> = Array(16) { p ->
        val src = if (p < cfg.primaryPals) primary else secondary
        src?.palettes?.getOrNull(p) ?: IntArray(16) { c ->
            val g = c * 17
            (0xFF shl 24) or (g shl 16) or (g shl 8) or g
        }
    }
    private val backdrop = pals[0][0] or (0xFF shl 24)
    private val cache = HashMap<Int, IntArray>()
    private val invalid = IntArray(256) { i -> if (((i % 16) / 8 + (i / 16) / 8) % 2 == 0) 0xFFFF00FF.toInt() else 0xFF400040.toInt() }

    @Synchronized
    fun metatile(id: Int): IntArray = cache.getOrPut(id) { build(id) }

    private fun build(id: Int): IntArray {
        val inPrimary = id < cfg.primaryMetatiles
        val ts = if (inPrimary) primary else secondary
        val local = if (inPrimary) id else id - cfg.primaryMetatiles
        if (ts == null || local < 0 || local >= ts.metatileCount) return invalid
        val out = IntArray(256) { backdrop }
        val tpm = ts.tilesPerMetatile
        for (layer in 0 until tpm / 4) {
            for (t in 0 until 4) {
                drawTile(out, (t % 2) * 8, (t / 2) * 8, ts.metatiles[local * tpm + layer * 4 + t])
            }
        }
        return out
    }

    private fun drawTile(out: IntArray, ox: Int, oy: Int, raw: Int) {
        val tileId = raw and 0x3FF
        val xf = (raw shr 10) and 1 == 1
        val yf = (raw shr 11) and 1 == 1
        val pal = pals[(raw shr 12) and 0xF]
        val inPrimary = tileId < cfg.primaryTiles
        val ts = (if (inPrimary) primary else secondary) ?: return
        val local = if (inPrimary) tileId else tileId - cfg.primaryTiles
        for (y in 0 until 8) for (x in 0 until 8) {
            val ci = ts.pixel(local, if (xf) 7 - x else x, if (yf) 7 - y else y)
            if (ci != 0) out[(oy + y) * 16 + ox + x] = pal[ci]
        }
    }

    /** blocks: valor bruto u16 de cada bloco do map.bin (id do metatile = 10 bits baixos). */
    fun renderMap(w: Int, h: Int, blocks: IntArray, chunkBlocks: Int = 64): List<RenderedChunk> {
        val out = ArrayList<RenderedChunk>()
        var by = 0
        while (by < h) {
            val ch = minOf(chunkBlocks, h - by)
            var bx = 0
            while (bx < w) {
                val cw = minOf(chunkBlocks, w - bx)
                val wPx = cw * 16
                val px = IntArray(wPx * ch * 16)
                for (y in 0 until ch) for (x in 0 until cw) {
                    val mt = metatile(blocks[(by + y) * w + (bx + x)] and 0x3FF)
                    for (r in 0 until 16) System.arraycopy(mt, r * 16, px, (y * 16 + r) * wPx + x * 16, 16)
                }
                out.add(RenderedChunk(bx, by, wPx, ch * 16, px))
                bx += cw
            }
            by += ch
        }
        return out
    }

    /** Todos os metatiles (primarios + secundarios) em grade, como o seletor do Porymap. */
    fun renderSheet(cols: Int = 8): RenderedSheet {
        val total = cfg.primaryMetatiles + (secondary?.metatileCount ?: 0)
        val rows = (total + cols - 1) / cols
        val wPx = cols * 16
        val px = IntArray(wPx * rows * 16)
        for (id in 0 until total) {
            val inPrimary = id < cfg.primaryMetatiles
            val have = if (inPrimary) id < (primary?.metatileCount ?: 0) else true
            if (!have) continue
            val mt = metatile(id)
            val cx = (id % cols) * 16
            val cy = (id / cols) * 16
            for (r in 0 until 16) System.arraycopy(mt, r * 16, px, (cy + r) * wPx + cx, 16)
        }
        return RenderedSheet(px, wPx, rows * 16, cols, total)
    }
}

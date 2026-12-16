package com.sapolindu.emeraldeditor.map

import com.sapolindu.emeraldeditor.ow.decodeIndexedPng

/** Acesso de leitura aos arquivos do projeto (caminhos relativos a raiz). Android: SafFiles. */
interface ProjectFiles {
    fun readBytes(path: String): ByteArray?
    fun readText(path: String): String? = readBytes(path)?.toString(Charsets.UTF_8)
}

class MapLoadException(message: String) : Exception(message)

/** Opcoes do projeto (porymap.project.cfg) que mudam como os metatiles sao lidos. */
class ProjectCfg(
    val tripleLayer: Boolean,
    val firered: Boolean,
    /** base_game_version: pokeemerald, pokefirered ou pokeruby. */
    val version: String = if (firered) "pokefirered" else "pokeemerald",
    /** prefabs_filepath, relativo à raiz do projeto. */
    val prefabsPath: String = "prefabs.json",
) {
    val primaryTiles get() = if (firered) 640 else 512
    val primaryMetatiles get() = if (firered) 640 else 512
    val primaryPals get() = if (firered) 7 else 6
    val tilesPerMetatile get() = if (tripleLayer) 12 else 8

    companion object {
        fun parse(text: String?): ProjectCfg {
            var triple = false
            var firered = false
            var version = "pokeemerald"
            var prefabs = "prefabs.json"
            text?.lineSequence()?.forEach { line ->
                val k = line.substringBefore('=', "").trim()
                val v = line.substringAfter('=', "").trim()
                if (k == "enable_triple_layer_metatiles") triple = v == "1" || v.equals("true", true)
                if (k == "base_game_version") {
                    firered = v == "pokefirered"
                    if (v.isNotEmpty()) version = v
                }
                // caminho absoluto não dá para abrir pelo SAF: fica o padrão
                if (k == "prefabs_filepath" && v.isNotEmpty() && !v.startsWith("/") && !v.contains(":")) prefabs = v.removePrefix("./")
            }
            return ProjectCfg(triple, firered, version, prefabs)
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

/** Conexão do map.json. [extra]: campos desconhecidos, preservados ao gravar. */
data class MapConnection(val direction: String, val mapId: String, val offset: Int, val extra: Map<String, Any?> = emptyMap())

/** Faixa do vizinho, em blocos: posição (bx,by) no mapa atual, tamanho e origem no vizinho. */
class StripSpec(val bx: Int, val by: Int, val w: Int, val h: Int, val cropX: Int, val cropY: Int)

object MapParsers {
    /** Balde: troca o metatile da área contígua (4 lados), mantendo colisão/elevação. Devolve os blocos mudados. */
    fun floodFill(blocks: IntArray, w: Int, h: Int, x: Int, y: Int, value: Int, mask: Int = 0x3FF): List<Int> {
        val from = blocks[y * w + x] and mask
        if (from == value) return emptyList()
        val changed = ArrayList<Int>()
        val stack = ArrayList<Int>()
        fun visit(i: Int) {
            if (blocks[i] and mask != from) return
            blocks[i] = (blocks[i] and mask.inv() and 0xFFFF) or value
            changed.add(i)
            stack.add(i)
        }
        visit(y * w + x)
        while (stack.isNotEmpty()) {
            val i = stack.removeAt(stack.size - 1)
            if (i % w > 0) visit(i - 1)
            if (i % w < w - 1) visit(i + 1)
            if (i >= w) visit(i - w)
            if (i < w * (h - 1)) visit(i + w)
        }
        return changed
    }

    /** Troca o texto de "key" sem reformatar o arquivo. Com id, só dentro do objeto que tem esse "id". */
    fun setJsonString(text: String, key: String, value: String, id: String? = null): String {
        var from = 0
        var to = text.length
        if (id != null) {
            val m = Regex("\"id\"\\s*:\\s*\"" + Regex.escape(id) + "\"").find(text) ?: throw MapLoadException("Não achei $id.")
            from = text.lastIndexOf('{', m.range.first)
            to = text.indexOf('}', m.range.last)
        }
        val g = Regex("\"" + key + "\"\\s*:\\s*\"([^\"]*)\"").find(text.substring(from, to))?.groups?.get(1)
            ?: throw MapLoadException("Não achei o campo $key.")
        return text.replaceRange(from + g.range.first, from + g.range.last + 1, value)
    }

    fun connections(map: Map<String, Any?>): List<MapConnection> =
        map["connections"].asList()?.mapNotNull { e ->
            val o = e.asObj() ?: return@mapNotNull null
            val d = o["direction"] as? String ?: return@mapNotNull null
            val id = o["map"] as? String ?: return@mapNotNull null
            MapConnection(d, id, (o["offset"] as? Double)?.toInt() ?: 0, o.filterKeys { it != "map" && it != "offset" && it != "direction" })
        } ?: emptyList()

    fun strip(c: MapConnection, w: Int, h: Int, cw: Int, ch: Int, depth: Int = 2): StripSpec? {
        val side = c.direction == "left" || c.direction == "right"
        if (!side && c.direction != "up" && c.direction != "down") return null
        val from = maxOf(0, c.offset)
        val len = minOf(if (side) h else w, c.offset + if (side) ch else cw) - from
        val d = minOf(depth, if (side) cw else ch)
        if (len <= 0 || d <= 0) return null
        val src = from - c.offset
        return when (c.direction) {
            "left" -> StripSpec(-d, from, d, len, cw - d, src)
            "right" -> StripSpec(w, from, d, len, 0, src)
            "up" -> StripSpec(from, -d, len, d, src, ch - d)
            else -> StripSpec(from, h, len, d, src, 0)
        }
    }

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
    /** Paleta (PLTE) do tiles.png, 0xRRGGBB; vazia se não houver. Mantida ao regravar a imagem, como o PC. */
    val tilesPlte: IntArray = IntArray(0),
) {
    /** Cópia que divide os pixels e paletas, mas tem a própria lista de metatiles (para o editor mexer sem afetar o cache). */
    fun withMetatiles(m: IntArray) = Tileset(label, tilesW, tilesH, tilePx, palettes, m, tilesPerMetatile, tilesPlte)

    /** Cópia com outra imagem de tiles (índices 0..15, [w]×[h] px) e a mesma lista de metatiles. */
    fun withTiles(w: Int, h: Int, px: IntArray, plte: IntArray) = Tileset(label, w, h, px, palettes, metatiles, tilesPerMetatile, plte)

    /** Cópia com outra lista de paletas (o editor de paleta não pode mexer no cache do mapa). */
    fun withPalettes(p: List<IntArray?>) = Tileset(label, tilesW, tilesH, tilePx, p, metatiles, tilesPerMetatile, tilesPlte)

    /** Índice de cor (0..15) de cada pixel do tiles.png, para gravar a imagem. */
    fun indexBytes() = ByteArray(tilePx.size) { (tilePx[it] and 0xF).toByte() }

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

    /** Nomes dos tilesets do headers.h: (primários, secundários). */
    fun names(): Pair<List<String>, List<String>> {
        val all = Regex("struct\\s+Tileset\\s+(\\w+)\\s*=\\s*\\{(.*?)\\}\\s*;", RegexOption.DOT_MATCHES_ALL).findAll(headers).toList()
        val (sec, pri) = all.partition { Regex("isSecondary\\s*=\\s*TRUE").containsMatchIn(it.groupValues[2]) }
        return pri.map { it.groupValues[1] } to sec.map { it.groupValues[1] }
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
        val metaSym = members["metatiles"]

        var tilesPath = tilesSym?.let { incbin(graphics, it) }
        var metaPath = metaSym?.let { incbin(metatilesH, it) }

        tilesPath = if (tilesPath != null) swapExt(tilesPath, "png") else "$dir/tiles.png"
        metaPath = metaPath ?: "$dir/metatiles.bin"
        val palFiles = palettePaths(label, secondary)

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
        return Tileset(label, png.w, png.h, png.idx, pals, meta, tpm, png.pal)
    }

    private fun member(label: String, name: String): String? {
        val body = Regex("struct\\s+Tileset\\s+" + Regex.escape(label) + "\\s*=\\s*\\{(.*?)\\}\\s*;", RegexOption.DOT_MATCHES_ALL)
            .find(headers)?.groupValues?.get(1) ?: return null
        return Regex("\\." + name + "\\s*=\\s*([^,\\n}]+)").find(body)?.groupValues?.get(1)?.trim()
    }

    private fun dirOf(label: String, secondary: Boolean) = "data/tilesets/" + (if (secondary) "secondary" else "primary") + "/" +
        label.removePrefix("gTileset_").replace(Regex("([a-z])([A-Z0-9])"), "$1_$2").lowercase()

    /** Caminho do metatiles.bin do tileset. */
    fun metatilesPath(label: String, secondary: Boolean): String =
        member(label, "metatiles")?.let { incbin(metatilesH, it) } ?: (dirOf(label, secondary) + "/metatiles.bin")

    /** Caminho do metatile_attributes.bin do tileset. */
    fun attributesPath(label: String, secondary: Boolean): String =
        member(label, "metatileAttributes")?.let { incbin(metatilesH, it) } ?: (dirOf(label, secondary) + "/metatile_attributes.bin")

    /** Caminho do tiles.png do tileset. */
    fun tilesPath(label: String, secondary: Boolean): String =
        member(label, "tiles")?.let { incbin(graphics, it) }?.let { swapExt(it, "png") } ?: (dirOf(label, secondary) + "/tiles.png")

    /** Caminhos dos .pal do tileset, na ordem das paletas. */
    fun palettePaths(label: String, secondary: Boolean): List<String> {
        val found = member(label, "palettes")?.let { incbinArray(graphics, it) }.orEmpty()
        return if (found.isNotEmpty()) found.map { swapExt(it, "pal") }
        else (0 until 16).map { dirOf(label, secondary) + "/palettes/%02d.pal".format(it) }
    }

    /** metatile_attributes.bin do tileset (bytes crus), ou null se não achar. */
    fun attributes(label: String, secondary: Boolean): ByteArray? = files.readBytes(attributesPath(label, secondary))

    private fun incbin(text: String, symbol: String): String? =
        Regex("\\b" + Regex.escape(symbol) + "\\s*\\[\\s*\\]\\s*=\\s*(?:INCBIN|INCGFX)_[US]\\d+\\(\\s*\"([^\"]+)\"")
            .find(text)?.groupValues?.get(1)

    private fun incbinArray(text: String, symbol: String): List<String> {
        val body = Regex("\\b" + Regex.escape(symbol) + "\\s*\\[[^\\]]*\\]\\s*\\[[^\\]]*\\]\\s*=\\s*\\{(.*?)\\}\\s*;", RegexOption.DOT_MATCHES_ALL)
            .find(text)?.groupValues?.get(1) ?: return emptyList()
        return Regex("(?:INCBIN|INCGFX)_[US]\\d+\\(\\s*\"([^\"]+)\"").findAll(body).map { it.groupValues[1] }.toList()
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

    /** Esquece o desenho do metatile (depois de mudar os tiles dele). */
    @Synchronized
    fun invalidate(id: Int) { cache.remove(id) }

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

    fun renderCrop(blocks: IntArray, mapW: Int, s: StripSpec): IntArray {
        val wPx = s.w * 16
        val px = IntArray(wPx * s.h * 16)
        for (y in 0 until s.h) for (x in 0 until s.w) {
            val mt = metatile(blocks[(s.cropY + y) * mapW + s.cropX + x] and 0x3FF)
            for (r in 0 until 16) System.arraycopy(mt, r * 16, px, (y * 16 + r) * wPx + x * 16, 16)
        }
        return px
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

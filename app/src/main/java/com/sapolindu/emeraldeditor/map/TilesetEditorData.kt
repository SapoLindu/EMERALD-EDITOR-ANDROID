package com.sapolindu.emeraldeditor.map

import com.sapolindu.emeraldeditor.ow.OwIndexed
import com.sapolindu.emeraldeditor.ow.encodePng4
import com.sapolindu.emeraldeditor.ow.palText

/** Atributos de um metatile, já separados pelas máscaras do projeto (nomes = constantes do decomp). */
class MetatileInfo(
    val raw: Long,
    val behavior: String?,
    val terrain: String?,
    val encounter: String?,
    /** 0 = Normal, 1 = Covered, 2 = Split. */
    val layerType: Int,
    val label: String,
)

/**
 * Área de tiles 8×8 selecionada, linha a linha. [fromSheet]: veio do seletor de tiles e [cells] são só ids;
 * senão veio de um metatile e [cells] são valores crus (tile | giro | paleta).
 */
class TsStamp(val w: Int, val h: Int, val cells: IntArray, val fromSheet: Boolean) {
    /** Valores crus prontos para colar. Só o bloco do seletor usa a paleta e os giros dos controles. */
    fun oriented(pal: Int, xFlip: Boolean, yFlip: Boolean): TsStamp {
        if (!fromSheet) return this
        val bits = (if (xFlip) 1 shl 10 else 0) or (if (yFlip) 1 shl 11 else 0) or (pal shl 12)
        val out = IntArray(w * h) { i ->
            val x = if (xFlip) w - 1 - i % w else i % w
            val y = if (yFlip) h - 1 - i / w else i / w
            cells[y * w + x] or bits
        }
        return TsStamp(w, h, out, false)
    }
}

/** Campos de atributo de um metatile que o editor muda. */
enum class AttrField { BEHAVIOR, TERRAIN, ENCOUNTER, LAYER }

/**
 * Dados do editor de tileset: os dois tilesets (cópias editáveis), os atributos dos metatiles, os rótulos,
 * o desfazer/refazer, a gravação e os desenhos que o Tileset Editor do PC mostra (seletor de metatiles,
 * seletor de tiles e as camadas do metatile). Sem dependência do Android.
 */
class TilesetEditorData(
    val cfg: ProjectCfg,
    val primaryLabel: String,
    val secondaryLabel: String,
    primary0: Tileset,
    secondary0: Tileset,
    private var attrP: ByteArray,
    private var attrS: ByteArray,
    private val masks: Masks,
    private val behaviors: Map<Int, String>,
    private val terrains: Map<Int, String>,
    private val encounters: Map<Int, String>,
    labels0: Map<Int, String>,
) {
    var primary: Tileset = primary0
        private set
    var secondary: Tileset = secondary0
        private set
    /** Mudou algo que o desfazer não cobre (imagem de tiles, quantidade de metatiles). */
    private var structDirty = false
    private var tilesChangedP = false
    private var tilesChangedS = false
    private val labels = HashMap(labels0)
    private var origLabels: Map<Int, String> = HashMap(labels0)
    private var origMetaP = primary.metatiles.copyOf()
    private var origMetaS = secondary.metatiles.copyOf()
    private var origAttrP = attrP.copyOf()
    private var origAttrS = attrS.copyOf()

    private var origPalsP = copyPals(primary.palettes)
    private var origPalsS = copyPals(secondary.palettes)

    private fun copyPals(l: List<IntArray?>): List<IntArray?> = l.map { it?.copyOf() }

    class Masks(val behavior: Long, val terrain: Long, val encounter: Long, val layer: Long, val bytes: Int)

    var renderer = MapRenderer(cfg, primary, secondary)
        private set
    val primaryMetatiles: Int get() = cfg.primaryMetatiles
    val totalMetatiles: Int get() = cfg.primaryMetatiles + secondary.metatileCount
    val layersPerMetatile: Int get() = cfg.tilesPerMetatile / 4
    val showLayerType: Boolean get() = !cfg.tripleLayer && masks.layer != 0L
    val hasBehavior: Boolean get() = masks.behavior != 0L
    val hasTerrain: Boolean get() = masks.terrain != 0L
    val hasEncounter: Boolean get() = masks.encounter != 0L

    companion object {
        const val TILES_TOTAL = 1024
        const val TILE_COLS = 16
        const val METATILE_COLS = 8
        /** Paletas de fundo que os tilesets usam (0..12). */
        const val PALETTES_TOTAL = 13
        private const val INVALID = 0xFFFF00FF.toInt()

        fun load(f: ProjectFiles, cfg: ProjectCfg, cfgRaw: String?, loader: TilesetLoader, pLabel: String, sLabel: String): TilesetEditorData {
            val p0 = loader.load(pLabel, false)
            val s0 = loader.load(sLabel, true)
            val p = p0.withMetatiles(p0.metatiles.copyOf()).withPalettes(p0.palettes.map { it?.copyOf() })
            val s = s0.withMetatiles(s0.metatiles.copyOf()).withPalettes(s0.palettes.map { it?.copyOf() })
            val kv = HashMap<String, String>()
            cfgRaw?.lineSequence()?.forEach { l ->
                val k = l.substringBefore('=', "").trim()
                if (k.isNotEmpty() && !k.startsWith("#")) kv[k] = l.substringAfter('=', "").trim()
            }
            fun mask(key: String, def: Long): Long {
                val v = kv[key] ?: return def
                return (if (v.startsWith("0x", true)) v.substring(2).toLongOrNull(16) else v.toLongOrNull()) ?: def
            }
            val m = if (cfg.firered) Masks(
                mask("metatile_behavior_mask", 0x1FF), mask("metatile_terrain_type_mask", 0x3E00),
                mask("metatile_encounter_type_mask", 0x7000000), mask("metatile_layer_type_mask", 0x60000000), 4,
            ) else Masks(
                mask("metatile_behavior_mask", 0xFF), mask("metatile_terrain_type_mask", 0),
                mask("metatile_encounter_type_mask", 0), mask("metatile_layer_type_mask", 0xF000), 2,
            )
            fun defs(path: String, prefix: String): Map<Int, String> =
                f.readText(path)?.let { CDefines.read(it, prefix) } ?: emptyMap()
            val labels = HashMap<Int, String>()
            val text = f.readText("include/constants/metatile_labels.h")
            if (text != null) {
                for (base in listOf(pLabel, sLabel)) {
                    val prefix = "METATILE_" + base.removePrefix("gTileset_") + "_"
                    Regex("(?m)^[ \\t]*#[ \\t]*define[ \\t]+" + Regex.escape(prefix) + "(\\w+)[ \\t]+(0x[0-9A-Fa-f]+|\\d+)").findAll(text).forEach {
                        val v = it.groupValues[2]
                        val n = (if (v.startsWith("0x", true)) v.substring(2).toLongOrNull(16) else v.toLongOrNull())?.toInt() ?: return@forEach
                        labels.putIfAbsent(n, it.groupValues[1])
                    }
                }
            }
            fun attrs(label: String, secondary: Boolean, count: Int): ByteArray {
                val b = loader.attributes(label, secondary) ?: ByteArray(0)
                return if (b.size >= count * m.bytes) b.copyOf() else b.copyOf(count * m.bytes)
            }
            return TilesetEditorData(
                cfg, pLabel, sLabel, p, s,
                attrs(pLabel, false, p.metatileCount), attrs(sLabel, true, s.metatileCount), m,
                defs("include/constants/metatile_behaviors.h", "MB_"),
                defs("include/global.fieldmap.h", "TILE_TERRAIN_"),
                defs("include/global.fieldmap.h", "TILE_ENCOUNTER_"),
                labels,
            )
        }
    }

    // ───────────── atributos ─────────────

    private fun rawAttr(id: Int): Long {
        val inPrimary = id < cfg.primaryMetatiles
        val b = if (inPrimary) attrP else attrS
        val local = if (inPrimary) id else id - cfg.primaryMetatiles
        val o = local * masks.bytes
        if (local < 0 || o + masks.bytes > b.size) return 0
        var v = 0L
        for (i in 0 until masks.bytes) v = v or ((b[o + i].toLong() and 255) shl (8 * i))
        return v
    }

    private fun field(raw: Long, mask: Long): Int = if (mask == 0L) 0 else ((raw and mask) shr java.lang.Long.numberOfTrailingZeros(mask)).toInt()

    fun info(id: Int): MetatileInfo {
        val raw = rawAttr(id)
        fun name(map: Map<Int, String>, v: Int) = map[v] ?: "0x%X".format(v)
        return MetatileInfo(
            raw,
            if (masks.behavior != 0L) name(behaviors, field(raw, masks.behavior)) else null,
            if (masks.terrain != 0L) name(terrains, field(raw, masks.terrain)) else null,
            if (masks.encounter != 0L) name(encounters, field(raw, masks.encounter)) else null,
            field(raw, masks.layer),
            labels[id].orEmpty(),
        )
    }

    // ───────────── desenhos (ARGB) ─────────────

    private fun palette(p: Int): IntArray {
        val src = if (p < cfg.primaryPals) primary else secondary
        return src.palettes.getOrNull(p) ?: IntArray(16) { c -> val g = c * 17; (0xFF shl 24) or (g shl 16) or (g shl 8) or g }
    }

    /** Tile 8×8 com a paleta [pal] (cor 0 opaca, como o seletor do PC). Tile fora do tileset = magenta. */
    fun tilePixels(tileId: Int, pal: Int, xFlip: Boolean = false, yFlip: Boolean = false): IntArray {
        val out = IntArray(64) { INVALID }
        val inPrimary = tileId < cfg.primaryTiles
        val ts = if (inPrimary) primary else secondary
        val local = if (inPrimary) tileId else tileId - cfg.primaryTiles
        if (local < 0 || local >= ts.tileCount) return out
        val pl = palette(pal and 15)
        for (y in 0 until 8) for (x in 0 until 8) {
            out[y * 8 + x] = pl[ts.pixel(local, if (xFlip) 7 - x else x, if (yFlip) 7 - y else y)]
        }
        return out
    }

    /** Todos os 1024 tiles em 16 colunas, com a paleta escolhida: 128 × 512 px. */
    fun tileSheet(pal: Int): IntArray {
        val w = TILE_COLS * 8
        val out = IntArray(w * (TILES_TOTAL / TILE_COLS) * 8)
        for (t in 0 until TILES_TOTAL) {
            val px = tilePixels(t, pal)
            val ox = (t % TILE_COLS) * 8
            val oy = (t / TILE_COLS) * 8
            for (y in 0 until 8) System.arraycopy(px, y * 8, out, (oy + y) * w + ox, 8)
        }
        return out
    }

    /** Linha (em tiles) onde começa o secundário no seletor de tiles. */
    val tileDividerRow: Int get() = (cfg.primaryTiles + TILE_COLS - 1) / TILE_COLS

    /** Linha (em metatiles) onde começa o secundário no seletor de metatiles. */
    val metatileDividerRow: Int get() = (cfg.primaryMetatiles + METATILE_COLS - 1) / METATILE_COLS

    /** Os metatiles em grade de 8 colunas (16 px cada). */
    fun metatileSheet() = renderer.renderSheet(METATILE_COLS)

    /** Tiles (valor cru de 16 bits) do metatile; vazio se o id não existe. */
    fun metatileTiles(id: Int): IntArray {
        val inPrimary = id < cfg.primaryMetatiles
        val ts = if (inPrimary) primary else secondary
        val local = if (inPrimary) id else id - cfg.primaryMetatiles
        val tpm = cfg.tilesPerMetatile
        if (local < 0 || local >= ts.metatileCount) return IntArray(0)
        return ts.metatiles.copyOfRange(local * tpm, local * tpm + tpm)
    }

    /**
     * As camadas do metatile. Vertical (padrão do PC): a de cima no alto, a de baixo embaixo, 16 px de largura.
     * Horizontal: a de baixo à esquerda, 16 px de altura. Id inexistente = tudo magenta.
     */
    fun layersImage(id: Int, horizontal: Boolean = false): IntArray {
        val n = layersPerMetatile
        val w = if (horizontal) 16 * n else 16
        val h = if (horizontal) 16 else 16 * n
        val out = IntArray(w * h) { INVALID }
        val raw = metatileTiles(id)
        if (raw.isEmpty()) return out
        for (layer in 0 until n) {
            val bx = if (horizontal) layer * 16 else 0
            val by = if (horizontal) 0 else (n - 1 - layer) * 16
            for (t in 0 until 4) {
                val r = raw[layer * 4 + t]
                val px = tilePixels(r and 0x3FF, (r shr 12) and 15, (r shr 10) and 1 == 1, (r shr 11) and 1 == 1)
                val ox = bx + (t % 2) * 8
                val oy = by + (t / 2) * 8
                for (y in 0 until 8) System.arraycopy(px, y * 8, out, (oy + y) * w + ox, 8)
            }
        }
        return out
    }

    /** Posição (0 até tilesPerMetatile-1) do tile que está na célula [col],[row] (de 2 em 2 por camada) da vista das camadas. */
    fun layerCellIndex(col: Int, row: Int, horizontal: Boolean): Int {
        val n = layersPerMetatile
        val c = col.coerceIn(0, (if (horizontal) 2 * n else 2) - 1)
        val r = row.coerceIn(0, (if (horizontal) 2 else 2 * n) - 1)
        return if (horizontal) (c / 2) * 4 + r * 2 + (c % 2) else (n - 1 - r / 2) * 4 + (r % 2) * 2 + c
    }

    /** Quais dos 1024 tiles são usados por algum metatile dos dois tilesets. */
    fun usedTiles(): BooleanArray {
        val used = BooleanArray(TILES_TOTAL)
        for (ts in listOf(primary, secondary)) for (r in ts.metatiles) {
            val t = r and 0x3FF
            if (t < TILES_TOTAL) used[t] = true
        }
        return used
    }

    // ───────────── edição ─────────────

    private class Snap(val id: Int, val tiles: IntArray, val attr: Long, val label: String)
    private sealed class Op
    private class MetaOp(val before: Snap, val after: Snap) : Op()
    private class PalOp(val pal: Int, val before: IntArray, var after: IntArray) : Op()

    private val undoStack = ArrayList<Op>()
    private val redoStack = ArrayList<Op>()
    private var savedSize = 0

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val dirty: Boolean get() = undoStack.size != savedSize || structDirty

    private fun valid(id: Int) = id in 0 until totalMetatiles && metatileTiles(id).isNotEmpty()

    private fun snap(id: Int) = Snap(id, metatileTiles(id), rawAttr(id), labels[id].orEmpty())

    private fun writeAttr(id: Int, raw: Long) {
        val inPrimary = id < cfg.primaryMetatiles
        val b = if (inPrimary) attrP else attrS
        val o = (if (inPrimary) id else id - cfg.primaryMetatiles) * masks.bytes
        if (o < 0 || o + masks.bytes > b.size) return
        for (i in 0 until masks.bytes) b[o + i] = (raw shr (8 * i)).toByte()
    }

    private fun restore(s: Snap) {
        val inPrimary = s.id < cfg.primaryMetatiles
        val ts = if (inPrimary) primary else secondary
        val local = if (inPrimary) s.id else s.id - cfg.primaryMetatiles
        System.arraycopy(s.tiles, 0, ts.metatiles, local * cfg.tilesPerMetatile, cfg.tilesPerMetatile)
        writeAttr(s.id, s.attr)
        if (s.label.isEmpty()) labels.remove(s.id) else labels[s.id] = s.label
        renderer.invalidate(s.id)
    }

    private fun commit(id: Int, change: () -> Unit): Boolean {
        if (!valid(id)) return false
        val before = snap(id)
        change()
        val after = snap(id)
        renderer.invalidate(id)
        if (before.tiles.contentEquals(after.tiles) && before.attr == after.attr && before.label == after.label) return false
        if (undoStack.size < savedSize) savedSize = -1 // o estado salvo ficou inalcançável
        push(MetaOp(before, after))
        return true
    }

    private fun push(op: Op) {
        undoStack.add(op)
        redoStack.clear()
    }

    /** Põe [raw] (tile | giro | paleta) na posição [index] (0 até tilesPerMetatile-1) do metatile. */
    fun setTile(id: Int, index: Int, raw: Int): Boolean {
        if (index !in 0 until cfg.tilesPerMetatile) return false
        return commit(id) {
            val inPrimary = id < cfg.primaryMetatiles
            val ts = if (inPrimary) primary else secondary
            val local = if (inPrimary) id else id - cfg.primaryMetatiles
            ts.metatiles[local * cfg.tilesPerMetatile + index] = raw and 0xFFFF
        }
    }

    private fun maskOf(f: AttrField) = when (f) {
        AttrField.BEHAVIOR -> masks.behavior
        AttrField.TERRAIN -> masks.terrain
        AttrField.ENCOUNTER -> masks.encounter
        AttrField.LAYER -> masks.layer
    }

    fun setField(id: Int, f: AttrField, value: Int): Boolean {
        val m = maskOf(f)
        if (m == 0L) return false
        return commit(id) {
            val shifted = (value.toLong() shl java.lang.Long.numberOfTrailingZeros(m)) and m
            writeAttr(id, (rawAttr(id) and m.inv()) or shifted)
        }
    }

    /** Nomes que o campo aceita (ordenados pelo valor). */
    fun options(f: AttrField): List<String> = when (f) {
        AttrField.BEHAVIOR -> behaviors
        AttrField.TERRAIN -> terrains
        AttrField.ENCOUNTER -> encounters
        AttrField.LAYER -> emptyMap()
    }.toSortedMap().values.toList()

    fun setFieldByName(id: Int, f: AttrField, name: String): Boolean {
        val map = when (f) {
            AttrField.BEHAVIOR -> behaviors
            AttrField.TERRAIN -> terrains
            AttrField.ENCOUNTER -> encounters
            AttrField.LAYER -> return false
        }
        val v = map.entries.firstOrNull { it.value == name }?.key ?: return false
        return setField(id, f, v)
    }

    private fun baseOf(id: Int) = if (id < cfg.primaryMetatiles) primaryLabel else secondaryLabel

    /** Muda o rótulo (METATILE_<Tileset>_<rótulo>); vazio remove. Devolve a mensagem de erro, ou null se deu certo. */
    fun setLabel(id: Int, label: String): String? {
        if (!valid(id)) return "Esse metatile não existe."
        val l = label.trim()
        if (l.isNotEmpty()) {
            if (!Regex("[A-Za-z_][A-Za-z0-9_]*").matches(l)) return "O rótulo só pode ter letras, números e _ (sem espaço), e não começar com número."
            val owner = baseOf(id)
            if (labels.any { (k, v) -> k != id && v == l && baseOf(k) == owner }) return "Já existe o rótulo $l neste tileset."
        }
        commit(id) { if (l.isEmpty()) labels.remove(id) else labels[id] = l }
        return null
    }

    /** Desfaz a última edição; devolve o metatile afetado (null se não houve ou se foi na paleta). */
    fun undo(): Int? {
        val op = undoStack.removeLastOrNull() ?: return null
        redoStack.add(op)
        return when (op) {
            is MetaOp -> { restore(op.before); op.before.id }
            is PalOp -> { writePalette(op.pal, op.before); null }
        }
    }

    fun redo(): Int? {
        val op = redoStack.removeLastOrNull() ?: return null
        undoStack.add(op)
        return when (op) {
            is MetaOp -> { restore(op.after); op.after.id }
            is PalOp -> { writePalette(op.pal, op.after); null }
        }
    }

    // ───────────── paletas ─────────────

    /** Se a paleta [p] pertence ao tileset primário (senão, ao secundário). */
    fun isPrimaryPalette(p: Int) = p < cfg.primaryPals

    /** Cópia das 16 cores (ARGB) da paleta [p]. */
    fun paletteColors(p: Int): IntArray = palette(p).copyOf()

    private fun writePalette(p: Int, colors: IntArray) {
        val ts = if (isPrimaryPalette(p)) primary else secondary
        val list = ts.palettes.toMutableList()
        while (list.size <= p) list.add(null)
        list[p] = colors.copyOf()
        val next = ts.withPalettes(list)
        if (isPrimaryPalette(p)) primary = next else secondary = next
        renderer = MapRenderer(cfg, primary, secondary)
    }

    /**
     * Troca a paleta [p] inteira. Com [merge], junta com a última edição da mesma paleta, para um arraste
     * de barra contar como um passo só no desfazer. Devolve false se nada mudou.
     */
    fun setPalette(p: Int, colors: IntArray, merge: Boolean = false): Boolean {
        if (p !in 0 until PALETTES_TOTAL || colors.size != 16) return false
        val before = paletteColors(p)
        val after = IntArray(16) { colors[it] or (0xFF shl 24) }
        if (before.contentEquals(after)) return false
        writePalette(p, after)
        val last = undoStack.lastOrNull()
        if (merge && last is PalOp && last.pal == p) {
            last.after = after
            redoStack.clear()
        } else {
            if (undoStack.size < savedSize) savedSize = -1
            push(PalOp(p, before, after))
        }
        return true
    }

    fun setPaletteColor(p: Int, index: Int, color: Int, merge: Boolean = false): Boolean {
        if (index !in 0 until 16) return false
        val c = paletteColors(p)
        c[index] = color
        return setPalette(p, c, merge)
    }

    /** Texto JASC-PAL da paleta [p]. */
    fun exportPalette(p: Int): String = palText(paletteColors(p))

    // ───────────── áreas de tiles 8×8 ─────────────

    /** Colunas e linhas (em tiles) da vista das camadas. */
    fun layerCols(horizontal: Boolean): Int = if (horizontal) 2 * layersPerMetatile else 2
    fun layerRows(horizontal: Boolean): Int = if (horizontal) 2 else 2 * layersPerMetatile

    /** Copia o retângulo de células (limites inclusos) da vista das camadas, com paleta e giros de cada tile. */
    fun copyArea(id: Int, horizontal: Boolean, col: Int, row: Int, w: Int, h: Int): TsStamp? {
        if (!valid(id)) return null
        val tiles = metatileTiles(id)
        return TsStamp(w, h, IntArray(w * h) { tiles[layerCellIndex(col + it % w, row + it / w, horizontal)] }, false)
    }

    /** Bloco [w]×[h] do seletor de tiles (16 colunas). Paleta e giros entram na hora de colar. */
    fun tileArea(col: Int, row: Int, w: Int, h: Int): TsStamp =
        TsStamp(w, h, IntArray(w * h) { (row + it / w) * TILE_COLS + col + it % w }, true)

    /**
     * Cola [s] no metatile a partir da célula tocada, puxando para dentro se passar da borda.
     * Conta como uma única edição no desfazer.
     */
    fun pasteArea(id: Int, horizontal: Boolean, col: Int, row: Int, s: TsStamp): Boolean {
        val cols = layerCols(horizontal)
        val rows = layerRows(horizontal)
        if (!valid(id) || s.w > cols || s.h > rows) return false
        val c0 = col.coerceIn(0, cols - s.w)
        val r0 = row.coerceIn(0, rows - s.h)
        val tiles = metatileTiles(id)
        for (i in s.cells.indices) tiles[layerCellIndex(c0 + i % s.w, r0 + i / s.w, horizontal)] = s.cells[i] and 0xFFFF
        return commit(id) { writeTiles(id, tiles) }
    }

    /** Imagem da área (w*8 × h*8 px), a partir de valores crus de 16 bits. */
    fun stampImage(s: TsStamp): IntArray {
        val width = s.w * 8
        val out = IntArray(width * s.h * 8)
        s.cells.forEachIndexed { i, r ->
            val px = tilePixels(r and 0x3FF, (r shr 12) and 15, (r shr 10) and 1 == 1, (r shr 11) and 1 == 1)
            for (y in 0 until 8) System.arraycopy(px, y * 8, out, (i / s.w * 8 + y) * width + i % s.w * 8, 8)
        }
        return out
    }

    private fun writeTiles(id: Int, tiles: IntArray) {
        val inPrimary = id < cfg.primaryMetatiles
        val ts = if (inPrimary) primary else secondary
        val local = if (inPrimary) id else id - cfg.primaryMetatiles
        System.arraycopy(tiles, 0, ts.metatiles, local * cfg.tilesPerMetatile, cfg.tilesPerMetatile)
    }

    // ───────────── copiar / colar metatile inteiro ─────────────

    /** Metatile copiado: tiles e atributos (o rótulo não vai junto, como no PC). */
    class Clip(val tiles: IntArray, val attr: Long)

    fun copy(id: Int): Clip? = if (valid(id)) Clip(metatileTiles(id), rawAttr(id)) else null

    /** Copia e zera o metatile. */
    fun cut(id: Int): Clip? {
        val c = copy(id) ?: return null
        commit(id) { fill(id, IntArray(cfg.tilesPerMetatile), 0L) }
        return c
    }

    fun paste(id: Int, c: Clip): Boolean {
        if (c.tiles.size != cfg.tilesPerMetatile) return false
        return commit(id) { fill(id, c.tiles, c.attr) }
    }

    private fun fill(id: Int, tiles: IntArray, attr: Long) {
        val inPrimary = id < cfg.primaryMetatiles
        val ts = if (inPrimary) primary else secondary
        val local = if (inPrimary) id else id - cfg.primaryMetatiles
        System.arraycopy(tiles, 0, ts.metatiles, local * cfg.tilesPerMetatile, cfg.tilesPerMetatile)
        writeAttr(id, attr)
    }

    // ───────────── imagem de tiles e quantidade de metatiles ─────────────

    val primaryMetatileCount: Int get() = primary.metatileCount
    val secondaryMetatileCount: Int get() = secondary.metatileCount

    fun maxTiles(sec: Boolean) = if (sec) TILES_TOTAL - cfg.primaryTiles else cfg.primaryTiles
    fun maxMetatiles(sec: Boolean) = if (sec) TILES_TOTAL - cfg.primaryMetatiles else cfg.primaryMetatiles

    /** PNG indexado de 4 bits com os tiles do tileset em 16 colunas, coloridos com a paleta [pal] (como o Export Tiles Image do PC). */
    fun exportTilesPng(sec: Boolean, pal: Int): ByteArray {
        val ts = if (sec) secondary else primary
        val n = ts.tileCount
        val rows = maxOf(1, (n + TILE_COLS - 1) / TILE_COLS)
        val w = TILE_COLS * 8
        val idx = ByteArray(w * rows * 8)
        for (t in 0 until n) {
            val ox = (t % TILE_COLS) * 8
            val oy = (t / TILE_COLS) * 8
            for (y in 0 until 8) for (x in 0 until 8) idx[(oy + y) * w + ox + x] = ts.pixel(t, x, y).toByte()
        }
        val pl = palette(pal and 15)
        return encodePng4(w, rows * 8, idx, IntArray(16) { pl[it] and 0xFFFFFF })
    }

    /** Troca a imagem de tiles do tileset (índices acima de 15 viram índice % 16, como o PC). Devolve o erro, ou null se deu certo. */
    fun importTiles(sec: Boolean, img: OwIndexed): String? {
        val who = if (sec) "secundário" else "primário"
        if (img.w <= 0 || img.h <= 0 || img.w % 8 != 0 || img.h % 8 != 0) {
            return "As dimensões da imagem (${img.w}×${img.h}) são inválidas. Precisam ser múltiplos de 8 px."
        }
        if (img.w % 2 != 0) return "A largura da imagem precisa ser par."
        val total = (img.w / 8) * (img.h / 8)
        val max = maxTiles(sec)
        if (total > max) return "O máximo de tiles no tileset $who é $max, mas a imagem tem $total."
        val px = IntArray(img.idx.size) { img.idx[it] and 0xF }
        val plte = IntArray(16) { img.pal.getOrElse(it) { 0 } }
        if (sec) {
            secondary = secondary.withTiles(img.w, img.h, px, plte)
            tilesChangedS = true
        } else {
            primary = primary.withTiles(img.w, img.h, px, plte)
            tilesChangedP = true
        }
        renderer = MapRenderer(cfg, primary, secondary)
        structDirty = true
        return null
    }

    /**
     * Muda a quantidade de metatiles de cada tileset (novos vêm zerados; os cortados somem).
     * Os ids mudam de validade, então o desfazer/refazer é zerado.
     */
    fun resizeMetatiles(newP: Int, newS: Int) {
        val np = newP.coerceIn(1, maxMetatiles(false))
        val ns = newS.coerceIn(1, maxMetatiles(true))
        if (np == primary.metatileCount && ns == secondary.metatileCount) return
        val tpm = cfg.tilesPerMetatile
        primary = primary.withMetatiles(primary.metatiles.copyOf(np * tpm))
        secondary = secondary.withMetatiles(secondary.metatiles.copyOf(ns * tpm))
        attrP = attrP.copyOf(np * masks.bytes)
        attrS = attrS.copyOf(ns * masks.bytes)
        renderer = MapRenderer(cfg, primary, secondary)
        undoStack.clear()
        redoStack.clear()
        savedSize = 0
        structDirty = true
    }

    private fun tilesPng(ts: Tileset, sec: Boolean): ByteArray {
        val pl = if (ts.tilesPlte.isNotEmpty()) IntArray(16) { ts.tilesPlte.getOrElse(it) { 0 } } else palette(if (sec) cfg.primaryPals else 0)
        return encodePng4(ts.tilesW, ts.tilesH, ts.indexBytes(), pl)
    }

    // ───────────── gravação ─────────────

    private fun u16(a: IntArray): ByteArray {
        val out = ByteArray(a.size * 2)
        a.forEachIndexed { i, v -> out[i * 2] = v.toByte(); out[i * 2 + 1] = (v shr 8).toByte() }
        return out
    }

    /** Grava metatiles.bin e metatile_attributes.bin dos tilesets que mudaram, e os rótulos em metatile_labels.h. */
    fun save(f: ProjectStore, loader: TilesetLoader) {
        if (tilesChangedP) f.writeBytes(loader.tilesPath(primaryLabel, false), tilesPng(primary, false))
        if (tilesChangedS) f.writeBytes(loader.tilesPath(secondaryLabel, true), tilesPng(secondary, true))
        if (!primary.metatiles.contentEquals(origMetaP)) f.writeBytes(loader.metatilesPath(primaryLabel, false), u16(primary.metatiles))
        if (!secondary.metatiles.contentEquals(origMetaS)) f.writeBytes(loader.metatilesPath(secondaryLabel, true), u16(secondary.metatiles))
        if (!attrP.contentEquals(origAttrP)) f.writeBytes(loader.attributesPath(primaryLabel, false), attrP)
        if (!attrS.contentEquals(origAttrS)) f.writeBytes(loader.attributesPath(secondaryLabel, true), attrS)
        savePalettes(f, loader, primaryLabel, false, primary.palettes, origPalsP)
        savePalettes(f, loader, secondaryLabel, true, secondary.palettes, origPalsS)
        val ids = (labels.keys + origLabels.keys).filter { labels[it].orEmpty() != origLabels[it].orEmpty() }
        if (ids.isNotEmpty()) {
            val path = "include/constants/metatile_labels.h"
            var text = f.readText(path) ?: throw MapLoadException("Não achei $path.")
            for (id in ids.sorted()) text = relabel(text, baseOf(id), id, origLabels[id].orEmpty(), labels[id].orEmpty())
            f.writeBytes(path, text.toByteArray())
        }
        origMetaP = primary.metatiles.copyOf()
        origMetaS = secondary.metatiles.copyOf()
        origAttrP = attrP.copyOf()
        origAttrS = attrS.copyOf()
        origLabels = HashMap(labels)
        origPalsP = copyPals(primary.palettes)
        origPalsS = copyPals(secondary.palettes)
        savedSize = undoStack.size
        tilesChangedP = false
        tilesChangedS = false
        structDirty = false
    }

    /** Regrava só os .pal que mudaram. */
    private fun savePalettes(f: ProjectStore, loader: TilesetLoader, label: String, sec: Boolean, now: List<IntArray?>, orig: List<IntArray?>) {
        val paths = loader.palettePaths(label, sec)
        now.forEachIndexed { i, c ->
            if (c == null || c.contentEquals(orig.getOrNull(i))) return@forEachIndexed
            val path = paths.getOrNull(i) ?: throw MapLoadException("Não achei o caminho da paleta $i de $label.")
            f.writeBytes(path, palText(c).toByteArray())
        }
    }

    /** Troca, remove ou cria a linha #define do rótulo do metatile [id], sem mexer no resto do arquivo. */
    internal fun relabel(text: String, base: String, id: Int, old: String, new: String): String {
        val prefix = "METATILE_${base.removePrefix("gTileset_")}_"
        if (old.isNotEmpty()) {
            val re = Regex("(?m)^([ \\t]*#[ \\t]*define[ \\t]+)" + Regex.escape(prefix + old) + "([ \\t]+)(0x[0-9A-Fa-f]+|\\d+)(?=[ \\t]*\\r?$)")
            val m = re.findAll(text).firstOrNull {
                val v = it.groupValues[3]
                (if (v.startsWith("0x", true)) v.substring(2).toLongOrNull(16) else v.toLongOrNull())?.toInt() == id
            }
            if (m != null) {
                if (new.isEmpty()) {
                    var end = m.range.last + 1
                    while (end < text.length && (text[end] == '\r' || text[end] == ' ' || text[end] == '\t')) end++
                    if (end < text.length && text[end] == '\n') end++
                    return text.removeRange(m.range.first, end)
                }
                return text.replaceRange(m.range.first, m.range.last + 1, m.groupValues[1] + prefix + new + m.groupValues[2] + m.groupValues[3])
            }
        }
        if (new.isEmpty()) return text
        val name = prefix + new
        val line = "#define " + name + " ".repeat(maxOf(1, 56 - name.length)) + "0x%03X".format(id)
        return text + (if (text.isEmpty() || text.endsWith("\n")) "" else "\n") + line + "\n"
    }
}

package com.sapolindu.emeraldeditor.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sapolindu.emeraldeditor.R
import com.sapolindu.emeraldeditor.map.AttrField
import com.sapolindu.emeraldeditor.map.MapsViewModel
import com.sapolindu.emeraldeditor.map.TilesetEditorData
import kotlin.math.pow

/**
 * Tileset Editor, com o mesmo desenho do PC: seletor de metatiles à esquerda, camadas e propriedades
 * do metatile no meio, seletor de tiles à direita (zoom em cada seletor). Em tela estreita os três
 * painéis viram abas.
 *
 * Editar: tocar numa célula da camada pinta com o tile selecionado (paleta e giros dos controles);
 * segurar pega o tile, a paleta e os giros dali. Os campos de atributo abrem listas, e há desfazer,
 * refazer e salvar na barra de cima.
 */
@Composable
fun TilesetEditorDialog(vm: MapsViewModel) {
    var rev by remember { mutableIntStateOf(0) }
    var meta by rememberSaveable { mutableIntStateOf(0) }
    var confirmClose by remember { mutableStateOf(false) }
    var metaGrid by rememberSaveable { mutableStateOf(false) }
    var layerGrid by rememberSaveable { mutableStateOf(true) }
    var divider by rememberSaveable { mutableStateOf(true) }
    var horizontal by rememberSaveable { mutableStateOf(false) }
    var unused by rememberSaveable { mutableStateOf(false) }
    var clip by remember { mutableStateOf<TilesetEditorData.Clip?>(null) }
    var menu by remember { mutableStateOf(false) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val d = vm.tsData
    // lê o rev para a barra redesenhar depois de cada edição
    @Suppress("UNUSED_VARIABLE") val touch = rev
    val tryClose = {
        if (d != null && d.dirty) confirmClose = true else vm.closeTilesetEditor()
    }
    Dialog(onDismissRequest = tryClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().height(44.dp).background(MaterialTheme.colorScheme.surfaceVariant),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Tileset Editor" + if (d?.dirty == true) " •" else "",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 14.dp).weight(1f),
                    )
                    if (d != null) {
                        if (wide) {
                            Text(
                                d.primaryLabel.removePrefix("gTileset_") + " + " + d.secondaryLabel.removePrefix("gTileset_"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                        BarIcon(R.drawable.ic_undo, "Desfazer", d.canUndo) { d.undo()?.let { meta = it }; rev++ }
                        BarIcon(R.drawable.ic_redo, "Refazer", d.canRedo) { d.redo()?.let { meta = it }; rev++ }
                        BarIcon(R.drawable.ic_save, "Salvar", d.dirty && !vm.tsSaving) { vm.saveTilesetEditor { rev++ } }
                        Box {
                            Box(Modifier.size(40.dp).clickable { menu = true }, contentAlignment = Alignment.Center) {
                                Text("⋮", style = MaterialTheme.typography.titleMedium)
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Cortar metatile") }, onClick = {
                                    menu = false
                                    d.cut(meta)?.let { clip = it }
                                    rev++
                                })
                                DropdownMenuItem(text = { Text("Copiar metatile") }, onClick = {
                                    menu = false
                                    d.copy(meta)?.let { clip = it }
                                })
                                DropdownMenuItem(text = { Text("Colar metatile") }, enabled = clip != null, onClick = {
                                    menu = false
                                    clip?.let { if (d.paste(meta, it)) rev++ }
                                })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text(tick(metaGrid) + "Metatile Grid") }, onClick = { metaGrid = !metaGrid })
                                DropdownMenuItem(text = { Text(tick(layerGrid) + "Layer Grid") }, onClick = { layerGrid = !layerGrid })
                                DropdownMenuItem(text = { Text(tick(divider) + "Show Tileset Divider") }, onClick = { divider = !divider })
                                DropdownMenuItem(text = { Text(tick(unused) + "Display Unused Tiles") }, onClick = { unused = !unused })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text(tick(horizontal) + "Layer Arrangement: Horizontal") }, onClick = { menu = false; horizontal = true })
                                DropdownMenuItem(text = { Text(tick(!horizontal) + "Layer Arrangement: Vertical") }, onClick = { menu = false; horizontal = false })
                            }
                        }
                    }
                    TextButton(onClick = tryClose) { Text("Fechar") }
                }
                when {
                    d != null -> TilesetEditorBody(d, rev, { rev++ }, meta, { meta = it }, TsView(metaGrid, layerGrid, divider, horizontal, unused))
                    vm.tsError.isNotEmpty() -> Text(vm.tsError, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                    else -> Text("Carregando…", modifier = Modifier.padding(16.dp))
                }
            }
        }
    }
    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text("Alterações não salvas") },
            text = { Text("Salvar as mudanças do tileset antes de fechar?") },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        confirmClose = false
                        vm.saveTilesetEditor { vm.closeTilesetEditor() }
                    }) { Text("Salvar") }
                    TextButton(onClick = { confirmClose = false; vm.closeTilesetEditor() }) { Text("Descartar") }
                }
            },
            dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("Cancelar") } },
        )
    }
}

/** Opções de exibição do menu ⋮. */
private class TsView(val metaGrid: Boolean, val layerGrid: Boolean, val divider: Boolean, val horizontal: Boolean, val unused: Boolean)

private fun tick(on: Boolean) = if (on) "✓ " else "    "

@Composable
private fun BarIcon(res: Int, desc: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(res), desc, Modifier.size(22.dp).alpha(if (enabled) 1f else 0.35f))
    }
}

private fun toImage(px: IntArray, w: Int, h: Int): ImageBitmap {
    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    b.setPixels(px, 0, w, 0, 0, w, h)
    return b.asImageBitmap()
}

private fun zoomScale(v: Float) = 3.0.pow((v - 30f) / 30.0).toFloat()

private val LAYER_TYPES = listOf("Normal - Middle/Top", "Covered - Bottom/Middle", "Split - Bottom/Top")

@Composable
private fun TilesetEditorBody(d: TilesetEditorData, rev: Int, bump: () -> Unit, meta: Int, setMeta: (Int) -> Unit, v: TsView) {
    var tile by rememberSaveable { mutableIntStateOf(0) }
    var pal by rememberSaveable { mutableIntStateOf(0) }
    var xFlip by rememberSaveable { mutableStateOf(false) }
    var yFlip by rememberSaveable { mutableStateOf(false) }
    var metaZoom by rememberSaveable { mutableFloatStateOf(30f) }
    var tileZoom by rememberSaveable { mutableFloatStateOf(30f) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    Column(Modifier.fillMaxSize()) {
        if (!wide) {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
                listOf("Metatiles", "Edição", "Tiles").forEachIndexed { i, t ->
                    Box(
                        Modifier.weight(1f).clickable { tab = i }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            t,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (tab == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val metatiles: @Composable (Modifier) -> Unit = { m ->
                MetatilePane(d, rev, meta, setMeta, metaZoom, { metaZoom = it }, v, m)
            }
            val editing: @Composable (Modifier) -> Unit = { m ->
                EditingPane(
                    d, rev, bump, meta, tile, pal, { pal = it }, xFlip, { xFlip = it }, yFlip, { yFlip = it },
                    { t, p, x, y -> tile = t; pal = p; xFlip = x; yFlip = y }, v, m,
                )
            }
            val tiles: @Composable (Modifier) -> Unit = { m ->
                TilePane(d, rev, tile, { tile = it }, pal, tileZoom, { tileZoom = it }, v, m)
            }
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    metatiles(Modifier.weight(1f).fillMaxHeight())
                    VerticalRule()
                    editing(Modifier.weight(1.25f).fillMaxHeight())
                    VerticalRule()
                    tiles(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                when (tab) {
                    0 -> metatiles(Modifier.fillMaxSize())
                    1 -> editing(Modifier.fillMaxSize())
                    else -> tiles(Modifier.fillMaxSize())
                }
            }
        }
        HorizontalDivider()
        Text(
            "Metatile: 0x%03X    Tile: 0x%03X    Paleta: %d".format(meta, tile, pal),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun VerticalRule() {
    Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
}

/** Retângulo de seleção do PC: branco por dentro, preto dos dois lados. */
private fun DrawScope.selection(x: Float, y: Float, w: Float, h: Float, s: Float) {
    drawRect(Color.White, Offset(x + s, y + s), Size(w - 2 * s, h - 2 * s), style = Stroke(s))
    drawRect(Color.Black, Offset(x, y), Size(w, h), style = Stroke(s))
    drawRect(Color.Black, Offset(x + 2 * s, y + 2 * s), Size(w - 4 * s, h - 4 * s), style = Stroke(s))
}

/** Grade de células (imagem escalada sem suavizar), com a linha que divide primário e secundário e a seleção. */
@Composable
private fun CellSheet(
    img: ImageBitmap,
    cols: Int,
    rows: Int,
    cellDp: Float,
    dividerRow: Int,
    selected: Int,
    onSelect: (Int) -> Unit,
    maxId: Int,
    zoom: Float,
    onZoom: (Float) -> Unit,
    showGrid: Boolean,
    showDivider: Boolean,
    unused: BooleanArray?,
    modifier: Modifier,
) {
    val density = LocalDensity.current.density
    val cell = cellDp * zoomScale(zoom)
    val cellPx = cell * density
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
            Canvas(
                Modifier
                    .size((cols * cell).dp, (rows * cell).dp)
                    .pointerInput(cols, rows, cellPx, maxId) {
                        detectTapGestures { p ->
                            val id = (p.y / cellPx).toInt() * cols + (p.x / cellPx).toInt()
                            if (p.x >= 0 && id in 0 until maxId) onSelect(id)
                        }
                    },
            ) {
                drawImage(img, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
                if (unused != null) {
                    for (id in 0 until minOf(maxId, unused.size)) {
                        if (unused[id]) drawRect(Color(0xAA000000), Offset((id % cols) * cellPx, (id / cols) * cellPx), Size(cellPx, cellPx))
                    }
                }
                if (showGrid) {
                    val gc = Color(0x80000000)
                    for (c in 1 until cols) drawLine(gc, Offset(c * cellPx, 0f), Offset(c * cellPx, size.height), strokeWidth = density)
                    for (r in 1 until rows) drawLine(gc, Offset(0f, r * cellPx), Offset(size.width, r * cellPx), strokeWidth = density)
                }
                if (showDivider && dividerRow in 1 until rows) {
                    val y = dividerRow * cellPx
                    drawLine(Color.White, Offset(0f, y), Offset(size.width, y), strokeWidth = density)
                }
                selection((selected % cols) * cellPx, (selected / cols) * cellPx, cellPx, cellPx, density)
            }
        }
        Slider(
            value = zoom,
            onValueChange = onZoom,
            valueRange = 10f..80f,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(32.dp),
        )
    }
}

@Composable
private fun MetatilePane(d: TilesetEditorData, rev: Int, sel: Int, onSel: (Int) -> Unit, zoom: Float, onZoom: (Float) -> Unit, v: TsView, modifier: Modifier) {
    val sheet = remember(d, rev) { d.metatileSheet() }
    val img = remember(sheet) { toImage(sheet.pixels, sheet.wPx, sheet.hPx) }
    CellSheet(img, TilesetEditorData.METATILE_COLS, sheet.hPx / 16, 32f, d.metatileDividerRow, sel, onSel, d.totalMetatiles, zoom, onZoom, v.metaGrid, v.divider, null, modifier)
}

@Composable
private fun TilePane(d: TilesetEditorData, rev: Int, sel: Int, onSel: (Int) -> Unit, pal: Int, zoom: Float, onZoom: (Float) -> Unit, v: TsView, modifier: Modifier) {
    val used = remember(d, rev, v.unused) { if (v.unused) d.usedTiles() else null }
    val img = remember(d, pal) { toImage(d.tileSheet(pal), TilesetEditorData.TILE_COLS * 8, TilesetEditorData.TILES_TOTAL / TilesetEditorData.TILE_COLS * 8) }
    CellSheet(img, TilesetEditorData.TILE_COLS, TilesetEditorData.TILES_TOTAL / TilesetEditorData.TILE_COLS, 16f, d.tileDividerRow, sel, onSel, TilesetEditorData.TILES_TOTAL, zoom, onZoom, false, v.divider, used, modifier)
}

// ───────────────────────── painel do meio ─────────────────────────

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(8.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)).padding(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 6.dp))
        content()
    }
}

@Composable
private fun ValueField(label: String, value: String, combo: Boolean = false, onClick: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(
            value + if (combo) "  ▾" else "",
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 8.dp, vertical = 7.dp),
        )
    }
}

private fun parseHex(s: String): Long? = s.trim().removePrefix("0x").removePrefix("0X").toLongOrNull(16)

@Composable
private fun EditingPane(
    d: TilesetEditorData,
    rev: Int,
    bump: () -> Unit,
    meta: Int,
    tile: Int,
    pal: Int,
    onPal: (Int) -> Unit,
    xFlip: Boolean,
    onX: (Boolean) -> Unit,
    yFlip: Boolean,
    onY: (Boolean) -> Unit,
    onPick: (tile: Int, pal: Int, x: Boolean, y: Boolean) -> Unit,
    v: TsView,
    modifier: Modifier,
) {
    val info = remember(d, meta, rev) { d.info(meta) }
    val hz = v.horizontal
    val layers = remember(d, meta, rev, hz) { toImage(d.layersImage(meta, hz), if (hz) 16 * d.layersPerMetatile else 16, if (hz) 16 else 16 * d.layersPerMetatile) }
    val tileImg = remember(d, tile, pal, xFlip, yFlip) { toImage(d.tilePixels(tile, pal, xFlip, yFlip), 8, 8) }
    val density = LocalDensity.current.density
    val n = d.layersPerMetatile
    var picker by remember { mutableStateOf<AttrField?>(null) }
    var rawDialog by remember { mutableStateOf(false) }
    var labelDialog by remember { mutableStateOf(false) }

    fun cellIndex(p: Offset): Int {
        val cell = 24 * density
        return d.layerCellIndex((p.x / cell).toInt(), (p.y / cell).toInt(), hz)
    }

    Column(modifier.verticalScroll(rememberScrollState())) {
        Group("Metatile Properties") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // camadas: a de cima no alto; 3 dp por pixel (cada tile = 24 dp). Toque pinta, segurar pega.
                Canvas(
                    Modifier
                        .size((if (hz) 48 * n else 48).dp, (if (hz) 48 else 48 * n).dp)
                        .border(1.dp, MaterialTheme.colorScheme.outline)
                        .pointerInput(meta, tile, pal, xFlip, yFlip, n, hz) {
                            detectTapGestures(
                                onTap = { p ->
                                    val raw = tile or (if (xFlip) 1 shl 10 else 0) or (if (yFlip) 1 shl 11 else 0) or (pal shl 12)
                                    if (d.setTile(meta, cellIndex(p), raw)) bump()
                                },
                                onLongPress = { p ->
                                    d.metatileTiles(meta).getOrNull(cellIndex(p))?.let { r ->
                                        onPick(r and 0x3FF, (r shr 12) and 15, (r shr 10) and 1 == 1, (r shr 11) and 1 == 1)
                                    }
                                },
                            )
                        },
                ) {
                    drawImage(layers, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
                    if (v.layerGrid) for (i in 1 until n) {
                        val o = i * 48 * density
                        if (hz) drawLine(Color.White, Offset(o, 0f), Offset(o, size.height), strokeWidth = density)
                        else drawLine(Color.White, Offset(0f, o), Offset(size.width, o), strokeWidth = density)
                    }
                }
                Column(Modifier.weight(1f)) {
                    if (d.showLayerType) ValueField("Layer Type", LAYER_TYPES.getOrElse(info.layerType) { "0x%X".format(info.layerType) }, true) { picker = AttrField.LAYER }
                    if (d.hasBehavior) ValueField("Metatile Behavior", info.behavior.orEmpty(), true) { picker = AttrField.BEHAVIOR }
                }
            }
            Text(
                "Toque na camada: pinta com o tile selecionado. Segure: pega o tile.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            if (d.hasEncounter) ValueField("Encounter Type", info.encounter.orEmpty(), true) { picker = AttrField.ENCOUNTER }
            if (d.hasTerrain) ValueField("Terrain Type", info.terrain.orEmpty(), true) { picker = AttrField.TERRAIN }
            ValueField("Raw Attributes Value", "0x%X".format(info.raw)) { rawDialog = true }
            ValueField("Metatile Label (Optional)", info.label) { labelDialog = true }
        }
        Group("Tile Properties") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Palette", Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { if (pal > 0) onPal(pal - 1) }) { Text("−") }
                Text("$pal", Modifier.width(28.dp), style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = { if (pal < 15) onPal(pal + 1) }) { Text("+") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("X Flip", Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium)
                Checkbox(xFlip, onX)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Y Flip", Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium)
                Checkbox(yFlip, onY)
            }
            Text("Selection", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))
            Canvas(Modifier.size(48.dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
                drawImage(tileImg, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
            }
            Spacer(Modifier.height(2.dp))
        }
    }

    picker?.let { f ->
        if (f == AttrField.LAYER) {
            ListPickerDialog("Layer Type", LAYER_TYPES, LAYER_TYPES.getOrElse(info.layerType) { "" }, false, { name ->
                if (d.setField(meta, f, LAYER_TYPES.indexOf(name))) bump()
                picker = null
            }, { picker = null })
        } else {
            val (title, current) = when (f) {
                AttrField.BEHAVIOR -> "Metatile Behavior" to info.behavior
                AttrField.ENCOUNTER -> "Encounter Type" to info.encounter
                else -> "Terrain Type" to info.terrain
            }
            ListPickerDialog(title, d.options(f), current.orEmpty(), false, { name ->
                if (d.setFieldByName(meta, f, name)) bump()
                picker = null
            }, { picker = null })
        }
    }

    if (rawDialog) {
        var text by remember { mutableStateOf("0x%X".format(info.raw)) }
        AlertDialog(
            onDismissRequest = { rawDialog = false },
            title = { Text("Raw Attributes Value") },
            text = { CompactField(text, { text = it }, "0x0", Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(enabled = parseHex(text) != null, onClick = {
                    parseHex(text)?.let { if (d.setRaw(meta, it)) bump() }
                    rawDialog = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { rawDialog = false }) { Text("Cancelar") } },
        )
    }

    if (labelDialog) {
        var text by remember { mutableStateOf(info.label) }
        var error by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { labelDialog = false },
            title = { Text("Metatile Label") },
            text = {
                Column {
                    CompactField(text, { text = it; error = "" }, "Sem rótulo", Modifier.fillMaxWidth())
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val err = d.setLabel(meta, text)
                    if (err == null) {
                        bump()
                        labelDialog = false
                    } else error = err
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { labelDialog = false }) { Text("Cancelar") } },
        )
    }
}

package com.sapolindu.emeraldeditor.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sapolindu.emeraldeditor.R
import com.sapolindu.emeraldeditor.map.AttrField
import com.sapolindu.emeraldeditor.map.MapsViewModel
import com.sapolindu.emeraldeditor.map.TsStamp
import com.sapolindu.emeraldeditor.map.TilesetEditorData
import kotlin.math.pow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tileset Editor, com o mesmo desenho do PC: seletor de metatiles à esquerda, camadas e propriedades
 * do metatile no meio, seletor de tiles à direita (zoom em cada seletor). Em tela estreita os três
 * painéis viram abas.
 *
 * Editar: tocar numa célula da camada pinta com o tile selecionado (paleta e giros dos controles).
 * Segurar 1 s pega o tile dali; arrastando, seleciona uma área 8×8 (nas camadas, o metatile todo; no
 * seletor de tiles, até 2×2) que se cola tocando nas camadas de qualquer metatile. Os campos de atributo abrem listas, e há desfazer,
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
    var fileMenu by remember { mutableStateOf(false) }
    var pal by rememberSaveable { mutableIntStateOf(0) }
    var importSec by remember { mutableStateOf(false) }
    var exportSec by remember { mutableStateOf(false) }
    var countDialog by remember { mutableStateOf(false) }
    var palOpen by rememberSaveable { mutableStateOf(false) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importTilesetTiles(importSec, uri) { rev++ }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) vm.exportTilesetTiles(exportSec, pal, uri)
    }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val d = vm.tsData
    // lê o rev para a barra redesenhar depois de cada edição
    @Suppress("UNUSED_VARIABLE") val touch = rev
    val tryClose = {
        // o "voltar" fecha primeiro o editor de paleta
        if (palOpen) palOpen = false
        else if (d != null && d.dirty) confirmClose = true else vm.closeTilesetEditor()
    }
    Dialog(onDismissRequest = tryClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().height(44.dp).background(MaterialTheme.colorScheme.surfaceVariant),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (d != null) {
                        Box {
                            Box(Modifier.size(40.dp).clickable { fileMenu = true }, contentAlignment = Alignment.Center) {
                                Text("☰", style = MaterialTheme.typography.titleMedium)
                            }
                            DropdownMenu(expanded = fileMenu, onDismissRequest = { fileMenu = false }) {
                                MenuLabel("File")
                                DropdownMenuItem(text = { Text("Import Tiles Image: Primary…") }, onClick = {
                                    fileMenu = false; importSec = false; importer.launch(arrayOf("image/png"))
                                })
                                DropdownMenuItem(text = { Text("Import Tiles Image: Secondary…") }, onClick = {
                                    fileMenu = false; importSec = true; importer.launch(arrayOf("image/png"))
                                })
                                DropdownMenuItem(text = { Text("Export Tiles Image: Primary…") }, onClick = {
                                    fileMenu = false; exportSec = false; exporter.launch(tilesFileName(d, false, pal))
                                })
                                DropdownMenuItem(text = { Text("Export Tiles Image: Secondary…") }, onClick = {
                                    fileMenu = false; exportSec = true; exporter.launch(tilesFileName(d, true, pal))
                                })
                                HorizontalDivider()
                                MenuLabel("Edit")
                                DropdownMenuItem(text = { Text("Change Number of Metatiles…") }, onClick = { fileMenu = false; countDialog = true })
                                HorizontalDivider()
                                MenuLabel("Tools")
                                DropdownMenuItem(text = { Text("Palette Editor") }, onClick = {
                                    fileMenu = false; pal = pal.coerceIn(0, TilesetEditorData.PALETTES_TOTAL - 1); palOpen = true
                                })
                            }
                        }
                    }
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
                    TextButton(onClick = { palOpen = false; tryClose() }) { Text("Fechar") }
                }
                when {
                    d != null -> TilesetEditorBody(d, rev, { rev++ }, meta, { meta = it }, pal, { pal = it }, TsView(metaGrid, layerGrid, divider, horizontal, unused),
                        if (!palOpen) null else { m ->
                            PaletteEditorPane(vm, d, rev, { rev++ }, pal, { pal = it }, { palOpen = false }, m)
                        })
                    vm.tsError.isNotEmpty() -> Text(vm.tsError, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                    else -> Text("Carregando…", modifier = Modifier.padding(16.dp))
                }
            }
        }
    }
    if (countDialog && d != null) {
        ChangeMetatilesDialog(d, { a, b ->
            countDialog = false
            d.resizeMetatiles(a, b)
            // o metatile selecionado pode ter deixado de existir
            val pm = d.cfg.primaryMetatiles
            if (meta >= pm) {
                if (meta - pm >= d.secondaryMetatileCount) meta = pm + d.secondaryMetatileCount - 1
            } else if (meta >= d.primaryMetatileCount) meta = d.primaryMetatileCount - 1
            rev++
        }, { countDialog = false })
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

private fun tilesFileName(d: TilesetEditorData, sec: Boolean, pal: Int) =
    (if (sec) d.secondaryLabel else d.primaryLabel).removePrefix("gTileset_") + "_Tiles_Pal$pal.png"

@Composable
private fun MenuLabel(t: String) {
    Text(t, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
}

/** Change Number of Metatiles: dois campos (primário e secundário), como o diálogo do PC. */
@Composable
private fun ChangeMetatilesDialog(d: TilesetEditorData, onOk: (Int, Int) -> Unit, onCancel: () -> Unit) {
    var p by remember { mutableStateOf(d.primaryMetatileCount.toString()) }
    var s by remember { mutableStateOf(d.secondaryMetatileCount.toString()) }
    val pv = p.toIntOrNull()
    val sv = s.toIntOrNull()
    val pOk = pv != null && pv in 1..d.maxMetatiles(false)
    val sOk = sv != null && sv in 1..d.maxMetatiles(true)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Change Number of Metatiles") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    p, { p = it.filter(Char::isDigit).take(4) }, label = { Text("Primary Tileset (1–${d.maxMetatiles(false)})") },
                    singleLine = true, isError = !pOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    s, { s = it.filter(Char::isDigit).take(4) }, label = { Text("Secondary Tileset (1–${d.maxMetatiles(true)})") },
                    singleLine = true, isError = !sOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Text("Reduzir apaga os metatiles do fim; aumentar cria metatiles vazios. Desfazer/Refazer é zerado.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = pOk && sOk, onClick = { onOk(pv!!, sv!!) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } },
    )
}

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
private fun TilesetEditorBody(d: TilesetEditorData, rev: Int, bump: () -> Unit, meta: Int, setMeta: (Int) -> Unit, pal: Int, setPal: (Int) -> Unit, v: TsView,
    /** Editor de paleta aberto: ocupa o lugar dos metatiles e das propriedades. */
    paletteEditor: (@Composable (Modifier) -> Unit)? = null,
) {
    var tile by rememberSaveable { mutableIntStateOf(0) }
    var xFlip by rememberSaveable { mutableStateOf(false) }
    var yFlip by rememberSaveable { mutableStateOf(false) }
    var metaZoom by rememberSaveable { mutableFloatStateOf(30f) }
    var tileZoom by rememberSaveable { mutableFloatStateOf(30f) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // área 8×8 selecionada (segurando 1 s); null = um tile só
    var stamp by remember(d) { mutableStateOf<TsStamp?>(null) }
    var stampOrigin by remember(d) { mutableStateOf(IntOffset.Zero) }
    var stampMeta by remember(d) { mutableIntStateOf(-1) }
    // mudar o arranjo das camadas muda as posições: a área copiada de um metatile deixa de valer
    var arrangement by rememberSaveable { mutableStateOf(v.horizontal) }
    LaunchedEffect(v.horizontal) {
        if (arrangement != v.horizontal) {
            if (stamp?.fromSheet == false) stamp = null
            arrangement = v.horizontal
        }
    }
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    Column(Modifier.fillMaxSize()) {
        if (!wide && paletteEditor == null) {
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
                    d, rev, bump, meta, tile, pal, setPal, xFlip, { xFlip = it }, yFlip, { yFlip = it },
                    { t, p, x, y -> tile = t; setPal(p); xFlip = x; yFlip = y; stamp = null },
                    stamp, stampOrigin, stampMeta,
                    { s, origin -> stamp = s; stampOrigin = origin; stampMeta = meta },
                    { stamp = null }, v, m,
                )
            }
            val tiles: @Composable (Modifier) -> Unit = { m ->
                TilePane(
                    d, rev, tile, { tile = it; stamp = null }, pal, tileZoom, { tileZoom = it },
                    stamp?.takeIf { it.fromSheet },
                    { col, row, w, h ->
                        tile = row * TilesetEditorData.TILE_COLS + col
                        stamp = if (w * h > 1) d.tileArea(col, row, w, h) else null
                    },
                    v, m,
                )
            }
            if (paletteEditor != null) {
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        paletteEditor(Modifier.weight(2.25f).fillMaxHeight())
                        VerticalRule()
                        tiles(Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    // tela estreita: paleta em cima, tiles embaixo para ver a cor mudando
                    Column(Modifier.fillMaxSize()) {
                        paletteEditor(Modifier.weight(1.6f).fillMaxWidth())
                        HorizontalDivider()
                        tiles(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            } else if (wide) {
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
            "Metatile: 0x%03X    Tile: 0x%03X    Paleta: %d".format(meta, tile, pal) +
                (stamp?.let { "    Área: ${it.w}×${it.h}" } ?: ""),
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

private const val HOLD_MS = 1000L

/**
 * Toque curto chama [onTap]. Segurar 1 s parado começa uma seleção: [onStart], [onDrag] enquanto o dedo
 * arrasta (a rolagem fica travada) e [onEnd] ao soltar. Arrastar antes disso só rola a tela.
 */
@Composable
private fun Modifier.tapOrHoldSelect(
    vararg keys: Any,
    onTap: (Offset) -> Unit,
    onStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onEnd: () -> Unit,
): Modifier {
    val tap by rememberUpdatedState(onTap)
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    val haptic = LocalHapticFeedback.current
    return pointerInput(*keys) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var tapped = false
            // null = o tempo passou com o dedo parado
            val interrupted = withTimeoutOrNull(HOLD_MS) {
                while (true) {
                    val event = awaitPointerEvent()
                    val c = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (c.changedToUp()) {
                        tapped = true
                        c.consume()
                        break
                    }
                    if (c.isConsumed || event.changes.size > 1 || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                }
                true
            }
            if (interrupted != null) {
                if (tapped) tap(down.position)
                return@awaitEachGesture
            }
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            start(down.position)
            while (true) {
                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                c.consume()
                if (!c.pressed) break
                drag(c.position)
            }
            end()
        }
    }
}

/** Retângulo de células entre a âncora e o dedo, limitado a [maxW]×[maxH] e à grade. */
private fun area(anchor: IntOffset, cur: IntOffset, maxW: Int, maxH: Int): IntRect {
    val x = cur.x.coerceIn(anchor.x - maxW + 1, anchor.x + maxW - 1)
    val y = cur.y.coerceIn(anchor.y - maxH + 1, anchor.y + maxH - 1)
    return IntRect(minOf(anchor.x, x), minOf(anchor.y, y), maxOf(anchor.x, x) + 1, maxOf(anchor.y, y) + 1)
}

private fun cellAt(p: Offset, cellPx: Float, cols: Int, rows: Int) =
    IntOffset((p.x / cellPx).toInt().coerceIn(0, cols - 1), (p.y / cellPx).toInt().coerceIn(0, rows - 1))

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
    /** Se informado, segurar 1 s seleciona uma área de até 2×2 células: (coluna, linha, largura, altura). */
    onArea: ((Int, Int, Int, Int) -> Unit)? = null,
    selW: Int = 1,
    selH: Int = 1,
) {
    val density = LocalDensity.current.density
    val cell = cellDp * zoomScale(zoom)
    val cellPx = cell * density
    var anchor by remember { mutableStateOf(IntOffset.Zero) }
    var live by remember { mutableStateOf<IntRect?>(null) }
    fun select(p: Offset) {
        val id = (p.y / cellPx).toInt() * cols + (p.x / cellPx).toInt()
        if (p.x >= 0 && id in 0 until maxId) onSelect(id)
    }
    val gestures = if (onArea == null) {
        Modifier.pointerInput(cols, rows, cellPx, maxId) { detectTapGestures { select(it) } }
    } else {
        Modifier.tapOrHoldSelect(
            cols, rows, cellPx, maxId,
            onTap = { select(it) },
            onStart = { anchor = cellAt(it, cellPx, cols, rows); live = area(anchor, anchor, 2, 2) },
            onDrag = { live = area(anchor, cellAt(it, cellPx, cols, rows), 2, 2) },
            onEnd = {
                live?.let { onArea(it.left, it.top, it.width, it.height) }
                live = null
            },
        )
    }
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
            Canvas(
                Modifier
                    .size((cols * cell).dp, (rows * cell).dp)
                    .then(gestures),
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
                val box = live ?: IntRect(selected % cols, selected / cols, selected % cols + selW, selected / cols + selH)
                selection(box.left * cellPx, box.top * cellPx, box.width * cellPx, box.height * cellPx, density)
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
private fun TilePane(
    d: TilesetEditorData,
    rev: Int,
    sel: Int,
    onSel: (Int) -> Unit,
    pal: Int,
    zoom: Float,
    onZoom: (Float) -> Unit,
    stamp: TsStamp?,
    onArea: (Int, Int, Int, Int) -> Unit,
    v: TsView,
    modifier: Modifier,
) {
    val used = remember(d, rev, v.unused) { if (v.unused) d.usedTiles() else null }
    val img = remember(d, pal, rev) { toImage(d.tileSheet(pal), TilesetEditorData.TILE_COLS * 8, TilesetEditorData.TILES_TOTAL / TilesetEditorData.TILE_COLS * 8) }
    CellSheet(img, TilesetEditorData.TILE_COLS, TilesetEditorData.TILES_TOTAL / TilesetEditorData.TILE_COLS, 16f, d.tileDividerRow, sel, onSel, TilesetEditorData.TILES_TOTAL, zoom, onZoom, false, v.divider, used, modifier, onArea, stamp?.w ?: 1, stamp?.h ?: 1)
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
    stamp: TsStamp?,
    stampOrigin: IntOffset,
    stampMeta: Int,
    onCopy: (TsStamp, IntOffset) -> Unit,
    onClearStamp: () -> Unit,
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
    var labelDialog by remember { mutableStateOf(false) }

    // lado de cada tile na vista das camadas (grande o bastante para arrastar o dedo)
    val tileDp = if (hz) 28 else 36
    val cols = d.layerCols(hz)
    val rows = d.layerRows(hz)
    val cellPx = tileDp * density
    var anchor by remember { mutableStateOf(IntOffset.Zero) }
    var live by remember(meta, hz) { mutableStateOf<IntRect?>(null) }

    Column(modifier.verticalScroll(rememberScrollState())) {
        Group("Metatile Properties") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // camadas: a de cima no alto. Toque pinta ou cola; segurar 1 s e arrastar seleciona.
                Canvas(
                    Modifier
                        .size((cols * tileDp).dp, (rows * tileDp).dp)
                        .border(1.dp, MaterialTheme.colorScheme.outline)
                        .tapOrHoldSelect(
                            meta, n, hz,
                            onTap = { p ->
                                val c = cellAt(p, cellPx, cols, rows)
                                val changed = if (stamp != null) {
                                    d.pasteArea(meta, hz, c.x, c.y, stamp.oriented(pal, xFlip, yFlip))
                                } else {
                                    val raw = tile or (if (xFlip) 1 shl 10 else 0) or (if (yFlip) 1 shl 11 else 0) or (pal shl 12)
                                    d.setTile(meta, d.layerCellIndex(c.x, c.y, hz), raw)
                                }
                                if (changed) bump()
                            },
                            onStart = { anchor = cellAt(it, cellPx, cols, rows); live = area(anchor, anchor, cols, rows) },
                            onDrag = { live = area(anchor, cellAt(it, cellPx, cols, rows), cols, rows) },
                            onEnd = {
                                live?.let { r ->
                                    if (r.width * r.height == 1) {
                                        // um tile só: pega o tile, a paleta e os giros, como antes
                                        d.metatileTiles(meta).getOrNull(d.layerCellIndex(r.left, r.top, hz))?.let { t ->
                                            onPick(t and 0x3FF, (t shr 12) and 15, (t shr 10) and 1 == 1, (t shr 11) and 1 == 1)
                                        }
                                    } else {
                                        d.copyArea(meta, hz, r.left, r.top, r.width, r.height)?.let { onCopy(it, IntOffset(r.left, r.top)) }
                                    }
                                }
                                live = null
                            },
                        ),
                ) {
                    drawImage(layers, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
                    if (v.layerGrid) for (i in 1 until n) {
                        val o = i * 2 * cellPx
                        if (hz) drawLine(Color.White, Offset(o, 0f), Offset(o, size.height), strokeWidth = density)
                        else drawLine(Color.White, Offset(0f, o), Offset(size.width, o), strokeWidth = density)
                    }
                    val box = live ?: stamp?.takeIf { !it.fromSheet && stampMeta == meta }?.let {
                        IntRect(stampOrigin.x, stampOrigin.y, stampOrigin.x + it.w, stampOrigin.y + it.h)
                    }
                    box?.let { selection(it.left * cellPx, it.top * cellPx, it.width * cellPx, it.height * cellPx, density) }
                }
                Column(Modifier.weight(1f)) {
                    if (d.showLayerType) ValueField("Layer Type", LAYER_TYPES.getOrElse(info.layerType) { "0x%X".format(info.layerType) }, true) { picker = AttrField.LAYER }
                    if (d.hasBehavior) ValueField("Metatile Behavior", info.behavior.orEmpty(), true) { picker = AttrField.BEHAVIOR }
                }
            }
            Text(
                if (stamp != null) "Toque na camada para colar a área ${stamp.w}×${stamp.h}. Para voltar a pintar, limpe a seleção."
                else "Toque: pinta o tile. Segure 1 s: pega o tile; arraste para selecionar uma área.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            if (d.hasEncounter) ValueField("Encounter Type", info.encounter.orEmpty(), true) { picker = AttrField.ENCOUNTER }
            if (d.hasTerrain) ValueField("Terrain Type", info.terrain.orEmpty(), true) { picker = AttrField.TERRAIN }
            else ValueField("Terrain Type", "Este projeto não tem (máscara 0)")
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
            val shown = stamp?.oriented(pal, xFlip, yFlip)
            val preview = remember(d, shown?.cells?.contentHashCode(), shown?.w, rev, tileImg) {
                shown?.let { toImage(d.stampImage(it), it.w * 8, it.h * 8) } ?: tileImg
            }
            Canvas(Modifier.size((preview.width * if (stamp == null) 6 else 4).dp, (preview.height * if (stamp == null) 6 else 4).dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
                drawImage(preview, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
            }
            if (stamp != null) {
                if (!stamp.fromSheet) Text(
                    "Cópia exata: mantém a paleta e os giros de cada tile.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onClearStamp) { Text("Limpar seleção") }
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

package com.sapolindu.emeraldeditor.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sapolindu.emeraldeditor.map.MapsViewModel
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MIN_ZOOM = 0.25f
private const val MAX_ZOOM = 8f
private const val HANDLE_DP = 18f
private const val MIN_PANEL_DP = 90f
private const val MIN_CENTER_DP = 110f

/**
 * Aba Maps (etapa 1: só visualização), no layout do Porymap:
 * lista de mapas | mapa (zoom, arrastar, pinça) | metatiles.
 * Os painéis laterais mudam de largura arrastando a barra e se escondem se encolhidos até o fim.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapsScreen(uri: Uri, onExit: () -> Unit, vm: MapsViewModel = viewModel()) {
    LaunchedEffect(uri) { vm.load(uri) }
    BackHandler(onBack = onExit)

    // -1 = ainda não mexeu: usa o padrão (telas largas mostram os dois painéis; celular em pé, só o mapa)
    var leftState by rememberSaveable { mutableStateOf(-1f) }
    var rightState by rememberSaveable { mutableStateOf(-1f) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val defLeft = if (wide) 180f else 0f
    val defRight = if (wide) 220f else 0f
    fun curLeft() = if (leftState < 0f) defLeft else leftState
    fun curRight() = if (rightState < 0f) defRight else rightState

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (vm.selected.isEmpty()) "Maps" else vm.selected,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onExit) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                    }
                },
                actions = {
                    TextButton(onClick = { leftState = if (curLeft() > 0f) 0f else 190f }) { Text("Mapas") }
                    TextButton(onClick = { rightState = if (curRight() > 0f) 0f else 230f }) { Text("Tiles") }
                },
            )
        },
    ) { pad ->
        Surface(Modifier.padding(pad).fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val total = maxWidth.value
                fun maxLeft() = max(0f, total - 2 * HANDLE_DP - MIN_CENTER_DP - curRight())
                fun maxRight() = max(0f, total - 2 * HANDLE_DP - MIN_CENTER_DP - curLeft())
                val lw = min(curLeft(), maxLeft())
                val rw = min(curRight(), maxRight())

                Row(Modifier.fillMaxSize()) {
                    if (lw > 0f) {
                        Box(Modifier.width(lw.dp).fillMaxHeight()) {
                            if (lw >= MIN_PANEL_DP) MapListPanel(vm)
                        }
                    }
                    PaneHandle(
                        onDelta = { d -> leftState = (curLeft() + d).coerceIn(0f, maxLeft()) },
                        onEnd = { if (curLeft() < MIN_PANEL_DP) leftState = 0f },
                        onTap = { if (curLeft() <= 0f) leftState = min(190f, maxLeft()) },
                    )
                    Box(Modifier.weight(1f).fillMaxHeight()) { MapCenter(vm) }
                    PaneHandle(
                        onDelta = { d -> rightState = (curRight() - d).coerceIn(0f, maxRight()) },
                        onEnd = { if (curRight() < MIN_PANEL_DP) rightState = 0f },
                        onTap = { if (curRight() <= 0f) rightState = min(230f, maxRight()) },
                    )
                    if (rw > 0f) {
                        Box(Modifier.width(rw.dp).fillMaxHeight()) {
                            if (rw >= MIN_PANEL_DP) MetatilePanel(vm)
                        }
                    }
                }
            }
        }
    }
}

/** Barra fina entre os painéis: arrastar muda a largura, tocar reabre um painel escondido. */
@Composable
private fun PaneHandle(onDelta: (Float) -> Unit, onEnd: () -> Unit, onTap: () -> Unit) {
    val density = LocalDensity.current.density
    val drag = rememberDraggableState { px -> onDelta(px / density) }
    Box(
        Modifier
            .width(HANDLE_DP.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onTap)
            .draggable(drag, Orientation.Horizontal, onDragStopped = { onEnd() }),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .width(4.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.outline),
        )
    }
}

@Composable
private fun CompactField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val color = MaterialTheme.colorScheme.onSurface
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = color),
        cursorBrush = SolidColor(color),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { }),
        modifier = modifier,
        decorationBox = { inner ->
            Box(
                Modifier
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 7.dp),
            ) {
                if (value.isEmpty()) {
                    Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                inner()
            }
        },
    )
}

// ───────────────────────── Painel esquerdo: lista de mapas ─────────────────────────

@Composable
private fun MapListPanel(vm: MapsViewModel) {
    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Text("Mapas", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp))
        CompactField(
            value = query,
            onChange = { query = it },
            hint = "Buscar…",
            modifier = Modifier.fillMaxWidth().padding(8.dp),
        )
        if (vm.busy) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        val q = query.trim()
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (q.isEmpty()) {
                vm.groups.forEach { g ->
                    item(key = "g:" + g.label) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { vm.toggleGroup(g.label) }
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (g.label in vm.expanded) "▾ " else "▸ ", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                g.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text("${g.maps.size}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (g.label in vm.expanded) {
                        items(g.maps, key = { g.label + "/" + it }) { name -> MapRow(vm, name) }
                    }
                }
            } else {
                val hits = vm.groups.flatMap { g -> g.maps.filter { it.contains(q, ignoreCase = true) } }
                items(hits, key = { "s/$it" }) { name -> MapRow(vm, name) }
            }
        }
    }
}

@Composable
private fun MapRow(vm: MapsViewModel, name: String) {
    val sel = vm.selected == name
    Text(
        name,
        style = MaterialTheme.typography.bodyMedium,
        color = if (sel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .background(if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable { vm.open(name) }
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    )
}

// ───────────────────────── Centro: o mapa ─────────────────────────

@Composable
private fun MapCenter(vm: MapsViewModel) {
    val v = vm.view
    val density = LocalDensity.current.density
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    // Mantém pelo menos um pedaço do mapa à vista.
    fun clampOffset(o: Offset, z: Float): Offset {
        if (v == null) return o
        val s = z * density
        val keep = 48f
        val loX = -(v.wPx * s - keep)
        val hiX = size.width - keep
        val loY = -(v.hPx * s - keep)
        val hiY = size.height - keep
        return Offset(
            o.x.coerceIn(min(loX, hiX), max(loX, hiX)),
            o.y.coerceIn(min(loY, hiY), max(loY, hiY)),
        )
    }

    fun zoomTo(target: Float, focus: Offset) {
        val nz = target.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val r = nz / zoom
        offset = clampOffset((offset - focus) * r + focus, nz)
        zoom = nz
    }

    fun fit() {
        if (v == null || size.width == 0 || size.height == 0) return
        val z = (min(size.width.toFloat() / v.wPx, size.height.toFloat() / v.hPx) / density).coerceIn(MIN_ZOOM, MAX_ZOOM)
        zoom = z
        val s = z * density
        offset = Offset((size.width - v.wPx * s) / 2f, (size.height - v.hPx * s) / 2f)
    }

    // Ajusta ao abrir outro mapa (e na primeira vez que a área ganha tamanho), sem mexer ao redimensionar painéis.
    LaunchedEffect(v, size.width > 0 && size.height > 0) { fit() }

    val center = Offset(size.width / 2f, size.height / 2f)

    Column(Modifier.fillMaxSize()) {
        // Barra de zoom
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MiniButton("−") { zoomTo(zoom / 1.25f, center) }
            Slider(
                value = ln(zoom),
                onValueChange = { zoomTo(exp(it), center) },
                valueRange = ln(MIN_ZOOM)..ln(MAX_ZOOM),
                modifier = Modifier.weight(1f),
            )
            MiniButton("+") { zoomTo(zoom * 1.25f, center) }
            var text by remember(zoom) { mutableStateOf("${(zoom * 100).roundToInt()}") }
            CompactField(
                value = text,
                onChange = { raw ->
                    val t = raw.filter { it.isDigit() }.take(3)
                    text = t
                    val pct = t.toIntOrNull()
                    if (pct != null && pct >= (MIN_ZOOM * 100).toInt() && pct <= (MAX_ZOOM * 100).toInt()) {
                        zoomTo(pct / 100f, center)
                    }
                },
                hint = "100",
                keyboardType = KeyboardType.Number,
                modifier = Modifier.width(58.dp),
            )
            Text("%", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { fit() }) { Text("Ajustar") }
        }
        if (v != null) {
            Text(
                "${v.layout.width}×${v.layout.height} blocos · ${v.layout.primary.removePrefix("gTileset_")} + ${v.layout.secondary.removePrefix("gTileset_")}",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
        }

        // Área do mapa
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .onSizeChanged { size = it }
                .pointerInput(v) {
                    detectTransformGestures { centroid, pan, gestureZoom, _ ->
                        if (v != null) {
                            val nz = (zoom * gestureZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
                            val r = nz / zoom
                            offset = clampOffset((offset - centroid) * r + centroid + pan, nz)
                            zoom = nz
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (v != null) {
                val outline = MaterialTheme.colorScheme.outline
                Canvas(Modifier.fillMaxSize()) {
                    val s = zoom * density
                    for (c in v.chunks) {
                        val l = (offset.x + c.bx * 16 * s).roundToInt()
                        val t = (offset.y + c.by * 16 * s).roundToInt()
                        val r = (offset.x + (c.bx * 16 + c.wPx) * s).roundToInt()
                        val b = (offset.y + (c.by * 16 + c.hPx) * s).roundToInt()
                        if (r < 0 || b < 0 || l > this.size.width || t > this.size.height) continue
                        drawImage(
                            image = c.image,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(c.wPx, c.hPx),
                            dstOffset = IntOffset(l, t),
                            dstSize = IntSize(max(1, r - l), max(1, b - t)),
                            filterQuality = FilterQuality.None,
                        )
                    }
                    drawRect(
                        color = outline,
                        topLeft = offset,
                        size = Size(v.wPx * s, v.hPx * s),
                        style = Stroke(width = 1f),
                    )
                }
            }
            if (vm.mapBusy || (vm.busy && v == null)) {
                CircularProgressIndicator()
            } else if (vm.message.isNotEmpty()) {
                Text(
                    vm.message,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .padding(16.dp)
                        .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(8.dp))
                        .padding(12.dp),
                )
            } else if (v == null) {
                Text(
                    "Escolha um mapa na lista (botão “Mapas” no topo).",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun MiniButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.titleMedium)
    }
}

// ───────────────────────── Painel direito: metatiles ─────────────────────────

@Composable
private fun MetatilePanel(vm: MapsViewModel) {
    val sheet = vm.view?.sheet
    Column(Modifier.fillMaxSize()) {
        Text("Metatiles", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp))
        if (sheet == null) {
            Text("Abra um mapa para ver os metatiles.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
        } else {
            val sel = vm.selectedMetatile
            Text(
                "ID %d  (0x%03X)".format(sel, sel),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val dens = LocalDensity.current
                val availPx = with(dens) { maxWidth.toPx() }
                // Cada metatile tem 16 px; aumentar o painel aumenta o tamanho dos tiles (em passos inteiros).
                val cell = max(1, floor(availPx / (sheet.cols * 16)).toInt())
                val rows = ceil(sheet.total / sheet.cols.toFloat()).toInt()
                val wPx = sheet.cols * 16 * cell
                val hPx = rows * 16 * cell
                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Canvas(
                        Modifier
                            .width(with(dens) { wPx.toDp() })
                            .height(with(dens) { hPx.toDp() })
                            .pointerInput(sheet, cell) {
                                detectTapGestures { p ->
                                    val col = (p.x / (16f * cell)).toInt()
                                    val row = (p.y / (16f * cell)).toInt()
                                    val id = row * sheet.cols + col
                                    if (col in 0 until sheet.cols && id < sheet.total) vm.selectedMetatile = id
                                }
                            },
                    ) {
                        drawImage(
                            image = sheet.image,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(sheet.image.width, sheet.image.height),
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(wPx, hPx),
                            filterQuality = FilterQuality.None,
                        )
                        // Linha que separa os metatiles do tileset primário e do secundário.
                        val splitY = (sheet.primaryCount / sheet.cols) * 16f * cell
                        drawLine(
                            color = Color(0xFFFFC107),
                            start = Offset(0f, splitY),
                            end = Offset(wPx.toFloat(), splitY),
                            strokeWidth = 2f,
                        )
                        val cs = 16f * cell
                        val tl = Offset((sel % sheet.cols) * cs, (sel / sheet.cols) * cs)
                        drawRect(Color.Black, tl, Size(cs, cs), style = Stroke(width = 4f))
                        drawRect(Color.White, tl, Size(cs, cs), style = Stroke(width = 2f))
                    }
                }
            }
        }
    }
}

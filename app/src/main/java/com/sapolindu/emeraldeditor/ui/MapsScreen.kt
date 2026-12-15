package com.sapolindu.emeraldeditor.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.sapolindu.emeraldeditor.map.PanelTab
import androidx.compose.material3.AlertDialog
import android.os.SystemClock
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.abs
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.Dp
import com.sapolindu.emeraldeditor.R
import com.sapolindu.emeraldeditor.map.EvType
import com.sapolindu.emeraldeditor.map.MapTool
import androidx.compose.foundation.layout.safeDrawingPadding
import com.sapolindu.emeraldeditor.map.ConnStrip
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
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MIN_ZOOM = 0.25f
private const val MAX_ZOOM = 8f
private const val HANDLE_DP = 18f
private const val LONG_PRESS_MS = 1000L
private const val MIN_PANEL_DP = 90f
private const val MIN_CENTER_DP = 110f

/**
 * Aba Maps (etapa 1: só visualização), no layout do Porymap:
 * lista de mapas | mapa (zoom, arrastar, pinça) | metatiles.
 * Os painéis laterais mudam de largura arrastando a barra e se escondem se encolhidos até o fim.
 */
@Composable
fun MapsScreen(uri: Uri, onExit: () -> Unit, vm: MapsViewModel = viewModel()) {
    LaunchedEffect(uri) { vm.load(uri) }
    BackHandler(onBack = onExit)

    // -1 = ainda não mexeu: usa o padrão (telas largas mostram os dois painéis; celular em pé, só o mapa)
    var leftState by rememberSaveable { mutableFloatStateOf(-1f) }
    var rightState by rememberSaveable { mutableFloatStateOf(-1f) }
    var showNewEvent by remember { mutableStateOf(false) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val defLeft = if (wide) 180f else 0f
    val defRight = if (wide) 220f else 0f
    fun curLeft() = if (leftState < 0f) defLeft else leftState
    fun curRight() = if (rightState < 0f) defRight else rightState

    val actions: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(R.drawable.ic_undo, "Desfazer", vm.canUndo) { vm.undo() }
            ActionButton(R.drawable.ic_redo, "Refazer", vm.canRedo) { vm.redo() }
            ActionButton(R.drawable.ic_save, "Salvar", vm.unsaved) { vm.save() }
            if (vm.tool != MapTool.HEADER && vm.tool != MapTool.CONNECTIONS && vm.tool != MapTool.WILDS) {
                BarButton("Mapas") { leftState = if (curLeft() > 0f) 0f else 190f }
                BarButton(if (vm.tool == MapTool.EVENTS) "Painel" else "Tiles") { rightState = if (curRight() > 0f) 0f else 230f }
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().height(if (wide) 48.dp else 44.dp).background(MaterialTheme.colorScheme.surfaceVariant),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(32.dp).clickable(onClick = onExit), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar", modifier = Modifier.size(20.dp))
                }
                // Em tela estreita o nome vai para cima do mapa, para os botões caberem
                if (wide) {
                    Text(
                        vm.selected.ifEmpty { "Maps" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 180.dp).padding(end = 12.dp),
                    )
                }
                val btn = if (wide) 40.dp else 36.dp
                val gap = if (wide) 10.dp else 6.dp
                val inEvents = vm.tool == MapTool.EVENTS
                val inHeader = vm.tool == MapTool.HEADER
                val inConn = vm.tool == MapTool.CONNECTIONS
                val inWilds = vm.tool == MapTool.WILDS
                val inMap = !inEvents && !inHeader && !inConn && !inWilds
                // Botões de janela (Map / Eventos / Header): sempre no mesmo lugar, não mudam de posição entre os modos.
                // Modo atual: botão claro e com borda grossa; os outros ficam escurecidos.
                Row(Modifier.padding(start = 2.dp), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                    ToolButton(R.drawable.tool_map, "Map", btn, inMap, dim = !inMap) { vm.showMap() }
                    ToolButton(
                        when (vm.gameVersion) {
                            "pokefirered" -> R.drawable.tool_events_fr
                            "pokeruby" -> R.drawable.tool_events_rs
                            else -> R.drawable.tool_events_em
                        },
                        "Eventos", btn, inEvents, dim = !inEvents,
                    ) { vm.showEvents() }
                    ToolButton(R.drawable.tool_header, "Header", btn, inHeader, dim = !inHeader) { vm.showHeader() }
                    ToolButton(R.drawable.tool_connections, "Connections", btn, inConn, dim = !inConn) { vm.showConnections() }
                    ToolButton(R.drawable.tool_wilds, "Wilds", btn, inWilds, dim = !inWilds) { vm.showWilds() }
                }
                // Separador: o que vem depois são as ferramentas de edição da janela atual
                Box(
                    Modifier
                        .padding(horizontal = if (wide) 10.dp else 6.dp)
                        .width(2.dp)
                        .height(btn - 6.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                )
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when {
                        inHeader || inConn || inWilds -> {} // o Header não tem ferramentas na barra: os campos ficam na tela cheia
                        inEvents -> {
                            // O modo Eventos só tem Mover (já ativo) e Novo evento
                            ToolButton(R.drawable.tool_move, "Mover", btn, true) { }
                            ToolButton(R.drawable.tool_add, "Novo evento", btn, false) { showNewEvent = true }
                        }
                        else -> {
                            ToolButton(R.drawable.tool_move, "Mover", btn, vm.tool == MapTool.MOVE) { vm.tool = MapTool.MOVE }
                            ToolButton(R.drawable.tool_pencil, "Pincel", btn, vm.tool == MapTool.PENCIL) { vm.tool = MapTool.PENCIL }
                            ToolButton(R.drawable.tool_fill, "Balde de tinta", btn, vm.tool == MapTool.FILL) { vm.tool = MapTool.FILL }
                            ToolButton(R.drawable.tool_picker, "Conta-gotas", btn, vm.tool == MapTool.PICKER) { vm.tool = MapTool.PICKER }
                            ToolButton(R.drawable.tool_select, "Seleção", btn, vm.tool == MapTool.SELECT) {
                                if (vm.tool == MapTool.SELECT) vm.stamp = null
                                vm.tool = MapTool.SELECT
                            }
                        }
                    }
                    // Grade: liga/desliga (botão aceso = grade visível). Só existe nas telas Map e Eventos.
                    if (inMap || inEvents) {
                        ToolButton(R.drawable.tool_grid, if (vm.showGrid) "Grade (ligada)" else "Grade (desligada)", btn, vm.showGrid) { vm.showGrid = !vm.showGrid }
                    }
                }
                if (wide) actions()
            }
            // Em tela estreita as ações ficam numa segunda linha, para os botões não se apertarem
            if (!wide) {
                Row(
                    Modifier.fillMaxWidth().height(40.dp).background(MaterialTheme.colorScheme.surfaceVariant),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) { actions() }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val maxW = this.maxWidth
                val total = maxW.value
                fun maxLeft() = max(0f, total - (2 * HANDLE_DP) - MIN_CENTER_DP - curRight())
                fun maxRight() = max(0f, total - (2 * HANDLE_DP) - MIN_CENTER_DP - curLeft())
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
                    ) { if (curLeft() <= 0f) leftState = min(190f, maxLeft()) }
                    Box(Modifier.weight(1f).fillMaxHeight()) { MapCenter(vm) }
                    PaneHandle(
                        onDelta = { d -> rightState = (curRight() - d).coerceIn(0f, maxRight()) },
                        onEnd = { if (curRight() < MIN_PANEL_DP) rightState = 0f },
                    ) { if (curRight() <= 0f) rightState = min(230f, maxRight()) }
                    if (rw > 0f) {
                        Box(Modifier.width(rw.dp).fillMaxHeight()) {
                            if (rw >= MIN_PANEL_DP) RightPanel(vm) { if (!wide) rightState = 0f }
                        }
                    }
                }
            }
            if (vm.tool == MapTool.HEADER) HeaderScreen(vm)
            if (vm.tool == MapTool.CONNECTIONS) ConnectionsScreen(vm)
            if (vm.tool == MapTool.WILDS) WildsScreen(vm)
            }
        }
        PrefabDialogs(vm) { if (!wide) rightState = 0f }
        if (showNewEvent) NewEventDialog(vm, onDismiss = { showNewEvent = false }, onAdded = { if (curRight() <= 0f) rightState = 230f })
    }
}

@Composable
private fun ToolButton(icon: Int, label: String, side: Dp, selected: Boolean, enabled: Boolean = true, dim: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .size(side)
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else if (dim) MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.surface,
            )
            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = ImageBitmap.imageResource(icon),
            contentDescription = label,
            modifier = Modifier.size(side - 8.dp),
            alpha = if (!enabled) 0.35f else if (dim) 0.5f else 1f,
            filterQuality = FilterQuality.None,
        )
    }
}

@Composable
private fun ActionButton(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(38.dp).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(
            painterResource(icon),
            contentDescription = label,
            tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun BarButton(text: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxHeight().clickable(onClick = onClick).padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

/** Barra fina entre os painéis: arrastar muda a largura, tocar reabre um painel escondido. */
@Composable
internal fun PaneHandle(onDelta: (Float) -> Unit, onEnd: () -> Unit, onTap: () -> Unit) {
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
internal fun CompactField(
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
                            Text(g.maps.size.toString(), style = MaterialTheme.typography.bodySmall)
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
        val loX = -((v.wPx * s) - keep)
        val hiX = size.width - keep
        val loY = -((v.hPx * s) - keep)
        val hiY = size.height - keep
        return Offset(
            o.x.coerceIn(min(loX, hiX), max(loX, hiX)),
            o.y.coerceIn(min(loY, hiY), max(loY, hiY)),
        )
    }

    fun fit() {
        if (v == null || size.width == 0 || size.height == 0) return
        val pad = if (v.strips.isEmpty()) 0f else 64f
        val z = (min(size.width / (v.wPx + pad), size.height / (v.hPx + pad)) / density).coerceIn(MIN_ZOOM, MAX_ZOOM)
        zoom = z
        val s = z * density
        offset = Offset((size.width - v.wPx * s) / 2f, (size.height - v.hPx * s) / 2f)
    }

    // Ajusta ao abrir outro mapa (e na primeira vez que a área ganha tamanho), sem mexer ao redimensionar painéis.
    LaunchedEffect(v?.name, v?.layout?.id, size.width > 0 && size.height > 0) { fit() }

    // O botão + pede um objeto novo: entra no bloco do centro da tela, como o Porymap
    LaunchedEffect(vm.addRequest) {
        if (!vm.addRequest) return@LaunchedEffect
        vm.addRequest = false
        if (v != null && size.width > 0) {
            val c = zoom * density * 16f
            vm.addAt(floor((size.width / 2f - offset.x) / c).toInt(), floor((size.height / 2f - offset.y) / c).toInt())
        }
    }
    // Sprites dos objetos do mapa (e do que for escolhido no painel) carregam fora da thread da tela
    LaunchedEffect(vm.objects, vm.catalog) { vm.objects.forEach { vm.requestSprite(it.gfx, it.movement) } }

    // Prévia da colagem (bloco sob o dedo) e retângulo sendo selecionado
    var hover by remember(v) { mutableStateOf<IntOffset?>(null) }
    var selection by remember(v) { mutableStateOf<Pair<IntOffset, IntOffset>?>(null) }
    val haptic = LocalHapticFeedback.current
    val stamp = vm.stamp
    val ghost = remember(v, stamp) { if (v != null && stamp != null) vm.stampImage(v, stamp) else null }

    val icons = ImageBitmap.imageResource(R.drawable.collisions)
    // Ícones de eventos: a mesma folha do editor de PC (Object, Warp, Trigger, BG, Heal), 16x16 cada
    val entIcons = ImageBitmap.imageResource(R.drawable.entities_16x16)
    val edge = remember(v, vm.revision) { v?.let { vm.borderImage(it) } }

    fun stripAt(p: Offset): ConnStrip? {
        val cell = zoom * density * 16f
        val x = floor((p.x - offset.x) / cell).toInt()
        val y = floor((p.y - offset.y) / cell).toInt()
        return v?.strips?.firstOrNull { x >= it.spec.bx && x < it.spec.bx + it.spec.w && y >= it.spec.by && y < it.spec.by + it.spec.h }
    }

    Column(Modifier.fillMaxSize()) {
        // Área do mapa
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .onSizeChanged { size = it }
                .pointerInput(v) {
                    detectTapGestures(onDoubleTap = { p ->
                        // Eventos: toque duplo num Warp abre o mapa de destino (e seleciona o warp ligado)
                        val cs = zoom * density * 16f
                        val warp = vm.tool == MapTool.EVENTS &&
                            vm.followWarp(floor((p.x - offset.x) / cs).toInt(), floor((p.y - offset.y) / cs).toInt())
                        if (!warp && (vm.tool == MapTool.MOVE || vm.tool == MapTool.EVENTS)) stripAt(p)?.let { vm.open(it.mapName) }
                    })
                }
                .pointerInput(v) {
                    // Um dedo: ferramenta. Dois dedos: zoom/arraste, ou desfazer num toque rápido.
                    fun cell(p: Offset): IntOffset {
                        val c = zoom * density * 16f
                        return IntOffset(floor((p.x - offset.x) / c).toInt(), floor((p.y - offset.y) / c).toInt())
                    }
                    fun inside(c: IntOffset) = v != null && c.x in 0 until v.layout.width && c.y in 0 until v.layout.height
                    fun clamp(c: IntOffset) =
                        IntOffset(c.x.coerceIn(0, v!!.layout.width - 1), c.y.coerceIn(0, v.layout.height - 1))
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val events = vm.tool == MapTool.EVENTS
                        var tool = when {
                            events -> MapTool.MOVE
                            vm.collisionMode && vm.tool == MapTool.SELECT -> MapTool.PICKER
                            else -> vm.tool
                        }
                        var last = cell(down.position)
                        // Eventos: só arrasta o objeto que já está selecionado; o resto anda pelo mapa
                        val dragObj = if (events && inside(last) && vm.selectionAt(last.x, last.y)) 1 else -1
                        var dragging = false
                        var multi = false
                        var fingers = 1
                        var moved = false
                        var held = false
                        var end = down.uptimeMillis
                        val starts = HashMap<PointerId, Offset>()
                        starts[down.id] = down.position
                        val deadline = SystemClock.uptimeMillis() + LONG_PRESS_MS
                        // Seleção em andamento (canto inicial) e se o toque vai colar
                        var anchor: IntOffset? = null
                        var pasting = false
                        if (tool == MapTool.SELECT && inside(last)) {
                            if (vm.stamp != null) {
                                pasting = true
                                hover = last
                            } else {
                                anchor = last
                                selection = last to last
                            }
                        }
                        while (true) {
                            val event = if (!events && !held && !moved && !multi && !pasting && inside(cell(down.position))) {
                                withTimeoutOrNull(max(1L, deadline - SystemClock.uptimeMillis())) { awaitPointerEvent() }
                            } else {
                                awaitPointerEvent()
                            }
                            if (event == null) {
                                // Segurou 1 segundo: liga a seleção e começa nesse bloco
                                held = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (vm.collisionMode) {
                                    // Na colisão, segurar pega o valor do bloco (o botão direito do PC)
                                    cell(down.position).let { vm.pick(it.x, it.y) }
                                    continue
                                }
                                vm.tool = MapTool.SELECT
                                vm.stamp = null
                                tool = MapTool.SELECT
                                val first = cell(down.position)
                                anchor = first
                                selection = first to first
                                continue
                            }
                            val count = event.changes.count { it.pressed }
                            fingers = max(fingers, count)
                            if (count > 1) {
                                multi = true
                                pasting = false
                                anchor = null
                                hover = null
                                selection = null
                            }
                            for (ch in event.changes) {
                                end = ch.uptimeMillis
                                val start = starts.getOrPut(ch.id) { ch.position }
                                if ((ch.position - start).getDistance() > viewConfiguration.touchSlop) moved = true
                            }
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (moved && !multi) dragging = true
                            if (multi) {
                                if (v != null && moved) {
                                    val focus = event.calculateCentroid(useCurrent = false)
                                    if (focus != Offset.Unspecified) {
                                        val nz = (zoom * event.calculateZoom()).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                        offset = clampOffset((offset - focus) * (nz / zoom) + focus + event.calculatePan(), nz)
                                        zoom = nz
                                    }
                                }
                                event.changes.forEach { it.consume() }
                            } else if (change != null && tool == MapTool.SELECT) {
                                val now = cell(change.position)
                                if (pasting) hover = now
                                anchor?.let { selection = it to clamp(now) }
                                change.consume()
                            } else if (change != null && dragging && dragObj >= 0) {
                                val now = cell(change.position)
                                if (inside(now)) vm.moveSelected(now.x, now.y)
                                change.consume()
                            } else if (change != null && dragging && tool == MapTool.MOVE) {
                                offset = clampOffset(offset + event.calculatePan(), zoom)
                                change.consume()
                            } else if (change != null && dragging && tool == MapTool.PENCIL) {
                                val now = cell(change.position)
                                vm.paint(last.x, last.y, now.x, now.y)
                                last = now
                                change.consume()
                            }
                            if (event.changes.none { it.pressed }) break
                        }
                        // Dedo saiu da tela: só agora a seleção é copiada ou colada
                        if (!multi) {
                            if (pasting) hover?.let { if (inside(it)) vm.paste(it.x, it.y) } // soltar fora do mapa cancela
                            val sel = selection
                            if (anchor != null && sel != null) vm.selectArea(sel.first.x, sel.first.y, sel.second.x, sel.second.y)
                        }
                        hover = null
                        selection = null
                        vm.endStroke()
                        vm.endObjStroke()
                        if (fingers == 2 && !moved && end - down.uptimeMillis < 400) vm.undo()
                        if (events && !multi && !dragging && !held && inside(last)) vm.tapObject(last.x, last.y)
                        if (!multi && !dragging && !held) {
                            when (tool) {
                                MapTool.PENCIL -> vm.paint(last.x, last.y, last.x, last.y)
                                MapTool.FILL -> vm.fill(last.x, last.y)
                                MapTool.PICKER -> vm.pick(last.x, last.y)
                                MapTool.MOVE, MapTool.SELECT, MapTool.EVENTS, MapTool.HEADER, MapTool.CONNECTIONS, MapTool.WILDS -> {}
                            }
                            vm.endStroke()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (v != null) {
                val outline = MaterialTheme.colorScheme.outline
                Canvas(Modifier.fillMaxSize()) {
                    vm.revision // redesenha depois de cada edição
                    val s = zoom * density
                    if (vm.showBorder && edge != null) {
                        // Borda 2x2 repetida em volta; o mapa é desenhado por cima
                        val step = 32 * s
                        for (by in -4 until (v.layout.height + 9) / 2) for (bx in -4 until (v.layout.width + 9) / 2) {
                            if (bx >= 0 && by >= 0 && (bx + 1) * 2 <= v.layout.width && (by + 1) * 2 <= v.layout.height) continue
                            val l = (offset.x + bx * step).roundToInt()
                            val t = (offset.y + by * step).roundToInt()
                            if (l > this.size.width || t > this.size.height || l + step < 0 || t + step < 0) continue
                            val d = IntSize((offset.x + (bx + 1) * step).roundToInt() - l, (offset.y + (by + 1) * step).roundToInt() - t)
                            drawImage(edge, dstOffset = IntOffset(l, t), dstSize = d, filterQuality = FilterQuality.None)
                            drawRect(Color(0x55000000), Offset(l.toFloat(), t.toFloat()), Size(d.width.toFloat(), d.height.toFloat()))
                        }
                    }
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
                    if (vm.collisionMode && vm.tool != MapTool.EVENTS) {
                        vm.revision // redesenha depois de cada edição
                        val cs = 16 * s
                        val alpha = vm.opacity
                        val x0 = max(0, floor(-offset.x / cs).toInt())
                        val y0 = max(0, floor(-offset.y / cs).toInt())
                        val x1 = min(v.layout.width - 1, floor((this.size.width - offset.x) / cs).toInt())
                        val y1 = min(v.layout.height - 1, floor((this.size.height - offset.y) / cs).toInt())
                        for (y in y0..y1) for (x in x0..x1) {
                            val b = v.blocks[y * v.layout.width + x]
                            val l = (offset.x + x * cs).roundToInt()
                            val t = (offset.y + y * cs).roundToInt()
                            drawImage(
                                image = icons,
                                srcOffset = IntOffset(min((b shr 10) and 3, 1) * 16, ((b shr 12) and 15) * 16),
                                srcSize = IntSize(16, 16),
                                dstOffset = IntOffset(l, t),
                                dstSize = IntSize((offset.x + (x + 1) * cs).roundToInt() - l, (offset.y + (y + 1) * cs).roundToInt() - t),
                                alpha = alpha,
                                filterQuality = FilterQuality.None,
                            )
                        }
                    }
                    if (vm.showGrid && (vm.tool == MapTool.EVENTS || vm.tool == MapTool.MOVE || vm.tool == MapTool.PENCIL ||
                            vm.tool == MapTool.FILL || vm.tool == MapTool.PICKER || vm.tool == MapTool.SELECT)) {
                        // Grade de blocos: só as linhas visíveis; com zoom muito baixo some, senão vira uma mancha
                        val gs = 16 * s
                        if (gs >= 6f) {
                            val gx0 = max(0, floor(-offset.x / gs).toInt())
                            val gy0 = max(0, floor(-offset.y / gs).toInt())
                            val gx1 = min(v.layout.width, ceil((this.size.width - offset.x) / gs).toInt())
                            val gy1 = min(v.layout.height, ceil((this.size.height - offset.y) / gs).toInt())
                            val top = max(0f, offset.y)
                            val bottom = min(this.size.height.toFloat(), offset.y + v.hPx * s)
                            val left = max(0f, offset.x)
                            val right = min(this.size.width.toFloat(), offset.x + v.wPx * s)
                            val dark = Color(0x66000000)
                            val light = Color(0x88FFFFFF)
                            for (gx in gx0..gx1) {
                                val x = (offset.x + gx * gs).roundToInt().toFloat()
                                if (x < 0f || x > this.size.width) continue
                                drawLine(dark, Offset(x + 1f, top), Offset(x + 1f, bottom), strokeWidth = 1f)
                                drawLine(light, Offset(x, top), Offset(x, bottom), strokeWidth = 1f)
                            }
                            for (gy in gy0..gy1) {
                                val y = (offset.y + gy * gs).roundToInt().toFloat()
                                if (y < 0f || y > this.size.height) continue
                                drawLine(dark, Offset(left, y + 1f), Offset(right, y + 1f), strokeWidth = 1f)
                                drawLine(light, Offset(left, y), Offset(right, y), strokeWidth = 1f)
                            }
                        }
                    }
                    for (st in v.strips) {
                        val l = (offset.x + st.spec.bx * 16 * s).roundToInt()
                        val t = (offset.y + st.spec.by * 16 * s).roundToInt()
                        val w = (st.spec.w * 16 * s).roundToInt()
                        val h = (st.spec.h * 16 * s).roundToInt()
                        drawImage(
                            image = st.image,
                            dstOffset = IntOffset(l, t),
                            dstSize = IntSize(max(1, w), max(1, h)),
                            filterQuality = FilterQuality.None,
                        )
                        val tl = Offset(l.toFloat(), t.toFloat())
                        val area = Size(w.toFloat(), h.toFloat())
                        drawRect(Color(0x55000000), tl, area)
                        drawRect(Color(0xFFFFC107), tl, area, style = Stroke(width = 2f))
                    }
                    val bs = 16 * s
                    fun box(x: Int, y: Int, w: Int, h: Int, color: Color) {
                        val tl = Offset(offset.x + x * bs, offset.y + y * bs)
                        drawRect(Color.Black, tl, Size(w * bs, h * bs), style = Stroke(width = 6f))
                        drawRect(color, tl, Size(w * bs, h * bs), style = Stroke(width = 3f))
                    }
                    selection?.let { (a, b) ->
                        box(min(a.x, b.x), min(a.y, b.y), abs(a.x - b.x) + 1, abs(a.y - b.y) + 1, Color.White)
                    }
                    if (vm.tool == MapTool.EVENTS) {
                        vm.revision
                        vm.spriteRev
                        vm.objects.forEach { o ->
                            val img = vm.spriteOf(o.gfx, o.movement)
                            if (img != null) {
                                val l = (offset.x + (o.x * 16 - max(0, (img.width - 16) / 2)) * s).roundToInt()
                                val t = (offset.y + (o.y * 16 - max(0, img.height - 16)) * s).roundToInt()
                                drawImage(
                                    image = img,
                                    dstOffset = IntOffset(l, t),
                                    dstSize = IntSize(max(1, (img.width * s).roundToInt()), max(1, (img.height * s).roundToInt())),
                                    filterQuality = FilterQuality.None,
                                )
                            } else {
                                // sem sprite (clone, Pokémon sem overworld.png...): ícone de Object do PC
                                drawImage(
                                    image = entIcons,
                                    srcOffset = IntOffset(0, 0),
                                    srcSize = IntSize(16, 16),
                                    dstOffset = IntOffset((offset.x + o.x * bs).roundToInt(), (offset.y + o.y * bs).roundToInt()),
                                    dstSize = IntSize(max(1, bs.roundToInt()), max(1, bs.roundToInt())),
                                    filterQuality = FilterQuality.None,
                                )
                            }
                        }
                        // Outros eventos: mesmo ícone do editor de PC (coluna da folha = grupo do evento)
                        vm.events.forEach { ev ->
                            val col = when (ev.type) {
                                EvType.WARP -> 1
                                EvType.TRIGGER, EvType.WEATHER -> 2
                                EvType.SIGN, EvType.HIDDEN, EvType.SECRET -> 3
                                EvType.HEAL -> 4
                                EvType.OTHER -> -1
                            }
                            val tl = Offset(offset.x + ev.x * bs, offset.y + ev.y * bs)
                            if (col >= 0) {
                                drawImage(
                                    image = entIcons,
                                    srcOffset = IntOffset(col * 16, 0),
                                    srcSize = IntSize(16, 16),
                                    dstOffset = IntOffset(tl.x.roundToInt(), tl.y.roundToInt()),
                                    dstSize = IntSize(max(1, bs.roundToInt()), max(1, bs.roundToInt())),
                                    filterQuality = FilterQuality.None,
                                )
                            } else {
                                val c = evColor(ev.type)
                                drawRect(c.copy(alpha = 0.55f), tl, Size(bs, bs))
                                drawRect(c, tl, Size(bs, bs), style = Stroke(width = 2f))
                            }
                        }
                        vm.objects.getOrNull(vm.selectedObj)?.let { box(it.x, it.y, 1, 1, Color.White) }
                        vm.events.getOrNull(vm.selectedEv)?.let { box(it.x, it.y, 1, 1, Color.White) }
                    }
                    val h = hover
                    if (h != null && ghost != null && stamp != null) {
                        drawImage(
                            image = ghost,
                            dstOffset = IntOffset((offset.x + h.x * bs).roundToInt(), (offset.y + h.y * bs).roundToInt()),
                            dstSize = IntSize((stamp.w * bs).roundToInt(), (stamp.h * bs).roundToInt()),
                            alpha = 0.85f,
                            filterQuality = FilterQuality.None,
                        )
                        box(h.x, h.y, stamp.w, stamp.h, Color.Cyan)
                    }
                }
            }
            if (v != null && vm.collisionMode && vm.tool != MapTool.EVENTS) {
                // Lembra que está editando colisão, mesmo com o painel escondido; toque para voltar aos tiles
                Text(
                    "Colisão ${vm.collision} · Elev. ${vm.elevation}  ✕",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable { vm.tab = PanelTab.TILES }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            if (v != null && !vm.collisionMode && vm.tool == MapTool.SELECT && stamp != null) {
                // Toque no ✕ para descartar e selecionar outra área
                Text(
                    "${stamp.w}×${stamp.h}  ✕",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable { vm.stamp = null }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            val request = vm.awaitingArea
            if (v != null && request != null) {
                // Criando/refazendo um prefab: marque a área com a Seleção; toque para cancelar
                Text(
                    (if (request.id == null) "Novo prefab" else "Nova área de") + " “${request.name}”: arraste a Seleção sobre o mapa  ✕",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(start = 6.dp, end = 6.dp, top = 28.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable { vm.cancelAreaRequest() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            if (v != null) {
                // Selo pequeno: mostra o zoom; toque para ajustar à tela
                Text(
                    "${(zoom * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable { fit() }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            if (v != null && LocalConfiguration.current.screenWidthDp < 600) {
                Text(
                    v.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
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

// ───────────────────────── Painel direito: metatiles ─────────────────────────

@Composable
private fun RightPanel(vm: MapsViewModel, onClosePanel: () -> Unit) {
    if (vm.tool == MapTool.EVENTS) EventsPanel(vm) else TilesRightPanel(vm, onClosePanel)
}

@Composable
private fun TilesRightPanel(vm: MapsViewModel, onClosePanel: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(36.dp).horizontalScroll(rememberScrollState())) {
            PanelTab.entries.forEach { t ->
                Box(
                    Modifier.fillMaxHeight()
                        .background(if (vm.tab == t) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                        .clickable { vm.tab = t }
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(t.title, style = MaterialTheme.typography.labelLarge) }
            }
        }
        Box(Modifier.weight(1f)) {
            when (vm.tab) {
                PanelTab.TILES -> MetatilePanel(vm)
                PanelTab.COLLISION -> CollisionPanel(vm)
                PanelTab.PREFABS -> PrefabsPanel(vm, onPicked = onClosePanel)
                PanelTab.DATA -> DataPanel(vm)
            }
        }
    }
}

/** Seletor como o do PC: coluna = colisão (livre / bloqueado), linha = elevação (0 a 15). */
@Composable
private fun CollisionPanel(vm: MapsViewModel) {
    val icons = ImageBitmap.imageResource(R.drawable.collisions)
    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        Text("Colisão ${vm.collision} · Elevação ${vm.elevation}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
        Text("Opacidade ${(vm.opacity * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
        Slider(value = vm.opacity, onValueChange = { vm.opacity = it }, modifier = Modifier.height(32.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row {
                // Números das elevações
                Column(Modifier.width(24.dp)) {
                    for (e in 0..15) Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                        Text(e.toString(), style = MaterialTheme.typography.labelMedium)
                    }
                }
                Canvas(
                    Modifier
                        .size(width = 88.dp, height = 704.dp)
                        .pointerInput(Unit) {
                            detectTapGestures { p ->
                                vm.collision = if (p.x < size.width / 2) 0 else 1
                                vm.elevation = (p.y / (size.height / 16f)).toInt().coerceIn(0, 15)
                            }
                        },
                ) {
                    drawImage(icons, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
                    val cell = Offset(min(vm.collision, 1) * size.width / 2, vm.elevation * size.height / 16)
                    val area = Size(size.width / 2, size.height / 16)
                    drawRect(Color.Black, cell, area, style = Stroke(width = 8f))
                    drawRect(Color.White, cell, area, style = Stroke(width = 4f))
                }
            }
        }
    }
}

@Composable
private fun DataPanel(vm: MapsViewModel) {
    val l = vm.view?.layout
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)) {
        if (l == null) {
            Text("Abra um mapa.", style = MaterialTheme.typography.bodySmall)
        } else {
            val (primary, secondary) = vm.tilesetNames
            MapPicker("Layout", l.id, vm.layoutIds) { vm.setLayout(it) }
            MapPicker("Tileset primário", l.primary, primary) { vm.setTilesets(it, l.secondary) }
            MapPicker("Tileset secundário", l.secondary, secondary) { vm.setTilesets(l.primary, it) }
            Text("${l.width}×${l.height} blocos", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Campo que abre uma lista com busca. */
@Composable
private fun MapPicker(label: String, value: String, options: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(value = false) }
    var query by remember { mutableStateOf("") }
    fun short(s: String) = s.removePrefix("gTileset_").removePrefix("LAYOUT_")
    Text(label, style = MaterialTheme.typography.labelMedium)
    Text(
        short(value) + "  ▾",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 10.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
            .clickable {
                query = ""
                open = true
            }
            .padding(10.dp),
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Fechar") } },
            title = { Text(label) },
            text = {
                Column {
                    CompactField(query, { query = it }, "Buscar…", Modifier.fillMaxWidth())
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(options.filter { it.contains(query.trim().replace(' ', '_'), ignoreCase = true) }) { o ->
                            Text(
                                short(o),
                                color = if (o == value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    open = false
                                    onPick(o)
                                }.padding(vertical = 10.dp),
                            )
                        }
                    }
                }
            },
        )
    }
}

/** Os 4 blocos da borda (toque põe o metatile escolhido) e o botão que mostra a borda no mapa. */
@Composable
private fun BorderField(vm: MapsViewModel) {
    val v = vm.view ?: return
    val img = remember(v, vm.revision) { vm.borderImage(v) }
    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(
            Modifier
                .size(72.dp)
                .pointerInput(v) {
                    detectTapGestures { p -> vm.setBorder((if (p.y > size.height / 2) 2 else 0) + (if (p.x > size.width / 2) 1 else 0)) }
                },
        ) {
            drawImage(img, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
            drawLine(Color.White, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height))
            drawLine(Color.White, Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
        }
        Text(
            if (vm.showBorder) "Ocultar\nbordas" else "Ver\nbordas",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .padding(start = 10.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .clickable { vm.showBorder = !vm.showBorder }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun MetatilePanel(vm: MapsViewModel) {
    val sheet = vm.view?.sheet
    val haptic = LocalHapticFeedback.current
    Column(Modifier.fillMaxSize()) {
        if (sheet == null) {
            Text("Abra um mapa para ver os metatiles.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
        } else {
            BorderField(vm)
            val sel = vm.selectedMetatile
            Text(
                "ID %d  (0x%03X)".format(sel, sel),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val maxW = this.maxWidth
                val dens = LocalDensity.current
                val availPx = with(dens) { maxW.toPx() }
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
                                val rows = (sheet.total + sheet.cols - 1) / sheet.cols
                                fun at(p: Offset) = IntOffset(
                                    floor(p.x / (16f * cell)).toInt().coerceIn(0, sheet.cols - 1),
                                    floor(p.y / (16f * cell)).toInt().coerceIn(0, rows - 1),
                                )
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val start = at(down.position)
                                    var tap = false
                                    // null = passou 1 s parado; qualquer retorno = soltou ou começou a rolar
                                    val early = withTimeoutOrNull(LONG_PRESS_MS) {
                                        while (true) {
                                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                            if (c.isConsumed || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                                            if (!c.pressed) {
                                                tap = true
                                                break
                                            }
                                        }
                                    }
                                    if (early != null) {
                                        if (tap && start.y * sheet.cols + start.x < sheet.total) {
                                            vm.selectedMetatile = start.y * sheet.cols + start.x
                                            if (vm.tool == MapTool.SELECT) vm.copyFromSheet(start.x, start.y, start.x, start.y)
                                        }
                                        return@awaitEachGesture
                                    }
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    vm.tool = MapTool.SELECT
                                    var stop = start
                                    vm.copyFromSheet(start.x, start.y, stop.x, stop.y)
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val c = event.changes.firstOrNull { it.id == down.id } ?: break
                                        val now = at(c.position)
                                        c.consume()
                                        if (now != stop) {
                                            stop = now
                                            vm.copyFromSheet(start.x, start.y, stop.x, stop.y)
                                        }
                                        if (!c.pressed) break
                                    }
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
                        val st = vm.stamp
                        if (vm.tool == MapTool.SELECT && st != null && !st.fromMap) {
                            val at = Offset(st.col * cs, st.row * cs)
                            val area = Size(st.w * cs, st.h * cs)
                            drawRect(Color.Black, at, area, style = Stroke(width = 6f))
                            drawRect(Color.Cyan, at, area, style = Stroke(width = 3f))
                        }
                    }
                }
            }
        }
    }
}

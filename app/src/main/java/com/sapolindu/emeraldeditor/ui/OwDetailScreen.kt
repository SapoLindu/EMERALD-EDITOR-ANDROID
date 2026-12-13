package com.sapolindu.emeraldeditor.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.ow.*
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val FRAME_NAMES = listOf(
    "Frente parado", "Costas parado", "Esquerda parado",
    "Frente andando 1", "Frente andando 2",
    "Costas andando 1", "Costas andando 2",
    "Esquerda andando 1", "Esquerda andando 2",
)
private val ZOOMS = listOf(0, 1, 2, 3, 4, 6, 8, 10, 12)
private val BACKGROUNDS = listOf("Xadrez", "Mosaico (paleta)", "Preto", "Branco", "Cor sólida")

private fun rgb(c: Int) = Color(0xFF000000.toInt() or c)

/** Tela de um OW: visualizador + informações, Resize e Remove (mesmas ações do PC). */
@Composable
internal fun OwDetailScreen(vm: OwViewModel, e: OwEntry, onClose: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    DisposableEffect(Unit) { onDispose { vm.cancelPending() } }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClose) { Text("← Voltar") }
            Spacer(Modifier.weight(1f))
            TextButton({ vm.prepareRemove(e) }, enabled = !vm.busy) {
                Text("✕ Remover", color = if (vm.busy) Color.Unspecified else MaterialTheme.colorScheme.error)
            }
            TextButton({ vm.reload() }, enabled = !vm.busy) { Text("Recarregar") }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (vm.progress.isNotEmpty()) Text(vm.progress, style = MaterialTheme.typography.bodySmall)
        if (vm.message.isNotEmpty()) Text(
            (if (vm.messageIsError) "✕ " else "") + vm.message,
            Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState()),
            color = if (vm.messageIsError) OW_BAD else OW_OK,
        )
        Text("OBJ_EVENT_GFX_${e.id}", fontWeight = FontWeight.SemiBold)
        TabRow(selectedTabIndex = tab) {
            listOf("Visualizar", "Resize").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
        }
        Box(Modifier.weight(1f)) {
            if (tab == 0) Viewer(vm, e) else Resize(vm, e)
        }
    }

    vm.pending?.let { p ->
        AlertDialog(
            onDismissRequest = { vm.cancelPending() },
            title = { Text(p.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    p.change.steps.forEach { Text("• $it") }
                    if (p.change.warns.isNotEmpty()) Bold("Atenção:")
                    p.change.warns.forEach { Text("• $it", color = OW_WARN) }
                    Bold("Arquivos (${p.change.files.size}):")
                    p.change.files.forEach { Text(it.rel, style = MaterialTheme.typography.bodySmall) }
                    Text("Os originais vão para .ow_backup/ antes de qualquer mudança.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton({
                    val removing = p.suffix == "_remove"
                    vm.applyPending { if (removing) onClose() }
                }) { Text(p.button) }
            },
            dismissButton = { TextButton({ vm.cancelPending() }) { Text("Cancelar") } },
        )
    }
}

/** Corta o sprite em frames e aplica a paleta. */
private fun buildFrames(v: OwVisual, fw: Int, fh: Int, transparent: Boolean): List<ImageBitmap> {
    val img = v.img
    val raw = v.rgb
    val w = img?.w ?: raw?.w ?: return emptyList()
    val h = img?.h ?: raw?.h ?: return emptyList()
    val px = if (img != null) IntArray(w * h) { i ->
        val n = img.idx[i]
        val c = v.pal.getOrNull(n) ?: img.pal.getOrElse(n) { 0 }
        if (transparent && n == 0) 0 else 0xFF000000.toInt() or c
    } else raw!!.px
    val whole = OwImg(w, h, px)
    val parts = if (fw > 0 && fh > 0 && fw <= w && fh <= h)
        (0 until h / fh).flatMap { r -> (0 until w / fw).map { c -> whole.copy(c * fw, r * fh, fw, fh) } }
    else listOf(whole)
    return parts.map { Bitmap.createBitmap(it.px, it.w, it.h, Bitmap.Config.ARGB_8888).asImageBitmap() }
}

private fun DrawScope.checker(tile: Float) {
    var y = 0
    while (y * tile < size.height) {
        var x = 0
        while (x * tile < size.width) {
            drawRect(
                if ((x + y) % 2 == 1) Color(0xFFCCCCCC) else Color(0xFF999999),
                Offset(x * tile, y * tile),
                Size(minOf(tile, size.width - x * tile), minOf(tile, size.height - y * tile)),
            )
            x++
        }
        y++
    }
}

private fun DrawScope.sprite(b: ImageBitmap) =
    drawImage(b, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Viewer(vm: OwViewModel, e: OwEntry) {
    val visual by produceState<OwVisual?>(null, e, vm.revision) { value = vm.visual(e) }
    var frame by rememberSaveable { mutableStateOf(0) }
    var zoom by rememberSaveable { mutableStateOf(0) }
    var background by rememberSaveable { mutableStateOf(0) }
    var solid by rememberSaveable { mutableStateOf(0x444444) }
    var transparent by rememberSaveable { mutableStateOf(true) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var mirror by rememberSaveable { mutableStateOf(false) }
    var animate by rememberSaveable { mutableStateOf(false) }
    val frames = remember(visual, transparent, e.width, e.height) {
        visual?.let { buildFrames(it, e.width, e.height, transparent) }.orEmpty()
    }
    val index = if (frame in frames.indices) frame else 0
    fun step(d: Int) { if (frames.isNotEmpty()) frame = (index + d + frames.size) % frames.size }
    LaunchedEffect(animate, frames.size) {
        while (animate && frames.isNotEmpty()) { delay(300); frame = (frame + 1) % frames.size }
    }

    Panes { narrow, fill ->
        // ---- canvas e frames
        Column(if (narrow) fill else fill.verticalScroll(rememberScrollState()).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val cur = frames.getOrNull(index)
            if (cur == null) {
                Text(if (visual == null) "Carregando..." else "sem PNG fonte", Modifier.padding(32.dp))
            } else BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val auto = minOf(maxWidth.value / cur.width, 280f / cur.height).toInt().coerceIn(1, 12)
                val z = if (zoom == 0) auto else minOf(zoom, (maxWidth.value / cur.width).toInt().coerceAtLeast(1))
                Canvas(Modifier.size((cur.width * z).dp, (cur.height * z).dp)) {
                    val cell = size.width / cur.width
                    val pal = visual?.pal ?: IntArray(0)
                    when (background) {
                        0 -> checker(16.dp.toPx())
                        1 -> {
                            val tile = 24.dp.toPx()
                            var y = 0
                            while (y * tile < size.height) {
                                var x = 0
                                while (x * tile < size.width) {
                                    val c = if (pal.isEmpty()) 0x555555 else pal[((y % 4) * 4 + x % 4) % pal.size]
                                    drawRect(rgb(c), Offset(x * tile, y * tile), Size(minOf(tile, size.width - x * tile), minOf(tile, size.height - y * tile)))
                                    x++
                                }
                                y++
                            }
                        }
                        2 -> drawRect(Color.Black)
                        3 -> drawRect(Color.White)
                        else -> drawRect(rgb(solid))
                    }
                    scale(if (mirror) -1f else 1f, 1f) { sprite(cur) }
                    if (grid) {
                        val line = Color.White.copy(alpha = 0.45f)
                        for (x in 0..cur.width step 8) drawLine(line, Offset(x * cell, 0f), Offset(x * cell, size.height))
                        for (y in 0..cur.height step 8) drawLine(line, Offset(0f, y * cell), Offset(size.width, y * cell))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton({ step(-1) }) { Text("◄") }
                Text(
                    if (frames.isEmpty()) "frame -/-" else "frame $index/${frames.size - 1}" +
                        if (frames.size == 9) " - ${FRAME_NAMES[index]}" else "",
                    Modifier.padding(horizontal = 12.dp),
                )
                OutlinedButton({ step(1) }) { Text("►") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                frames.forEachIndexed { i, b ->
                    val scale = 48f / maxOf(b.width, b.height)
                    Canvas(
                        Modifier.size((b.width * scale).dp, (b.height * scale).dp)
                            .border(if (i == index) 3.dp else 0.dp, if (i == index) MaterialTheme.colorScheme.primary else Color.Transparent)
                            .clickable { frame = i },
                    ) { checker(8.dp.toPx()); sprite(b) }
                }
            }
        }

        // ---- opções e informações
        Column(if (narrow) fill else fill.verticalScroll(rememberScrollState()).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Bold("Zoom")
            Chips(ZOOMS.map { it to if (it == 0) "Auto" else "${it}x" }, zoom) { zoom = it }
            Bold("Fundo")
            Chips(BACKGROUNDS.mapIndexed { i, s -> i to s }, background) { background = it }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(transparent, { transparent = !transparent }, { Text("Índice 0 transparente") })
                FilterChip(grid, { grid = !grid }, { Text("Grade 8x8") })
                FilterChip(mirror, { mirror = !mirror }, { Text("Espelhar") })
                FilterChip(animate, { animate = !animate }, { Text("Animar") })
            }
            val pal = visual?.pal ?: IntArray(0)
            if (pal.isNotEmpty()) {
                Bold("Paleta (toque numa cor para usar de fundo)")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), maxItemsInEachRow = 8) {
                    pal.forEachIndexed { i, c ->
                        val light = ((c shr 16) and 255) + ((c shr 8) and 255) + (c and 255) > 382
                        Box(
                            Modifier.size(36.dp).background(rgb(c))
                                .border(if (i == 0) 2.dp else 1.dp, if (i == 0) Color.Red else Color.Gray)
                                .clickable { solid = c; background = 4 },
                            contentAlignment = Alignment.Center,
                        ) { Text("$i", color = if (light) Color.Black else Color.White, style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
            visual?.let { Text(it.note, style = MaterialTheme.typography.bodySmall) }
            Bold("Informações")
            SelectionContainer {
                Text(
                    "struct: ${e.structName}\ntamanho: ${e.width}x${e.height}\nanims: ${e.anims}\n" +
                        "paletteTag: ${e.paletteTag}\nimages: ${e.images}\narquivo: ${e.file}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Resize(vm: OwViewModel, e: OwEntry) {
    val original = OW_TYPES.indexOfFirst { it.w == e.width && it.h == e.height }
    var typeIdx by rememberSaveable(e) { mutableStateOf(maxOf(original, 0)) }
    var table by rememberSaveable(e) { mutableStateOf("") } // "" = manter
    var layout by rememberSaveable { mutableStateOf("auto") }
    var order by rememberSaveable { mutableStateOf("SNEW") }
    var img by remember(e) { mutableStateOf<OwImg?>(null) }
    var imgName by remember(e) { mutableStateOf("") }
    var imgError by remember(e) { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun autoType(i: OwImg?, lay: String) {
        if (i == null || lay == "none") return
        val ti = detectGridType(i.w, i.h)
        if (ti >= 0) typeIdx = ti
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val loaded = vm.loadImage(uri)
            img = loaded
            imgName = if (loaded == null) "" else uri.lastPathSegment?.substringAfterLast('/') ?: "imagem"
            imgError = if (loaded == null) "⚠ não consegui ler essa imagem." else ""
            autoType(loaded, layout)
        }
    }

    val type = OW_TYPES[typeIdx]
    val norm = remember(img, typeIdx, layout, order) { img?.let { normalizeFrames(makeTransparent(it), type.w, type.h, layout, order) } }
    val bitmaps = remember(norm) {
        norm?.frames.orEmpty().map { Bitmap.createBitmap(it.px, it.w, it.h, Bitmap.Config.ARGB_8888).asImageBitmap() }
    }
    val sizeChanged = typeIdx != original

    fun fail(m: String) { vm.message = m; vm.messageIsError = true }
    fun submit() {
        val src = img
        var frames: List<OwImg>? = null
        if (src != null) {
            val n = normalizeFrames(src, type.w, type.h, layout, order)
            if (n.error != null) return fail(n.error)
            frames = n.frames
        }
        if (!sizeChanged && table.isEmpty() && frames == null) return fail("nada a alterar.")
        if (sizeChanged && frames == null) return fail("para mudar o tipo escolha também uma imagem nova em ${type.label}.")
        if (sizeChanged && !vm.oamOk[typeIdx]) return fail("o tipo ${type.label} não tem OAM definido no fork.")
        vm.prepareResize(OwResizeJob(e.structName, typeIdx, table.ifEmpty { null }, frames))
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Spacer(Modifier.height(4.dp))
        Bold("Novo tipo (atual: ${e.width}x${e.height})")
        Chips(
            OW_TYPES.indices.map { i -> i to "Tipo ${i + 1} (${OW_TYPES[i].label})" + if (vm.oamOk[i]) "" else " ⚠" },
            typeIdx,
        ) { typeIdx = it }

        Bold("Mover para outra OW table (opcional)")
        Chips(
            listOf("" to "Manter em ${tableLabel(e.anims)}") + vm.tables.filter { it != e.anims }.map { it to tableLabel(it) },
            table,
        ) { table = it }

        Bold("Nova imagem (" + (if (sizeChanged) "obrigatória ao mudar o tipo" else "opcional") + ")")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ pick.launch(arrayOf("image/*")) }) { Text("Escolher arquivo") }
            Text(imgName.ifEmpty { "Nenhum arquivo escolhido" }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            if (img != null) TextButton({ img = null; imgName = "" }) { Text("Tirar") }
        }
        img?.let { Text(imageInfo(it.w, it.h, typeIdx), style = MaterialTheme.typography.bodySmall) }
        if (imgError.isNotEmpty()) Text(imgError, color = OW_WARN)

        Bold("Layout da imagem")
        Chips(OW_LAYOUTS, layout) { layout = it; autoType(img, it) }
        Bold("Ordem das linhas da grade (cima p/ baixo)")
        Chips(OW_ORDERS, order) { order = it }
        Text(
            "Colunas = parado, andando 1, andando 2. O jogo só usa a linha Esquerda; a Direita é gerada espelhando.",
            style = MaterialTheme.typography.bodySmall,
        )

        if (norm?.error != null) Text(norm.error, color = OW_BAD)
        else if (norm != null) {
            Text(norm.summary, style = MaterialTheme.typography.bodySmall)
            if (norm.frames.size != 9)
                Text("[info] NPCs que andam usam 9 frames; esta imagem gera ${norm.frames.size}.", color = OW_WARN)
            val z = if (type.w <= 32) 3 else 1
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                bitmaps.forEachIndexed { i, b ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(b, null, Modifier.size((type.w * z).dp, (type.h * z).dp).background(Color(0xFF999999)), filterQuality = FilterQuality.None)
                        Text(if (bitmaps.size == 9) OW_LABELS9[i] else "$i", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Button({ submit() }, enabled = !vm.busy) { Text("Aplicar Resize") }
        Spacer(Modifier.height(16.dp))
    }
}

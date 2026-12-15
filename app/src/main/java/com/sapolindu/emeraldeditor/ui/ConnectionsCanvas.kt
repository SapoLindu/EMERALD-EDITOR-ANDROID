package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.map.ConnPreview
import com.sapolindu.emeraldeditor.map.MapConn
import com.sapolindu.emeraldeditor.map.MapsViewModel
import kotlinx.coroutines.delay
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val CMIN_ZOOM = 0.25f
private const val CMAX_ZOOM = 8f

/** Canto (em blocos) onde a faixa do vizinho fica, em relação ao canto de cima à esquerda do mapa aberto. */
private fun placeOf(direction: String, off: Int, pv: ConnPreview, mw: Int, mh: Int): IntOffset = when (direction) {
    "left" -> IntOffset(-pv.spec.w, off)
    "right" -> IntOffset(mw, off)
    "up" -> IntOffset(off, -pv.spec.h)
    else -> IntOffset(off, mh)
}

/**
 * Vista do modo Connections: o mapa aberto no meio e, em volta, a faixa de cada vizinho (até a distância de visão
 * do jogador). Toque numa faixa para escolhê-la; arraste-a (para os lados nas conexões up/down, para cima e para baixo
 * nas left/right) para mudar o Offset. Um dedo fora das faixas arrasta a vista; dois dedos dão zoom.
 */
@Composable
internal fun ConnectionsCanvas(vm: MapsViewModel, modifier: Modifier = Modifier) {
    val v = vm.view ?: return
    val density = LocalDensity.current.density
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var previews by remember { mutableStateOf<List<ConnPreview?>>(emptyList()) }
    // (índice da conexão, offset provisório) enquanto o dedo arrasta e até o ViewModel confirmar
    var drag by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val sig = vm.conns.map { it.direction to it.mapId }
    LaunchedEffect(v.name, sig) { previews = vm.connPreviews(vm.conns) }
    var released by remember { mutableStateOf(false) }
    LaunchedEffect(vm.conns) { drag = null; released = false }
    // se o ViewModel não mudar nada (jogada recusada), a faixa volta para onde estava
    LaunchedEffect(released) { if (released) { delay(1200); drag = null; released = false } }

    fun fit() {
        if (size.width == 0 || size.height == 0) return
        val bw = (v.layout.width + 2 * (MapConn.VX + 1)) * 16f
        val bh = (v.layout.height + 2 * (MapConn.VY + 1)) * 16f
        val z = (min(size.width / bw, size.height / bh) / density).coerceIn(CMIN_ZOOM, CMAX_ZOOM)
        zoom = z
        val s = z * density
        offset = Offset((size.width - v.wPx * s) / 2f, (size.height - v.hPx * s) / 2f)
    }
    LaunchedEffect(v.name, v.layout.id, size.width > 0 && size.height > 0) { fit() }

    /** Faixa válida da conexão i: a que foi desenhada para a direção e o mapa atuais dela. */
    fun previewOf(i: Int): ConnPreview? {
        val c = vm.conns.getOrNull(i) ?: return null
        val pv = previews.getOrNull(i) ?: return null
        return if (pv.direction == c.direction && pv.mapName == vm.mapNameOf(c.mapId)) pv else null
    }

    fun offOf(i: Int): Int = drag?.takeIf { it.first == i }?.second ?: vm.conns[i].offset

    fun hit(p: Offset): Int {
        val cell = zoom * density * 16f
        val x = (p.x - offset.x) / cell
        val y = (p.y - offset.y) / cell
        val order = vm.conns.indices.sortedBy { if (it == vm.connSel) 1 else 0 } // a escolhida por último = por cima
        for (i in order.reversed()) {
            val pv = previewOf(i) ?: continue
            val at = placeOf(vm.conns[i].direction, offOf(i), pv, v.layout.width, v.layout.height)
            if (x >= at.x && x < at.x + pv.spec.w && y >= at.y && y < at.y + pv.spec.h) return i
        }
        return -1
    }

    val outline = MaterialTheme.colorScheme.outline
    val tm = rememberTextMeasurer(cacheSize = 24)
    Box(modifier.clipToBounds().background(MaterialTheme.colorScheme.surfaceVariant)) {
        Canvas(
            Modifier
                .fillMaxSize()
                .onSizeChanged { size = it }
                .pointerInput(v) {
                    // toque duplo numa faixa abre o mapa vizinho (igual à ferramenta 1 e ao Events)
                    detectTapGestures(onDoubleTap = { p ->
                        previewOf(hit(p))?.let { vm.open(it.mapName) }
                    })
                }
                .pointerInput(v) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        released = false
                        val i = hit(down.position)
                        val c = vm.conns.getOrNull(i)
                        val pv = previewOf(i)
                        if (c != null && pv != null) {
                            vm.connSel = i
                            val horizontal = MapConn.isHorizontal(c.direction)
                            // limites: a faixa ainda precisa encostar no mapa
                            val lo = -((if (horizontal) pv.ch else pv.cw) - 1)
                            val hi = (if (horizontal) v.layout.height else v.layout.width) - 1
                            val start = c.offset
                            var acc = 0f
                            var cur = start
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id }
                                if (ch == null || !ch.pressed) break
                                val d = ch.position - ch.previousPosition
                                acc += if (horizontal) d.y else d.x
                                val n = (start + acc / (zoom * density * 16f)).roundToInt().coerceIn(lo, hi)
                                if (n != cur) {
                                    cur = n
                                    drag = i to n
                                }
                                if (ch.positionChanged()) ch.consume()
                            }
                            if (cur != start) { vm.moveConn(i, cur); released = true } else drag = null
                        } else {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.none { it.pressed }) break
                                val zc = ev.calculateZoom()
                                val pan = ev.calculatePan()
                                val before = ev.calculateCentroid(useCurrent = false)
                                val nz = (zoom * zc).coerceIn(CMIN_ZOOM, CMAX_ZOOM)
                                val ratio = nz / zoom
                                if (before.isSpecified) {
                                    offset = Offset(
                                        before.x + pan.x - (before.x - offset.x) * ratio,
                                        before.y + pan.y - (before.y - offset.y) * ratio,
                                    )
                                    zoom = nz
                                }
                                ev.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    }
                },
        ) {
            vm.revision // redesenha depois de cada edição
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
            drawRect(outline, offset, Size(v.wPx * s, v.hPx * s), style = Stroke(width = 2f))
            for (i in vm.conns.indices) {
                if (i == vm.connSel) continue
                drawStrip(i, previewOf(i), s, false, { k -> offOf(k) }, vm, v.layout.width, v.layout.height, offset, tm)
            }
            if (vm.connSel in vm.conns.indices) {
                drawStrip(vm.connSel, previewOf(vm.connSel), s, true, { k -> offOf(k) }, vm, v.layout.width, v.layout.height, offset, tm)
            }
        }
        val fixed = vm.conns.withIndex().filter { !MapConn.isCardinal(it.value.direction) }
        if (fixed.isNotEmpty()) {
            Column(
                Modifier.align(Alignment.BottomStart).padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((i, c) in fixed) {
                    val shape = RoundedCornerShape(6.dp)
                    val sel = i == vm.connSel
                    Text(
                        c.direction.replaceFirstChar { it.uppercase() } + ": " + (vm.mapNameOf(c.mapId) ?: c.mapId),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), shape)
                            .border(if (sel) 2.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else outline, shape)
                            .pointerInput(i, c) {
                                detectTapGestures(
                                    onTap = { vm.connSel = i },
                                    onDoubleTap = { vm.mapNameOf(c.mapId)?.let { n -> vm.open(n) } },
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        Text(
            "Arraste a faixa: Offset · 2 toques: abre o mapa",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

private fun DrawScope.drawStrip(
    i: Int, pv: ConnPreview?, s: Float, selected: Boolean, offOf: (Int) -> Int,
    vm: MapsViewModel, mw: Int, mh: Int, origin: Offset, tm: TextMeasurer,
) {
    pv ?: return
    val c = vm.conns.getOrNull(i) ?: return
    val at = placeOf(c.direction, offOf(i), pv, mw, mh)
    val l = (origin.x + at.x * 16 * s).roundToInt()
    val t = (origin.y + at.y * 16 * s).roundToInt()
    val w = max(1, (pv.spec.w * 16 * s).roundToInt())
    val h = max(1, (pv.spec.h * 16 * s).roundToInt())
    drawImage(pv.image, dstOffset = IntOffset(l, t), dstSize = IntSize(w, h), alpha = if (selected) 1f else 0.8f, filterQuality = FilterQuality.None)
    val tl = Offset(l.toFloat(), t.toFloat())
    val area = Size(w.toFloat(), h.toFloat())
    if (!selected) drawRect(Color(0x33000000), tl, area)
    drawRect(Color(0xFFFFC107), tl, area, style = Stroke(width = if (selected) 5f else 2f))
    if (w >= 40 && h >= 14) {
        val lay = tm.measure(
            pv.mapName,
            style = TextStyle(fontSize = 11.sp, color = Color.White),
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            maxLines = 1,
            constraints = Constraints(maxWidth = max(1, w - 12)),
        )
        clipRect(tl.x, tl.y, tl.x + w, tl.y + h) {
            drawRect(Color(0xB3000000), Offset(tl.x + 3f, tl.y + 3f), Size(lay.size.width + 8f, lay.size.height + 4f))
            drawText(lay, topLeft = Offset(tl.x + 7f, tl.y + 5f))
        }
    }
}

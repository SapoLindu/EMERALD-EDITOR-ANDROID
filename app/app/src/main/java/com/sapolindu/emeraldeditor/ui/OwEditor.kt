package com.sapolindu.emeraldeditor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** PNG indexado de 4 bits (16 cores), como o editor de PC grava. */
private fun encodePng4(w: Int, h: Int, px: IntArray, pal: IntArray): ByteArray {
    val out = ByteArrayOutputStream()
    val o = DataOutputStream(out)
    o.writeLong(-8552249625308161526L) // assinatura 89 50 4E 47 0D 0A 1A 0A
    fun chunk(type: String, data: ByteArray) {
        val td = type.toByteArray() + data
        o.writeInt(data.size); o.write(td)
        o.writeInt(CRC32().apply { update(td) }.value.toInt())
    }
    chunk("IHDR", java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(4).put(3).array())
    chunk("PLTE", ByteArray(48) { (pal.getOrElse(it / 3) { 0 } shr (16 - 8 * (it % 3))).toByte() })
    val z = ByteArrayOutputStream()
    DeflaterOutputStream(z).use { s ->
        for (y in 0 until h) {
            s.write(0)
            for (x in 0 until w step 2) s.write((px[y * w + x] shl 4) or (if (x + 1 < w) px[y * w + x + 1] else 0))
        }
    }
    chunk("IDAT", z.toByteArray())
    chunk("IEND", ByteArray(0))
    return out.toByteArray()
}

private enum class Tool(val label: String) { PEN("Lápis"), ERASE("Borracha"), FILL("Balde"), PICK("Conta-gotas") }

@Composable
internal fun OwEditor(bytes: ByteArray, normal: IntArray?, shinyPal: IntArray?, message: String, onSave: (ByteArray) -> Unit, onClose: () -> Unit) {
    val disk = remember(bytes) { decodePng(bytes) }
    val w = disk.w
    val fs = disk.h
    val n = maxOf(1, w / fs)
    var px by remember { mutableStateOf(disk.px.copyOf()) }
    var undo by remember { mutableStateOf(listOf<IntArray>()) }
    var redo by remember { mutableStateOf(listOf<IntArray>()) }
    var frame by remember { mutableIntStateOf(0) }
    var color by remember { mutableIntStateOf(1) }
    var tool by remember { mutableStateOf(Tool.PEN) }
    var shiny by remember { mutableStateOf(false) }
    var side by remember { mutableIntStateOf(0) }
    var walking by remember { mutableStateOf(true) }
    var step by remember { mutableIntStateOf(0) }
    var ask by remember { mutableStateOf(false) }
    val pal = (if (shiny) shinyPal else normal) ?: disk.pal
    val dirty = !px.contentEquals(disk.px)
    fun close() { if (dirty) ask = true else onClose() }
    BackHandler { close() }
    LaunchedEffect(Unit) { while (true) { delay(100); step = (step + 1) % 4 } }

    fun paint(x: Int, y: Int) {
        if (x !in 0 until fs || y !in 0 until fs) return
        val at = y * w + frame * fs + x
        if (tool == Tool.PICK) { color = px[at]; return }
        val new = if (tool == Tool.ERASE) 0 else color
        val old = px[at]
        if (old == new) return
        val c = px.copyOf()
        if (tool == Tool.FILL) {
            val stack = ArrayDeque(listOf(x to y))
            while (stack.isNotEmpty()) {
                val (a, b) = stack.removeLast()
                if (a !in 0 until fs || b !in 0 until fs || c[b * w + frame * fs + a] != old) continue
                c[b * w + frame * fs + a] = new
                stack.add(a + 1 to b); stack.add(a - 1 to b); stack.add(a to b + 1); stack.add(a to b - 1)
            }
        } else c[at] = new
        px = c
    }

    fun sprite(scope: androidx.compose.ui.graphics.drawscope.DrawScope, f: Int, flip: Boolean, back: Color) = with(scope) {
        val cell = size.width / fs
        drawRect(back)
        for (y in 0 until fs) for (x in 0 until fs) {
            val q = px[y * w + f * fs + if (flip) fs - 1 - x else x]
            if (q != 0) drawRect(Color(pal.getOrElse(q) { 0 }), Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }

    @Composable
    fun Board(modifier: Modifier) {
        Canvas(modifier.aspectRatio(1f).pointerInput(frame, tool, color) {
            awaitEachGesture {
                var p = awaitFirstDown()
                val before = px
                var last = p.position
                while (true) {
                    val cell = size.width / fs.toFloat()
                    // liga os pontos para o traço não falhar em movimentos rápidos
                    val steps = 1 + (p.position - last).getDistance().div(cell / 2).toInt()
                    for (i in 1..steps) {
                        val at = last + (p.position - last) * (i / steps.toFloat())
                        if (at.x >= 0 && at.y >= 0) paint((at.x / cell).toInt(), (at.y / cell).toInt())
                    }
                    last = p.position
                    p.consume()
                    if (!p.pressed) break
                    p = awaitPointerEvent().changes.firstOrNull { it.id == p.id } ?: break
                }
                if (px !== before) { undo = (undo + listOf(before)).takeLast(50); redo = emptyList() }
            }
        }) {
            sprite(this, frame, false, Color(0xFF9AA4A0))
            val cell = size.width / fs
            for (i in 0..fs) {
                drawLine(Color.Black.copy(alpha = 0.2f), Offset(i * cell, 0f), Offset(i * cell, size.height))
                drawLine(Color.Black.copy(alpha = 0.2f), Offset(0f, i * cell), Offset(size.width, i * cell))
            }
        }
    }

    @Composable
    fun Line(content: @Composable RowScope.() -> Unit) =
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)

    @Composable
    fun Tools(modifier: Modifier) {
        Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Line {
                TextButton({ close() }) { Text("← Voltar") }
                Button({ onSave(encodePng4(w, fs, px, normal ?: disk.pal)) }, enabled = dirty) { Text("Salvar") }
                TextButton({ redo = redo + listOf(px); px = undo.last(); undo = undo.dropLast(1) }, enabled = undo.isNotEmpty()) { Text("Desfazer") }
                TextButton({ undo = undo + listOf(px); px = redo.last(); redo = redo.dropLast(1) }, enabled = redo.isNotEmpty()) { Text("Refazer") }
            }
            if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.primary)
            Line { Tool.entries.forEach { t -> FilterChip(tool == t, { tool = t }, { Text(t.label) }) } }
            Line {
                for (i in 0 until 16) Box(
                    Modifier.size(36.dp).background(Color(pal.getOrElse(i) { 0 }))
                        .border(if (color == i) 4.dp else 1.dp, if (color == i) MaterialTheme.colorScheme.primary else Color.Gray)
                        .clickable { color = i },
                    contentAlignment = Alignment.Center,
                ) { if (i == 0) Text("∅") }
            }
            Text("Quadro", style = MaterialTheme.typography.labelLarge)
            Line { for (i in 0 until n) FilterChip(frame == i, { frame = i }, { Text("${i + 1}") }) }
            Text("Prévia", style = MaterialTheme.typography.labelLarge)
            if (n < 6) Text("A folha precisa ter ao menos 6 quadros ($n encontrados).") else {
                // mesma ordem do PC: frente 1-2, costas 3-4, esquerda 5-6, direita 7-8 (ou espelho)
                val flip = side == 3 && n < 8
                val base = if (flip) 4 else side * 2
                val f = base + if (walking && (step == 1 || step == 2)) 1 else 0
                Canvas(Modifier.size(128.dp)) { sprite(this, if (f < n) f else base, flip, Color(0xFF78B45A)) }
                Line { listOf("↓ Frente", "↑ Costas", "← Esq.", "→ Dir.").forEachIndexed { i, s -> FilterChip(side == i, { side = i }, { Text(s) }) } }
            }
            Line {
                FilterChip(walking, { walking = !walking }, { Text("Andando") })
                if (shinyPal != null) FilterChip(shiny, { shiny = !shiny }, { Text("Shiny") })
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Board(Modifier.fillMaxHeight())
            Tools(Modifier.weight(1f).fillMaxHeight())
        } else Column {
            Board(Modifier.fillMaxWidth())
            Tools(Modifier.weight(1f).fillMaxWidth())
        }
    }

    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Sair sem salvar?") },
        confirmButton = { TextButton({ ask = false; onClose() }) { Text("Sair") } },
        dismissButton = { TextButton({ ask = false }) { Text("Continuar") } },
    )
}

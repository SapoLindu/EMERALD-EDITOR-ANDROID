package com.sapolindu.emeraldeditor.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.R
import com.sapolindu.emeraldeditor.map.MapsViewModel
import com.sapolindu.emeraldeditor.map.TilesetEditorData

/** O GBA guarda 5 bits por canal: as cores editadas andam de 8 em 8 (0..248). */
private fun gba(color: Int) = (color and 0x00F8F8F8) or (0xFF shl 24)

private fun hex(color: Int) = "%06X".format(color and 0xFFFFFF)

/**
 * Editor de paleta dos tiles: escolhe a paleta e a cor, ajusta por barras R/G/B, hex ou pelo seletor do
 * conta-gotas, e importa/exporta .pal (JASC). Cada mudança aparece na hora no seletor de tiles.
 */
@Composable
fun PaletteEditorPane(
    vm: MapsViewModel,
    d: TilesetEditorData,
    rev: Int,
    bump: () -> Unit,
    pal: Int,
    onPal: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    var sel by rememberSaveable { mutableIntStateOf(0) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val p = pal.coerceIn(0, TilesetEditorData.PALETTES_TOTAL - 1)
    val colors = remember(d, p, rev) { d.paletteColors(p) }
    val color = colors[sel]

    // um arraste inteiro vira um passo só no desfazer
    val merging = remember(p, sel) { booleanArrayOf(false) }
    fun set(c: Int) {
        if (d.setPaletteColor(p, sel, gba(c), merging[0])) {
            merging[0] = true
            bump()
        }
    }
    val endGesture = { merging[0] = false }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importTilesetPalette(p, uri, bump)
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) vm.exportTilesetPalette(p, uri)
    }

    Column(modifier.verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Paleta", style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { if (p > 0) onPal(p - 1) }) { Text("−") }
            Text("$p", style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = { if (p < TilesetEditorData.PALETTES_TOTAL - 1) onPal(p + 1) }) { Text("+") }
            Text(
                if (d.isPrimaryPalette(p)) "Primário" else "Secundário",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClose) { Text("Voltar") }
        }
        Row {
            TextButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text("Importar .pal") }
            TextButton(onClick = {
                val name = (if (d.isPrimaryPalette(p)) d.primaryLabel else d.secondaryLabel).removePrefix("gTileset_")
                exporter.launch("%s_%02d.pal".format(name, p))
            }) { Text("Exportar .pal") }
        }

        // as 16 cores em duas linhas
        for (row in 0 until 2) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (col in 0 until 8) {
                val i = row * 8 + col
                Box(
                    Modifier.weight(1f).height(30.dp).background(Color(colors[i]))
                        .border(if (i == sel) 3.dp else 1.dp, if (i == sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                        .clickable { sel = i },
                )
            }
        }
        Text(
            "Cor $sel" + if (sel == 0) " (transparente no jogo)" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        listOf("R" to 16, "G" to 8, "B" to 0).forEach { (name, shift) ->
            val value = (color shr shift) and 255
            val base = color and (255 shl shift).inv()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.width(18.dp), style = MaterialTheme.typography.labelLarge)
                GradientBar(
                    listOf(Color(base), Color(base or (248 shl shift))),
                    value / 248f,
                    Modifier.weight(1f).height(22.dp),
                    p, sel, onEnd = endGesture,
                ) { f -> set(base or (((f * 31f + 0.5f).toInt() * 8) shl shift)) }
                Text("$value", Modifier.width(40.dp).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("#", style = MaterialTheme.typography.bodyLarge)
            // o texto volta a acompanhar a cor sempre que ela muda por fora
            var text by remember(p, sel, color) { mutableStateOf(hex(color)) }
            BasicTextField(
                text,
                { new ->
                    text = new.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                    if (text.length == 6) {
                        set(text.toInt(16))
                        endGesture()
                    }
                },
                singleLine = true,
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                modifier = Modifier.padding(start = 4.dp).width(96.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline).padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Box(Modifier.padding(start = 10.dp).size(32.dp).background(Color(color)).border(1.dp, MaterialTheme.colorScheme.outline))
            Box(
                Modifier.padding(start = 10.dp).size(36.dp)
                    .background(if (showPicker) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { showPicker = !showPicker },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_eyedropper), "Seletor de cor", Modifier.size(22.dp))
            }
        }

        if (showPicker) ColorPicker(p, sel, color, ::set, endGesture)
    }
}

/** Seletor de cor: quadrado de saturação/brilho e a faixa de matiz embaixo. */
@Composable
private fun ColorPicker(pal: Int, sel: Int, color: Int, onColor: (Int) -> Unit, onEnd: () -> Unit) {
    // guarda o HSV próprio: com o arredondamento do GBA, recalcular da cor faria o matiz "pular"
    val state = remember(pal, sel) { HsvState() }
    if (state.color != color) state.from(color)
    var hue by state.hue
    var sat by state.sat
    var value by state.value
    fun emit() {
        val c = gba(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)))
        state.color = c
        onColor(c)
    }
    val pick by rememberUpdatedState { x: Float, y: Float ->
        sat = x
        value = 1f - y
        emit()
    }
    val end by rememberUpdatedState(onEnd)
    val pure = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)))

    Canvas(
        Modifier.fillMaxWidth().height(130.dp).pointerInput(pal, sel) {
            awaitEachGesture {
                val down = awaitFirstDown()
                var c = down
                while (c.pressed) {
                    c.consume()
                    pick((c.position.x / size.width).coerceIn(0f, 1f), (c.position.y / size.height).coerceIn(0f, 1f))
                    c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                }
                c.consume()
                end()
            }
        },
    ) {
        drawRect(Brush.horizontalGradient(listOf(Color.White, pure)))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        val at = Offset(sat * size.width, (1f - value) * size.height)
        drawCircle(Color.Black, 7.dp.toPx(), at, style = Stroke(3.dp.toPx()))
        drawCircle(Color.White, 7.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
    }
    GradientBar(
        List(7) { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f))) },
        hue / 360f,
        Modifier.fillMaxWidth().height(22.dp),
        pal, sel, onEnd = onEnd,
    ) { f ->
        hue = f * 360f
        emit()
    }
}

private class HsvState {
    var color: Int? = null
    val hue = mutableFloatStateOf(0f)
    val sat = mutableFloatStateOf(0f)
    val value = mutableFloatStateOf(0f)

    fun from(c: Int) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(c, hsv)
        // cinza não tem matiz: mantém o que já estava
        if (hsv[1] > 0f) hue.floatValue = hsv[0]
        sat.floatValue = hsv[1]
        value.floatValue = hsv[2]
        color = c
    }
}

/** Barra fina em degradê; tocar ou arrastar chama [onChange] com 0..1. */
@Composable
private fun GradientBar(
    stops: List<Color>,
    position: Float,
    modifier: Modifier,
    vararg keys: Any,
    onEnd: () -> Unit,
    onChange: (Float) -> Unit,
) {
    val change by rememberUpdatedState(onChange)
    val end by rememberUpdatedState(onEnd)
    Canvas(
        modifier.pointerInput(*keys) {
            awaitEachGesture {
                val down = awaitFirstDown()
                var c = down
                while (c.pressed) {
                    c.consume()
                    change((c.position.x / size.width).coerceIn(0f, 1f))
                    c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                }
                c.consume()
                end()
            }
        },
    ) {
        drawRect(Brush.horizontalGradient(stops))
        val w = 6.dp.toPx()
        val x = (position.coerceIn(0f, 1f) * size.width - w / 2).coerceIn(0f, size.width - w)
        drawRect(Color.Black, Offset(x, 0f), Size(w, size.height), style = Stroke(3.dp.toPx()))
        drawRect(Color.White, Offset(x, 0f), Size(w, size.height), style = Stroke(1.5.dp.toPx()))
    }
}

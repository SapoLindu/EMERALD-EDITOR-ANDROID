package com.sapolindu.emeraldeditor.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.trainers.*

private val OK = Color(0xFF2E8B57)
private val WARN = Color(0xFFD39E00)
private val BAD = Color(0xFFD9534F)

/** Aba Imagens: importa um sprite de frente. Preview à esquerda, checagem e opções à direita. */
@Composable
internal fun ImagesTab(vm: TrainersViewModel, d: Block) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.spritePick(uri)
    }
    var use by remember { mutableStateOf(true) }
    var overwrite by remember { mutableStateOf(false) }
    val sprite = vm.sprite

    Row(Modifier.fillMaxSize().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(
            Modifier.width(200.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SpritePreview(sprite)
            Button({ pick.launch(arrayOf("image/png")) }, enabled = !vm.busy) { Text("Escolher imagem…") }
            Text(vm.spriteFile.ifEmpty { "Nenhuma imagem selecionada." }, style = MaterialTheme.typography.bodySmall)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Sprite de frente de trainer: PNG 64x64, indexado, até 16 cores. A cor 0 da paleta fica transparente.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (sprite != null) when {
                !sprite.ok -> Notes(sprite.errors, BAD)
                sprite.warnings.isNotEmpty() -> Notes(sprite.warnings, WARN)
                else -> Notes(listOf("Imagem OK. Ainda não foi salva: confira o nome e toque em Importar."), OK)
            }
            OutlinedTextField(
                vm.spriteName, { vm.spriteName = it; vm.spriteClearResult() }, Modifier.fillMaxWidth(),
                label = { Text("Nome (ex: rival_novo)") }, singleLine = true,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Check("Usar no trainer selecionado", use && !d.locked, !d.locked) { use = it }
                Spacer(Modifier.width(16.dp))
                Check("Sobrescrever se existir", overwrite, true) { overwrite = it }
            }
            Button(
                { vm.spriteImport(overwrite, use && !d.locked) },
                enabled = !vm.busy && sprite?.ok == true,
            ) { Text("Importar") }
            if (vm.spriteResult.isNotEmpty()) Notes(vm.spriteResult, if (vm.spriteFailed) BAD else OK)
        }
    }
}

@Composable
private fun Check(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.clickable(enabled = enabled) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onChange, enabled = enabled)
        Text(label)
    }
}

@Composable
private fun Notes(lines: List<String>, color: Color) {
    Text(
        lines.joinToString("\n") { "• $it" },
        Modifier.fillMaxWidth().border(2.dp, color, MaterialTheme.shapes.small).padding(8.dp),
    )
}

/** Sprite ampliado sobre um quadriculado, para ver o que fica transparente (cor 0). */
@Composable
private fun SpritePreview(sprite: Sprite?) {
    val image = remember(sprite) {
        sprite?.takeIf { it.ok }?.let { s ->
            val argb = IntArray(64 * 64) { i -> if (s.pixels[i] == 0) 0 else s.palette[s.pixels[i]] }
            Bitmap.createBitmap(argb, 64, 64, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }
    Box(Modifier.size(192.dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
        Canvas(Modifier.fillMaxSize()) {
            val cell = size.width / 16
            for (y in 0 until 16) for (x in 0 until 16) {
                drawRect(
                    if ((x + y) % 2 == 0) Color(0xFFD2D2D2) else Color(0xFF969696),
                    Offset(x * cell, y * cell), Size(cell, cell),
                )
            }
        }
        image?.let { Image(it, "Preview", Modifier.fillMaxSize(), filterQuality = FilterQuality.None) }
    }
}

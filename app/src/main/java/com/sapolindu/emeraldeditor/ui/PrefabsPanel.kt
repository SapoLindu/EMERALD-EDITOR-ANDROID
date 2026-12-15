package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.map.MapView
import com.sapolindu.emeraldeditor.map.MapsViewModel
import com.sapolindu.emeraldeditor.map.Prefab
import com.sapolindu.emeraldeditor.map.PrefabDraft
import com.sapolindu.emeraldeditor.map.Stamp
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Aba Prefabs do painel direito.
 *  - Lista os prefabs que servem aos tilesets do mapa aberto (padrão do Porymap + os seus).
 *  - Tocar num prefab o escolhe: depois é só tocar no mapa, igual a colar uma seleção.
 *  - "Novo": pede o nome, depois você marca a área no mapa com a ferramenta Seleção.
 *  - ✎ abre o prefab para renomear, tirar blocos, refazer a área, duplicar ou excluir.
 */
@Composable
internal fun PrefabsPanel(vm: MapsViewModel, onPicked: () -> Unit) {
    val v = vm.view
    var query by rememberSaveable { mutableStateOf("") }
    var naming by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelButton("＋ Novo", Modifier.weight(1f), enabled = v != null) { naming = true }
            PanelButton("Importar padrão", Modifier.weight(1.4f)) { vm.importDefaultPrefabs() }
        }
        CompactField(query, { query = it }, "Buscar prefab…", Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp))

        val layout = v?.layout
        val fitting = if (layout == null) emptyList() else vm.prefabs.filter { it.fits(layout.primary, layout.secondary) }
        val q = query.trim()
        val shown = if (q.isEmpty()) fitting else fitting.filter { it.name.contains(q, ignoreCase = true) }
        val hidden = vm.prefabs.size - fitting.size

        val note = when {
            vm.prefabsError.isNotEmpty() -> vm.prefabsError
            v == null -> "Abra um mapa para ver os prefabs dele."
            vm.prefabs.isEmpty() -> "Este projeto ainda não tem prefabs. Toque em “Importar padrão” para trazer os do Porymap ou em “Novo” para criar o seu."
            else -> "${shown.size} deste tileset" + if (hidden > 0) " · $hidden de outros tilesets (ocultos)" else ""
        }
        Text(
            note,
            style = MaterialTheme.typography.bodySmall,
            color = if (vm.prefabsError.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )

        if (v != null) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(shown, key = { it.id }) { p -> PrefabCard(vm, v, p, onPicked) }
            }
        }
    }

    if (naming) {
        NameDialog(
            title = "Novo prefab",
            confirm = "Escolher área",
            onDismiss = { naming = false },
        ) { name ->
            naming = false
            vm.startNewPrefab(name)
            onPicked() // em tela estreita esconde o painel para ver o mapa
        }
    }
}

@Composable
private fun PanelButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (enabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.outline,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    )
}

@Composable
private fun PrefabCard(vm: MapsViewModel, v: MapView, p: Prefab, onPicked: () -> Unit) {
    val active = vm.isActivePrefab(p)
    val image = remember(v, p) { vm.stampImage(v, Stamp(p.width, p.height, p.cells, true)) }
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 3.dp)
            .clip(shape)
            .background(if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .border(if (active) 2.dp else 1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, shape)
            .clickable {
                vm.usePrefab(p)
                onPicked()
            }
            .padding(start = 8.dp, top = 2.dp, end = 2.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                p.name.ifEmpty { "(sem nome)" },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("${p.width}×${p.height}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp))
            Box(Modifier.size(36.dp).clickable { vm.editPrefab(p) }, contentAlignment = Alignment.Center) {
                Text("✎", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val dens = LocalDensity.current
            val availW = with(dens) { maxWidth.toPx() - 8.dp.toPx() }
            val maxH = with(dens) { 110.dp.toPx() }
            // Cabe na largura do painel, até 110 dp de altura, sem ampliar demais os prefabs pequenos.
            val s = min(min(availW / (p.width * 16f), maxH / (p.height * 16f)), 3f * dens.density)
            Canvas(Modifier.size(with(dens) { (p.width * 16 * s).toDp() }, with(dens) { (p.height * 16 * s).toDp() })) {
                drawImage(
                    image,
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    filterQuality = FilterQuality.None,
                )
            }
        }
    }
}

@Composable
private fun NameDialog(title: String, confirm: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { CompactField(name, { name = it }, "Nome do prefab", Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onOk(name.trim()) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Diálogos que dependem do mapa aberto (criar/editar). Fica no nível da tela. */
@Composable
internal fun PrefabDialogs(vm: MapsViewModel, onHidePanel: () -> Unit) {
    val d = vm.draft
    if (d != null) PrefabEditDialog(vm, d, onHidePanel)
}

@Composable
private fun PrefabEditDialog(vm: MapsViewModel, d: PrefabDraft, onHidePanel: () -> Unit) {
    val v = vm.view
    var name by remember(d) { mutableStateOf(d.name) }
    var off by remember(d) { mutableStateOf(emptySet<Int>()) }
    var confirmDelete by remember(d) { mutableStateOf(false) }
    val image = remember(v, d, off) { if (v != null) vm.draftImage(v, d, off) else null }
    val kept = d.cells.indices.count { d.cells[it] >= 0 && it !in off }

    AlertDialog(
        onDismissRequest = { vm.closeDraft() },
        title = { Text(if (d.id == null) "Novo prefab" else "Editar prefab") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                CompactField(name, { name = it }, "Nome do prefab", Modifier.fillMaxWidth())
                Text(
                    "${d.w}×${d.h} blocos · $kept no prefab. Toque num bloco para tirar ou pôr de volta.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
                )
                if (image != null) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val dens = LocalDensity.current
                        val availW = with(dens) { maxWidth.toPx() }
                        val s = min(availW / (d.w * 16f), 4f * dens.density)
                        val cell = 16f * s
                        Canvas(
                            Modifier
                                .size(with(dens) { (d.w * cell).toDp() }, with(dens) { (d.h * cell).toDp() })
                                .pointerInput(d, cell) {
                                    detectTapGestures { p ->
                                        val cx = (p.x / cell).toInt()
                                        val cy = (p.y / cell).toInt()
                                        if (cx !in 0 until d.w || cy !in 0 until d.h) return@detectTapGestures
                                        val i = cy * d.w + cx
                                        if (d.cells[i] < 0) return@detectTapGestures
                                        off = if (i in off) off - i else off + i
                                    }
                                },
                        ) {
                            // Fundo xadrez: aparece nos lugares vazios ou desligados
                            for (y in 0 until d.h) for (x in 0 until d.w) {
                                drawRect(
                                    if ((x + y) % 2 == 0) Color(0xFF3A3A3A) else Color(0xFF4A4A4A),
                                    Offset(x * cell, y * cell),
                                    Size(cell, cell),
                                )
                            }
                            drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None)
                            drawRect(Color.Black, Offset.Zero, size, style = Stroke(width = 2f))
                        }
                    }
                }
                if (d.id != null) {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PanelButton("Nova área", Modifier.weight(1f)) {
                            vm.replacePrefabArea(d, name)
                            onHidePanel()
                        }
                        PanelButton("Duplicar", Modifier.weight(1f)) { vm.duplicatePrefab(d.id) }
                        PanelButton("Excluir", Modifier.weight(1f)) { confirmDelete = true }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && kept > 0, onClick = { vm.savePrefab(d, name, off) }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = { vm.closeDraft() }) { Text("Cancelar") } },
    )

    if (confirmDelete && d.id != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Excluir prefab") },
            text = { Text("Excluir “${d.name}”? Ele some do prefabs.json do projeto.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deletePrefab(d.id)
                }) { Text("Excluir") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

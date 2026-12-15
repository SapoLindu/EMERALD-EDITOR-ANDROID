package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.map.MapConn
import com.sapolindu.emeraldeditor.map.MapsViewModel
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.math.max
import kotlin.math.min

private val CARDINAL = listOf("up", "down", "left", "right")
private val ALL_DIRS = CARDINAL + listOf("dive", "emerge")
private const val CHANDLE_DP = 18f // largura da barra (a mesma do PaneHandle)
private const val CPANEL_MIN_DP = 90f
private const val CCENTER_MIN_DP = 110f

/**
 * Modo Connections: tela cheia com a lista de conexões do mapa (Direction, Map, Offset), como o painel
 * da aba Connections do Porymap de PC. Cada mudança entra no Desfazer e no Salvar.
 */
@Composable
internal fun ConnectionsScreen(vm: MapsViewModel) {
    var picker by remember { mutableStateOf<String?>(null) } // "dir:i", "map:i", "newdir", "newmap"
    var newDir by remember { mutableStateOf("up") }
    // -1 = ainda não mexeu: telas largas mostram o painel (300dp), celular em pé começa escondido, como no Events
    var panelState by rememberSaveable { mutableFloatStateOf(-1f) }

    Surface(Modifier.fillMaxSize()) {
        if (vm.view == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (vm.mapBusy) "Carregando…" else "Abra um mapa na lista (botão Mapas) para editar as conexões.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(24.dp),
                )
            }
            return@Surface
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val total = maxWidth.value
        val maxPanel = max(0f, total - CHANDLE_DP - CCENTER_MIN_DP)
        val pw = min(if (panelState < 0f) (if (total >= 600f) 300f else 0f) else panelState, maxPanel)
        Row(Modifier.fillMaxSize()) {
        ConnectionsCanvas(vm, Modifier.weight(1f).fillMaxHeight())
        PaneHandle(
            onDelta = { d -> panelState = (pw - d).coerceIn(0f, maxPanel) },
            onEnd = { if (pw < CPANEL_MIN_DP) panelState = 0f },
        ) { if (pw <= 0f) panelState = min(260f, maxPanel) }
        if (pw > 0f) Box(Modifier.width(pw.dp).fillMaxHeight()) {
        if (pw >= CPANEL_MIN_DP) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(vm.selected, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(
                Modifier.fillMaxWidth().clickable { vm.mirrorConns = !vm.mirrorConns },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(vm.mirrorConns, onCheckedChange = { vm.mirrorConns = it })
                Text("Mirror connecting maps (muda também o mapa vizinho)", style = MaterialTheme.typography.bodyMedium)
            }
            if (vm.conns.isEmpty()) {
                Text("Este mapa não tem conexões.", style = MaterialTheme.typography.bodyMedium)
            }
            vm.conns.forEachIndexed { i, c ->
                val shape = RoundedCornerShape(10.dp)
                val sel = i == vm.connSel
                val target = vm.mapNameOf(c.mapId)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape)
                        .border(if (sel) 2.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), shape)
                        .clickable { vm.connSel = i }
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PickerField("Direction" + if (MapConn.isCardinal(c.direction)) "" else " (fixa)", c.direction) {
                        vm.connSel = i
                        if (MapConn.isCardinal(c.direction)) picker = "dir:$i"
                    }
                    PickerField("Map" + if (target == null) " (não achei ${c.mapId})" else "", target ?: c.mapId) {
                        vm.connSel = i
                        picker = "map:$i"
                    }
                    if (MapConn.isCardinal(c.direction)) {
                        Stepper("Offset", c.offset, -999, 999) { vm.connSel = i; vm.moveConn(i, it) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (target != null) TextButton(onClick = { vm.open(target) }) { Text("Abrir mapa") }
                        TextButton(onClick = { vm.removeConn(i) }) { Text("Excluir") }
                    }
                }
            }
            OutlinedButton(onClick = { picker = "newdir" }) { Text("+ Adicionar conexão") }
        }
        }
        }
        }

        val p = picker
        val idx = p?.substringAfter(':', "")?.toIntOrNull() ?: -1
        when {
            p == null -> {}
            p.startsWith("dir:") -> ListPickerDialog("Direction", CARDINAL, vm.conns.getOrNull(idx)?.direction.orEmpty(), false,
                { vm.setConnDirection(idx, it); picker = null }) { picker = null }
            p.startsWith("map:") -> ListPickerDialog("Map", vm.mapNames, vm.conns.getOrNull(idx)?.let { vm.mapNameOf(it.mapId) }.orEmpty(), false,
                { vm.setConnMap(idx, it); picker = null }) { picker = null }
            p == "newdir" -> ListPickerDialog("Nova conexão: direção", ALL_DIRS, newDir, false,
                { newDir = it; picker = "newmap" }) { picker = null }
            p == "newmap" -> ListPickerDialog("Nova conexão ($newDir): mapa", vm.mapNames, "", false,
                { vm.addConn(newDir, it); picker = null }) { picker = null }
        }
    }
}

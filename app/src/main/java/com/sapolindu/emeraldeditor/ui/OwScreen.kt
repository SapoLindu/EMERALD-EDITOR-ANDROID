package com.sapolindu.emeraldeditor.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sapolindu.emeraldeditor.ow.OwEntry
import com.sapolindu.emeraldeditor.ow.OwViewModel

/** Aba Sprites OW: lista dos OWs do projeto, "+ Add OW" e a tela de edição de cada OW. */
@Composable
fun OwScreen(uri: Uri, onExit: () -> Unit, vm: OwViewModel = viewModel()) {
    LaunchedEffect(uri) { vm.load(uri) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var table by rememberSaveable { mutableStateOf("") }
    // OW aberto (ID sem o OBJ_EVENT_GFX_), como o trainer/espécie nas outras abas
    var openId by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val open = vm.entries.firstOrNull { it.id == openId }
    BackHandler {
        if (adding) adding = false else if (openId.isNotEmpty()) openId = "" else onExit()
    }

    Surface {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
            if (adding) {
                OwAddScreen(vm) { adding = false }
            } else if (open != null) {
                key(open.id) { OwDetailScreen(vm, open) { openId = "" } }
            } else {
                OwListScreen(
                    vm = vm, onBack = onExit,
                    query = query, onQuery = { query = it },
                    table = table, onTable = { table = it },
                    onAdd = { vm.message = ""; adding = true },
                    listState = listState,
                    onOpen = { vm.message = ""; openId = it.id },
                )
            }
        }
    }
}

internal fun tableLabel(t: String) = t.removePrefix("sAnimTable_")

@Composable
private fun OwListScreen(
    vm: OwViewModel,
    onBack: () -> Unit,
    query: String, onQuery: (String) -> Unit,
    table: String, onTable: (String) -> Unit,
    onAdd: () -> Unit,
    listState: LazyListState,
    onOpen: (OwEntry) -> Unit,
) {
    val shown = remember(vm.entries, query, table) {
        val q = query.trim()
        vm.entries.filter { e ->
            (table.isEmpty() || e.anims == table) &&
                (q.isEmpty() || e.id.contains(q, true) || e.structName.contains(q, true))
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        item {
          Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onBack) { Text("← Voltar") }
                Spacer(Modifier.weight(1f))
                Button(onAdd, enabled = vm.loaded && !vm.busy) { Text("+ Add OW") }
                TextButton({ vm.reload() }, enabled = !vm.busy) { Text("Recarregar") }
            }
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (vm.message.isNotEmpty())
                Text(vm.message, color = if (vm.messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            vm.warnings.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

            OutlinedTextField(
                query, onQuery, Modifier.fillMaxWidth(),
                label = { Text("Buscar (nome ou ID)") }, singleLine = true,
            )
            // filtrar pela tabela de animação (os "grupos" do PC)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Anim:", style = MaterialTheme.typography.labelLarge)
                FilterChip(table.isEmpty(), { onTable("") }, { Text("Todas") })
                vm.tables.forEach { t -> FilterChip(table == t, { onTable(if (table == t) "" else t) }, { Text(tableLabel(t)) }) }
            }
            Text(
                "${shown.size} de ${vm.entries.size} OWs",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 4.dp),
            )
          }
        }
        items(shown) { e -> OwRow(vm, e) { onOpen(e) } }
    }
}

@Composable
private fun OwRow(vm: OwViewModel, e: OwEntry, onClick: () -> Unit) {
    val pic by produceState<ImageBitmap?>(null, e.id, e.pngPath, vm.revision) { value = vm.thumb(e) }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                pic?.let { Image(it, e.structName, Modifier.size(44.dp), filterQuality = FilterQuality.None) }
            }
        },
        headlineContent = { Text(e.structName, fontWeight = FontWeight.Medium) },
        supportingContent = { Text("OBJ_EVENT_GFX_${e.id} · ${e.width}x${e.height}") },
        trailingContent = { Text(tableLabel(e.anims), style = MaterialTheme.typography.bodySmall) },
    )
}

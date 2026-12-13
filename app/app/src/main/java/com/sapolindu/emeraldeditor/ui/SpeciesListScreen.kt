package com.sapolindu.emeraldeditor.ui

import androidx.compose.material3.Button
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sapolindu.emeraldeditor.species.Species
import com.sapolindu.emeraldeditor.species.SpeciesViewModel

/** Formas de organizar a tabela de espécies. Tocar de novo no chip selecionado inverte a ordem. */
enum class SpeciesSort(val label: String, val statIndex: Int = -1, val descFirst: Boolean = false) {
    DEX("Pokédex"),
    NAME("Nome A–Z"),
    ID("Índice (ID)"),
    TOTAL("Total", descFirst = true),
    HP("HP", 0, true),
    ATK("Ataque", 1, true),
    DEF("Defesa", 2, true),
    SPA("Atq. Esp.", 3, true),
    SPD("Def. Esp.", 4, true),
    SPE("Velocidade", 5, true),
    TYPE("Tipo"),
}

private fun typeName(t: String) = if (t.isEmpty()) "?" else t.removePrefix("TYPE_").lowercase().replaceFirstChar { it.uppercase() }

internal fun dexLabel(sp: Species) = if (sp.dexNum > 0) "#%03d".format(sp.dexNum) else "—"

private fun typesText(sp: Species) =
    if (sp.type2.isEmpty() || sp.type2 == "TYPE_NONE" || sp.type2 == sp.type1) typeName(sp.type1)
    else "${typeName(sp.type1)}/${typeName(sp.type2)}"

private fun sorted(list: List<Species>, sort: SpeciesSort, desc: Boolean): List<Species> {
    val base: Comparator<Species> = when (sort) {
        // espécies sem número na Dex vão para o fim; empate pelo índice
        SpeciesSort.DEX -> compareBy<Species> { if (it.dexNum > 0) 0 else 1 }.thenBy { it.dexNum }.thenBy { it.index }
        SpeciesSort.NAME -> compareBy<Species, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
        SpeciesSort.ID -> compareBy<Species> { it.index }
        SpeciesSort.TOTAL -> compareBy<Species> { it.total }
        SpeciesSort.TYPE -> compareBy<Species> { it.type1 }.thenBy { it.type2 }
        else -> compareBy<Species> { it.stat(sort.statIndex) }
    }
    val out = list.sortedWith(base)
    return if (desc) out.asReversed() else out
}

private fun matches(sp: Species, query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    val n = q.removePrefix("#").toIntOrNull()
    if (n != null && (sp.dexNum == n || sp.index == n)) return true
    return sp.name.contains(q, ignoreCase = true) || sp.id.contains(q, ignoreCase = true)
}

/** Tela 1 de Pokémon: tabela de espécies. Ao tocar numa, abre o editor (tela 2). */
@Composable
fun PokemonScreen(uri: Uri, onExit: () -> Unit, vm: SpeciesViewModel = viewModel()) {
    LaunchedEffect(uri) { vm.load(uri) }
    val d = vm.draft
    val dirty = d != null && d != vm.original
    var discard by remember { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    // estado da lista fica aqui para sobreviver a abrir/fechar o editor
    var query by rememberSaveable { mutableStateOf("") }
    var sortName by rememberSaveable { mutableStateOf(SpeciesSort.DEX.name) }
    var desc by rememberSaveable { mutableStateOf(false) }
    var typeFilter by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    val back: () -> Unit = {
        if (d == null) onExit() else if (dirty) discard = true else vm.open(null)
    }
    BackHandler(onBack = back)

    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("Descartar alterações?") },
        confirmButton = { TextButton({ discard = false; vm.open(null) }) { Text("Descartar") } },
        dismissButton = { TextButton({ discard = false }) { Text("Continuar editando") } },
    )

    Surface {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
            if (d == null && creating) {
                NewSpeciesScreen(vm) { creating = false }
            } else if (d == null) {
                SpeciesListScreen(
                    vm = vm, onBack = back, listState = listState,
                    query = query, onQuery = { query = it },
                    sort = SpeciesSort.valueOf(sortName),
                    desc = desc,
                    onSort = { s ->
                        if (s.name == sortName) desc = !desc else { sortName = s.name; desc = s.descFirst }
                    },
                    typeFilter = typeFilter, onTypeFilter = { typeFilter = it },
                    onNew = { creating = true },
                )
            } else {
                SpeciesEditorScreen(vm = vm, d = d, dirty = dirty, onBack = back)
            }
        }
    }
}

@Composable
fun SpeciesListScreen(
    vm: SpeciesViewModel,
    onBack: () -> Unit,
    listState: LazyListState,
    query: String, onQuery: (String) -> Unit,
    sort: SpeciesSort, desc: Boolean, onSort: (SpeciesSort) -> Unit,
    typeFilter: String, onTypeFilter: (String) -> Unit,
    onNew: () -> Unit,
) {
    val shown = remember(vm.all, query, sort, desc, typeFilter) {
        sorted(
            vm.all.filter { sp ->
                matches(sp, query) && (typeFilter.isEmpty() || sp.type1 == typeFilter || sp.type2 == typeFilter)
            },
            sort, desc,
        )
    }
    val types = vm.lists["types"].orEmpty().filter { it != "TYPE_NONE" && it != "TYPE_MYSTERY" }
    // o cabeçalho rola junto com a lista: deitado, sobra a tela inteira
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        item {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onBack) { Text("← Voltar") }
        Spacer(Modifier.weight(1f))
        Button(onNew, enabled = vm.loaded && !vm.busy) { Text("+ Nova") }
        TextButton({ vm.reload() }, enabled = !vm.busy) { Text("Recarregar") }
    }
    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (vm.message.isNotEmpty()) Text(vm.message, color = MaterialTheme.colorScheme.primary)
    vm.warnings.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

    OutlinedTextField(
        query, onQuery, Modifier.fillMaxWidth(),
        label = { Text("Buscar (nome, ID, número)") }, singleLine = true,
    )

    // ordenar
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Ordenar:", style = MaterialTheme.typography.labelLarge)
        SpeciesSort.entries.forEach { s ->
            FilterChip(
                selected = s == sort,
                onClick = { onSort(s) },
                label = { Text(if (s == sort) s.label + if (desc) " ▼" else " ▲" else s.label) },
            )
        }
    }
    // filtrar por tipo
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Tipo:", style = MaterialTheme.typography.labelLarge)
        FilterChip(typeFilter.isEmpty(), { onTypeFilter("") }, { Text("Todos") })
        types.forEach { t -> FilterChip(typeFilter == t, { onTypeFilter(if (typeFilter == t) "" else t) }, { Text(typeName(t)) }) }
    }

    Text(
        "${shown.size} de ${vm.all.size} espécies",
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(vertical = 4.dp),
    )
        }
        items(shown, key = { it.id }) { sp ->
            SpeciesRow(vm, sp, sort) { vm.open(sp) }
        }
    }
}

@Composable
private fun SpeciesRow(vm: SpeciesViewModel, sp: Species, sort: SpeciesSort, onClick: () -> Unit) {
    val icon by produceState<ImageBitmap?>(null, sp.id) { value = vm.icon(sp.id) }
    // à direita: o valor pelo qual a lista está ordenada (ou o total)
    val value = when {
        sort.statIndex >= 0 -> "${sp.stat(sort.statIndex)}"
        sort == SpeciesSort.ID -> "id ${sp.index}"
        else -> "${sp.total}"
    }
    ListItem(
        leadingContent = {
            Column(Modifier.size(40.dp)) {
                icon?.let { Image(it, sp.name, Modifier.size(40.dp), filterQuality = FilterQuality.None) }
            }
        },
        headlineContent = { Text("${dexLabel(sp)} ${sp.name}", fontWeight = FontWeight.Medium) },
        supportingContent = {
            Text(typesText(sp) + " · " + sp.id.removePrefix("SPECIES_") + if (sp.locked.isNotEmpty()) " · 🔒" else "")
        },
        trailingContent = { Text(value, style = MaterialTheme.typography.titleMedium) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

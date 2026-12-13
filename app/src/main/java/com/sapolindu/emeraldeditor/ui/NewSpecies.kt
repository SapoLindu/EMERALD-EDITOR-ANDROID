package com.sapolindu.emeraldeditor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.species.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun NewSpeciesScreen(vm: SpeciesViewModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var id by remember { mutableStateOf("SPECIES_") }
    var base by remember { mutableStateOf("") }
    BackHandler(onBack = onClose)
    val from = vm.all.firstOrNull { it.id == base }
    var query by remember { mutableStateOf("") }
    val found = remember(query, vm.all) {
        vm.all.filter { query.isBlank() || it.name.contains(query.trim(), true) || it.id.contains(query.trim(), true) }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClose) { Text("Cancelar") }
                    Spacer(Modifier.weight(1f))
                    Button(
                        { onClose(); vm.createSpecies(from!!, id.trim(), name.trim()) },
                        enabled = from != null && name.isNotBlank(),
                    ) { Text("Criar") }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item {
                      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(name, {
                            name = it
                            val plain = java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
                            id = "SPECIES_" + plain.uppercase().replace(Regex("[^A-Z0-9]+"), "_").trim('_')
                        }, Modifier.weight(1f), label = { Text("Nome") }, singleLine = true)
                        OutlinedTextField(id, { id = it.uppercase() }, Modifier.weight(1f), label = { Text("ID") }, singleLine = true)
                      }
                    }
                    item {
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Buscar base") }, singleLine = true)
                    }
                    item {
                        Text(
                            from?.let { "Base: ${it.name} (${it.id})" } ?: "Toque numa espécie para usar como base",
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    items(found, key = { it.id }) { sp ->
                        Column(Modifier.fillMaxWidth().clickable { base = sp.id }.padding(vertical = 8.dp)) {
                            Text(sp.name)
                            Text(sp.id, style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                    }
                }
    }
}

/** Só aparece para espécies criadas pelo editor (PC ou Android). */
@Composable
fun DeleteSpeciesButton(vm: SpeciesViewModel, sp: Species) {
    var ask by remember { mutableStateOf(false) }
    val created by produceState(false, sp.id) {
        value = withContext(Dispatchers.IO) {
            runCatching { vm.textAt("src/data/graphics/pokemon.h").lineSequence().any { it.trim() == marker(sp.id) } }.getOrDefault(false)
        }
    }
    if (created) OutlinedButton({ ask = true }, Modifier.fillMaxWidth(), enabled = !vm.busy) {
        Text("Apagar espécie", color = MaterialTheme.colorScheme.error)
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Apagar ${sp.name}?") },
        text = { Text("Remove o código e a pasta de gráficos. Usos em scripts de mapas não são verificados.") },
        confirmButton = { TextButton({ ask = false; vm.deleteSpecies(sp) }) { Text("Apagar") } },
        dismissButton = { TextButton({ ask = false }) { Text("Cancelar") } },
    )
}

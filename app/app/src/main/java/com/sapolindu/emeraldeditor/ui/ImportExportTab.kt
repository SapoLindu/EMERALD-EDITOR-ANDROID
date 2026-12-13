package com.sapolindu.emeraldeditor.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.trainers.*

/** Aba Import/Export (formato Showdown): texto à esquerda, opções e botões à direita. */
@Composable
internal fun ImportExportTab(vm: TrainersViewModel, d: Block, onImported: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.ioOpen(uri)
    }

    Row(Modifier.fillMaxSize().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        OutlinedTextField(
            vm.ioText, { vm.ioText = it }, Modifier.weight(1f).fillMaxHeight().imePadding(),
            placeholder = { Text("Cole aqui o export do Showdown...") },
        )
        Column(
            Modifier.width(280.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Importar time do Showdown", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ clipboard.getText()?.let { vm.ioText = it.text } }) { Text("Colar") }
                OutlinedButton({ open.launch(arrayOf("*/*")) }, enabled = !vm.busy) { Text("Abrir .txt / .party…") }
            }
            OutlinedTextField(
                vm.ioLevel, { v -> vm.ioLevel = v.filter { it.isDigit() }.take(3) }, Modifier.fillMaxWidth(),
                label = { Text("Se faltar Level, usar") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Column {
                FilterChip(!vm.ioAppend, { vm.ioAppend = false }, { Text("Substituir time") })
                FilterChip(vm.ioAppend, { vm.ioAppend = true }, { Text("Adicionar ao time") })
            }
            Button({ if (vm.ioImport()) onImported() }, Modifier.fillMaxWidth(), enabled = !vm.busy && vm.ioText.isNotBlank()) {
                Text("Importar (não salva ainda)")
            }
            HorizontalDivider()
            Text("Exportar", style = MaterialTheme.typography.titleSmall)
            OutlinedButton(
                {
                    val (text, count) = toShowdown(d.parts.drop(1))
                    if (count > 0) clipboard.setText(AnnotatedString(text))
                    vm.message = if (count > 0) "$count Pokémon copiado(s) em formato Showdown."
                    else "Não há Pokémon no time para exportar."
                },
                Modifier.fillMaxWidth(),
            ) { Text("Copiar time (Showdown)") }
        }
    }
}

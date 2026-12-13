package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.trainers.*

/**
 * Aba Falas: um cartão por chamada trainerbattle_* do trainer, com a frase de batalha à esquerda
 * e a de derrota à direita. Cada frase tem o próprio botão de salvar.
 */
@Composable
internal fun SpeechTab(vm: TrainersViewModel, tid: String) {
    LaunchedEffect(tid, vm.busy) { if (!vm.busy && vm.speechTrainer != tid) vm.speechLoad(tid) }

    if (vm.speechTrainer != tid || vm.speechStatus.isNotEmpty()) {
        Text(vm.speechStatus.ifEmpty { "Carregando falas…" }, Modifier.padding(16.dp))
        return
    }

    LazyColumn(Modifier.fillMaxSize().imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "\\n nova linha · \\p nova caixa · \\l rola o texto. Enter vira \\n ao salvar.",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton({ vm.speechLoad(tid, rescan = true) }, enabled = !vm.busy) { Text("Recarregar falas") }
            }
        }
        if (vm.speechError.isNotEmpty()) item {
            Text(vm.speechError, color = MaterialTheme.colorScheme.error)
        }
        else if (vm.speechCards.isEmpty()) item {
            Text("Nenhuma chamada trainerbattle_* com $tid em data/**/*.pory|.inc.")
        }
        items(vm.speechCards, key = { "${it.file}|${it.ordinal}" }) { card ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${card.file} · trainerbattle_${card.kind}", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        card.fields.forEach { f ->
                            Box(Modifier.weight(1f)) { SpeechField(vm, tid, card, f) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeechField(vm: TrainersViewModel, tid: String, card: PhCard, f: PhField) {
    val title = if (f.intro) "Frase de batalha (intro)" else "Frase de derrota"
    if (f.mode == PhMode.UNKNOWN) {
        Column {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text("Não editável (argumento: ${f.text})", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val current = vm.speechText(tid, f)
    var typed by remember(f.key) { mutableStateOf(TextFieldValue(current, TextRange(current.length))) }
    // o texto pode mudar por fora (salvar, descartar, mesmo label em outro cartao)
    val value = if (typed.text == current) typed else TextFieldValue(current, TextRange(current.length))
    fun edit(new: TextFieldValue) {
        typed = new
        vm.speechEdit(tid, f, new.text)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(
                    if (f.mode == PhMode.INLINE) "inline no script" else "${f.label} (${f.labelFile})",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (f.shared > 1) Text(
                    "⚠ label usada em ${f.shared} lugares",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                )
            }
            Button({ vm.speechSave(tid, card, f) }, enabled = !vm.busy && vm.speechChanged(tid, f)) { Text("Salvar") }
        }
        OutlinedTextField(value, ::edit, Modifier.fillMaxWidth(), minLines = 3, maxLines = 6)
        // a barra invertida e chata de achar no teclado do celular
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (code in listOf("\\n", "\\p", "\\l")) SuggestionChip({
                val text = value.text.replaceRange(value.selection.min, value.selection.max, code).toString()
                edit(TextFieldValue(text, TextRange(value.selection.min + code.length)))
            }, { Text(code) })
        }
    }
}

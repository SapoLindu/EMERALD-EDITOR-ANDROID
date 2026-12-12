package com.sapolindu.emeraldeditor.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.trainers.*

@Composable
internal fun AiTab(flags: List<AiFlag>, value: String, onChange: (String) -> Unit) {
    val prefs = LocalContext.current.getSharedPreferences("ai_presets", Context.MODE_PRIVATE)
    fun load() = prefs.all.mapValues { aiTokens(it.value.toString()) }.toSortedMap()
    var mine by remember { mutableStateOf(load()) }
    var menu by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }

    val selected = aiTokens(value)
    fun apply(tokens: List<String>) = onChange(tokens.joinToString(" / ") { aiTitle(it) })
    val game = flags.filter { it.parts.isNotEmpty() }
    val current = mine.entries.firstOrNull { it.value.toSet() == selected.toSet() }?.key
        ?: game.firstOrNull { selected == listOf(it.name) }?.let { aiTitle(it.name) }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                OutlinedButton({ menu = true }) { Text("Preset: ${current ?: "personalizado"} ▾") }
                DropdownMenu(menu, { menu = false }) {
                    Text("  Meus presets", style = MaterialTheme.typography.labelLarge)
                    mine.forEach { (name, tokens) ->
                        DropdownMenuItem(
                            text = { Text(name) },
                            onClick = { apply(tokens); menu = false },
                            trailingIcon = { TextButton({ deleting = name; menu = false }) { Text("✕") } },
                        )
                    }
                    HorizontalDivider()
                    Text("  Presets do jogo", style = MaterialTheme.typography.labelLarge)
                    game.forEach { f ->
                        DropdownMenuItem({ Text(aiTitle(f.name)) }, { apply(listOf(f.name)); menu = false })
                    }
                }
            }
            if (selected.isNotEmpty() && current == null) Button({ naming = "" }) { Text("Criar preset") }
        }
        val unknown = selected.filter { t -> flags.none { it.name == t } }
        if (unknown.isNotEmpty()) Text("Fora do battle_ai.h (mantidas): " + unknown.joinToString { aiTitle(it) })
        if (flags.isEmpty()) Text("Não consegui ler include/constants/battle_ai.h.")

        LazyVerticalGrid(GridCells.Adaptive(260.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(flags.filter { it.parts.isEmpty() }, key = { it.name }) { f ->
                val on = f.name in selected
                fun toggle() = apply(if (on) selected - f.name else selected + f.name)
                Row(Modifier.clickable { toggle() }.padding(vertical = 4.dp)) {
                    Checkbox(on, { toggle() })
                    Column {
                        Text(aiTitle(f.name), style = MaterialTheme.typography.titleSmall)
                        Text(
                            AI_INFO[f.name] ?: f.comment.ifEmpty { "(sem descrição)" },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        val by = game.filter { it.name in selected && f.name in it.parts }
                        if (by.isNotEmpty()) Text(
                            "já incluída pelo preset " + by.joinToString { aiTitle(it.name) },
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }

    naming?.let { name ->
        val clean = name.trim()
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text("Criar preset") },
            text = {
                Column {
                    OutlinedTextField(name, { naming = it }, label = { Text("Nome do preset") }, singleLine = true)
                    if (clean in mine) Text("Já existe um preset com esse nome.")
                }
            },
            confirmButton = {
                TextButton({
                    prefs.edit().putString(clean, selected.joinToString("/")).apply()
                    mine = load()
                    naming = null
                }, enabled = clean.isNotEmpty() && clean !in mine) { Text("Criar") }
            },
            dismissButton = { TextButton({ naming = null }) { Text("Cancelar") } },
        )
    }
    deleting?.let { name ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Excluir o preset \"$name\"?") },
            text = { Text("Os trainers que já usam essas IAs não mudam.") },
            confirmButton = {
                TextButton({ prefs.edit().remove(name).apply(); mine = load(); deleting = null }) { Text("Excluir") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancelar") } },
        )
    }
}

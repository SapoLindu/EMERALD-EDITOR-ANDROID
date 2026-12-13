package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.sapolindu.emeraldeditor.trainers.TrainersViewModel
import com.sapolindu.emeraldeditor.trainers.aiNorm

@Composable
internal fun MusicTab(vm: TrainersViewModel, trainer: String, group: String, onGroup: (String) -> Unit) {
    val savedEncounter = vm.overrides.encounter[trainer].orEmpty()
    val savedBattle = vm.overrides.battle[trainer].orEmpty()
    var confirmHook by remember { mutableStateOf(false) }
    var encounter by remember(trainer, savedEncounter) { mutableStateOf(savedEncounter) }
    var battle by remember(trainer, savedBattle) { mutableStateOf(savedBattle) }
    var otherEncounter by remember(trainer) { mutableStateOf(savedEncounter.isNotEmpty()) }
    var otherBattle by remember(trainer) { mutableStateOf(false) }
    val battleSongs = vm.songs.filter { it.startsWith("MUS_VS_") || "BATTLE" in it || it.startsWith("MUS_RG_VS_") }
    val groupSong = vm.approach[aiNorm(group)] ?: "MUS_ENCOUNTER_${aiNorm(group)}".takeIf { it in vm.songs }.orEmpty()

    DisposableEffect(Unit) { onDispose { vm.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.stop() }

    Column(
        Modifier.verticalScroll(rememberScrollState()).imePadding().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Encontro", style = MaterialTheme.typography.titleMedium)
        Picker("Música de encontro", group, vm.encounterNames, onGroup)
        Button({ vm.play(encounter.ifEmpty { groupSong }) }) { Text("▶ Tocar encontro") }
        TextButton({ otherEncounter = !otherEncounter }) { Text((if (otherEncounter) "▲" else "▼") + " Outra música de encontro") }
        if (otherEncounter) Picker("MUS_ (vazio = usa a de cima)", encounter, vm.songs) { encounter = it.uppercase() }

        HorizontalDivider()
        Text("Batalha", style = MaterialTheme.typography.titleMedium)
        Picker("Música de batalha (vazio = padrão)", battle, battleSongs) { battle = it.uppercase() }
        TextButton({ otherBattle = !otherBattle }) { Text((if (otherBattle) "▲" else "▼") + " Outra música de batalha") }
        if (otherBattle) Picker("Qualquer MUS_", battle, vm.songs) { battle = it.uppercase() }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button({ vm.play(battle) }) { Text("▶ Tocar batalha") }
            OutlinedButton({ vm.stop() }) { Text("■ Parar") }
            Text(vm.musicStatus)
        }

        HorizontalDivider()
        if (!vm.musicHooked) {
            Text(
                "O código do jogo ainda não usa o trainer_battle_music.h. Sem essa ligação, as músicas próprias não tocam no jogo.",
                color = MaterialTheme.colorScheme.error,
            )
            Button({ confirmHook = true }, enabled = !vm.busy) { Text("Ligar no jogo") }
        }
        if (confirmHook) AlertDialog(
            onDismissRequest = { confirmHook = false },
            title = { Text("Ligar as músicas no jogo?") },
            text = { Text("Vou editar src/battle_setup.c e src/pokemon.c do seu projeto (cria .bak antes).") },
            confirmButton = { TextButton({ confirmHook = false; vm.hookMusic() }) { Text("Ligar") } },
            dismissButton = { TextButton({ confirmHook = false }) { Text("Cancelar") } },
        )
        Button(
            { vm.saveMusic(trainer, encounter, battle) },
            enabled = !vm.busy && (encounter != savedEncounter || battle != savedBattle),
        ) { Text("Salvar músicas próprias") }
    }
}

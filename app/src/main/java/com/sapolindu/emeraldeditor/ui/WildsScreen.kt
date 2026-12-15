package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.map.MapsViewModel

/**
 * Modo Wilds: tela cheia abaixo da barra, como o Header. Por enquanto só mostra o nome do mapa aberto;
 * os campos de Wild Pokémon entram nas próximas etapas.
 */
@Composable
internal fun WildsScreen(vm: MapsViewModel) {
    Surface(Modifier.fillMaxSize()) {
        if (vm.view == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (vm.mapBusy) "Carregando…" else "Abra um mapa na lista (botão Mapas) para editar os wilds.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(24.dp),
                )
            }
            return@Surface
        }
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Text(vm.selected, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.map.MapsViewModel

/**
 * Modo Header: ocupa toda a área abaixo da barra e mostra os mesmos campos do Header do Porymap de PC,
 * agrupados (Música e local / Ambiente / Permissões). Cada mudança entra no Desfazer e no Salvar.
 */
@Composable
internal fun HeaderScreen(vm: MapsViewModel) {
    val h = vm.header
    val lists = vm.headerLists
    var picker by remember { mutableStateOf<String?>(null) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    Surface(Modifier.fillMaxSize()) {
        if (h == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (vm.mapBusy) "Carregando…" else "Abra um mapa na lista (botão Mapas) para editar o header.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(24.dp),
                )
            }
            return@Surface
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(vm.selected, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            // Em tela larga os campos ficam em duas colunas, como no formulário do PC
            val music: @Composable () -> Unit = {
                Group("Música e local") {
                    PickerField("Song", h.song) { picker = "song" }
                    PickerField("Location (MAPSEC)", h.section) { picker = "section" }
                    CheckRow("Show location name", h.showName) { vm.updateHeader(h.copy(showName = it)) }
                }
            }
            val ambient: @Composable () -> Unit = {
                Group("Ambiente") {
                    PickerField("Weather", h.weather) { picker = "weather" }
                    PickerField("Type", h.type) { picker = "type" }
                    PickerField("Battle scene", h.battleScene) { picker = "battle" }
                    CheckRow("Requires flash", h.requiresFlash) { vm.updateHeader(h.copy(requiresFlash = it)) }
                }
            }
            val rules: @Composable () -> Unit = {
                if (vm.headerAllowFlags || vm.headerFloor) {
                    Group("Regras do mapa") {
                        if (vm.headerAllowFlags) {
                            CheckRow("Allow running", h.allowRunning) { vm.updateHeader(h.copy(allowRunning = it)) }
                            CheckRow("Allow biking", h.allowBiking) { vm.updateHeader(h.copy(allowBiking = it)) }
                            CheckRow("Allow escaping", h.allowEscaping) { vm.updateHeader(h.copy(allowEscaping = it)) }
                        }
                        if (vm.headerFloor) Stepper("Floor number", h.floor, -128, 127) { vm.updateHeader(h.copy(floor = it)) }
                    }
                }
            }
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { music(); rules() }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { ambient() }
                }
            } else {
                music(); ambient(); rules()
            }
            if (lists == null) {
                Text(
                    "Não consegui ler as listas de constantes do projeto; só dá para digitar valores.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        when (picker) {
            "song" -> ListPickerDialog("Song", lists?.songs.orEmpty(), h.song, true, { vm.updateHeader(h.copy(song = it)); picker = null }) { picker = null }
            "section" -> ListPickerDialog("Location", lists?.sections.orEmpty(), h.section, true, { vm.updateHeader(h.copy(section = it)); picker = null }) { picker = null }
            "weather" -> ListPickerDialog("Weather", lists?.weather.orEmpty(), h.weather, true, { vm.updateHeader(h.copy(weather = it)); picker = null }) { picker = null }
            "type" -> ListPickerDialog("Type", lists?.types.orEmpty(), h.type, true, { vm.updateHeader(h.copy(type = it)); picker = null }) { picker = null }
            "battle" -> ListPickerDialog("Battle scene", lists?.battleScenes.orEmpty(), h.battleScene, true, { vm.updateHeader(h.copy(battleScene = it)); picker = null }) { picker = null }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

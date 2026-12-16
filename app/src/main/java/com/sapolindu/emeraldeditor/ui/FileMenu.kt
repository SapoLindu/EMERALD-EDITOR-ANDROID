package com.sapolindu.emeraldeditor.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sapolindu.emeraldeditor.map.LayoutForm
import com.sapolindu.emeraldeditor.map.MapsViewModel
import com.sapolindu.emeraldeditor.map.MapsViewModel.FileOp
import com.sapolindu.emeraldeditor.map.NewHeader
import com.sapolindu.emeraldeditor.map.ProjectOps

/**
 * Menu do botão hambúrguer: uma janela por cima de tudo com File (novo mapa/layout/tileset, duplicar,
 * exportar imagem) e Tools (ainda sem lógica), mais os formulários de cada item do File.
 */
@Composable
fun MapsMenuHost(vm: MapsViewModel) {
    var stitched by remember { mutableStateOf(false) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) vm.exportImage(uri, stitched)
    }
    if (vm.menuOpen) {
        MenuWindow(vm) { st ->
            stitched = st
            vm.menuOpen = false
            exporter.launch(vm.exportName(st))
        }
    }
    if (vm.tsOpen) TilesetEditorDialog(vm)
    if (vm.scriptsOpen) MapScriptsDialog(vm)
    when (vm.fileOp) {
        FileOp.NEW_MAP -> NewMapForm(vm)
        FileOp.NEW_LAYOUT -> NewLayoutForm(vm)
        FileOp.NEW_TILESET -> NewTilesetForm(vm)
        FileOp.DUP_MAP -> DupMapForm(vm)
        FileOp.DUP_LAYOUT -> DupLayoutForm(vm)
        null -> {}
    }
}

// ───────────────────────── Janela do menu ─────────────────────────

@Composable
private fun MenuWindow(vm: MapsViewModel, onExport: (stitched: Boolean) -> Unit) {
    val ctx = LocalContext.current
    val hasMap = vm.view != null
    fun soon() = Toast.makeText(ctx, "Em breve.", Toast.LENGTH_SHORT).show()
    Dialog(onDismissRequest = { vm.menuOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.88f),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Menu", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.menuOpen = false }) { Text("Fechar") }
                }
                HorizontalDivider()
                Section("File")
                Item("New Map") { vm.openFileOp(FileOp.NEW_MAP) }
                Item("New Layout") { vm.openFileOp(FileOp.NEW_LAYOUT) }
                Item("New Tileset") { vm.openFileOp(FileOp.NEW_TILESET) }
                HorizontalDivider(Modifier.padding(horizontal = 18.dp))
                Item("Duplicate Map", hasMap) { vm.openFileOp(FileOp.DUP_MAP) }
                Item("Duplicate Layout", hasMap) { vm.openFileOp(FileOp.DUP_LAYOUT) }
                HorizontalDivider(Modifier.padding(horizontal = 18.dp))
                Item("Export Map Image", hasMap) { onExport(false) }
                Item("Export Stitched Map Image", hasMap) { onExport(true) }
                HorizontalDivider()
                Section("Tools")
                Item("Edit Tileset") { vm.openTilesetEditor() }
                Item("World Map Editor (em breve)") { soon() }
                Item("Map Scripts Editor", hasMap) { vm.openMapScripts() }
            }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 18.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun Item(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
    )
}

// ───────────────────────── Formulários ─────────────────────────

@Composable
private fun FormDialog(
    vm: MapsViewModel,
    title: String,
    confirm: String,
    enabled: Boolean = true,
    onConfirm: () -> Unit,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { vm.closeFileOp() },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                content()
                if (vm.fileError.isNotEmpty()) {
                    Text(vm.fileError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            if (vm.fileBusy) CircularProgressIndicator(Modifier.size(24.dp).padding(4.dp))
            else TextButton(onClick = onConfirm, enabled = enabled) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = { vm.closeFileOp() }, enabled = !vm.fileBusy) { Text("Cancelar") } },
    )
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    CompactField(value, onChange, "", Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 10.dp), keyboard)
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Switch(checked, onChange)
        Text(label, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SizeFields(w: String, h: String, onW: (String) -> Unit, onH: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { Field("Largura (blocos)", w, onW, KeyboardType.Number) }
        Column(Modifier.weight(1f)) { Field("Altura (blocos)", h, onH, KeyboardType.Number) }
    }
}

private fun num(s: String) = s.trim().toIntOrNull() ?: 0

@Composable
private fun NewMapForm(vm: MapsViewModel) {
    val (p0, s0) = remember { vm.defaultTilesets() }
    var name by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(vm.openGroup) }
    var newLayout by remember { mutableStateOf(true) }
    var layoutId by remember { mutableStateOf(vm.view?.layout?.id ?: vm.layoutIds.firstOrNull().orEmpty()) }
    var w by remember { mutableStateOf("20") }
    var h by remember { mutableStateOf("20") }
    var prim by remember { mutableStateOf(p0) }
    var sec by remember { mutableStateOf(s0) }
    val d = remember { vm.defaultHeader() }
    var song by remember { mutableStateOf(d.song) }
    var section by remember { mutableStateOf(d.section) }
    var weather by remember { mutableStateOf(d.weather) }
    var type by remember { mutableStateOf(d.type) }
    var scene by remember { mutableStateOf(d.battleScene) }
    val lists = vm.headerLists
    FormDialog(vm, "New Map", "Criar", name.isNotBlank(), {
        vm.createMap(name.trim(), group, NewHeader(song, section, weather, type, scene),
            if (newLayout) LayoutForm(num(w), num(h), prim, sec) else null, if (newLayout) null else layoutId)
    }) {
        Field("Nome do mapa", name) { name = it }
        MapPicker("Grupo", group, vm.groups.map { it.label }) { group = it }
        SwitchRow("Criar um layout novo", newLayout) { newLayout = it }
        if (newLayout) {
            SizeFields(w, h, { w = it }, { h = it })
            MapPicker("Tileset primário", prim, vm.tilesetNames.first) { prim = it }
            MapPicker("Tileset secundário", sec, vm.tilesetNames.second) { sec = it }
        } else {
            MapPicker("Layout", layoutId, vm.layoutIds) { layoutId = it }
        }
        if (lists != null) {
            MapPicker("Música", song, lists.songs) { song = it }
            MapPicker("Seção do mapa", section, lists.sections) { section = it }
            MapPicker("Clima", weather, lists.weather) { weather = it }
            MapPicker("Tipo", type, lists.types) { type = it }
            MapPicker("Cena de batalha", scene, lists.battleScenes) { scene = it }
        }
    }
}

@Composable
private fun NewLayoutForm(vm: MapsViewModel) {
    val (p0, s0) = remember { vm.defaultTilesets() }
    var name by remember { mutableStateOf("") }
    var id by remember { mutableStateOf("") }
    var idEdited by remember { mutableStateOf(false) }
    var w by remember { mutableStateOf("20") }
    var h by remember { mutableStateOf("20") }
    var prim by remember { mutableStateOf(p0) }
    var sec by remember { mutableStateOf(s0) }
    FormDialog(vm, "New Layout", "Criar", name.isNotBlank() && id.isNotBlank(), {
        vm.createLayout(name.trim(), id.trim(), num(w), num(h), prim, sec)
    }) {
        Field("Nome do layout", name) {
            name = it
            if (!idEdited) id = if (it.isBlank()) "" else ProjectOps.layoutId(it.trim())
        }
        Field("ID do layout", id) { id = it; idEdited = true }
        SizeFields(w, h, { w = it }, { h = it })
        MapPicker("Tileset primário", prim, vm.tilesetNames.first) { prim = it }
        MapPicker("Tileset secundário", sec, vm.tilesetNames.second) { sec = it }
    }
}

@Composable
private fun NewTilesetForm(vm: MapsViewModel) {
    var name by remember { mutableStateOf("gTileset_") }
    var secondary by remember { mutableStateOf(true) }
    var checker by remember { mutableStateOf(true) }
    FormDialog(vm, "New Tileset", "Criar", name.length > 9, { vm.createTileset(name.trim(), secondary, checker) }) {
        Field("Nome (gTileset_...)", name) { name = it }
        SwitchRow("Tileset secundário", secondary) { secondary = it }
        SwitchRow("Preencher com xadrez de teste", checker) { checker = it }
        Text(
            "Cria a pasta com tiles.png em branco, 16 paletas, metatiles e atributos, e acrescenta o tileset em headers.h, graphics.h e metatiles.h.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun DupMapForm(vm: MapsViewModel) {
    val src = vm.view?.name.orEmpty()
    var name by remember { mutableStateOf(src + "_Copy") }
    var group by remember { mutableStateOf(vm.openGroup) }
    var withLayout by remember { mutableStateOf(true) }
    FormDialog(vm, "Duplicate Map", "Duplicar", name.isNotBlank() && vm.canDuplicateMap, {
        vm.duplicateMap(name.trim(), group, withLayout)
    }) {
        Text("Copia $src com cabeçalho, conexões e eventos.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp))
        if (!vm.canDuplicateMap) {
            Text("Salve o mapa antes de duplicar.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp))
        }
        Field("Nome do mapa novo", name) { name = it }
        MapPicker("Grupo", group, vm.groups.map { it.label }) { group = it }
        SwitchRow("Duplicar também o layout", withLayout) { withLayout = it }
    }
}

@Composable
private fun DupLayoutForm(vm: MapsViewModel) {
    val src = vm.view?.layout
    var name by remember { mutableStateOf((src?.name ?: "Layout") + "_Copy") }
    var id by remember { mutableStateOf(ProjectOps.layoutId(name)) }
    var idEdited by remember { mutableStateOf(false) }
    FormDialog(vm, "Duplicate Layout", "Duplicar", name.isNotBlank() && id.isNotBlank(), { vm.duplicateLayout(name.trim(), id.trim()) }) {
        Text(
            "Copia o layout de ${vm.view?.name.orEmpty()} (${src?.id.orEmpty()}), com as edições ainda não salvas. Nenhum mapa passa a usar o layout novo.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        Field("Nome do layout novo", name) {
            name = it
            if (!idEdited) id = if (it.isBlank()) "" else ProjectOps.layoutId(it.trim())
        }
        Field("ID do layout novo", id) { id = it; idEdited = true }
    }
}

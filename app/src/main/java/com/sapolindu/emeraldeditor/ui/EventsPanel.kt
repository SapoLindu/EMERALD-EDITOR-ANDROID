package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.LaunchedEffect
import com.sapolindu.emeraldeditor.map.EvType
import com.sapolindu.emeraldeditor.map.GEvent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.sapolindu.emeraldeditor.R
import com.sapolindu.emeraldeditor.map.MapsViewModel

/*
 * Modo Eventos: painel da direita no estilo do Porymap (object id, x/y/z, sprite, movimento, ...),
 * seletor de sprites com miniaturas e a tabelinha de "Novo evento".
 */

private const val SPECIES_PREFIX = "OBJ_EVENT_GFX_SPECIES("

private fun spriteLabel(id: String): String =
    if (id.startsWith(SPECIES_PREFIX)) id.removePrefix(SPECIES_PREFIX).removeSuffix(")") else id.removePrefix("OBJ_EVENT_GFX_")

private fun tabOf(e: GEvent): String = if (e.type == EvType.OTHER) "Outros" else e.type.title

@Composable
internal fun EventsPanel(vm: MapsViewModel) {
    val cat = vm.catalog
    val objs = vm.objects
    val sel = vm.selectedObj
    val e = objs.getOrNull(sel)

    var spritePicker by remember { mutableStateOf<Int?>(null) } // 0 = objetos, 1 = Pokémon
    var picker by remember { mutableStateOf<String?>(null) }

    // Abas: só os tipos que o mapa tem ("Object" inclui os Clone Object). Cada aba mostra um evento por vez.
    val evs = vm.events
    val tabs = buildList {
        if (objs.isNotEmpty()) add("Object")
        for (t in EvType.values()) if (t != EvType.OTHER && evs.any { it.type == t }) add(t.title)
        if (evs.any { it.type == EvType.OTHER }) add("Outros")
    }
    val selTab: String? = when {
        sel >= 0 -> "Object"
        vm.selectedEv >= 0 -> evs.getOrNull(vm.selectedEv)?.let { tabOf(it) }
        else -> null
    }
    var picked by remember { mutableStateOf("Object") }
    val cur: String? = listOf(selTab, picked).firstOrNull { it != null && it in tabs } ?: tabs.firstOrNull()
    val idxs: List<Int> = when (cur) {
        null -> emptyList()
        "Object" -> objs.indices.toList()
        else -> evs.indices.filter { tabOf(evs[it]) == cur }
    }
    val pos = if (cur == "Object") sel else idxs.indexOf(vm.selectedEv)
    fun go(p: Int) {
        val i = idxs.getOrNull(p) ?: return
        if (cur == "Object") vm.selectObject(i) else vm.selectEvent(i)
    }
    // Ao abrir um mapa (ou entrar no modo), começa mostrando o id 1 da primeira aba
    LaunchedEffect(vm.view?.name, cur) {
        if (cur != null && vm.selectedObj < 0 && vm.selectedEv < 0) go(0)
    }

    Column(Modifier.fillMaxSize()) {
        if (tabs.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().height(36.dp).horizontalScroll(rememberScrollState())) {
                tabs.forEach { t ->
                    Box(
                        Modifier.fillMaxHeight()
                            .background(if (cur == t) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                            .clickable {
                                picked = t
                                if (t == "Object") vm.selectObject(0) else vm.selectEvent(evs.indexOfFirst { tabOf(it) == t })
                            }
                            .padding(horizontal = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(t, style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
        if (cur != null) {
            IdNav(
                label = if (cur == "Object") "object id" else "$cur id",
                count = idxs.size,
                pos = pos,
                base = if (cur == EvType.WARP.title) 0 else 1,
                note = if (cur == "Object") "${objs.size}" + (cat?.let { " / ${it.maxObjects}" } ?: "") + " objetos"
                else "${idxs.size} neste mapa" + if (cur == EvType.WARP.title) " · id = dest_warp_id" else "",
                onGo = { p -> go(p) },
            )
        }

        if (cat == null) {
            Hint("Carregando os dados do projeto (sprites, movimentos, flags)…")
        } else if (cur == null) {
            Hint("Este mapa não tem eventos. Use o botão + da barra de cima para criar.")
        } else if (cur != "Object") {
            if (evs.getOrNull(vm.selectedEv) != null) EventEditor(vm)
            else Hint("Digite o id, use ▲ ▼ ou toque num evento no mapa. Para mover: selecione e arraste. Toque duplo num Warp abre o mapa de destino.")
        } else if (e == null) {
            Hint("Digite o id, use ▲ ▼ ou toque num objeto no mapa. Para mover: selecione e arraste.")
        } else if (e.isClone) {
            CloneEditor(vm, sel, e)
        } else if (!e.editable) {
            Hint("Este item (ex.: Clone Object) ainda não é editável aqui. Ele é preservado ao salvar. Posição: x ${e.x}, y ${e.y}.")
            OutlinedButton(onClick = { vm.deleteObject(sel) }, modifier = Modifier.fillMaxWidth()) { Text("Remover") }
        } else {
            val img = run { vm.spriteRev; vm.spriteOf(e.gfx, e.movement) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(72.dp).clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (img != null) Image(bitmap = img, contentDescription = e.gfx, filterQuality = FilterQuality.None, modifier = Modifier.fillMaxSize().padding(4.dp))
                    else Text("sem\nsprite", style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Object", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Stepper("x", e.x, -32768, 32767) { n -> vm.updateObject(sel, "x") { it.copy(x = n) } }
                    Stepper("y", e.y, -32768, 32767) { n -> vm.updateObject(sel, "y") { it.copy(y = n) } }
                    Stepper("z", e.elevation, 0, 15) { n -> vm.updateObject(sel, "z") { it.copy(elevation = n) } }
                }
            }

            TextBox("Local ID", e.localId, "LOCALID_MY_NPC") { t -> vm.updateObject(sel, "local") { it.copy(localId = t) } }
            PickerField("Sprite", e.gfx.takeUnless { it.startsWith(SPECIES_PREFIX) } ?: "(Pokémon)") { spritePicker = 0 }
            PickerField("Pokémon", if (e.gfx.startsWith(SPECIES_PREFIX)) spriteLabel(e.gfx) else "—") { spritePicker = 1 }
            PickerField("Movement", e.movement) { picker = "movement" }
            Stepper("Movement Radius X", e.rx, 0, 255) { n -> vm.updateObject(sel, "rx") { it.copy(rx = n) } }
            Stepper("Movement Radius Y", e.ry, 0, 255) { n -> vm.updateObject(sel, "ry") { it.copy(ry = n) } }
            TextBox("Script", e.script, "NULL") { t -> vm.updateObject(sel, "script") { it.copy(script = t) } }
            PickerField("Event Flag", e.flag) { picker = "flag" }
            PickerField("Trainer Type", e.trainerType) { picker = "trainer" }
            TextBox("Sight Radius / Berry Tree ID", e.sight, "0") { t -> vm.updateObject(sel, "sight") { it.copy(sight = t) } }
            OutlinedButton(onClick = { vm.deleteObject(sel) }, modifier = Modifier.fillMaxWidth()) { Text("Remover objeto") }
        }
        }
    }

    if (cat != null && e != null && e.editable) {
        spritePicker?.let { start ->
            SpritePickerDialog(vm, start, e.gfx, onPick = { id -> vm.updateObject(sel, "gfx") { it.copy(gfx = id) }; spritePicker = null }) { spritePicker = null }
        }
        when (picker) {
            "movement" -> ListPickerDialog("Movement", cat.movements, e.movement, false, { v -> vm.updateObject(sel, "mov") { it.copy(movement = v) }; picker = null }) { picker = null }
            "flag" -> ListPickerDialog("Event Flag", listOf("0") + cat.flags, e.flag, true, { v -> vm.updateObject(sel, "flag") { it.copy(flag = v) }; picker = null }) { picker = null }
            "trainer" -> ListPickerDialog("Trainer Type", cat.trainerTypes, e.trainerType, true, { v -> vm.updateObject(sel, "trainer") { it.copy(trainerType = v) }; picker = null }) { picker = null }
        }
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun StepBtn(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp).clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
    }
}

@Composable
internal fun Stepper(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        StepBtn("−") { onChange((value - 1).coerceIn(min, max)) }
        Text(
            value.toString(),
            modifier = Modifier.widthIn(min = 36.dp).clickable { typing = true }.padding(horizontal = 4.dp),
            textAlign = TextAlign.Center,
        )
        StepBtn("+") { onChange((value + 1).coerceIn(min, max)) }
    }
    if (typing) {
        var text by remember { mutableStateOf(value.toString()) }
        AlertDialog(
            onDismissRequest = { typing = false },
            title = { Text(label) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { t -> text = t.filter { it.isDigit() || it == '-' }.take(6) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(onClick = { text.toIntOrNull()?.let { onChange(it.coerceIn(min, max)) }; typing = false }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { typing = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
internal fun TextBox(label: String, value: String, placeholder: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        placeholder = { Text(placeholder) },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun PickerField(label: String, value: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value.ifEmpty { "—" },
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 9.dp),
        )
    }
}

/** Lista com busca. [allowCustom]: aceita também o texto digitado (ex.: flag "0" ou FLAG_ ainda não listada). */
@Composable
internal fun ListPickerDialog(
    title: String,
    options: List<String>,
    current: String,
    allowCustom: Boolean,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var q by remember { mutableStateOf("") }
    val shown = remember(q, options) { if (q.isBlank()) options else options.filter { it.contains(q.trim(), ignoreCase = true) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = q, onValueChange = { q = it }, singleLine = true,
                    label = { Text("Buscar") }, modifier = Modifier.fillMaxWidth(),
                )
                if (allowCustom && q.isNotBlank() && q.trim() !in options) {
                    TextButton(onClick = { onPick(q.trim()) }) { Text("Usar “${q.trim()}”") }
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown) { o ->
                        Text(
                            o,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (o == current) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(o) }.padding(horizontal = 4.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

/** Escolha de sprite com miniaturas: aba Objetos (OBJ_EVENT_GFX_*) e aba Pokémon (seguidores). */
@Composable
internal fun SpritePickerDialog(vm: MapsViewModel, start: Int, current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val cat = vm.catalog ?: return
    var tab by remember { mutableStateOf(start) }
    var q by remember { mutableStateOf("") }
    val ids = remember(tab, q, cat) {
        val base = if (tab == 0) cat.gfxIds else cat.species.map { "$SPECIES_PREFIX$it)" }
        if (q.isBlank()) base else base.filter { it.contains(q.trim(), ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(0.96f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("Sprite") },
        text = {
            Column {
                Row(Modifier.fillMaxWidth()) {
                    listOf("Objetos", "Pokémon").forEachIndexed { i, name ->
                        Text(
                            name,
                            style = MaterialTheme.typography.labelLarge,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f)
                                .background(if (tab == i) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                                .clickable { tab = i }
                                .padding(vertical = 10.dp),
                        )
                    }
                }
                OutlinedTextField(
                    value = q, onValueChange = { q = it }, singleLine = true,
                    label = { Text("Buscar") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(78.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 380.dp),
                ) {
                    gridItems(ids) { id -> SpriteCell(vm, id, id == current) { onPick(id) } }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

@Composable
private fun SpriteCell(vm: MapsViewModel, id: String, selected: Boolean, onClick: () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(id, vm.catalog) { vm.requestSprite(id, "") }
    val img = run { vm.spriteRev; vm.spriteOf(id, "") }
    val shape = RoundedCornerShape(6.dp)
    Column(
        Modifier.padding(2.dp).clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
            if (img != null) Image(bitmap = img, contentDescription = id, filterQuality = FilterQuality.None, modifier = Modifier.fillMaxSize())
        }
        Text(spriteLabel(id), style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** A "tabelinha" do botão +: os mesmos tipos do menu New Event do Porymap. Por ora só Object cria. */
@Composable
internal fun NewEventDialog(vm: MapsViewModel, onDismiss: () -> Unit, onAdded: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Novo evento") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                vm.enabledEventTypes.forEach { type ->
                    val ready = true
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = ready) { vm.addType = type; vm.addRequest = true; onAdded(); onDismiss() }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            bitmap = ImageBitmap.imageResource(R.drawable.tool_add),
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            alpha = if (ready) 1f else 0.35f,
                            filterQuality = FilterQuality.None,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "New $type" + if (ready) "" else "  (em breve)",
                            color = if (ready) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

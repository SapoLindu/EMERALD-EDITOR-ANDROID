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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.map.EvType
import com.sapolindu.emeraldeditor.map.GEvent
import com.sapolindu.emeraldeditor.map.MapEvents
import com.sapolindu.emeraldeditor.map.MapsViewModel
import com.sapolindu.emeraldeditor.map.ObjEvent

/*
 * Modo Eventos, parte 2: tabelas por tipo (Warp, Trigger, Weather Trigger, Sign, Hidden Item,
 * Secret Base, Heal Location) e editores de campos, como o painel do Porymap.
 */

/** Cor de cada tipo: usada no marcador do mapa e na lista. */
internal fun evColor(t: EvType): Color = when (t) {
    EvType.WARP -> Color(0xFFAB47BC)
    EvType.TRIGGER -> Color(0xFFFF9800)
    EvType.WEATHER -> Color(0xFF26C6DA)
    EvType.SIGN -> Color(0xFF42A5F5)
    EvType.HIDDEN -> Color(0xFFFDD835)
    EvType.SECRET -> Color(0xFF8D6E63)
    EvType.HEAL -> Color(0xFFEC407A)
    EvType.OTHER -> Color(0xFF9E9E9E)
}

/** Navegador de id: ▼ desce, ▲ sobe (dá a volta), e tocar no número abre a digitação do id. */
@Composable
internal fun IdNav(label: String, count: Int, pos: Int, base: Int, note: String, onGo: (Int) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StepBtn("▼", count > 0) { onGo(if (pos <= 0) count - 1 else pos - 1) }
        Text(
            if (pos >= 0) (pos + base).toString() else "–",
            modifier = Modifier.widthIn(min = 44.dp)
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                .clickable(enabled = count > 0) { typing = true }
                .padding(horizontal = 6.dp, vertical = 6.dp),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
        )
        StepBtn("▲", count > 0) { onGo(if (pos >= count - 1) 0 else pos + 1) }
    }
    if (typing) {
        var text by remember { mutableStateOf(if (pos >= 0) (pos + base).toString() else "") }
        AlertDialog(
            onDismissRequest = { typing = false },
            title = { Text("Ir para o id (${base} a ${base + count - 1})") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { t -> text = t.filter { it.isDigit() }.take(5) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(onClick = { text.toIntOrNull()?.let { onGo((it - base).coerceIn(0, count - 1)) }; typing = false }) { Text("Ir") }
            },
            dismissButton = { TextButton(onClick = { typing = false }) { Text("Cancelar") } },
        )
    }
}

/** Editor do evento selecionado (qualquer tipo que não seja Object). */
@Composable
internal fun EventEditor(vm: MapsViewModel) {
    val i = vm.selectedEv
    val e = vm.events.getOrNull(i) ?: return
    val lists = vm.eventLists
    var picker by remember(i, e.type) { mutableStateOf<String?>(null) }
    val opt = vm.evOptions

    fun set(key: String, v: String) = vm.updateEvent(i, key) { it.set(key, v) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!e.editable) {
            Hint("Este evento (${e.raw?.get("type") ?: "tipo desconhecido"}) ainda não é editável aqui. Ele é preservado ao salvar. Posição: x ${e.x}, y ${e.y}.")
        } else {
            Stepper("x", e.x, 0, 32767) { n -> vm.updateEvent(i, "x") { it.copy(x = n) } }
            Stepper("y", e.y, 0, 32767) { n -> vm.updateEvent(i, "y") { it.copy(y = n) } }
            if (e.type != EvType.HEAL) Stepper("Elevation", e.z, 0, 15) { n -> vm.updateEvent(i, "z") { it.copy(z = n) } }
            when (e.type) {
                EvType.WARP -> {
                    PickerField("Destination Map", e.get("dest_map")) { picker = "map:dest_map" }
                    TextBox("Destination Warp ID", e.get("dest_warp_id"), "0") { t -> set("dest_warp_id", t) }
                    OutlinedButton(onClick = { vm.goToWarp(i) }, modifier = Modifier.fillMaxWidth()) { Text("Abrir mapa de destino") }
                }
                EvType.TRIGGER -> {
                    PickerField("Var", e.get("var")) { picker = "var" }
                    TextBox("Var Value", e.get("var_value"), "0") { t -> set("var_value", t) }
                    TextBox("Script", e.get("script"), "NULL") { t -> set("script", t) }
                }
                EvType.WEATHER -> PickerField("Weather", e.get("weather")) { picker = "weather" }
                EvType.SIGN -> {
                    PickerField("Player Facing Direction", e.get("player_facing_dir")) { picker = "facing" }
                    TextBox("Script", e.get("script"), "NULL") { t -> set("script", t) }
                }
                EvType.HIDDEN -> {
                    PickerField("Item", e.get("item")) { picker = "item" }
                    PickerField("Flag", e.get("flag")) { picker = "flag" }
                    if (opt.hiddenQty) TextBox("Quantity", e.get("quantity"), "1") { t -> set("quantity", t.filter { it.isDigit() }.take(5)) }
                    if (opt.hiddenUnderfoot) {
                        val on = e.get("underfoot") == "true"
                        Row(Modifier.fillMaxWidth().clickable { set("underfoot", (!on).toString()) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = on, onCheckedChange = { set("underfoot", it.toString()) })
                            Text("Requires Itemfinder", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                EvType.SECRET -> PickerField("Secret Base Id", e.get("secret_base_id")) { picker = "secret" }
                EvType.HEAL -> {
                    TextBox("Id", e.get("id"), "HEAL_LOCATION_...") { t -> set("id", t) }
                    if (opt.healRespawn) {
                        PickerField("Respawn Map", e.get("respawn_map")) { picker = "map:respawn_map" }
                        TextBox("Respawn NPC", e.get("respawn_npc"), "1") { t -> set("respawn_npc", t) }
                    }
                }
                EvType.OTHER -> {}
            }
        }
        OutlinedButton(onClick = { vm.deleteEvent(i) }, modifier = Modifier.fillMaxWidth()) { Text("Remover evento") }
    }

    val p = picker
    if (p != null && e.editable) {
        val close = { picker = null }
        when {
            p.startsWith("map:") -> {
                val key = p.removePrefix("map:")
                ListPickerDialog("Mapa", vm.mapNames, vm.mapNameOf(e.get(key)).orEmpty(), false, { name ->
                    picker = null
                    vm.withMapConst(name) { c -> vm.updateEvent(i, key) { it.set(key, c) } }
                }) { close() }
            }
            p == "var" -> ListPickerDialog("Var", lists?.vars.orEmpty(), e.get("var"), true, { v -> set("var", v); picker = null }) { close() }
            p == "weather" -> ListPickerDialog("Weather", lists?.weather.orEmpty(), e.get("weather"), true, { v -> set("weather", v); picker = null }) { close() }
            p == "facing" -> ListPickerDialog("Player Facing Direction", lists?.facing.orEmpty(), e.get("player_facing_dir"), true, { v -> set("player_facing_dir", v); picker = null }) { close() }
            p == "item" -> ListPickerDialog("Item", lists?.items.orEmpty(), e.get("item"), true, { v -> set("item", v); picker = null }) { close() }
            p == "secret" -> ListPickerDialog("Secret Base Id", lists?.secretBases.orEmpty(), e.get("secret_base_id"), true, { v -> set("secret_base_id", v); picker = null }) { close() }
            p == "flag" -> ListPickerDialog("Flag", listOf("0") + vm.catalog?.flags.orEmpty(), e.get("flag"), true, { v -> set("flag", v); picker = null }) { close() }
        }
    }
}

private fun cstr(v: Any?): String = when (v) {
    null -> ""
    is Double -> if (v == Math.floor(v) && !v.isInfinite()) v.toLong().toString() else v.toString()
    else -> v.toString()
}

/** Editor do Clone Object (campos do Porymap: sprite, id local, objeto e mapa de destino). */
@Composable
internal fun CloneEditor(vm: MapsViewModel, sel: Int, e: ObjEvent) {
    var spritePicker by remember { mutableStateOf(false) }
    var mapPicker by remember { mutableStateOf(false) }
    val img = run { vm.spriteRev; vm.spriteOf(e.gfx, "") }
    val targetMap = cstr(e.raw?.get("target_map"))

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                Text("Clone Object", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Stepper("x", e.x, 0, 32767) { n -> vm.updateClone(sel, "x") { MapEvents.cloneSet(it, "x", n) } }
                Stepper("y", e.y, 0, 32767) { n -> vm.updateClone(sel, "y") { MapEvents.cloneSet(it, "y", n) } }
            }
        }
        TextBox("Local ID", e.localId, "LOCALID_MY_NPC") { t -> vm.updateClone(sel, "local") { MapEvents.cloneText(it, "local_id", t) } }
        PickerField("Sprite", e.gfx) { spritePicker = true }
        TextBox("Target Local ID", cstr(e.raw?.get("target_local_id")), "1") { t -> vm.updateClone(sel, "tid") { MapEvents.cloneText(it, "target_local_id", t) } }
        PickerField("Target Map", targetMap) { mapPicker = true }
        OutlinedButton(onClick = { vm.deleteObject(sel) }, modifier = Modifier.fillMaxWidth()) { Text("Remover objeto") }
    }

    if (spritePicker) {
        SpritePickerDialog(vm, 0, e.gfx, onPick = { id -> vm.updateClone(sel, "gfx") { MapEvents.cloneSet(it, "graphics_id", id) }; spritePicker = false }) { spritePicker = false }
    }
    if (mapPicker) {
        ListPickerDialog("Target Map", vm.mapNames, vm.mapNameOf(targetMap).orEmpty(), false, { name ->
            mapPicker = false
            vm.withMapConst(name) { c -> vm.updateClone(sel, "tmap") { MapEvents.cloneSet(it, "target_map", c) } }
        }) { mapPicker = false }
    }
}

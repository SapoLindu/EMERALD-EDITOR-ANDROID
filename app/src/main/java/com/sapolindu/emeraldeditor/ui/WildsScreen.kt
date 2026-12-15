package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.map.MapsViewModel
import com.sapolindu.emeraldeditor.map.WildData
import com.sapolindu.emeraldeditor.map.WildDoc
import com.sapolindu.emeraldeditor.map.WildField
import com.sapolindu.emeraldeditor.map.WildGroup
import com.sapolindu.emeraldeditor.map.WildInfo

private val WILD_W_SLOT = 44.dp
private val WILD_W_GROUP = 84.dp
private val WILD_W_SPECIES = 210.dp
private val WILD_W_LEVEL = 76.dp
private val WILD_W_CHANCE = 84.dp
private val WILD_W_RATIO = 56.dp
private val WILD_W_RATE = 64.dp

/** Área de transferência das tabelas (Copiar/Colar), a mesma enquanto o app estiver aberto, como no Porymap. */
private var wildClip by mutableStateOf<WildInfo?>(null)

/**
 * Modo Wilds: como a aba Wild Pokémon do Porymap de PC. Em cima o grupo do mapa (base label) e as abas dos tipos
 * de encontro (land_mons, water_mons...); embaixo a tabela Slot / Group / Species / Min Level / Max Level / Chance /
 * Ratio / Rate. Cada mudança entra no Desfazer e no Salvar (grava src/data/wild_encounters.json).
 */
@Composable
internal fun WildsScreen(vm: MapsViewModel) {
    Surface(Modifier.fillMaxSize()) {
        val doc = vm.wildDoc
        val msg = when {
            vm.view == null -> if (vm.mapBusy) "Carregando…" else "Abra um mapa na lista (botão Mapas) para editar os wilds."
            vm.wildLoading -> "Carregando ${WildData.PATH}…"
            doc == null -> vm.wildError.ifEmpty { "Não consegui carregar ${WildData.PATH}." }
            else -> null
        }
        if (msg != null || doc == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(msg.orEmpty(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(24.dp))
            }
            return@Surface
        }
        WildsBody(vm, doc)
    }
}

@Composable
private fun WildsBody(vm: MapsViewModel, doc: WildDoc) {
    @Suppress("UNUSED_VARIABLE")
    val rev = vm.wildRev // lido só para redesenhar quando algo muda
    val groups = vm.wildGroups()
    var groupSel by remember(vm.selected) { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<String?>(null) } // "group", "new", "del", "species:i", "min:i", "max:i", "rate"

    val gi = groupSel.coerceIn(0, maxOf(0, groups.size - 1))
    val g = groups.getOrNull(gi)
    val fi = tab.coerceIn(0, maxOf(0, doc.fields.size - 1))
    val f = doc.fields.getOrNull(fi)
    val info = if (g != null && f != null) g.tables[f.name] else null
    val species = remember(doc) { listOf(WildData.EMPTY_SPECIES) + doc.species }

    fun setTable(n: WildInfo?) {
        if (g == null || f == null) return
        vm.updateWilds(groups.mapIndexed { i, x -> if (i == gi) WildData.withTable(x, doc, f.name, n) else x })
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(vm.selected, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (g != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.weight(1f)) { PickerField("Grupo (base label)", g.label) { dialog = "group" } }
                    TextButton(onClick = { dialog = "new" }) { Text("+ Novo") }
                    TextButton(onClick = { dialog = "del" }) { Text("Excluir") }
                }
            } else {
                Text("Este mapa não tem encontros selvagens.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { dialog = "new" }) { Text("+ Criar grupo") }
            }
        }
        if (g != null && f != null) {
            ScrollableTabRow(selectedTabIndex = fi, edgePadding = 8.dp) {
                doc.fields.forEachIndexed { i, fld ->
                    val on = g.tables.containsKey(fld.name)
                    Tab(
                        selected = i == fi,
                        onClick = { tab = i },
                        text = { Text(if (on) fld.name else fld.name + "  +", maxLines = 1, modifier = Modifier.alpha(if (on) 1f else 0.5f)) },
                    )
                }
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (info == null) {
                    Text("Este grupo não tem a tabela ${f.name}.", style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { setTable(WildData.newInfo(f, doc)) }) { Text("+ Adicionar tabela ${f.name}") }
                } else {
                    val clip = wildClip
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { wildClip = info }) { Text("Copiar") }
                        if (clip != null) TextButton(onClick = { setTable(WildData.paste(f, doc, clip)) }) { Text("Colar") }
                        TextButton(onClick = { setTable(null) }) { Text("Remover tabela") }
                    }
                    WildTable(f, info) { dialog = it }
                }
            }
        }
    }

    val dlg = dialog
    if (dlg != null) {
        val kind = dlg.substringBefore(':')
        val slot = dlg.substringAfter(':', "").toIntOrNull() ?: -1
        val close = { dialog = null }
        when (kind) {
            "group" -> ListPickerDialog("Grupo", groups.map { it.label }, g?.label.orEmpty(), false,
                { picked -> groupSel = groups.indexOfFirst { it.label == picked }.coerceAtLeast(0); close() }) { close() }
            "species" -> if (info != null) ListPickerDialog("Slot $slot: espécie", species, info.mons.getOrNull(slot)?.species.orEmpty(), true,
                { sp -> setTable(info.copy(mons = info.mons.mapIndexed { i, m -> if (i == slot) m.copy(species = sp) else m })); close() }) { close() }
            "min" -> if (info != null && slot in info.mons.indices) {
                WildNumDialog("Slot $slot: Min Level", info.mons[slot].min, doc.minLevel, doc.maxLevel,
                    { v -> setTable(info.copy(mons = info.mons.mapIndexed { i, x -> if (i == slot) x.copy(min = v, max = maxOf(v, x.max)) else x })); close() }) { close() }
            }
            "max" -> if (info != null && slot in info.mons.indices) {
                WildNumDialog("Slot $slot: Max Level", info.mons[slot].max, doc.minLevel, doc.maxLevel,
                    { v -> setTable(info.copy(mons = info.mons.mapIndexed { i, x -> if (i == slot) x.copy(max = v, min = minOf(v, x.min)) else x })); close() }) { close() }
            }
            "rate" -> if (info != null) WildNumDialog("Encounter Rate", info.rate, 0, doc.maxRate,
                { v -> setTable(info.copy(rate = v)); close() }) { close() }
            "new" -> WildNewGroupDialog(vm, doc, g,
                { n -> vm.updateWilds(groups + n); groupSel = groups.size; close() }) { close() }
            "del" -> if (g != null) AlertDialog(
                onDismissRequest = { close() },
                title = { Text("Excluir grupo") },
                text = { Text("Excluir o grupo ${g.label} deste mapa? Dá para desfazer.") },
                confirmButton = { TextButton(onClick = { vm.updateWilds(groups.filterIndexed { i, _ -> i != gi }); groupSel = 0; close() }) { Text("Excluir") } },
                dismissButton = { TextButton(onClick = { close() }) { Text("Cancelar") } },
            )
        }
    }
}

/** A tabela do Porymap: Slot, Group (só se o tipo tem subgrupos), Species, Min Level, Max Level, Chance, Ratio, Rate. */
@Composable
private fun WildTable(f: WildField, info: WildInfo, onCell: (String) -> Unit) {
    val hasGroups = f.groups.isNotEmpty()
    val pct = remember(f) { WildData.percents(f) }
    val total = WILD_W_SLOT + (if (hasGroups) WILD_W_GROUP else 0.dp) + WILD_W_SPECIES + WILD_W_LEVEL * 2 + WILD_W_CHANCE + WILD_W_RATIO + WILD_W_RATE
    Box(Modifier.horizontalScroll(rememberScrollState())) {
        Column(Modifier.width(total)) {
            Row(Modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
                WildTextCell(WILD_W_SLOT, "Slot", true)
                if (hasGroups) WildTextCell(WILD_W_GROUP, "Group", true)
                WildTextCell(WILD_W_SPECIES, "Species", true)
                WildTextCell(WILD_W_LEVEL, "Min Level", true)
                WildTextCell(WILD_W_LEVEL, "Max Level", true)
                WildTextCell(WILD_W_CHANCE, "Chance", true)
                WildTextCell(WILD_W_RATIO, "Ratio", true)
                WildTextCell(WILD_W_RATE, "Rate", true)
            }
            info.mons.forEachIndexed { i, m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WildTextCell(WILD_W_SLOT, i.toString())
                    if (hasGroups) WildTextCell(WILD_W_GROUP, WildData.groupName(f, i))
                    WildEditCell(WILD_W_SPECIES, m.species) { onCell("species:$i") }
                    WildEditCell(WILD_W_LEVEL, m.min.toString()) { onCell("min:$i") }
                    WildEditCell(WILD_W_LEVEL, m.max.toString()) { onCell("max:$i") }
                    WildTextCell(WILD_W_CHANCE, String.format(java.util.Locale.US, "%.2f%%", pct.getOrElse(i) { 0.0 } * 100))
                    WildTextCell(WILD_W_RATIO, f.rates.getOrElse(i) { 0 }.toString())
                    if (i == 0) WildEditCell(WILD_W_RATE, info.rate.toString()) { onCell("rate") } else WildTextCell(WILD_W_RATE, "")
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun WildTextCell(w: Dp, text: String, bold: Boolean = false) {
    Text(
        text,
        modifier = Modifier.width(w).padding(horizontal = 6.dp, vertical = 10.dp),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun WildEditCell(w: Dp, text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(Modifier.width(w).padding(2.dp)) {
        Text(
            text.ifEmpty { "—" },
            modifier = Modifier.fillMaxWidth().clip(shape).border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), shape)
                .clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WildNumDialog(title: String, value: Int, lo: Int, hi: Int, onOk: (Int) -> Unit, onDismiss: () -> Unit) {
    var t by remember { mutableStateOf(value.toString()) }
    val n = t.toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = t,
                onValueChange = { s -> t = s.filter { it.isDigit() }.take(5) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = { Text("de $lo a $hi") },
            )
        },
        confirmButton = { TextButton(enabled = n != null, onClick = { onOk((n ?: value).coerceIn(lo, hi)) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Novo grupo: label único e quais tabelas criar (ou copiar as do grupo atual), como o diálogo do Porymap. */
@Composable
private fun WildNewGroupDialog(vm: MapsViewModel, doc: WildDoc, cur: WildGroup?, onOk: (WildGroup) -> Unit, onDismiss: () -> Unit) {
    var label by remember {
        val base = "g" + vm.selected
        var l = base
        var n = 2
        while (vm.wildLabelTaken(l)) { l = base + "_" + n; n++ }
        mutableStateOf(l)
    }
    var copy by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    val valid = Regex("[A-Za-z_][A-Za-z0-9_]*").matches(label) && !vm.wildLabelTaken(label)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Novo grupo de wild") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = label, onValueChange = { label = it.trim() }, singleLine = true,
                    label = { Text("Group Base Label") }, isError = !valid, modifier = Modifier.fillMaxWidth(),
                )
                if (!valid) Text("Use letras, números e _ ; e o nome não pode já existir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (cur != null) {
                    Row(Modifier.fillMaxWidth().clickable { copy = !copy }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(copy, onCheckedChange = { copy = it })
                        Text("Copiar do grupo atual", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text("Tabelas:", style = MaterialTheme.typography.labelMedium)
                doc.fields.forEach { fld ->
                    val on = if (copy && cur != null) cur.tables.containsKey(fld.name) else fld.name in picked
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !copy) { picked = if (on) picked - fld.name else picked + fld.name },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, onCheckedChange = { picked = if (on) picked - fld.name else picked + fld.name }, enabled = !copy)
                        Text(fld.name, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val tables = LinkedHashMap<String, WildInfo>()
                for (fld in doc.fields) {
                    if (copy && cur != null) {
                        val t = cur.tables[fld.name]
                        if (t != null) tables[fld.name] = t
                    } else if (fld.name in picked) {
                        tables[fld.name] = WildData.newInfo(fld, doc)
                    }
                }
                onOk(WildGroup(label, tables))
            }) { Text("Criar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

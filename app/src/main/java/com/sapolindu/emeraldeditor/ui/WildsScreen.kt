package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.DialogProperties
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
import androidx.compose.runtime.LaunchedEffect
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

    // vindo da busca por espécie: vai para o grupo e o tipo do resultado assim que o mapa carregar
    val focus = vm.wildFocus
    LaunchedEffect(focus, groups.map { it.label }) {
        if (focus != null) {
            val gIdx = groups.indexOfFirst { it.label == focus.first }
            if (gIdx >= 0) {
                groupSel = gIdx
                val fIdx = doc.fields.indexOfFirst { it.name == focus.second }
                if (fIdx >= 0) tab = fIdx
                vm.wildFocus = null
            }
        }
    }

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
                PickerField("Grupo (base label)", g.label) { dialog = "group" }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { dialog = "new" }, modifier = Modifier.weight(1f)) { Text("+ Novo grupo", maxLines = 1) }
                    OutlinedButton(onClick = { dialog = "del" }, modifier = Modifier.weight(1f)) { Text("Excluir grupo", maxLines = 1) }
                }
            } else {
                Text("Este mapa não tem encontros selvagens.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { dialog = "new" }) { Text("+ Criar grupo") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { dialog = "summary" }, enabled = info != null, modifier = Modifier.weight(1f)) { Text("Sumário", maxLines = 1) }
                OutlinedButton(onClick = { dialog = "search" }, modifier = Modifier.weight(1f)) { Text("Buscar", maxLines = 1) }
                OutlinedButton(onClick = { dialog = "config" }, modifier = Modifier.weight(1f)) { Text("JSON", maxLines = 1) }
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
                    val shape = RoundedCornerShape(12.dp)
                    Column(
                        Modifier.fillMaxWidth().clip(shape).border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), shape).padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(f.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Este grupo ainda não tem essa tabela de encontros (${f.rates.size} slots).",
                            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                        )
                        FilledTonalButton(onClick = { setTable(WildData.newInfo(f, doc)) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Adicionar tabela", maxLines = 1)
                        }
                    }
                } else {
                    val clip = wildClip
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { wildClip = info }, modifier = Modifier.weight(1f)) { Text("Copiar", maxLines = 1) }
                        if (clip != null) OutlinedButton(onClick = { setTable(WildData.paste(f, doc, clip)) }, modifier = Modifier.weight(1f)) { Text("Colar", maxLines = 1) }
                        OutlinedButton(onClick = { setTable(null) }, modifier = Modifier.weight(1f)) { Text("Remover", maxLines = 1) }
                    }
                    WildTable(vm, f, info) { dialog = it }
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
            "species" -> if (info != null) WildSpeciesPicker(vm, "Slot $slot: espécie", species, info.mons.getOrNull(slot)?.species.orEmpty(),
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
            "summary" -> if (info != null && f != null) WildSummaryDialog(vm, f, info, "${g?.label.orEmpty()} · ${f.name}") { close() }
            "search" -> WildSearchDialog(vm, doc,
                { hit ->
                    close()
                    vm.wildFocus = hit.group to hit.field
                    if (hit.map != vm.selected) vm.open(hit.map)
                }) { close() }
            "config" -> WildConfigDialog(doc, { nf -> vm.updateWildFields(nf); close() }) { close() }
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
private fun WildTable(vm: MapsViewModel, f: WildField, info: WildInfo, onCell: (String) -> Unit) {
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
                    WildSpeciesCell(vm, WILD_W_SPECIES, m.species) { onCell("species:$i") }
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
internal fun WildTextCell(w: Dp, text: String, bold: Boolean = false) {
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
        modifier = Modifier.fillMaxWidth(0.96f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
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

@Composable
internal fun WildIcon(vm: MapsViewModel, species: String, size: androidx.compose.ui.unit.Dp) {
    val image by produceState<ImageBitmap?>(null, species) { value = vm.wildIcon(species) }
    Box(Modifier.size(size)) {
        image?.let { Image(it, species, Modifier.fillMaxSize(), filterQuality = FilterQuality.None) }
    }
}

/** SPECIES_MR_MIME_GALARIAN -> "Mr Mime Galarian". */
internal fun wildPretty(species: String): String =
    species.removePrefix("SPECIES_").lowercase().split('_').filter { it.isNotEmpty() }
        .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }.ifEmpty { "(nenhum)" }

/** Célula da espécie: ícone do Pokémon ao lado do nome; toque abre o seletor. */
@Composable
private fun WildSpeciesCell(vm: MapsViewModel, w: Dp, species: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(Modifier.width(w).padding(2.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(shape).border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), shape)
                .clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WildIcon(vm, species, 32.dp)
            Column(Modifier.weight(1f)) {
                Text(wildPretty(species), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(species, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Escolha da espécie do slot: barra de busca em cima e uma tabela (Ícone / Espécie) com todas as espécies do projeto.
 * A busca acha pelo nome ou pela constante (ex.: "mime", "SPECIES_MR"); se não achar, dá para usar o texto digitado.
 */
@Composable
internal fun WildSpeciesPicker(vm: MapsViewModel, title: String, options: List<String>, current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val shown = remember(q, options) {
        val n = q.trim().uppercase().replace(' ', '_')
        if (n.isEmpty()) options else options.filter { it.contains(n) }
    }
    val typed = q.trim().uppercase().replace(' ', '_').let { if (it.isEmpty() || it.startsWith("SPECIES_")) it else "SPECIES_$it" }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(0.96f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = q, onValueChange = { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Buscar espécie") },
                    trailingIcon = { if (q.isNotEmpty()) TextButton(onClick = { q = "" }) { Text("Limpar") } },
                )
                Text("${shown.size} de ${options.size} espécies", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (typed.isNotEmpty() && typed !in options) {
                    TextButton(onClick = { onPick(typed) }) { Text("Usar “$typed”", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
                    WildTextCell(56.dp, "Ícone", true)
                    WildTextCell(200.dp, "Espécie", true)
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    items(shown, key = { it }) { sp ->
                        val sel = sp == current
                        Column {
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                                    .clickable { onPick(sp) }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) { WildIcon(vm, sp, 40.dp) }
                                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                                    Text(wildPretty(sp), style = MaterialTheme.typography.bodyMedium, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(sp, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

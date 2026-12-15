package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.sapolindu.emeraldeditor.map.MapsViewModel
import com.sapolindu.emeraldeditor.map.WildData
import com.sapolindu.emeraldeditor.map.WildDoc
import com.sapolindu.emeraldeditor.map.WildField
import com.sapolindu.emeraldeditor.map.WildInfo
import kotlin.math.ceil
import kotlin.math.roundToInt

private val WILD_COLORS = listOf(
    0xFF4E79A7, 0xFFF28E2B, 0xFFE15759, 0xFF76B7B2, 0xFF59A14F, 0xFFEDC948,
    0xFFB07AA1, 0xFFFF9DA7, 0xFF9C755F, 0xFFBAB0AC, 0xFF1F77B4, 0xFF8CD17D,
).map { Color(it) }

private fun pct(v: Double): String = String.format(java.util.Locale.US, "%.2f%%", v * 100)

private fun lvText(a: Int, b: Int): String = if (a == b) "Lv $a" else "Lv $a–$b"

private val IDENT = Regex("[A-Za-z_][A-Za-z0-9_]*")

// ═════════════════════════════════════════════════════════════════════════════════════════════════
// Sumário (Summary Chart do Porymap): distribuição de espécies e de níveis da tabela aberta
// ═════════════════════════════════════════════════════════════════════════════════════════════════

/**
 * Sumário da tabela aberta, como a janela "Wild Pokémon Summary" do Porymap. Aba Espécies: quanto cada espécie ocupa
 * de um encontro (barra + tabela, um bloco por subgrupo). Aba Níveis: a chance de cada nível, empilhada por espécie,
 * ou só de uma espécie (modo individual).
 */
@Composable
internal fun WildSummaryDialog(vm: MapsViewModel, f: WildField, info: WildInfo, title: String, onDismiss: () -> Unit) {
    val stats = remember(f, info) { WildData.stats(f, info) }
    // a mesma cor para a mesma espécie nas duas abas: da mais comum para a menos
    val order = remember(stats) {
        val tot = LinkedHashMap<String, Double>()
        for (b in stats.values) for ((sp, st) in b) tot[sp] = (tot[sp] ?: 0.0) + st.chance
        tot.entries.sortedByDescending { it.value }.map { it.key }
    }
    val colors = remember(order) { order.withIndex().associate { (i, sp) -> sp to WILD_COLORS[i % WILD_COLORS.size] } }
    var tab by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(0.96f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("Sumário · $title", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Espécies", maxLines = 1) })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Níveis", maxLines = 1) })
                }
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 470.dp).verticalScroll(rememberScrollState()).padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (order.isEmpty()) Text("A tabela não tem slots.", style = MaterialTheme.typography.bodyMedium)
                    else if (tab == 0) SpeciesDistribution(vm, stats, colors)
                    else LevelDistribution(vm, stats, order, colors)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

@Composable
private fun SpeciesDistribution(vm: MapsViewModel, stats: Map<String, Map<String, WildData.SpeciesStat>>, colors: Map<String, Color>) {
    for ((group, bucket) in stats) {
        val list = bucket.values.sortedByDescending { it.chance }
        val total = list.sumOf { it.chance }
        if (group.isNotEmpty()) Text(group, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        if (list.isEmpty() || total <= 0.0) {
            Text("Sem chance definida.", style = MaterialTheme.typography.bodySmall)
            continue
        }
        Row(Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(6.dp))) {
            for (st in list) {
                if (st.chance <= 0.0) continue
                val c = colors[st.species] ?: Color.Gray
                Box(Modifier.weight(st.chance.toFloat()).fillMaxHeight().background(c), contentAlignment = Alignment.Center) {
                    if (st.chance / total >= 0.1) {
                        Text(
                            pct(st.chance), fontSize = 10.sp, maxLines = 1,
                            color = if (c.luminance() > 0.55f) Color.Black else Color.White,
                        )
                    }
                }
            }
        }
        for (st in list) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(colors[st.species] ?: Color.Gray))
                WildIcon(vm, st.species, 28.dp)
                Text(wildPretty(st.species), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(pct(st.chance), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            }
        }
        HorizontalDivider()
    }
}

private val LEVEL_CHART_H = 150

@Composable
private fun LevelDistribution(
    vm: MapsViewModel,
    stats: Map<String, Map<String, WildData.SpeciesStat>>,
    order: List<String>,
    colors: Map<String, Color>,
) {
    val groups = stats.keys.toList()
    var gSel by remember(groups) { mutableStateOf(groups.firstOrNull().orEmpty()) }
    var individual by remember { mutableStateOf(false) }
    var spSel by remember { mutableStateOf("") }
    var selLevel by remember { mutableIntStateOf(-1) }
    var dlg by remember { mutableStateOf("") } // "group" | "species"

    val bucket = stats[gSel].orEmpty()
    val here = order.filter { bucket.containsKey(it) }
    val sp = if (bucket.containsKey(spSel)) spSel else here.firstOrNull().orEmpty()
    val shown = if (individual && sp.isNotEmpty()) listOf(sp) else here

    if (groups.size > 1) PickerField("Grupo", gSel) { dlg = "group" }
    Row(
        Modifier.fillMaxWidth().clickable { individual = !individual },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(individual, onCheckedChange = { individual = it })
        Text("Modo individual (só uma espécie)", style = MaterialTheme.typography.bodyMedium)
    }
    if (individual && sp.isNotEmpty()) PickerField("Espécie", wildPretty(sp)) { dlg = "species" }

    // nível -> (espécie, valor): no modo individual o valor é relativo à espécie; senão, a chance em um encontro
    val levelLo = shown.minOfOrNull { s -> bucket[s]?.levels?.keys?.minOrNull() ?: Int.MAX_VALUE } ?: Int.MAX_VALUE
    val levelHi = shown.maxOfOrNull { s -> bucket[s]?.levels?.keys?.maxOrNull() ?: Int.MIN_VALUE } ?: Int.MIN_VALUE
    if (shown.isEmpty() || levelLo > levelHi) {
        Text("Sem níveis para mostrar.", style = MaterialTheme.typography.bodySmall)
    } else {
        val data = HashMap<Int, List<Pair<String, Double>>>()
        for (l in levelLo..levelHi) {
            data[l] = shown.mapNotNull { s ->
                val st = bucket[s] ?: return@mapNotNull null
                val v = st.levels[l] ?: return@mapNotNull null
                if (v <= 0.0) null else s to (if (individual && st.chance > 0.0) v / st.chance else v)
            }
        }
        val maxTotal = data.values.maxOfOrNull { seg -> seg.sumOf { it.second } } ?: 0.0
        val yMax = maxOf(0.05, ceil(maxTotal * 100.0 / 5.0) * 5.0 / 100.0)
        Row(Modifier.fillMaxWidth()) {
            Column(
                Modifier.height((LEVEL_CHART_H + 18).dp).width(40.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("${(yMax * 100).roundToInt()}%", fontSize = 10.sp)
                Text("0%", fontSize = 10.sp, modifier = Modifier.padding(bottom = 18.dp))
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for (l in levelLo..levelHi) {
                    val segs = data[l].orEmpty()
                    Column(
                        Modifier.width(26.dp)
                            .background(if (selLevel == l) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                            .clickable { selLevel = if (selLevel == l) -1 else l },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Column(
                            Modifier.width(20.dp).height(LEVEL_CHART_H.dp),
                            verticalArrangement = Arrangement.Bottom,
                        ) {
                            for ((s, v) in segs) {
                                Box(
                                    Modifier.fillMaxWidth()
                                        .height(maxOf(0.5f, (v / yMax * LEVEL_CHART_H).toFloat()).dp)
                                        .background(colors[s] ?: Color.Gray),
                                )
                            }
                        }
                        Text(l.toString(), fontSize = 10.sp, maxLines = 1, modifier = Modifier.height(18.dp))
                    }
                }
            }
        }
        val sl = selLevel
        if (sl in levelLo..levelHi) {
            val segs = data[sl].orEmpty()
            Text(
                if (segs.isEmpty()) "Lv $sl: nenhuma chance."
                else "Lv $sl: " + segs.joinToString(" · ") { (s, v) -> "${wildPretty(s)} ${pct(v)}" },
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Text("Toque em um nível para ver os valores.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider()
        for (s in shown) {
            val st = bucket[s] ?: continue
            val lo = st.levels.keys.minOrNull()
            val hi = st.levels.keys.maxOrNull()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(colors[s] ?: Color.Gray))
                WildIcon(vm, s, 28.dp)
                Text(wildPretty(s), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (lo != null && hi != null) lvText(lo, hi) else "—", style = MaterialTheme.typography.bodySmall)
                Text(pct(st.chance), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            }
        }
    }

    when (dlg) {
        "group" -> ListPickerDialog("Grupo", groups, gSel, false, { gSel = it; selLevel = -1; dlg = "" }) { dlg = "" }
        "species" -> ListPickerDialog("Espécie", here, sp, false, { spSel = it; selLevel = -1; dlg = "" }) { dlg = "" }
    }
}

// ═════════════════════════════════════════════════════════════════════════════════════════════════
// Busca por espécie (Species Search): em que mapas, grupos e tipos a espécie aparece
// ═════════════════════════════════════════════════════════════════════════════════════════════════

/** Escolhe uma espécie e lista onde ela aparece em todos os mapas; tocar num resultado abre aquela tabela. */
@Composable
internal fun WildSearchDialog(vm: MapsViewModel, doc: WildDoc, onOpen: (WildData.SearchHit) -> Unit, onDismiss: () -> Unit) {
    val all = remember(vm.wildRev) { vm.wildAllGroups() }
    val options = remember(doc, all) {
        doc.species.ifEmpty {
            all.flatMap { (_, gs) -> gs.flatMap { g -> g.tables.values.flatMap { t -> t.mons.map { it.species } } } }
                .filter { it != WildData.EMPTY_SPECIES }.distinct().sorted()
        }
    }
    var species by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var byChance by remember { mutableStateOf(false) }
    val hits = remember(all, species) { if (species.isEmpty()) emptyList() else WildData.search(all, doc, species) }
    val sorted = if (byChance) hits.sortedByDescending { it.chance } else hits

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(0.96f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("Buscar espécie") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PickerField("Espécie", if (species.isEmpty()) "" else "${wildPretty(species)}  ($species)") { picking = true }
                if (species.isEmpty()) {
                    Text("Escolha uma espécie para ver em quais mapas ela aparece.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${sorted.size} resultado(s)", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = { byChance = false }) { Text(if (byChance) "Por mapa" else "Por mapa ✓") }
                        TextButton(onClick = { byChance = true }) { Text(if (byChance) "Por chance ✓" else "Por chance") }
                    }
                    HorizontalDivider()
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                        items(sorted) { hit ->
                            Column(Modifier.fillMaxWidth().clickable { onOpen(hit) }.padding(vertical = 6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(hit.map, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(pct(hit.chance), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    "${hit.group} · ${hit.field} · slot ${hit.slots.joinToString(",")} · ${lvText(hit.minLevel, hit.maxLevel)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
    if (picking) WildSpeciesPicker(vm, "Espécie", options, species, { species = it; picking = false }) { picking = false }
}

// ═════════════════════════════════════════════════════════════════════════════════════════════════
// Configure JSON: tipos de encontro (fields), slots, chances e subgrupos
// ═════════════════════════════════════════════════════════════════════════════════════════════════

/** Todo slot de um tipo com subgrupos precisa estar em um; os soltos vão para o primeiro. */
private fun normalizeField(f: WildField): WildField {
    if (f.groups.isEmpty()) return f
    val first = f.groups.keys.first()
    val clean = f.groups.mapValues { (_, v) -> v.filter { it in f.rates.indices }.distinct() }
    val assigned = clean.values.flatten().toSet()
    val missing = f.rates.indices.filter { it !in assigned }
    return f.copy(groups = clean.mapValues { (k, v) -> if (k == first) (v + missing).sorted() else v.sorted() })
}

/**
 * Configure JSON do Porymap: escolhe o tipo, muda a chance relativa de cada slot, soma/tira slots, cria ou apaga tipos
 * e subgrupos (old_rod, good_rod...). Só vale ao confirmar e afeta todos os mapas; a gravação é no Salvar.
 */
@Composable
internal fun WildConfigDialog(doc: WildDoc, onOk: (List<WildField>) -> Unit, onDismiss: () -> Unit) {
    var fields by remember { mutableStateOf(doc.fields) }
    var idx by remember { mutableIntStateOf(0) }
    var dlg by remember { mutableStateOf("") } // "pick" | "new" | "newgroup" | "delgroup" | "slotgroup:i"

    val cur = fields.getOrNull(idx.coerceIn(0, maxOf(0, fields.size - 1)))
    val ci = idx.coerceIn(0, maxOf(0, fields.size - 1))

    fun edit(change: (WildField) -> WildField) {
        fields = fields.mapIndexed { i, x -> if (i == ci) change(x) else x }
    }

    val oldNames = doc.fields.map { it.name }
    val newNames = fields.map { it.name }
    val removed = oldNames.filter { it !in newNames }
    val added = newNames.filter { it !in oldNames }
    val resized = fields.filter { n -> doc.fields.firstOrNull { it.name == n.name }?.let { it.rates.size != n.rates.size } == true }.map { it.name }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(0.96f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("Configurar JSON") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Tipos de encontro e chances dos slots. Afeta todos os mapas, não só o atual; grava ao tocar em Salvar.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (cur != null) PickerField("Tipo (field)", cur.name) { dlg = "pick" }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { dlg = "new" }, modifier = Modifier.weight(1f)) { Text("+ Novo tipo", maxLines = 1) }
                    OutlinedButton(
                        enabled = cur != null && fields.size > 1,
                        onClick = { fields = fields.filterIndexed { i, _ -> i != ci }; idx = 0 },
                        modifier = Modifier.weight(1f),
                    ) { Text("Apagar tipo", maxLines = 1) }
                }
                if (cur != null) {
                    HorizontalDivider()
                    val pcts = WildData.percents(cur)
                    cur.rates.forEachIndexed { i, rate ->
                        var t by remember(cur.name, i, cur.rates.size) { mutableStateOf(rate.toString()) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Slot $i", Modifier.width(46.dp), style = MaterialTheme.typography.bodySmall)
                            if (cur.groups.isNotEmpty()) {
                                val gname = cur.groups.entries.firstOrNull { i in it.value }?.key.orEmpty()
                                OutlinedButton(
                                    onClick = { dlg = "slotgroup:$i" },
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier.width(104.dp),
                                ) { Text(gname.ifEmpty { "—" }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp) }
                            }
                            OutlinedTextField(
                                value = t,
                                onValueChange = { s ->
                                    t = s.filter { it.isDigit() }.take(4)
                                    val n = t.toIntOrNull()
                                    if (n != null && n in 1..9999) {
                                        edit { f -> f.copy(rates = f.rates.mapIndexed { j, r -> if (j == i) n else r }) }
                                    }
                                },
                                singleLine = true,
                                isError = t.toIntOrNull()?.let { it !in 1..9999 } ?: true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            Text(pct(pcts.getOrElse(i) { 0.0 }), Modifier.width(62.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = cur.rates.size > 1,
                            onClick = {
                                edit { f ->
                                    val last = f.rates.lastIndex
                                    f.copy(rates = f.rates.dropLast(1), groups = f.groups.mapValues { (_, v) -> v.filter { it != last } })
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("− Slot", maxLines = 1) }
                        OutlinedButton(
                            onClick = {
                                edit { f ->
                                    val n = f.rates.size
                                    val g0 = f.groups.entries.firstOrNull { (n - 1) in it.value }?.key ?: f.groups.keys.firstOrNull()
                                    f.copy(
                                        rates = f.rates + 1,
                                        groups = if (g0 == null) f.groups else f.groups.mapValues { (k, v) -> if (k == g0) v + n else v },
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("+ Slot", maxLines = 1) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { dlg = "newgroup" }, modifier = Modifier.weight(1f)) { Text("+ Subgrupo", maxLines = 1) }
                        OutlinedButton(enabled = cur.groups.isNotEmpty(), onClick = { dlg = "delgroup" }, modifier = Modifier.weight(1f)) { Text("Apagar subgrupo", maxLines = 1) }
                    }
                    HorizontalDivider()
                    val totals = WildData.totals(cur)
                    Text(
                        if (cur.groups.isEmpty()) "Total: ${totals.firstOrNull()?.second ?: 0}"
                        else "Totais: " + totals.joinToString(", ") { "${it.second} (${it.first})" },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (cur.groups.isEmpty() && (totals.firstOrNull()?.second ?: 0) > 255) {
                        Text("Aviso: o total passa de 255 (limite de um u8).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Text(
                        "Os números são relativos ao total; a chance real aparece na coluna da direita.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (added.isNotEmpty()) Text("Tipos novos: ${added.joinToString()}", style = MaterialTheme.typography.labelMedium)
                if (resized.isNotEmpty()) Text("Muda o número de slots em todos os mapas: ${resized.joinToString()}", style = MaterialTheme.typography.labelMedium)
                if (removed.isNotEmpty()) Text("Vai apagar as tabelas de todos os mapas: ${removed.joinToString()}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = { onOk(fields.map { normalizeField(it) }) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )

    val kind = dlg.substringBefore(':')
    val slot = dlg.substringAfter(':', "").toIntOrNull() ?: -1
    val close = { dlg = "" }
    when (kind) {
        "pick" -> ListPickerDialog("Tipo (field)", fields.map { it.name }, cur?.name.orEmpty(), false,
            { picked -> idx = fields.indexOfFirst { it.name == picked }.coerceAtLeast(0); close() }) { close() }
        "new" -> WildNameDialog("Novo tipo de encontro", "Nome do tipo (ex.: headbutt_mons)", fields.map { it.name }, "Cria com 1 slot (chance 100).",
            { n -> fields = fields + WildField(n, listOf(100), emptyMap()); idx = fields.size - 1; close() }) { close() }
        "newgroup" -> if (cur != null) WildNameDialog("Novo subgrupo", "Nome (ex.: super_rod)", cur.groups.keys.toList(),
            if (cur.groups.isEmpty()) "Os slots atuais vão para este subgrupo." else "Depois escolha o subgrupo de cada slot.",
            { n ->
                edit { f ->
                    if (f.groups.isEmpty()) f.copy(groups = linkedMapOf(n to f.rates.indices.toList()))
                    else f.copy(groups = LinkedHashMap(f.groups).also { it[n] = emptyList() })
                }
                close()
            }) { close() }
        "delgroup" -> if (cur != null) ListPickerDialog("Apagar subgrupo", cur.groups.keys.toList(), "", false,
            { picked ->
                edit { f ->
                    val rest = f.groups.filterKeys { it != picked }
                    if (rest.isEmpty()) f.copy(groups = emptyMap())
                    else {
                        val moved = f.groups[picked].orEmpty()
                        val first = rest.keys.first()
                        f.copy(groups = LinkedHashMap(rest.mapValues { (k, v) -> if (k == first) (v + moved).sorted() else v }))
                    }
                }
                close()
            }) { close() }
        "slotgroup" -> if (cur != null && slot in cur.rates.indices) ListPickerDialog("Subgrupo do slot $slot", cur.groups.keys.toList(),
            cur.groups.entries.firstOrNull { slot in it.value }?.key.orEmpty(), false,
            { picked ->
                edit { f ->
                    f.copy(groups = LinkedHashMap(f.groups.mapValues { (k, v) ->
                        val w = v.filter { it != slot }
                        if (k == picked) (w + slot).sorted() else w
                    }))
                }
                close()
            }) { close() }
    }
}

/** Pede um nome (identificador C) que ainda não exista em [taken]. */
@Composable
private fun WildNameDialog(title: String, label: String, taken: List<String>, hint: String, onOk: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    val valid = IDENT.matches(name) && name !in taken
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.trim() }, singleLine = true,
                    label = { Text(label) }, isError = name.isNotEmpty() && !valid, modifier = Modifier.fillMaxWidth(),
                )
                if (name.isNotEmpty() && !valid) {
                    Text("Use letras, números e _ ; e o nome não pode já existir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onOk(name) }) { Text("Criar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

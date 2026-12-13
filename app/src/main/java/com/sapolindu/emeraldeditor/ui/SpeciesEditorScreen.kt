package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.species.EGG_GROUPS
import com.sapolindu.emeraldeditor.species.EV_KEYS
import com.sapolindu.emeraldeditor.species.EV_LABELS
import com.sapolindu.emeraldeditor.species.Evo
import com.sapolindu.emeraldeditor.species.EvoCond
import com.sapolindu.emeraldeditor.species.GROWTH_RATES
import com.sapolindu.emeraldeditor.species.LvlMove
import com.sapolindu.emeraldeditor.species.STAT_KEYS
import com.sapolindu.emeraldeditor.species.STAT_LABELS
import com.sapolindu.emeraldeditor.species.Species
import com.sapolindu.emeraldeditor.species.SpeciesViewModel

/** Tela 2 de Pokémon: editor da espécie. Mesmos campos do editor do PC (sem o editor de sprite). */
@Composable
fun SpeciesEditorScreen(vm: SpeciesViewModel, d: Species, dirty: Boolean, onBack: () -> Unit) {
    var sprites by remember(d.id) { mutableStateOf(false) }
    if (sprites) { SpritesTab(vm, d) { sprites = false }; return }
    fun setF(key: String, v: String) { vm.draft = d.copy(f = d.f + (key to v)) }
    fun ed(key: String) = key in d.ed
    fun f(key: String) = d.f[key].orEmpty()
    val L = vm.lists

    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onBack) { Text("← Voltar") }
        Spacer(Modifier.weight(1f))
        TextButton({ vm.save() }, enabled = dirty && !vm.busy && d.locked.isEmpty()) { Text("Salvar") }
    }
    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (vm.message.isNotEmpty()) Text(vm.message, color = MaterialTheme.colorScheme.primary)

    Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(bottom = 32.dp)) {
        // ---- cabeçalho
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val icon by produceState<ImageBitmap?>(null, d.id) { value = vm.icon(d.id) }
            Column(Modifier.size(64.dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
                icon?.let { Image(it, d.name, Modifier.size(64.dp), filterQuality = FilterQuality.None) }
            }
            Column {
                Text("${dexLabel(d)} ${d.name}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("${d.id} · índice ${d.index}", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (d.locked.isNotEmpty()) Note(d.locked, error = true)
        Button({ sprites = true }, Modifier.fillMaxWidth()) { Text("Sprites, paletas, Dex e posição") }
        DeleteSpeciesButton(vm, d)

        // ---- Status
        Section("Status")
        for (i in STAT_KEYS.indices step 2) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (j in i..i + 1) {
                    val k = STAT_KEYS[j]
                    Box2(Modifier.weight(1f)) {
                        if (ed(k)) NumField(STAT_LABELS[j], f(k), 255) { setF(k, it) } else ReadOnly(STAT_LABELS[j], f(k))
                    }
                }
            }
        }
        Text("Total: ${d.total}", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))

        // ---- Tipos
        Section("Tipos")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box2(Modifier.weight(1f)) {
                if (ed("type1")) ConstPicker("type1", f("type1"), L["types"].orEmpty()) { setF("type1", it) } else ReadOnly("type1", f("type1"))
            }
            Box2(Modifier.weight(1f)) {
                if (ed("type2")) ConstPicker("type2", f("type2"), L["types"].orEmpty()) { setF("type2", it) } else ReadOnly("type2", f("type2"))
            }
        }
        if ("type1" !in d.ed) Note(".types fora do padrão neste .h: somente leitura.")

        // ---- Captura e experiência
        Section("Captura e experiência")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box2(Modifier.weight(1f)) {
                if (ed("catchRate")) NumField("catchRate", f("catchRate"), 255) { setF("catchRate", it) } else ReadOnly("catchRate", f("catchRate"))
            }
            Box2(Modifier.weight(1f)) {
                if (ed("expYield")) NumField("baseExp", f("expYield"), 65535) { setF("expYield", it) } else ReadOnly("baseExp", f("expYield"))
            }
        }

        // ---- EVs
        Section("EVs")
        for (i in EV_KEYS.indices step 2) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (j in i..i + 1) {
                    val k = EV_KEYS[j]
                    Box2(Modifier.weight(1f)) {
                        if (ed(k)) NumField(EV_LABELS[j], f(k), 3) { setF(k, it) } else ReadOnly(EV_LABELS[j], f(k))
                    }
                }
            }
        }

        // ---- Itens
        Section("Itens")
        for (k in listOf("itemCommon", "itemRare")) {
            Box2 {
                if (ed(k)) ConstPicker(k, f(k), L["items"].orEmpty()) { setF(k, it) } else ReadOnly(k, f(k))
            }
        }

        // ---- Gênero
        Section("Gênero")
        if (ed("genderRatio")) GenderEditor(f("genderRatio")) { setF("genderRatio", it) } else ReadOnly("genderRatio", f("genderRatio"))

        // ---- Ovo
        Section("Ovo")
        Box2 { if (ed("eggCycles")) NumField("eggCycles", f("eggCycles"), 255) { setF("eggCycles", it) } else ReadOnly("eggCycles", f("eggCycles")) }
        for (k in listOf("eggGroup1", "eggGroup2")) {
            Box2 { if (ed(k)) ConstPicker(k, f(k), EGG_GROUPS) { setF(k, it) } else ReadOnly(k, f(k)) }
        }

        // ---- Crescimento e felicidade
        Section("Crescimento e felicidade")
        Box2 { if (ed("growthRate")) ConstPicker("growthRate", f("growthRate"), GROWTH_RATES) { setF("growthRate", it) } else ReadOnly("growthRate", f("growthRate")) }
        Box2 {
            // aceita número ou constante (STANDARD_FRIENDSHIP)
            if (ed("friendship")) Field("friendship (número ou constante)", f("friendship")) { setF("friendship", it.trim()) } else ReadOnly("friendship", f("friendship"))
        }

        // ---- Habilidades
        Section("Habilidades")
        for ((k, label) in listOf("ability1" to "ability1", "ability2" to "ability2", "hiddenAbility" to "hiddenAbility")) {
            Box2 { if (ed(k)) ConstPicker(label, f(k), L["abilities"].orEmpty()) { setF(k, it) } else ReadOnly(label, f(k)) }
        }

        // ---- Evolução
        Section("Evolução")
        if ("evos" in d.ed) EvolutionEditor(vm, d) { vm.draft = d.copy(evos = it) }
        else Note("Evoluções fora do padrão (${d.evoNote}) Somente leitura.")

        // ---- Golpes por nível
        Section("Golpes por nível")
        val lvl = d.lvl
        if (lvl == null) {
            Note("Somente leitura: ${d.lvlNote}")
        } else {
            LevelUpEditor(vm, lvl) { vm.draft = d.copy(lvl = it) }
        }
        Text(
            "Ao salvar, os golpes ficam ordenados por nível.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )

        // ---- Pokédex
        Section("Pokédex")
        val dex = d.dex
        if (dex == null) Note("Pokédex indisponível.") else {
            Box2 {
                if (dex.catEd) Field("categoryName", dex.category) { vm.draft = d.copy(dex = dex.copy(category = it)) }
                else ReadOnly("categoryName", dex.category)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box2(Modifier.weight(1f)) {
                    if (dex.hEd) NumField("Altura (dm)", dex.height.toString(), 99999) { vm.draft = d.copy(dex = dex.copy(height = it.toInt())) }
                    else ReadOnly("Altura (dm)", dex.height.toString())
                }
                Box2(Modifier.weight(1f)) {
                    if (dex.wEd) NumField("Peso (hg)", dex.weight.toString(), 999999) { vm.draft = d.copy(dex = dex.copy(weight = it.toInt())) }
                    else ReadOnly("Peso (hg)", dex.weight.toString())
                }
            }
            Text(
                "= %.1f m · %.1f kg".format(dex.height / 10.0, dex.weight / 10.0),
                style = MaterialTheme.typography.bodySmall,
            )
            Box2 {
                if (dex.descEd) {
                    OutlinedTextField(
                        dex.desc, { vm.draft = d.copy(dex = dex.copy(desc = it)) }, Modifier.fillMaxWidth(),
                        label = { Text("Descrição (uma linha de texto por linha)") }, minLines = 4,
                    )
                } else ReadOnly("description", dex.desc.replace('\n', ' '))
            }
            if (dex.note.isNotEmpty()) Note(dex.note)
        }
    }
}

// ---------------------------------------------------------------- blocos do editor

@Composable
private fun Section(title: String) {
    Text(
        title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
    )
    HorizontalDivider()
}

@Composable
private fun Box2(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.padding(top = 8.dp)) { content() }
}

@Composable
private fun Note(text: String, error: Boolean = false) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) { Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun ReadOnly(label: String, value: String) {
    OutlinedTextField(
        value.ifEmpty { "—" }, {}, Modifier.fillMaxWidth(), readOnly = true, enabled = false,
        label = { Text("$label (leitura)") }, singleLine = true,
    )
}

/** Número inteiro de 0 a [max]; o texto vazio vale "ainda não mudou". */
@Composable
private fun NumField(label: String, value: String, max: Int, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        text,
        { s ->
            val digits = s.filter { it.isDigit() }.take(7)
            text = digits
            digits.toIntOrNull()?.let { onChange(minOf(it, max).toString()) }
        },
        modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        isError = text.isEmpty(),
    )
}

/** Constante do projeto (TYPE_*, ABILITY_*...): digite para filtrar a tabela ou toque numa opção. */
@Composable
internal fun ConstPicker(label: String, value: String, options: List<String>, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Column(modifier) {
        OutlinedTextField(
            value, { onChange(it.trim().uppercase()) },
            Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            label = { Text(label) }, singleLine = true,
            isError = options.isNotEmpty() && value !in options,
        )
        if (focused) {
            val shown = if (value in options || value.isBlank()) options else options.filter { it.contains(value) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 200.dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
                items(shown) {
                    Text(it, Modifier.fillMaxWidth().clickable { onChange(it); focus.clearFocus() }.padding(10.dp))
                    HorizontalDivider()
                }
            }
        }
    }
}

// ---------------------------------------------------------------- gênero

@Composable
private fun GenderEditor(value: String, onChange: (String) -> Unit) {
    val pct = Regex("""PERCENT_FEMALE\(\s*([0-9.]+)\s*\)""").find(value)?.groupValues?.get(1)
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(pct != null, { if (pct == null) onChange("PERCENT_FEMALE(50)") }, { Text("% fêmea") })
        FilterChip(value == "MON_MALE", { onChange("MON_MALE") }, { Text("Só macho") })
        FilterChip(value == "MON_FEMALE", { onChange("MON_FEMALE") }, { Text("Só fêmea") })
        FilterChip(value == "MON_GENDERLESS", { onChange("MON_GENDERLESS") }, { Text("Sem gênero") })
    }
    if (pct != null) {
        var text by remember(value) { mutableStateOf(pct ?: "") }
        OutlinedTextField(
            text,
            { s ->
                text = s
                if (Regex("^[0-9]+(\\.[0-9]+)?$").matches(s) && s.toDouble() <= 100.0) onChange("PERCENT_FEMALE($s)")
            },
            Modifier.fillMaxWidth().padding(top = 8.dp),
            label = { Text("Chance de fêmea (%)  ·  $value") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            isError = !(Regex("^[0-9]+(\\.[0-9]+)?$").matches(text) && text.toDouble() <= 100.0),
        )
    }
}

// ---------------------------------------------------------------- evoluções

@Composable
private fun EvolutionEditor(vm: SpeciesViewModel, d: Species, onChange: (List<Evo>) -> Unit) {
    val L = vm.lists
    val evos = d.evos
    fun upd(i: Int, e: Evo) = onChange(evos.toMutableList().also { it[i] = e })

    if (evos.isEmpty()) Text("Sem evolução.", style = MaterialTheme.typography.bodyMedium)
    evos.forEachIndexed { i, e ->
        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Evolução ${i + 1}", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    TextButton({ onChange(evos.filterIndexed { j, _ -> j != i }) }) {
                        Text("Remover", color = MaterialTheme.colorScheme.error)
                    }
                }
                Box2 { ConstPicker("Método", e.method, L["evoMethods"].orEmpty()) { upd(i, e.copy(method = it)) } }
                Box2 {
                    val options = when (e.method) {
                        "EVO_ITEM" -> L["items"].orEmpty()
                        "EVO_MOVE" -> L["moves"].orEmpty()
                        else -> emptyList()
                    }
                    Field("Parâmetro (nível, item, golpe...)", e.param, options) { upd(i, e.copy(param = it.trim())) }
                }
                Box2 { ConstPicker("Evolui para", e.species, L["species"].orEmpty()) { upd(i, e.copy(species = it)) } }

                e.conds.forEachIndexed { j, c ->
                    Text("Condição ${j + 1}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                    Box2 {
                        ConstPicker("Tipo", c.type, L["evoConds"].orEmpty()) { t ->
                            upd(i, e.copy(conds = e.conds.toMutableList().also { it[j] = c.copy(type = t) }))
                        }
                    }
                    Box2 {
                        ArgsField(c.args) { a ->
                            upd(i, e.copy(conds = e.conds.toMutableList().also { it[j] = c.copy(args = a) }))
                        }
                    }
                    TextButton({ upd(i, e.copy(conds = e.conds.filterIndexed { k, _ -> k != j })) }) { Text("Remover condição ${j + 1}") }
                }
                OutlinedButton(
                    { upd(i, e.copy(conds = e.conds + EvoCond("", listOf("")))) },
                    Modifier.padding(top = 8.dp),
                ) { Text("+ Condição") }
            }
        }
    }
    Button(
        { onChange(evos + Evo("EVO_LEVEL", "", "")) },
        Modifier.padding(top = 8.dp),
    ) { Text("+ Evolução") }
}

private fun parseArgs(t: String): List<String> = if (t.isBlank()) emptyList() else t.split(',').map { it.trim() }

/** Argumentos da condição, separados por vírgula (ex.: TIME_NIGHT). */
@Composable
private fun ArgsField(args: List<String>, onChange: (List<String>) -> Unit) {
    var text by remember { mutableStateOf(args.joinToString(", ")) }
    // se a lista mudou por outro motivo (remoção de uma condição acima), ressincroniza o texto
    LaunchedEffect(args) { if (parseArgs(text) != args) text = args.joinToString(", ") }
    OutlinedTextField(
        text, { text = it; onChange(parseArgs(it)) }, Modifier.fillMaxWidth(),
        label = { Text("Argumentos (separados por vírgula)") }, singleLine = true,
    )
}

// ---------------------------------------------------------------- golpes por nível

@Composable
private fun LevelUpEditor(vm: SpeciesViewModel, moves: List<LvlMove>, onChange: (List<LvlMove>) -> Unit) {
    val all = vm.lists["moves"].orEmpty()
    fun upd(i: Int, m: LvlMove) = onChange(moves.toMutableList().also { it[i] = m })

    if (moves.isEmpty()) Text("Nenhum golpe.", style = MaterialTheme.typography.bodyMedium)
    moves.forEachIndexed { i, m ->
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            NumField("Nv", m.level.toString(), 100, Modifier.width(84.dp)) { upd(i, m.copy(level = it.toInt())) }
            ConstPicker("Golpe", m.move, all, Modifier.weight(1f)) { upd(i, m.copy(move = it)) }
            TextButton({ onChange(moves.filterIndexed { j, _ -> j != i }) }) { Text("✕", color = MaterialTheme.colorScheme.error) }
        }
    }
    Button(
        { onChange(moves + LvlMove(moves.maxOfOrNull { it.level } ?: 1, "")) },
        Modifier.padding(top = 8.dp),
    ) { Text("+ Golpe") }
}

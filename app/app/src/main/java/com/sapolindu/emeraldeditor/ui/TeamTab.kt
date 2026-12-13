package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.trainers.*

private val NATURES = ("Hardy Lonely Brave Adamant Naughty Bold Docile Relaxed Impish Lax Timid Hasty Serious " +
    "Jolly Naive Modest Mild Quiet Bashful Rash Calm Gentle Sassy Careful Quirky").split(" ")

@Composable
internal fun TeamTab(vm: TrainersViewModel, d: Block) {
    var open by rememberSaveable { mutableStateOf(-1) }
    var deleting by remember { mutableStateOf<Int?>(null) }
    val team = d.parts.drop(1)
    fun update(new: List<List<String>>) { vm.draft = d.copy(parts = listOf(d.parts[0]) + new) }
    fun swap(a: Int, b: Int) {
        update(team.toMutableList().also { it[a] = team[b]; it[b] = team[a] })
        open = when (open) { a -> b; b -> a; else -> open }
    }

    deleting?.let { n ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Deletar ${team.getOrNull(n)?.head?.species.orEmpty()}?") },
            text = { Text("O Pokémon sai do time. Só grava no arquivo quando você tocar em Salvar.") },
            confirmButton = {
                TextButton({ update(team.filterIndexed { i, _ -> i != n }); open = -1; deleting = null }) { Text("Deletar") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancelar") } },
        )
    }

    LazyColumn(Modifier.imePadding(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(team.size) { n ->
            val m = team[n]
            Card(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().clickable { open = if (open == n) -1 else n }.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(if (open == n) "▾" else "▸")
                    MonIcon(vm, m.head.species, 40.dp)
                    Text("#${n + 1} ${m.head.species} Lv${m.get("Level").ifEmpty { "100" }}", Modifier.weight(1f))
                    OutlinedButton({ swap(n, n - 1) }, enabled = n > 0) { Text("↑") }
                    OutlinedButton({ swap(n, n + 1) }, enabled = n < team.lastIndex) { Text("↓") }
                    OutlinedButton({
                        update(team.toMutableList().also { it.add(n + 1, m) })
                        open = -1
                    }, enabled = team.size < 6) { Text("Copiar") }
                    OutlinedButton({ deleting = n }) { Text("✕", color = MaterialTheme.colorScheme.error) }
                }
                if (open == n) MonEditor(vm, m) { new -> update(team.toMutableList().also { it[n] = new }) }
            }
        }
        item {
            Button({ update(team + listOf(listOf("Pikachu", "Level: 5"))); open = team.size }, enabled = team.size < 6) {
                Text("Adicionar Pokémon (${team.size}/6)")
            }
        }
    }
}

@Composable
internal fun MonIcon(vm: TrainersViewModel, species: String, size: Dp) {
    val image by produceState<ImageBitmap?>(null, species, vm.lists) { value = vm.icon(species) }
    Box(Modifier.size(size)) {
        image?.let { Image(it, species, Modifier.fillMaxSize(), filterQuality = FilterQuality.None) }
    }
}

@Composable
internal fun MonEditor(vm: TrainersViewModel, m: List<String>, change: (List<String>) -> Unit) {
    val h = m.head
    fun list(k: String) = vm.lists[k].orEmpty()
    fun key(k: String, v: String) = change(m.set(k, v))
    fun number(v: String, max: Int) = v.filter { it.isDigit() }.take(3).toIntOrNull()?.coerceAtMost(max)?.toString().orEmpty()
    val gap = Arrangement.spacedBy(8.dp)

    Column(Modifier.padding(8.dp), verticalArrangement = gap) {
        Row(horizontalArrangement = gap) {
            MonIcon(vm, h.species, 72.dp)
            Column(Modifier.weight(1f), verticalArrangement = gap) {
                Picker("Species", h.species, list("species")) { change(m.setHead(h.copy(species = it))) }
                Field("Level", m.get("Level")) { key("Level", number(it, 100)) }
                Picker("Nature", m.nature, NATURES) { change(m.setNature(it)) }
                Choice("Shiny", if (m.get("Shiny") == "Yes") "Sim" else "Não", listOf("Sim", "Não")) {
                    key("Shiny", if (it == "Sim") "Yes" else "")
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = gap) {
                Field("Nickname", h.nick) { change(m.setHead(h.copy(nick = it.take(12)))) }
                Picker("Item segurado", h.item, list("items")) { change(m.setHead(h.copy(item = it))) }
                Picker("Ball", m.get("Ball"), list("balls")) { key("Ball", it) }
            }
            Column(Modifier.weight(1f), verticalArrangement = gap) {
                Choice("Gender", h.gender.ifEmpty { "—" }, listOf("—", "M", "F")) {
                    change(m.setHead(h.copy(gender = if (it == "—") "" else it)))
                }
                Picker("Ability", m.get("Ability"), list("abilities")) { key("Ability", it) }
                Field("Happiness (máx. 255)", m.get("Happiness")) { key("Happiness", number(it, 255)) }
            }
        }
        Section("Mecânicas especiais") {
            Row(horizontalArrangement = gap) {
                Box(Modifier.weight(1f)) { Picker("Tera Type (vazio = não usa)", m.get("Tera Type"), TYPES) { key("Tera Type", it) } }
                Box(Modifier.weight(1f)) {
                    Field("Dynamax Level (0 a 10)", m.get("Dynamax Level")) { key("Dynamax Level", number(it, 10)) }
                }
                Choice("Gigantamax", if (m.get("Gigantamax") == "Yes") "true" else "false", listOf("true", "false")) {
                    key("Gigantamax", if (it == "true") "Yes" else "")
                }
            }
        }
        Section("IVs") {
            val ivs = parseStats(m.get("IVs"))
            Stats(ivs, "31") { stat, v ->
                val n = number(v, 31).toIntOrNull()
                key("IVs", formatStats(if (n == null) ivs - stat else ivs + (stat to n)))
            }
        }
        Section("EVs") {
            val evs = parseStats(m.get("EVs"))
            val total = evs.values.sum()
            Text("Total: $total / 510", color = if (total > 510) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            LinearProgressIndicator(progress = { (total / 510f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Stats(evs, "0") { stat, v ->
                // o que ainda cabe no total, contando os outros status
                val room = (510 - (total - (evs[stat] ?: 0))).coerceIn(0, 252)
                val n = number(v, room).toIntOrNull()
                key("EVs", formatStats(if (n == null) evs - stat else evs + (stat to n)))
            }
        }
        Section("Golpes") {
            val learn = vm.levelUp.forSpecies(h.species).orEmpty()
            val possible = (learn + vm.teachable.forSpecies(h.species).orEmpty()).map { it.second }.distinct()
            val options = possible + list("moves").filterNot { it in possible }
            val auto = defaultMoves(learn, m.get("Level").toIntOrNull() ?: 100).filterNot { it in m.moves }
            for (g in 0 until 4) {
                Picker("Golpe ${g + 1}", m.moves.getOrElse(g) { "" }, options) { change(m.setMove(g, it)) }
            }
            if (m.moves.size < 4 && auto.isNotEmpty()) {
                Text("Vazios usam o padrão da espécie: " + auto.takeLast(4 - m.moves.size).joinToString(", "))
            }
        }
    }
}

private val TYPES = ("Normal Fire Water Electric Grass Ice Fighting Poison Ground Flying Psychic Bug Rock Ghost " +
    "Dragon Dark Steel Fairy Stellar").split(" ")

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    var shown by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ shown = !shown }) { Text((if (shown) "▲ " else "▼ ") + title) }
        if (shown) content()
    }
}

@Composable
private fun Stats(values: Map<String, Int>, default: String, onChange: (String, String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (stat in STATS) {
            Box(Modifier.weight(1f)) {
                Field("$stat (${values[stat] ?: default})", values[stat]?.toString().orEmpty()) { onChange(stat, it) }
            }
        }
    }
}

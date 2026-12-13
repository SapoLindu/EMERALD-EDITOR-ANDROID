package com.sapolindu.emeraldeditor.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.Alignment
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sapolindu.emeraldeditor.trainers.*

@Composable
fun TrainersScreen(uri: Uri, onExit: () -> Unit, vm: TrainersViewModel = viewModel()) {
    LaunchedEffect(uri) { if (vm.draft == null) vm.load(uri) }
    var query by remember { mutableStateOf("") }
    var discard by remember { mutableStateOf(false) }
    // "new" | "dup" | "del" | "rmdiff"
    var dialog by remember { mutableStateOf("") }
    val d = vm.draft
    val dirty = d != vm.original
    // variacoes ficam em outros arquivos e tem o proprio botao de salvar, mas sair com elas pendentes tambem pergunta
    val varsDirty = d != null && vm.varsDirty(d.id)
    // falas tambem tem botao proprio
    val speechDirty = d != null && vm.speechDirty(d.id)
    val back: () -> Unit = {
        if (d == null) onExit() else if (dirty || varsDirty || speechDirty) discard = true else vm.open(null)
    }
    BackHandler(onBack = back)

    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("Descartar alterações?") },
        confirmButton = { TextButton({ discard = false; d?.let { vm.varDiscard(it.id); vm.speechDiscard(it.id) }; vm.open(null) }) { Text("Descartar") } },
        dismissButton = { TextButton({ discard = false }) { Text("Continuar editando") } },
    )

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(back) { Text("← Voltar") }
            Spacer(Modifier.weight(1f))
            if (d == null) {
                TextButton({ dialog = "new" }, enabled = !vm.busy) { Text("+ Novo") }
                TextButton({ vm.reload() }, enabled = !vm.busy) { Text("Recarregar") }
            } else {
                // copiar e excluir mexem em varios arquivos: so com tudo salvo
                val clean = !dirty && !varsDirty && !speechDirty && !vm.busy
                TextButton({ dialog = "dup" }, enabled = clean) { Text("Duplicar") }
                TextButton({ dialog = "del" }, enabled = clean) {
                    Text("Excluir", color = if (clean) MaterialTheme.colorScheme.error else Color.Unspecified)
                }
                TextButton({ vm.save() }, enabled = dirty && !vm.busy && !d.locked) { Text("Salvar") }
            }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (vm.message.isNotEmpty()) Text(vm.message, color = MaterialTheme.colorScheme.primary)

        if (d == null) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Buscar trainer") })
            // um item por trainer (o Medio, ou o primeiro bloco); as outras dificuldades abrem la dentro
            val groups = vm.blocks.groupBy { it.id }.values
            val shown = groups.map { g -> g.firstOrNull { it.difficulty() == "Normal" } ?: g.first() }.filter { b ->
                query.isBlank() || listOf(b.id, b.parts[0].get("Name"), b.parts[0].get("Class"))
                    .any { it.contains(query.trim(), ignoreCase = true) }
            }
            LazyColumn {
                items(shown, key = { it.id }) { b ->
                    val h = b.parts[0]
                    val diffs = groups.first { it.first().id == b.id }.map { diffLabel(it.difficulty()) }
                    ListItem(
                        headlineContent = { Text("${h.get("Name")} · ${h.get("Class")}") },
                        supportingContent = { Text("${b.id} · ${b.parts.size - 1} Pokémon · ${diffs.joinToString("/")}") },
                        modifier = Modifier.clickable { vm.open(b) },
                    )
                }
            }
        } else {
            Editor(vm, d, dirty) { dialog = it }
        }
    }

    when (dialog) {
        "new" -> NewTrainerDialog(vm, null) { dialog = "" }
        "dup" -> d?.let { NewTrainerDialog(vm, it.id) { dialog = "" } }
        "del" -> d?.let {
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text("Excluir ${it.id}?") },
                text = {
                    Text(
                        "Remove todos os blocos (Fácil, Médio e Difícil) do .party, o #define de opponents.h " +
                            "(o número vira slot livre) e as variações e música própria deste trainer.\n\n" +
                            "Antes eu confiro se algum script ou arquivo do projeto ainda usa o ID; se usar, não excluo."
                    )
                },
                confirmButton = { TextButton({ dialog = ""; vm.deleteTrainer(it.id) }) { Text("Excluir") } },
                dismissButton = { TextButton({ dialog = "" }) { Text("Cancelar") } },
            )
        }
        "rmdiff" -> d?.let {
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text("Remover ${diffLabel(it.difficulty())}?") },
                text = { Text("O time dessa dificuldade sai do .party agora. O Médio continua como está.") },
                confirmButton = { TextButton({ dialog = ""; vm.removeDifficulty() }) { Text("Remover") } },
                dismissButton = { TextButton({ dialog = "" }) { Text("Cancelar") } },
            )
        }
    }
}

@Composable
private fun NewTrainerDialog(vm: TrainersViewModel, dupFrom: String?, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { vm.loadOpp() }
    var id by remember { mutableStateOf(if (dupFrom == null) "TRAINER_" else "") }
    var touched by remember { mutableStateOf(false) }
    val suggestion = dupFrom?.let { vm.dupSuggestion(it) }
    LaunchedEffect(suggestion) { if (suggestion != null && !touched) id = suggestion }
    val check = checkNewId(id.trim(), vm.opp, vm.existingIds())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (dupFrom == null) "Novo trainer" else "Duplicar $dupFrom") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    id, { id = it.uppercase(); touched = true }, Modifier.fillMaxWidth(),
                    label = { Text("ID (ex: TRAINER_FOO_1)") }, singleLine = true,
                )
                Text(check.text, color = if (check.ok) Color(0xFF43A047) else MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton({ onDismiss(); vm.createTrainer(id.trim(), dupFrom) }, enabled = check.ok && !vm.busy) {
                Text(if (dupFrom == null) "Criar" else "Duplicar")
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

private val TABS = listOf("Geral", "Time", "IA", "Música", "Variações", "Falas", "Imagens", "Import/Export")

@Composable
private fun Editor(vm: TrainersViewModel, d: Block, dirty: Boolean, openDialog: (String) -> Unit) {
    fun part(i: Int, p: List<String>) {
        vm.draft = d.copy(parts = d.parts.toMutableList().also { it[i] = p })
    }
    fun list(k: String) = vm.lists[k].orEmpty()
    val h = d.parts[0]
    fun set(k: String, v: String) = part(0, h.set(k, v))
    var tab by rememberSaveable { mutableStateOf(0) }

    Text(d.id + if (d.locked) " (somente leitura: comentário ou #if)" else "")
    // dificuldades: tocar numa que existe abre o time dela; "+" cria copiando o Medio
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val kin = vm.blocks.filter { it.id == d.id && it.file == d.file }
        val blocked = "Salve ou descarte as alterações antes de trocar de dificuldade."
        for (diff in listOf("Easy", "Normal", "Hard")) {
            val has = kin.any { it.difficulty() == diff }
            FilterChip(
                selected = d.difficulty() == diff,
                onClick = {
                    if (dirty || vm.busy) vm.message = blocked
                    else if (has) vm.switchDifficulty(diff) else vm.addDifficulty(diff)
                },
                label = { Text(if (has) diffLabel(diff) else "+ ${diffLabel(diff)}") },
            )
        }
        if (d.difficulty() != "Normal") TextButton({ openDialog("rmdiff") }, enabled = !dirty && !vm.busy) { Text("Remover ${diffLabel(d.difficulty())}") }
    }
    ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
        TABS.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
    }
    when (tab) {
        0 -> General(vm, h, ::set)
        1 -> TeamTab(vm, d)
        2 -> AiTab(vm.aiFlags, h.get("AI")) { set("AI", it) }
        3 -> MusicTab(vm, d.id, h.get("Music")) { set("Music", it) }
        4 -> VariationsTab(vm, d)
        5 -> SpeechTab(vm, d.id)
        6 -> ImagesTab(vm, d)
        else -> ImportExportTab(vm, d) { tab = 1 }
    }
}

@Composable
private fun General(vm: TrainersViewModel, h: List<String>, set: (String, String) -> Unit) {
    fun list(k: String) = vm.lists[k].orEmpty()
    var newClass by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var display by remember { mutableStateOf("") }
    var ref by remember { mutableStateOf("") }
    val items = h.get("Items").let { if (it.isEmpty()) emptyList() else it.split(Regex(" ?/ ?")) }
    val battleKey = if (h.get("Battle Type").isEmpty() && h.get("Double Battle").isNotEmpty()) "Double Battle" else "Battle Type"

    Row(
        Modifier.verticalScroll(rememberScrollState()).imePadding().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Name", h.get("Name")) { set("Name", it) }
            Picker("Class", h.get("Class"), list("classes")) { set("Class", it) }
            TextButton({ newClass = !newClass }) { Text(if (newClass) "▲ Nova classe" else "▼ Nova classe") }
            if (newClass) {
                Field("Nome da nova classe", name) { name = it }
                Field("Nome exibido (máx. 12)", display) { display = it.take(12) }
                Picker("Copiar de", ref, list("classes")) { ref = it }
                Button({ vm.createClass(ref, name, display) }, enabled = !vm.busy && name.isNotBlank() && ref.isNotBlank()) {
                    Text("Criar classe (grava no projeto)")
                }
            }
            Choice("Gender", h.get("Gender"), listOf("Male", "Female")) { set("Gender", it) }
            val battle = when (h.get(battleKey)) { "Yes" -> "Doubles"; "No" -> "Singles"; else -> h.get(battleKey) }
            Choice("Battle Type", battle, listOf("Singles", "Doubles")) {
                set(battleKey, if (battleKey == "Battle Type") it else if (it == "Doubles") "Yes" else "No")
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((key, kind) in listOf("Pic" to "front", "Back Pic" to "back")) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { Picker(key, h.get(key), list(kind)) { set(key, it) } }
                    val image by produceState<ImageBitmap?>(null, h.get(key), vm.lists) { value = vm.image(kind, h.get(key)) }
                    Box(Modifier.size(96.dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
                        image?.let { Image(it, key, Modifier.fillMaxSize(), filterQuality = FilterQuality.None) }
                    }
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Picker("Starting Status", h.get("Starting Status"), list("status")) { set("Starting Status", it) }
            for (i in 0 until 4) {
                // libera o proximo item so quando o anterior foi preenchido
                if (i <= items.size) Picker("Item ${i + 1}", items.getOrElse(i) { "" }, list("items")) { v ->
                    val all = items.toMutableList()
                    if (i < all.size) all[i] = v else all.add(v)
                    set("Items", all.filter { it.isNotEmpty() }.joinToString(" / "))
                }
            }
        }
    }
}

@Composable
internal fun Choice(label: String, value: String, options: List<String>, onChange: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label)
        options.forEach { FilterChip(value == it, { onChange(it) }, { Text(it) }) }
    }
}

/** Campo com tabela de todas as opcoes, filtrada conforme digita. */
@Composable
internal fun Picker(label: String, value: String, options: List<String>, onChange: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Column {
        OutlinedTextField(
            value, onChange, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            label = { Text(label) }, singleLine = true,
        )
        if (focused) {
            val shown = if (value in options) options else options.filter { it.contains(value.trim(), ignoreCase = true) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
                items(shown) {
                    Text(it, Modifier.fillMaxWidth().clickable { onChange(it); focus.clearFocus() }.padding(10.dp))
                    HorizontalDivider()
                }
            }
        }
    }
}

/** Campo de texto livre; com o foco, mostra sugestoes do projeto para tocar. */
@Composable
internal fun Field(label: String, value: String, options: List<String> = emptyList(), onChange: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column {
        OutlinedTextField(
            value, onChange, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            label = { Text(label) }, singleLine = true,
        )
        if (focused && value.isNotBlank() && value !in options) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                options.asSequence().filter { it.contains(value, ignoreCase = true) }.take(8).forEach {
                    SuggestionChip({ onChange(it) }, { Text(it) }, Modifier.padding(end = 4.dp))
                }
            }
        }
    }
}

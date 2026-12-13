package com.sapolindu.emeraldeditor.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sapolindu.emeraldeditor.moves.AddFx
import com.sapolindu.emeraldeditor.moves.EFFECTS_WITH_ARG
import com.sapolindu.emeraldeditor.moves.FIELD_FLAGS
import com.sapolindu.emeraldeditor.moves.FIELD_LABELS
import com.sapolindu.emeraldeditor.moves.FLAG_LABELS
import com.sapolindu.emeraldeditor.moves.MoveEdit
import com.sapolindu.emeraldeditor.moves.MovesViewModel
import com.sapolindu.emeraldeditor.moves.newMoveProblem
import com.sapolindu.emeraldeditor.moves.translateEffect

private val CATEGORIES = listOf("DAMAGE_CATEGORY_PHYSICAL", "DAMAGE_CATEGORY_SPECIAL", "DAMAGE_CATEGORY_STATUS")
private val ARG_STATUS = listOf("SLEEP", "POISON", "TOXIC", "PARALYSIS", "BURN", "FREEZE", "FROSTBITE")

/** Tela de Moves: lista de golpes. Ao tocar num, abre o editor (mesmo esquema da tela de Pokémon). */
@Composable
fun MovesScreen(uri: Uri, onExit: () -> Unit, vm: MovesViewModel = viewModel()) {
    LaunchedEffect(uri) { vm.load(uri) }
    var leave by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var onlyEdited by rememberSaveable { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val openId = vm.openId

    val back: () -> Unit = {
        if (openId != null) vm.open(null)
        else if (vm.edits.isNotEmpty()) leave = true
        else onExit()
    }
    BackHandler(onBack = back)

    if (leave) AlertDialog(
        onDismissRequest = { leave = false },
        title = { Text("Alterações não salvas") },
        text = { Text("Há ${vm.edits.size} move(s) alterado(s) e não salvo(s).") },
        confirmButton = { TextButton({ leave = false; vm.save { onExit() } }) { Text("Salvar e sair") } },
        dismissButton = {
            Row {
                TextButton({ leave = false; vm.discardAll(); onExit() }) { Text("Descartar") }
                TextButton({ leave = false }) { Text("Cancelar") }
            }
        },
    )

    if (creating) NewMoveDialog(vm, onDismiss = { creating = false }) { base, id, name ->
        creating = false
        vm.createMove(base, id, name)
    }

    Surface {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
            val f = vm.file
            if (openId != null && f != null && f.byId.containsKey(openId)) {
                MoveEditor(vm, openId, back)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(back) { Text("← Voltar") }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton({ creating = true }, enabled = vm.loaded && !vm.busy) { Text("+ Novo") }
                    Button({ vm.save() }, enabled = vm.edits.isNotEmpty() && !vm.busy) {
                        Text(if (vm.edits.isEmpty()) "Salvar" else "Salvar (${vm.edits.size})")
                    }
                    TextButton({ vm.reload() }, enabled = !vm.busy && vm.edits.isEmpty()) { Text("Recarregar") }
                }
                if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (vm.message.isNotEmpty()) Text(vm.message, color = MaterialTheme.colorScheme.primary)
                vm.warnings.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth(),
                    label = { Text("Buscar (ID, nome, animação)") }, singleLine = true,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(onlyEdited, { onlyEdited = !onlyEdited }, { Text("Só alterados") })
                }

                val all = f?.moves.orEmpty()
                val shown = remember(all, vm.edits, query, onlyEdited) {
                    val q = query.trim()
                    all.filter { m ->
                        val e = vm.edits[m.id] ?: m.orig
                        (!onlyEdited || m.id in vm.edits) &&
                            (q.isEmpty() || m.id.contains(q, ignoreCase = true) ||
                                (e.name ?: "").contains(q, ignoreCase = true) || (e.anim ?: "").contains(q, ignoreCase = true))
                    }
                }
                Text(
                    "${shown.size} de ${all.size} moves",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp),
                )
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(shown, key = { it.id }) { m ->
                        val e = vm.edits[m.id] ?: m.orig
                        val edited = m.id in vm.edits
                        ListItem(
                            headlineContent = {
                                Text(
                                    (if (edited) "• " else "") + (e.name ?: m.id),
                                    fontWeight = if (edited) FontWeight.Bold else FontWeight.Medium,
                                )
                            },
                            supportingContent = {
                                Text(m.id.removePrefix("MOVE_") + " · " + (e.anim ?: "?").removePrefix("gBattleAnimMove_"))
                            },
                            trailingContent = {
                                val power = e.fields["power"].orEmpty()
                                Text(
                                    (e.fields["type"].orEmpty().removePrefix("TYPE_").lowercase().take(8)) +
                                        if (power.isNotEmpty()) " · $power" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            modifier = Modifier.clickable { vm.open(m.id) },
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- editor

@Composable
private fun MoveEditor(vm: MovesViewModel, id: String, onBack: () -> Unit) {
    val o = vm.file!!.byId.getValue(id).orig
    val e = vm.current(id) ?: o
    val edited = id in vm.edits
    fun set(n: MoveEdit) = vm.update(id, n)
    fun setF(k: String, v: String) = set(e.copy(fields = e.fields + (k to v)))

    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onBack) { Text("← Voltar") }
        Spacer(Modifier.weight(1f))
        TextButton({ vm.revert(id) }, enabled = edited) { Text("Desfazer este move") }
        Button({ vm.save() }, enabled = vm.edits.isNotEmpty() && !vm.busy) { Text("Salvar") }
    }
    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (vm.message.isNotEmpty()) Text(vm.message, color = MaterialTheme.colorScheme.primary)

    Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(bottom = 32.dp)) {
        Text(e.name ?: id, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(id + if (edited) " · alterado" else "", style = MaterialTheme.typography.bodySmall)
        vm.problem(id)?.let { Note("$it.", error = true) }
        if (id in vm.created) DeleteMoveButton(vm, id)

        // ---- Nome
        Section("Nome")
        if (e.name == null || o.name == null) Note("Nome em formato não suportado (somente leitura).")
        else {
            OutlinedTextField(
                e.name, { set(e.copy(name = it.replace("\n", ""))) }, Modifier.fillMaxWidth(),
                label = { Text("Nome") }, singleLine = true, isError = e.name.length > vm.nameLen,
            )
            Text(
                "${e.name.length}/${vm.nameLen} caracteres", style = MaterialTheme.typography.bodySmall,
                color = if (e.name.length > vm.nameLen) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }

        // ---- Descrição
        Section("Descrição")
        if (e.desc == null || o.desc == null) Note("Descrição em formato não suportado (somente leitura).")
        else {
            OutlinedTextField(
                e.desc, { set(e.copy(desc = it)) }, Modifier.fillMaxWidth(),
                label = { Text("Descrição (uma linha da caixa por linha aqui)") }, minLines = 3,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            )
            val px = e.desc.split('\n').mapIndexed { i, l ->
                "linha ${i + 1}: ${l.fold(0) { a, c -> a + (vm.widths[c.toString()] ?: 6) }} px"
            }.joinToString("  |  ")
            Text(
                "$px  (medido pelo font_config.json; o limite real depende da tela do jogo)",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        // ---- Animação
        Section("Animação")
        if (e.anim == null || o.anim == null) Note("Animação em formato não suportado (somente leitura).")
        else SuggestField("battleAnimScript", e.anim, vm.anims, Modifier.fillMaxWidth()) { set(e.copy(anim = it)) }

        // ---- Efeito
        Section("Efeito")
        if (e.effect == null || o.effect == null) Note("Efeito em formato não suportado (somente leitura).")
        else {
            SuggestField("Efeito", e.effect, vm.effects, Modifier.fillMaxWidth(), hint = ::translateEffect) { set(e.copy(effect = it)) }
            var t = translateEffect(e.effect)
            if (e.effect != o.effect) {
                t += "\n\nAtenção: trocar o efeito não muda .argument nem .additionalEffects deste move. Confira se combinam."
                if (e.effect in EFFECTS_WITH_ARG) t += "\nEste efeito costuma usar .argument."
            }
            Note(t)
        }

        // ---- Dados de batalha
        Section("Dados de batalha")
        FieldPicker("type", e, vm.types) { setF("type", it) }
        CategoryPicker(e) { setF("category", it) }
        FieldPicker("target", e, vm.targets) { setF("target", it) }
        for (k in listOf("power", "accuracy", "pp", "priority", "criticalHitStage", "strikeCount")) {
            val v = e.fields[k]
            if (v == null) ReadOnly(FIELD_LABELS.getValue(k), "formato não suportado")
            else OutlinedTextField(
                v, { setF(k, it.trim()) }, Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text(FIELD_LABELS.getValue(k)) }, singleLine = true,
            )
        }

        // ---- Flags
        Section("Características")
        for (k in FIELD_FLAGS) {
            val on = e.fields[k] == "TRUE"
            val enabled = e.fields.containsKey(k)
            Row(
                Modifier.fillMaxWidth().clickable(enabled = enabled) { setF(k, if (on) "" else "TRUE") },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(on, { setF(k, if (it) "TRUE" else "") }, enabled = enabled)
                Text(FLAG_LABELS.getValue(k) + if (enabled) "" else " (formato não suportado)")
            }
        }

        // ---- Argumento
        Section("Argumento (.argument)")
        if (e.arg == null || o.arg == null) Note("Este move tem .argument em formato não suportado (somente leitura).")
        else {
            OutlinedTextField(
                e.arg, { set(e.copy(arg = it.trim())) }, Modifier.fillMaxWidth(),
                label = { Text("Conteúdo de .argument = { ... } (vazio = sem argumento)") }, singleLine = true,
                isError = e.arg.isNotEmpty() && !com.sapolindu.emeraldeditor.moves.balanced(e.arg),
            )
            Text("Atalho: status", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ARG_STATUS.forEach { s ->
                    FilterChip(false, { set(e.copy(arg = ".nonVolatileStatus = MOVE_EFFECT_$s")) }, { Text(s.lowercase()) })
                }
            }
        }

        // ---- Efeitos adicionais
        Section("Efeitos adicionais (.additionalEffects)")
        val rows = e.addfx
        if (rows == null || o.addfx == null) Note("Este move tem .additionalEffects em formato não suportado (somente leitura).")
        else {
            if (edited && e.addfx != o.addfx) Note("Ao gravar, os comentários dentro de .additionalEffects deste move são removidos.")
            fun setRows(n: List<AddFx>) = set(e.copy(addfx = n))
            rows.forEachIndexed { i, r ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Column(Modifier.padding(10.dp)) {
                        SuggestField("Efeito (.moveEffect)", r.effect, vm.addEffects, Modifier.fillMaxWidth()) {
                            setRows(rows.toMutableList().also { l -> l[i] = r.copy(effect = it) })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                            OutlinedTextField(
                                r.chance, { v -> setRows(rows.toMutableList().also { l -> l[i] = r.copy(chance = v.trim()) }) },
                                Modifier.weight(1f), label = { Text("Chance (%)") }, singleLine = true,
                            )
                            OutlinedTextField(
                                r.other, { v -> setRows(rows.toMutableList().also { l -> l[i] = r.copy(other = v) }) },
                                Modifier.weight(2f), label = { Text("Outros campos") }, singleLine = true,
                            )
                        }
                        Row {
                            TextButton({ setRows(rows.toMutableList().also { l -> l.add(i + 1, r) }) }) { Text("Duplicar") }
                            TextButton({ setRows(rows.toMutableList().also { l -> l.removeAt(i) }) }) { Text("Remover") }
                        }
                    }
                }
            }
            OutlinedButton(
                { setRows(rows + AddFx("MOVE_EFFECT_BURN", "10", "")) },
                Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text("+ Adicionar efeito") }
        }
    }
}

// ---------------------------------------------------------------- criar / apagar

/** Pede ID, nome e o move que serve de base (a cópia herda tudo dele). */
@Composable
private fun NewMoveDialog(vm: MovesViewModel, onDismiss: () -> Unit, onCreate: (base: String, id: String, name: String) -> Unit) {
    var id by remember { mutableStateOf("MOVE_") }
    var name by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("MOVE_POUND") }
    val ids = remember(vm.file) { vm.file?.moves?.map { it.id }.orEmpty() }
    val existing = remember(ids) { ids.toSet() }
    val problem = newMoveProblem(id, name, vm.nameLen, existing) ?: if (base !in existing) "Escolha um move existente como base." else null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Novo move") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    id, { id = it.uppercase().filter { c -> c in 'A'..'Z' || c in '0'..'9' || c == '_' } }, Modifier.fillMaxWidth(),
                    label = { Text("ID (ex.: MOVE_MEU_GOLPE)") }, singleLine = true,
                )
                OutlinedTextField(
                    name, { name = it.replace("\n", "") }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    label = { Text("Nome (até ${vm.nameLen} caracteres)") }, singleLine = true,
                    isError = name.length > vm.nameLen,
                )
                SuggestField("Copiar de (move base)", base, ids, Modifier.fillMaxWidth().padding(top = 8.dp)) { base = it }
                Text(
                    "O move novo nasce como cópia do base (efeito, poder, animação, descrição...). Depois é só editar. " +
                        "Ele entra no fim da lista de moves.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                )
                if (problem != null && (id != "MOVE_" || name.isNotEmpty())) {
                    Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = { TextButton({ onCreate(base, id, name.trim()) }, enabled = problem == null) { Text("Criar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

/** Só aparece em moves criados pelo editor. */
@Composable
private fun DeleteMoveButton(vm: MovesViewModel, id: String) {
    var ask by remember { mutableStateOf(false) }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Apagar $id?") },
        text = { Text("Remove o move de moves.h e de moves_info.h. Se algum arquivo ainda usar o move, nada é apagado.") },
        confirmButton = { TextButton({ ask = false; vm.deleteMove(id) }) { Text("Apagar") } },
        dismissButton = { TextButton({ ask = false }) { Text("Cancelar") } },
    )
    OutlinedButton({ ask = true }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !vm.busy) {
        Text("Apagar este move (criado pelo editor)", color = MaterialTheme.colorScheme.error)
    }
}

// ---------------------------------------------------------------- peças

@Composable
private fun FieldPicker(key: String, e: MoveEdit, options: List<String>, onChange: (String) -> Unit) {
    val v = e.fields[key]
    if (v == null) ReadOnly(FIELD_LABELS.getValue(key), "formato não suportado")
    else SuggestField(FIELD_LABELS.getValue(key), v, options, Modifier.fillMaxWidth().padding(top = 8.dp), onChange = onChange)
}

@Composable
private fun CategoryPicker(e: MoveEdit, onChange: (String) -> Unit) {
    val v = e.fields["category"]
    if (v == null) { ReadOnly(FIELD_LABELS.getValue("category"), "formato não suportado"); return }
    Text(FIELD_LABELS.getValue("category"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CATEGORIES.forEach { c ->
            FilterChip(v == c, { onChange(c) }, { Text(c.removePrefix("DAMAGE_CATEGORY_").lowercase()) })
        }
    }
}

/** Texto com sugestões: digite para filtrar ou toque numa opção. Não muda maiúsculas/minúsculas. */
@Composable
private fun SuggestField(
    label: String, value: String, options: List<String>, modifier: Modifier = Modifier,
    hint: ((String) -> String)? = null, onChange: (String) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Column(modifier) {
        OutlinedTextField(
            value, { onChange(it.trim()) }, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            label = { Text(label) }, singleLine = true,
            isError = options.isNotEmpty() && value !in options,
        )
        if (focused) {
            val q = value.trim()
            val shown = if (q.isEmpty() || value in options) options else options.filter { it.contains(q, ignoreCase = true) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
                items(shown) { opt ->
                    Column(Modifier.fillMaxWidth().clickable { onChange(opt); focus.clearFocus() }.padding(10.dp)) {
                        Text(opt)
                        hint?.invoke(opt)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
    )
    HorizontalDivider()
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
        value.ifEmpty { "—" }, {}, Modifier.fillMaxWidth().padding(top = 8.dp), readOnly = true, enabled = false,
        label = { Text("$label (leitura)") }, singleLine = true,
    )
}

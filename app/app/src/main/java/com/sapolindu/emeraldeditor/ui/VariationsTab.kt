package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.trainers.*

private const val NONE = "(nenhuma)"

/**
 * Aba Variações: um Pokémon completo que entra no lugar de um slot do time quando a condição das vars bate.
 * Mesma ideia da aba Time: cartões que abrem, ↑ ↓ Copiar ✕, e o mesmo editor de Pokémon dentro.
 */
@Composable
internal fun VariationsTab(vm: TrainersViewModel, d: Block) {
    val tid = d.id
    val diff = d.difficulty()
    val team = d.parts.drop(1)
    val info = vm.varInfo
    val list = vm.varList(tid, diff)
    val usage = vm.varUsage()
    val dirty = vm.varsDirty(tid)
    var open by rememberSaveable(tid, diff) { mutableStateOf(-1) }
    var slotPick by rememberSaveable(tid, diff) { mutableStateOf(0) }
    var showGame by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Int?>(null) }
    var cloning by remember { mutableStateOf<Int?>(null) }
    var creating by remember { mutableStateOf(false) }

    LaunchedEffect(vm.busy) { if (!vm.busy) vm.varsEnsureLoaded() }

    if (!info.tried) {
        Text("Carregando variações…", Modifier.padding(16.dp))
        return
    }
    if (info.error.isNotEmpty()) {
        Text(
            info.error + " Edição e gravação bloqueadas para não perder dados.",
            Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error,
        )
        return
    }

    val slot = slotPick.coerceIn(0, (team.size - 1).coerceAtLeast(0))
    val varsReady = info.defined.size >= VAR_TOTAL
    val gameVars = info.existing

    fun update(new: List<VarEntry>) = vm.varSet(tid, diff, new)
    fun change(k: Int, f: (VarEntry) -> VarEntry) = update(list.mapIndexed { i, e -> if (i == k) f(e) else e })
    fun swap(a: Int, b: Int) {
        update(list.toMutableList().also { it[a] = list[b]; it[b] = list[a] })
        open = when (open) { a -> b; b -> a; else -> open }
    }
    fun add() {
        when {
            team.isEmpty() -> vm.message = "O time está vazio."
            !varsReady -> vm.message = "Crie as 25 vars primeiro."
            else -> {
                update(list + varNewEntry(list, usage, info.defined, team[0]))
                open = list.size
            }
        }
    }

    deleting?.let { n ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Apagar a variação #${n + 1}?") },
            text = { Text("Só grava nos arquivos quando você tocar em Salvar variações.") },
            confirmButton = {
                TextButton({ update(list.filterIndexed { i, _ -> i != n }); open = -1; deleting = null }) { Text("Apagar") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancelar") } },
        )
    }
    cloning?.let { k ->
        val src = team.getOrNull(list.getOrNull(k)?.replaces ?: -1)
        if (src != null) AlertDialog(
            onDismissRequest = { cloning = null },
            title = { Text("Copiar dados") },
            text = { Text("Substituir os dados desta variação pelos do Pokémon #${list[k].replaces + 1} do time?") },
            confirmButton = { TextButton({ change(k) { it.copy(mon = src) }; cloning = null }) { Text("Substituir") } },
            dismissButton = { TextButton({ cloning = null }) { Text("Cancelar") } },
        )
    }
    if (creating) AlertDialog(
        onDismissRequest = { creating = false },
        title = { Text("Criar vars") },
        text = { Text("Criar as 25 vars novas VAR_TRAINER_MON_01..25 em vars.h e aumentar o VARS_END? (cria .bak; saves antigos podem quebrar)") },
        confirmButton = { TextButton({ creating = false; vm.varsCreateAll() }) { Text("Criar") } },
        dismissButton = { TextButton({ creating = false }) { Text("Cancelar") } },
    )

    LazyColumn(Modifier.imePadding(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Time ${VAR_DIFF_LABELS[diff] ?: diff}. Cada variação é um Pokémon completo que entra no lugar de um slot " +
                        "quando a condição bate. A primeira que bater (na ordem abaixo) vale; nenhuma batendo = Pokémon normal " +
                        "do time. Vars começam em 0. Grava em trainer_var_mons.json e .h (independente do .party).",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (!varsReady) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "As 25 vars novas ainda não existem (${info.defined.size}/$VAR_TOTAL).",
                        Modifier.weight(1f), color = MaterialTheme.colorScheme.error,
                    )
                    Button({ creating = true }, enabled = !vm.busy) { Text("Criar as 25 vars") }
                }
                if (dirty) Text("Variações deste trainer com alterações não salvas.", color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button({ add() }, enabled = !vm.busy && team.isNotEmpty() && varsReady) { Text("+ Nova variação") }
                    Button({ vm.varsSave(tid) }, enabled = !vm.busy && dirty) { Text("💾 Salvar variações") }
                    Checkbox(showGame, { showGame = it })
                    Text(
                        "mostrar também vars do jogo (${gameVars.size}) — só leitura, nunca alteradas",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (team.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Ferramentas por Pokémon:")
                    SlotMenu(team, slot) { slotPick = it }
                    val n = list.count { it.replaces == slot }
                    Text(
                        "$n variação(ões) neste Pokémon." +
                            if (vm.varClip.isEmpty()) "" else " Copiado: ${vm.varClip.size} de ${vm.varClipFrom}.",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton({
                        val pick = list.filter { it.replaces == slot }
                        vm.varClipSet(pick, "$tid #${slot + 1}")
                        vm.message = "${pick.size} variação(ões) do #${slot + 1} copiada(s). Abra outro trainer e toque em Colar."
                    }, enabled = n > 0) { Text("📋 Copiar do #${slot + 1}") }
                    if (vm.varClip.isNotEmpty()) OutlinedButton({
                        update(list + vm.varClip.map { it.copy(replaces = slot) })
                        open = -1
                        vm.message = "${vm.varClip.size} variação(ões) colada(s) no #${slot + 1}. Toque em Salvar variações para gravar."
                    }) { Text("📥 Colar no #${slot + 1}") }
                }
            }
        }
        if (list.isEmpty()) item { Text("Nenhuma variação neste time.", Modifier.padding(8.dp)) }
        items(list.size) { k ->
            val e = list[k]
            Card(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().clickable { open = if (open == k) -1 else k }.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(if (open == k) "▾" else "▸")
                    MonIcon(vm, e.mon.head.species, 40.dp)
                    Text(
                        "⚡#${k + 1}  ${varTitle(e, team)}" + if (e.enabled) "" else "  (desativada)",
                        Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (e.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                    )
                    OutlinedButton({ swap(k, k - 1) }, enabled = k > 0) { Text("↑") }
                    OutlinedButton({ swap(k, k + 1) }, enabled = k < list.lastIndex) { Text("↓") }
                    OutlinedButton({
                        update(list.toMutableList().also { it.add(k + 1, e) })
                        open = -1
                    }) { Text("Copiar") }
                    OutlinedButton({ deleting = k }) { Text("✕", color = MaterialTheme.colorScheme.error) }
                }
                if (open == k) {
                    val self = "$tid variação #${k + 1} ($diff)"
                    fun others(v: String) = varUsers(usage[v].orEmpty().filter { it != self })
                    fun options(cur: String) = info.defined + if (showGame || cur in gameVars) gameVars else emptyList()
                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.weight(1.4f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("1) Condição para aparecer", style = MaterialTheme.typography.titleSmall)
                                Condition("Var A", e.varA, e.opA, e.valueA, options(e.varA), false, others(e.varA)) { v, o, n ->
                                    change(k) { it.copy(varA = v, opA = o, valueA = n) }
                                }
                                Condition("Var B (opcional — E)", e.varB, e.opB, e.valueB, options(e.varB), true, others(e.varB)) { v, o, n ->
                                    change(k) { it.copy(varB = v, opB = if (v.isEmpty()) "==" else o, valueB = if (v.isEmpty()) 0 else n) }
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("2) Qual Pokémon do time ele substitui", style = MaterialTheme.typography.titleSmall)
                                SlotMenu(team, e.replaces) { n -> change(k) { it.copy(replaces = n) } }
                                OutlinedButton({ cloning = k }, enabled = e.replaces in team.indices) {
                                    Text("Copiar dados do #${e.replaces + 1}")
                                }
                                Row(
                                    Modifier.clickable { change(k) { it.copy(enabled = !it.enabled) } },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(e.enabled, { on -> change(k) { it.copy(enabled = on) } })
                                    Text("Ativa (desmarcada não vai para o jogo)", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        Text("3) Pokémon que aparece", style = MaterialTheme.typography.titleSmall)
                        MonEditor(vm, e.mon) { new -> change(k) { it.copy(mon = new) } }
                    }
                }
            }
        }
    }
}

/** Var + operador + valor. Var B pode ficar vazia; sem var, operador e valor somem. */
@Composable
private fun Condition(
    label: String, variable: String, op: String, value: Int, options: List<String>, optional: Boolean, usedBy: String,
    onChange: (String, String, Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f)) {
                Picker(label, variable, if (optional) listOf(NONE) + options else options) {
                    onChange(if (it == NONE) "" else it, op, value)
                }
            }
            if (variable.isNotEmpty() || !optional) {
                OpMenu(op) { onChange(variable, it, value) }
                Box(Modifier.width(96.dp)) {
                    Field("Valor", value.toString()) {
                        onChange(variable, op, it.filter { c -> c.isDigit() }.take(5).toIntOrNull()?.coerceAtMost(65535) ?: 0)
                    }
                }
            }
        }
        if (variable.isNotEmpty()) Text("em uso por: $usedBy", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun OpMenu(op: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(top = 8.dp)) {
        OutlinedButton({ open = true }) { Text("$op ▾") }
        DropdownMenu(open, { open = false }) {
            VAR_OPS.forEach { o -> DropdownMenuItem({ Text(o) }, { onPick(o); open = false }) }
        }
    }
}

@Composable
private fun SlotMenu(team: List<List<String>>, current: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }) { Text(varSlotLabel(team, current) + " ▾", maxLines = 1) }
        DropdownMenu(open, { open = false }) {
            team.indices.forEach { i -> DropdownMenuItem({ Text(varSlotLabel(team, i)) }, { onPick(i); open = false }) }
        }
    }
}

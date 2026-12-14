package com.sapolindu.emeraldeditor.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import com.sapolindu.emeraldeditor.items.HOLD_INFO
import com.sapolindu.emeraldeditor.items.ITEM_FIELD_LABELS
import com.sapolindu.emeraldeditor.items.ItemEdit
import com.sapolindu.emeraldeditor.items.ItemsViewModel
import com.sapolindu.emeraldeditor.items.POCKET_NAMES
import com.sapolindu.emeraldeditor.items.battleDisplay
import com.sapolindu.emeraldeditor.items.fieldFuncDisplay
import com.sapolindu.emeraldeditor.items.fieldProblem
import com.sapolindu.emeraldeditor.items.holdDisplay
import com.sapolindu.emeraldeditor.items.holdInfoFor
import com.sapolindu.emeraldeditor.items.holdParamHint
import com.sapolindu.emeraldeditor.items.holdShort
import com.sapolindu.emeraldeditor.items.holdWhat
import com.sapolindu.emeraldeditor.items.newItemProblem
import com.sapolindu.emeraldeditor.items.pocketDisplay
import com.sapolindu.emeraldeditor.items.sortDisplay
import com.sapolindu.emeraldeditor.items.suggestItemId
import com.sapolindu.emeraldeditor.items.useTypeDisplay
import com.sapolindu.emeraldeditor.items.useTypeHelp

/** Tela de Items: lista de itens. Ao tocar num, abre o editor (mesmo esquema das telas de Pokémon e Moves). */
@Composable
fun ItemsScreen(uri: Uri, onExit: () -> Unit, vm: ItemsViewModel = viewModel()) {
    LaunchedEffect(uri) { vm.load(uri) }
    var leave by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var onlyEdited by rememberSaveable { mutableStateOf(false) }
    var pocketFilter by rememberSaveable { mutableStateOf("") }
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
        text = { Text("Há ${vm.edits.size} item(ns) alterado(s) e não salvo(s).") },
        confirmButton = { TextButton({ leave = false; vm.save { onExit() } }) { Text("Salvar e sair") } },
        dismissButton = {
            Row {
                TextButton({ leave = false; vm.discardAll(); onExit() }) { Text("Descartar") }
                TextButton({ leave = false }) { Text("Cancelar") }
            }
        },
    )

    if (creating) NewItemDialog(vm, onDismiss = { creating = false }) { base, id, name ->
        creating = false
        vm.createItem(base, id, name)
    }

    Surface {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
            val f = vm.file
            if (openId != null && f != null && f.byId.containsKey(openId)) {
                ItemEditor(vm, openId, back)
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
                    label = { Text("Buscar (nome, ID, número)") }, singleLine = true,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(onlyEdited, { onlyEdited = !onlyEdited }, { Text("Só alterados") })
                    FilterChip(pocketFilter.isEmpty(), { pocketFilter = "" }, { Text("Todas as bolsas") })
                    vm.pockets.forEach { p ->
                        FilterChip(pocketFilter == p, { pocketFilter = if (pocketFilter == p) "" else p }, { Text(POCKET_NAMES[p] ?: p.removePrefix("POCKET_")) })
                    }
                }

                val byId = f?.byId.orEmpty()
                val shown = remember(f, vm.order, vm.edits, query, onlyEdited, pocketFilter) {
                    val q = query.trim()
                    vm.order.filter { id ->
                        val item = byId[id] ?: return@filter false
                        val e = vm.edits[id] ?: item.orig
                        (!onlyEdited || id in vm.edits) &&
                            (pocketFilter.isEmpty() || e.fields["pocket"] == pocketFilter) &&
                            (q.isEmpty() || id.contains(q, ignoreCase = true) || (e.name ?: "").contains(q, ignoreCase = true) ||
                                vm.numbers[id]?.toString() == q)
                    }
                }
                Text(
                    "${shown.size} de ${vm.order.size} itens",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp),
                )
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(shown, key = { it }) { id ->
                        val item = byId.getValue(id)
                        val e = vm.edits[id] ?: item.orig
                        val edited = id in vm.edits
                        ListItem(
                            headlineContent = {
                                Text(
                                    (if (edited) "• " else "") + (e.name ?: item.descSym.ifEmpty { id }),
                                    fontWeight = if (edited) FontWeight.Bold else FontWeight.Medium,
                                )
                            },
                            supportingContent = { Text((vm.numbers[id]?.let { n -> "#$n · " } ?: "") + id.removePrefix("ITEM_")) },
                            trailingContent = {
                                val pk = e.fields["pocket"].orEmpty()
                                Text(POCKET_NAMES[pk] ?: pk.removePrefix("POCKET_"), style = MaterialTheme.typography.bodySmall)
                            },
                            modifier = Modifier.clickable { vm.open(id) },
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- editor

@Composable
private fun ItemEditor(vm: ItemsViewModel, id: String, onBack: () -> Unit) {
    val item = vm.file!!.byId.getValue(id)
    val o = item.orig
    val e = vm.current(id) ?: o
    val edited = id in vm.edits
    fun set(n: ItemEdit) = vm.update(id, n)
    fun setF(k: String, v: String) = set(e.copy(fields = e.fields + (k to v)))
    var pickHold by remember { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onBack) { Text("← Voltar") }
        Spacer(Modifier.weight(1f))
        TextButton({ vm.revert(id) }, enabled = edited) { Text("Desfazer este item") }
        Button({ vm.save() }, enabled = vm.edits.isNotEmpty() && !vm.busy) { Text("Salvar") }
    }
    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (vm.message.isNotEmpty()) Text(vm.message, color = MaterialTheme.colorScheme.primary)

    if (pickHold) HoldPicker(vm.holdEffects, e.fields["holdEffect"].orEmpty(), onDismiss = { pickHold = false }) {
        pickHold = false
        setF("holdEffect", if (it == "HOLD_EFFECT_NONE") "" else it)
    }

    Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(bottom = 32.dp)) {
        Text(e.name ?: item.descSym.ifEmpty { id }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            (vm.numbers[id]?.let { "#$it · " } ?: "") + id + if (edited) " · alterado" else "",
            style = MaterialTheme.typography.bodySmall,
        )
        if (item.locked) Note("Este item aparece mais de uma vez no items.h (por exemplo dentro de #if/#else): somente leitura.")
        vm.problem(id)?.let { Note("$it.", error = true) }
        if (id in vm.created) DeleteItemButton(vm, id)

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
        if (o.plural != null) {
            val pl = e.plural ?: o.plural
            OutlinedTextField(
                pl, { set(e.copy(plural = it.replace("\n", ""))) }, Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text("Nome no plural") }, singleLine = true, isError = pl.length > vm.nameLen + 2 || pl.isBlank(),
            )
        }

        // ---- Preço
        Section("Preço")
        val price = e.fields["price"]
        if (price == null) Note("Preço em formato não suportado (expressão ou #if): somente leitura.")
        else OutlinedTextField(
            price, { v -> setF("price", v.filter { c -> c in '0'..'9' }.take(7)) }, Modifier.fillMaxWidth(),
            label = { Text("Preço de compra (a venda costuma ser metade)") }, singleLine = true,
            isError = fieldProblem("price", price) != null,
        )

        // ---- Descrição
        Section("Descrição")
        if (e.desc == null || o.desc == null) {
            Note(
                if (item.descSym.isNotEmpty()) "Descrição compartilhada (${item.descSym}): somente leitura aqui."
                else "Descrição em formato não suportado (somente leitura).",
            )
        } else {
            OutlinedTextField(
                e.desc, { set(e.copy(desc = it)) }, Modifier.fillMaxWidth(),
                label = { Text("Descrição (uma linha da caixa por linha aqui)") }, minLines = 3,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            )
            val px = e.desc.split('\n').mapIndexed { i, l ->
                "linha ${i + 1}: ${l.fold(0) { a, c -> a + (vm.widths[c.toString()] ?: 6) }} px"
            }.joinToString("  |  ")
            Text(
                "$px  (medido pelo font_config.json; o limite real depende da caixa do jogo)",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        // ---- Bolsa e uso
        Section("Bolsa e uso")
        FieldSuggest("pocket", e, vm.pockets, ::pocketDisplay) { setF("pocket", it) }
        FieldSuggest("type", e, vm.useTypes, ::useTypeDisplay) { setF("type", it) }
        e.fields["type"]?.let { t -> useTypeHelp(t).takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) } }
        FieldSuggest("sortType", e, vm.sortTypes, ::sortDisplay) { setF("sortType", it) }
        FieldSuggest("battleUsage", e, vm.battleUsages, ::battleDisplay) { setF("battleUsage", it) }
        FieldSuggest("fieldUseFunc", e, vm.fieldFuncs, ::fieldFuncDisplay) { setF("fieldUseFunc", it) }
        val nc = e.fields["notConsumed"]
        if (nc == null) ReadOnly(ITEM_FIELD_LABELS.getValue("notConsumed"), "formato não suportado")
        else {
            val on = nc == "TRUE" || nc == "1"
            Row(
                Modifier.fillMaxWidth().clickable { setF("notConsumed", if (on) "" else "TRUE") },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(on, { setF("notConsumed", if (it) "TRUE" else "") })
                Text(ITEM_FIELD_LABELS.getValue("notConsumed"))
            }
        }

        // ---- Efeito ao segurar
        Section("Efeito ao segurar")
        val eff = e.fields["holdEffect"]
        if (eff == null) Note("Efeito ao segurar em formato não suportado (somente leitura).")
        else {
            OutlinedButton({ pickHold = true }, Modifier.fillMaxWidth()) { Text(holdDisplay(eff)) }
            holdWhat(eff).takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
            if (eff.isNotEmpty() && holdInfoFor(eff) == null) {
                Note("Efeito sem descrição na tabela do editor: usa o nome da constante.")
            }
        }
        val par = e.fields["holdEffectParam"]
        if (par == null) ReadOnly(ITEM_FIELD_LABELS.getValue("holdEffectParam"), "formato não suportado")
        else OutlinedTextField(
            par, { setF("holdEffectParam", it.trim()) }, Modifier.fillMaxWidth().padding(top = 8.dp),
            label = { Text(ITEM_FIELD_LABELS.getValue("holdEffectParam")) }, singleLine = true,
            supportingText = { Text(holdParamHint(eff.orEmpty())) },
            isError = fieldProblem("holdEffectParam", par) != null,
        )

        // ---- Outros
        Section("Outros")
        for (k in listOf("importance", "flingPower")) {
            val v = e.fields[k]
            if (v == null) ReadOnly(ITEM_FIELD_LABELS.getValue(k), "formato não suportado")
            else OutlinedTextField(
                v, { setF(k, it.trim()) }, Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text(ITEM_FIELD_LABELS.getValue(k)) }, singleLine = true,
                isError = fieldProblem(k, v) != null,
            )
        }

        // ---- Ícone
        Section("Ícone")
        IconSection(vm, id, item.iconSym, item.paletteSym)
    }
}

// ---------------------------------------------------------------- ícone

/** Mostra o ícone do item e importa/exporta PNG indexado. Importar grava na hora (com .bak) e troca só os índices de cor. */
@Composable
private fun IconSection(vm: ItemsViewModel, id: String, iconSym: String, paletteSym: String) {
    LaunchedEffect(id, vm.file) { vm.loadIcon(id) }
    val ic = vm.icon
    var confirmShared by remember { mutableStateOf(false) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) vm.importIcon(id, uri)
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri: Uri? ->
        if (uri != null) vm.exportIcon(id, uri)
    }
    if (confirmShared && ic != null) AlertDialog(
        onDismissRequest = { confirmShared = false },
        title = { Text("Ícone compartilhado") },
        text = {
            Text(
                "Este PNG também é usado por: ${ic.sharedWith.take(12).joinToString(", ")}" +
                    (if (ic.sharedWith.size > 12) ", …" else "") + ".\nA mudança vale para todos eles. Continuar?",
            )
        },
        confirmButton = { TextButton({ confirmShared = false; importer.launch(arrayOf("image/png")) }) { Text("Continuar") } },
        dismissButton = { TextButton({ confirmShared = false }) { Text("Cancelar") } },
    )

    if (ic == null) {
        Note(vm.iconError.ifEmpty { "Carregando ícone…" }, error = vm.iconError.isNotEmpty())
        Text("Ícone: ${iconSym.ifEmpty { "—" }} · paleta: ${paletteSym.ifEmpty { "—" }}", style = MaterialTheme.typography.bodySmall)
        return
    }
    val bmp = remember(ic) { Bitmap.createBitmap(ic.argb, ic.png.w, ic.png.h, Bitmap.Config.ARGB_8888).asImageBitmap() }
    val scale = maxOf(1, 168 / maxOf(ic.png.w, ic.png.h))
    Image(
        bmp, "Ícone", Modifier.padding(top = 8.dp).width((ic.png.w * scale).dp).aspectRatio(ic.png.w.toFloat() / ic.png.h),
        contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None,
    )
    Text(
        "${ic.rel}\n${ic.png.w}×${ic.png.h} px · ${ic.png.depth} bits\nPaleta: ${ic.palRel.ifEmpty { "(do próprio PNG)" }}" +
            (if (ic.sharedWith.isNotEmpty()) "\nPNG compartilhado com: ${ic.sharedWith.take(6).joinToString(", ")}${if (ic.sharedWith.size > 6) ", …" else ""}" else ""),
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
    )
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            { if (ic.sharedWith.isNotEmpty()) confirmShared = true else importer.launch(arrayOf("image/png")) },
            enabled = !vm.busy,
        ) { Text("Importar PNG") }
        OutlinedButton({ exporter.launch(id.removePrefix("ITEM_").lowercase() + ".png") }, enabled = !vm.busy) { Text("Exportar PNG") }
    }
    Text(
        "Importar: o PNG precisa ser indexado, ${ic.png.w}×${ic.png.h} e usar no máximo 16 índices (0 a 15). " +
            "Só os índices entram; a paleta do item é mantida. Grava na hora, com cópia .bak na primeira vez.",
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
    )
}

// ---------------------------------------------------------------- efeito ao segurar

/** Lista de efeitos com busca e filtro por categoria (as categorias vêm da tabela do editor do PC). */
@Composable
private fun HoldPicker(all: List<String>, current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf("") }
    val syms = remember(all) { (listOf("HOLD_EFFECT_NONE") + all).distinct() }
    val cats = remember { HOLD_INFO.map { it.cat }.distinct() }
    val shown = remember(syms, q, cat) {
        val s = q.trim()
        syms.filter { full ->
            val hi = holdInfoFor(full)
            (cat.isEmpty() || (hi?.cat ?: "Outros") == cat) &&
                (s.isEmpty() || full.contains(s, ignoreCase = true) || (hi?.pt ?: "").contains(s, ignoreCase = true) ||
                    (hi?.what ?: "").contains(s, ignoreCase = true))
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Efeito ao segurar") },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), label = { Text("Buscar") }, singleLine = true)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(cat.isEmpty(), { cat = "" }, { Text("Todos") })
                    cats.forEach { c -> FilterChip(cat == c, { cat = if (cat == c) "" else c }, { Text(c) }) }
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).padding(top = 6.dp)) {
                    items(shown, key = { it }) { full ->
                        val isCur = full == current || (current.isEmpty() && full == "HOLD_EFFECT_NONE")
                        Column(Modifier.fillMaxWidth().clickable { onPick(full) }.padding(vertical = 8.dp)) {
                            Text(holdDisplay(full), fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal)
                            holdWhat(full).takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                        HorizontalDivider()
                    }
                }
                Text("${shown.size} efeito(s) · ${holdShort(current).ifEmpty { "NONE" }} atual", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text("Fechar") } },
    )
}

// ---------------------------------------------------------------- criar / apagar

/** Pede nome, ID e, se quiser, um item base (a cópia herda tudo dele, inclusive o ícone). */
@Composable
private fun NewItemDialog(vm: ItemsViewModel, onDismiss: () -> Unit, onCreate: (base: String, id: String, name: String) -> Unit) {
    var id by remember { mutableStateOf("ITEM_") }
    var idTouched by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    val ids = remember(vm.file) { vm.order }
    val existing = remember(ids) { ids.toSet() }
    val problem = newItemProblem(id, name, vm.nameLen, existing) ?: if (base.isNotEmpty() && base !in existing) "Escolha um item existente como base (ou deixe vazio)." else null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Novo item") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    name, { name = it.replace("\n", ""); if (!idTouched) id = suggestItemId(name) }, Modifier.fillMaxWidth(),
                    label = { Text("Nome (até ${vm.nameLen} caracteres)") }, singleLine = true,
                    isError = name.length > vm.nameLen,
                )
                OutlinedTextField(
                    id, { idTouched = true; id = it.uppercase().filter { c -> c in 'A'..'Z' || c in '0'..'9' || c == '_' } },
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    label = { Text("ID (ex.: ITEM_MEU_ITEM)") }, singleLine = true,
                )
                SuggestField("Copiar de (item base, opcional)", base, ids, Modifier.fillMaxWidth().padding(top = 8.dp)) { base = it }
                Text(
                    "Sem base, o item nasce em branco (bolsa Itens, ícone de interrogação, descrição \"New item.\"). " +
                        "Com base, nasce como cópia (efeito, preço, descrição, ícone...). Entra no fim da lista, com o próximo número livre.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                )
                if (problem != null && (id != "ITEM_" || name.isNotEmpty())) {
                    Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = { TextButton({ onCreate(base, id, name.trim()) }, enabled = problem == null) { Text("Criar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

/** Só aparece em itens criados pelo editor. */
@Composable
private fun DeleteItemButton(vm: ItemsViewModel, id: String) {
    var ask by remember { mutableStateOf(false) }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Apagar $id?") },
        text = { Text("Remove o item de items.h (constantes e dados). Se algum arquivo do projeto ainda usar o item, nada é apagado.") },
        confirmButton = { TextButton({ ask = false; vm.deleteItem(id) }) { Text("Apagar") } },
        dismissButton = { TextButton({ ask = false }) { Text("Cancelar") } },
    )
    OutlinedButton({ ask = true }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !vm.busy) {
        Text("Apagar este item (criado pelo editor)", color = MaterialTheme.colorScheme.error)
    }
}

// ---------------------------------------------------------------- peças

@Composable
private fun FieldSuggest(key: String, e: ItemEdit, options: List<String>, hint: (String) -> String, onChange: (String) -> Unit) {
    val v = e.fields[key]
    val label = ITEM_FIELD_LABELS.getValue(key)
    if (v == null) ReadOnly(label, "formato não suportado")
    else SuggestField(label, v, options, Modifier.fillMaxWidth().padding(top = 8.dp), hint = hint, onChange = onChange)
}

/** Texto com sugestões: digite para filtrar ou toque numa opção. Não muda maiúsculas/minúsculas. */
@Composable
private fun SuggestField(
    label: String, value: String, options: List<String>, modifier: Modifier = Modifier,
    hint: ((String) -> String)? = null, onChange: (String) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val support: (@Composable () -> Unit)? = if (hint != null && value.isNotEmpty()) ({ Text(hint(value)) }) else null
    Column(modifier) {
        OutlinedTextField(
            value, { onChange(it.trim()) }, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            label = { Text(label) }, singleLine = true,
            isError = value.isNotEmpty() && options.isNotEmpty() && value !in options,
            supportingText = support,
        )
        if (focused) {
            val q = value.trim()
            val shown = if (q.isEmpty() || value in options) options else options.filter { it.contains(q, ignoreCase = true) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
                items(shown) { opt ->
                    Column(Modifier.fillMaxWidth().clickable { onChange(opt); focus.clearFocus() }.padding(10.dp)) {
                        Text(opt)
                        hint?.invoke(opt)?.takeIf { it != opt }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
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

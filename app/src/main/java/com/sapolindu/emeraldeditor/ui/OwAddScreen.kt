package com.sapolindu.emeraldeditor.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.ow.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val OW_OK = Color(0xFF2E8B57)
internal val OW_WARN = Color(0xFFD39E00)
internal val OW_BAD = Color(0xFFD9534F)

internal val OW_LAYOUTS = listOf(
    "auto" to "Automático",
    "grid" to "Grade fangame 3x4",
    "none" to "Não converter",
)
internal val OW_ORDERS = listOf(
    "SNEW" to "Frente, Costas, Direita, Esquerda",
    "SWEN" to "Frente, Esquerda, Direita, Costas (RPG Maker)",
    "SNWE" to "Frente, Costas, Esquerda, Direita",
)
internal val OW_LABELS9 = listOf("S", "N", "W", "S1", "S2", "N1", "N2", "W1", "W2")

@Composable
internal fun Bold(t: String) = Text(t, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)

/** Linha de chips que rola para o lado (mesma ideia do filtro da lista). */
@Composable
internal fun <T> Chips(items: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (k, label) -> FilterChip(selected == k, { onPick(k) }, { Text(label) }) }
    }
}

/** "+ Add OW": mesmo formulário do PC (nome, tabela de anim, tipo, paleta, imagem, layout, ordem, preview). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OwAddScreen(vm: OwViewModel, onClose: () -> Unit) {
    var rawName by rememberSaveable { mutableStateOf("") }
    var table by rememberSaveable { mutableStateOf("") }
    var typeIdx by rememberSaveable { mutableStateOf(0) }
    var palSlot by rememberSaveable { mutableStateOf(OW_PAL_SLOTS[1]) }
    var reflect by rememberSaveable { mutableStateOf(OW_NO_REFLECT) }
    var layout by rememberSaveable { mutableStateOf("auto") }
    var order by rememberSaveable { mutableStateOf("SNEW") }
    var img by remember { mutableStateOf<OwImg?>(null) }
    var imgName by remember { mutableStateOf("") }
    var imgError by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { vm.message = ""; vm.messageIsError = false }
    LaunchedEffect(vm.tables) {
        if (table !in vm.tables) table = if ("sAnimTable_Standard" in vm.tables) "sAnimTable_Standard" else vm.tables.firstOrNull().orEmpty()
    }

    fun autoType(i: OwImg?, lay: String) {
        if (i == null || lay == "none") return
        val ti = detectGridType(i.w, i.h)
        if (ti >= 0) typeIdx = ti
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val loaded = vm.loadImage(uri)
            if (loaded == null) {
                img = null
                imgName = ""
                imgError = "⚠ não consegui ler essa imagem (arquivo corrompido, formato sem suporte ou não é um PNG válido)."
            } else {
                img = loaded
                imgError = ""
                imgName = uri.lastPathSegment?.substringAfterLast('/') ?: "imagem"
                autoType(loaded, layout)
            }
        }
    }

    val check = remember(rawName) { normalizeOwName(rawName) }
    // existe arquivo com esse nome? (lê o projeto: fora da tela principal e com um pequeno atraso)
    val nameErr by produceState<String?>(null, rawName, vm.entries) {
        if (rawName.isBlank()) { value = null; return@produceState }
        delay(250)
        value = withContext(Dispatchers.IO) { runCatching { vm.checkName(check) }.getOrNull() }
    }
    val type = OW_TYPES[typeIdx]
    val norm = remember(img, typeIdx, layout, order) { img?.let { normalizeFrames(makeTransparent(it), type.w, type.h, layout, order) } }
    val bitmaps = remember(norm) {
        norm?.frames.orEmpty().map { Bitmap.createBitmap(it.px, it.w, it.h, Bitmap.Config.ARGB_8888).asImageBitmap() }
    }
    val reflectOk = reflect.isBlank() || Regex("^[A-Za-z_][A-Za-z0-9_]*$").matches(reflect.trim())
    val canAdd = rawName.isNotBlank() && check.error == null && nameErr == null && !vm.busy

    fun fail(m: String) { vm.message = m; vm.messageIsError = true }
    fun submit() {
        val src = img
        when {
            check.error != null || nameErr != null -> return fail("nome inválido: ${check.error ?: nameErr}")
            table !in vm.tables -> return fail("escolha a tabela de anim (uma da lista).")
            src == null -> return fail("escolha uma imagem.")
            !vm.oamOk[typeIdx] -> return fail(
                "o tipo ${typeIdx + 1} (${type.label}) não tem gObjectEventBaseOam_${type.label} / sOamTables_${type.label} " +
                    "definidos no fork - o código gerado não compilaria. Defina esses dois antes.",
            )
            !reflectOk -> return fail("Reflection Palette Tag inválida.")
        }
        val n = normalizeFrames(src!!, type.w, type.h, layout, order)
        if (n.error != null) return fail(n.error)
        val job = OwAddJob(check.name, table, palSlot, reflect.trim().ifEmpty { OW_NO_REFLECT }, n.frames, type.w, type.h)
        vm.addOw(job) { success -> if (success) rawName = "" }
    }

    Column(Modifier.fillMaxSize()) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClose) { Text("← Voltar") }
        Spacer(Modifier.weight(1f))
        Button({ submit() }, enabled = canAdd) { Text("Adicionar") }
    }
    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (vm.message.isNotEmpty()) Text(
        (if (vm.messageIsError) "✕ " else "") + vm.message,
        color = if (vm.messageIsError) OW_BAD else OW_OK,
        modifier = Modifier.padding(vertical = 4.dp),
    )

    Box(Modifier.weight(1f)) {
    Panes { narrow, fill ->
        // ---- campos
        Column(if (narrow) fill else fill.verticalScroll(rememberScrollState()).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Bold("Nome (PascalCase)")
            OutlinedTextField(
                rawName, { rawName = it }, Modifier.fillMaxWidth(),
                placeholder = { Text("Ex: BrendanPijama") }, singleLine = true,
            )
            if (rawName.isNotBlank()) {
                val err = check.error ?: nameErr
                if (err != null) Text("✕ $err", color = OW_BAD, style = MaterialTheme.typography.bodySmall)
                else Text(
                    (if (check.changed) "✓ será salvo como: ${check.name}" else "✓ ok") + "  (OBJ_EVENT_GFX_${owUpper(check.name)})",
                    color = OW_OK, style = MaterialTheme.typography.bodySmall,
                )
            }

            Bold("Tabela de anim (destino)")
            Picker("Tabela de anim", table, vm.tables) { table = it }

            Bold("Tipo")
            Chips(
                OW_TYPES.indices.map { i -> i to "Tipo ${i + 1} (${OW_TYPES[i].label})" + if (vm.oamOk[i]) "" else " ⚠" },
                typeIdx,
            ) { typeIdx = it }
            if (!vm.oamOk[typeIdx]) Text("⚠ sem OAM no fork para ${type.label}", color = OW_WARN, style = MaterialTheme.typography.bodySmall)

            Bold("Palette Slot")
            Chips(OW_PAL_SLOTS.map { it to it.removePrefix("PALSLOT_") }, palSlot) { palSlot = it }

            Bold("Reflection Palette Tag (opcional)")
            OutlinedTextField(
                reflect, { reflect = it }, Modifier.fillMaxWidth(), singleLine = true,
                isError = !reflectOk,
            )

            Bold("Imagem PNG")
            Text(
                "Tira vertical OU spritesheet horizontal OU grade 3x4 - detectado e convertido automaticamente.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ pick.launch(arrayOf("image/*")) }) { Text("Escolher arquivo") }
                Text(imgName.ifEmpty { "Nenhum arquivo escolhido" }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            }
            img?.let {
                val info = imageInfo(it.w, it.h, typeIdx)
                Text(info, color = if (info.contains("✓")) OW_OK else OW_WARN, style = MaterialTheme.typography.bodySmall)
            }
            if (imgError.isNotEmpty()) Text(imgError, color = OW_WARN, style = MaterialTheme.typography.bodySmall)

            Bold("Layout da imagem")
            Chips(OW_LAYOUTS, layout) { layout = it; autoType(img, it) }

            Bold("Ordem das linhas da grade (cima p/ baixo)")
            Chips(OW_ORDERS.map { it.first to it.second }, order) { order = it }
            Text(
                "Colunas = parado, andando 1, andando 2. O jogo só usa a linha Esquerda; a Direita é gerada espelhando.",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        // ---- preview
        Column(if (narrow) fill else fill.verticalScroll(rememberScrollState()).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Bold("Preview")
            when {
                img == null -> Text("selecione uma imagem para ver o preview", style = MaterialTheme.typography.bodySmall)
                norm?.error != null -> Text(norm.error, color = OW_BAD, style = MaterialTheme.typography.bodySmall)
                norm != null -> {
                    Text(norm.summary, style = MaterialTheme.typography.bodySmall)
                    if (norm.frames.size != 9)
                        Text("[info] NPCs que andam usam 9 frames; esta imagem gera ${norm.frames.size}.", color = OW_WARN, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "preview aproximado: fundo = cor do canto; a redução para 16 cores é feita ao Adicionar.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    val z = if (type.w <= 32) 3 else 1
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        bitmaps.forEachIndexed { i, bmp ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Image(
                                    bmp, null,
                                    Modifier.size((type.w * z).dp, (type.h * z).dp).background(Color(0xFF999999)),
                                    filterQuality = FilterQuality.None,
                                )
                                Text(if (bitmaps.size == 9) OW_LABELS9[i] else "$i", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    }
    }
}

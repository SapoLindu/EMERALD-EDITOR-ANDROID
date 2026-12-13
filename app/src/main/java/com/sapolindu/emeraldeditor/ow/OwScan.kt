package com.sapolindu.emeraldeditor.ow

/*
 * Leitura dos OWs do projeto (porta do OwSpritePage::scan e do ensureOamChecked do PC).
 * Sem dependência do Android.
 */

/** Um OW da lista: OBJ_EVENT_GFX_[id] -> gObjectEventGraphicsInfo_[structName]. */
data class OwEntry(
    val id: String,
    val structName: String,
    val width: Int,
    val height: Int,
    val images: String,
    val anims: String,
    val paletteTag: String,
    val file: String,
    /** graphics/object_events/pics/... do 1º frame, se deu para achar. */
    val pngPath: String? = null,
)

const val OW_DIR = "src/data/object_events"
const val OW_POINTERS = "$OW_DIR/object_event_graphics_info_pointers.h"

private val PTR_RE = Regex("""\[OBJ_EVENT_GFX_(\w+)\]\s*=\s*&gObjectEventGraphicsInfo_(\w+)""")
private val DEF_RE = Regex("""const\s+struct\s+ObjectEventGraphicsInfo\s+gObjectEventGraphicsInfo_(\w+)\s*=\s*\{""")
private val FIELD_RE = Regex("""\.(\w+)\s*=\s*([^,\n]+)""")
private val PIC_DEF_RE = Regex("""gObjectEventPic_(\w+)\s*\[\s*\]\s*=\s*INC\w+\(\s*"([^"]+)"""")
private val PIC_TABLE_RE = Regex("""sPicTable_(\w+)\s*\[\s*\]\s*=\s*\{([^}]*)\}""")
private val PIC_USE_RE = Regex("""gObjectEventPic_(\w+)""")

/** OBJ_EVENT_GFX_X -> nome da struct, na ordem do arquivo. */
fun parsePointers(text: String): List<Pair<String, String>> =
    PTR_RE.findAll(text).map { it.groupValues[1] to it.groupValues[2] }.toList()

/** Campos .x = y de cada gObjectEventGraphicsInfo_NOME definido em [text]. */
fun parseInfoBlocks(text: String): Map<String, Map<String, String>> {
    val out = LinkedHashMap<String, Map<String, String>>()
    for (m in DEF_RE.findAll(text)) {
        val end = text.indexOf("};", m.range.last)
        if (end < 0) continue
        val block = text.substring(m.range.last + 1, end)
        val f = HashMap<String, String>()
        for (fm in FIELD_RE.findAll(block)) f[fm.groupValues[1]] = fm.groupValues[2].trim().substringBefore("//").trim()
        out.putIfAbsent(m.groupValues[1], f)
    }
    return out
}

/** gObjectEventPic_X -> caminho do .png (INCBIN grava .4bpp: volta para .png). */
fun parsePicFiles(text: String): Map<String, String> {
    val out = HashMap<String, String>()
    for (m in PIC_DEF_RE.findAll(text)) out.putIfAbsent(m.groupValues[1], m.groupValues[2].replace(".4bpp", ".png"))
    return out
}

/** sPicTable_X -> gObjectEventPic_Y do 1º frame. */
fun parsePicTables(text: String): Map<String, String> {
    val out = HashMap<String, String>()
    for (m in PIC_TABLE_RE.findAll(text)) PIC_USE_RE.find(m.groupValues[2])?.let { out.putIfAbsent(m.groupValues[1], it.groupValues[1]) }
    return out
}

/** Quais dos 5 tipos têm gObjectEventBaseOam_WxH E sOamTables_WxH definidos (não só usados). */
fun checkOam(texts: Iterable<String>): List<Boolean> {
    val base = BooleanArray(OW_TYPES.size)
    val tab = BooleanArray(OW_TYPES.size)
    val baseRe = OW_TYPES.map { Regex("""gObjectEventBaseOam_${it.w}x${it.h}\b\s*(?:\[[^\]]*\])?\s*=""") }
    val tabRe = OW_TYPES.map { Regex("""sOamTables_${it.w}x${it.h}\b\s*\[[^\]]*\]\s*=""") }
    for (t in texts) {
        val hasB = t.contains("gObjectEventBaseOam_")
        val hasT = t.contains("sOamTables_")
        if (!hasB && !hasT) continue
        for (i in OW_TYPES.indices) {
            if (hasB && !base[i] && baseRe[i].containsMatchIn(t)) base[i] = true
            if (hasT && !tab[i] && tabRe[i].containsMatchIn(t)) tab[i] = true
        }
    }
    return OW_TYPES.indices.map { base[it] && tab[it] }
}

class OwScanResult(val entries: List<OwEntry>, val tables: List<String>, val oamOk: List<Boolean>, val notFound: Int)

/**
 * [files]: nome -> texto dos .h de src/data/object_events (e, de preferência, src/event_object_movement.c
 * em [extra]). [rootFile] é o caminho relativo a gravar em OwEntry.file para cada nome.
 */
fun scanOw(files: Map<String, String>, extra: List<String> = emptyList()): OwScanResult {
    val ptrText = files["object_event_graphics_info_pointers.h"] ?: error("não achei $OW_POINTERS")
    val order = parsePointers(ptrText)
    // a definição em object_event_graphics_info.h vence (igual ao PC); depois, a 1ª encontrada
    val defs = HashMap<String, Pair<String, Map<String, String>>>()
    val sortedNames = files.keys.sortedBy { if (it == "object_event_graphics_info.h") 0 else 1 }
    for (n in sortedNames) {
        val t = files.getValue(n)
        if (!t.contains("gObjectEventGraphicsInfo_")) continue
        for ((s, f) in parseInfoBlocks(t)) defs.putIfAbsent(s, "$OW_DIR/$n" to f)
    }
    val picDef = HashMap<String, String>()
    val picTab = HashMap<String, String>()
    for (t in files.values) {
        if (t.contains("gObjectEventPic_")) { picDef.putAll(parsePicFiles(t).filterKeys { it !in picDef }); picTab.putAll(parsePicTables(t).filterKeys { it !in picTab }) }
    }
    var notFound = 0
    val entries = ArrayList<OwEntry>()
    for ((id, st) in order) {
        val d = defs[st]
        if (d == null) { notFound++; continue }
        val f = d.second
        val images = f["images"].orEmpty()
        val png = picTab[images.removePrefix("sPicTable_")]?.let { picDef[it] }
        entries += OwEntry(
            id = id, structName = st,
            width = f["width"]?.toIntOrNull() ?: 0, height = f["height"]?.toIntOrNull() ?: 0,
            images = images, anims = f["anims"].orEmpty(), paletteTag = f["paletteTag"].orEmpty(),
            file = d.first, pngPath = png,
        )
    }
    val tables = entries.map { it.anims }.filter { it.isNotEmpty() }.toSortedSet().toList()
    return OwScanResult(entries, tables, checkOam(files.values + extra), notFound)
}

/** Nome (PascalCase) já usado por algum OW ou por arquivo de sprite? Mensagem de erro ou null. */
fun nameProblem(check: NameCheck, entries: List<OwEntry>, pngExists: (String) -> Boolean): String? {
    if (check.error != null) return check.error
    val up = owUpper(check.name)
    for (e in entries)
        if (e.id == up || e.structName.equals(check.name, ignoreCase = true))
            return "já existe um OW chamado ${e.structName} (OBJ_EVENT_GFX_${e.id})"
    val p = "graphics/object_events/pics/people/${check.name.lowercase()}.png"
    if (pngExists(p)) return "já existe o arquivo $p"
    return null
}

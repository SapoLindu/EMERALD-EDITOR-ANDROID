package com.sapolindu.emeraldeditor.species

import android.provider.DocumentsContract as D
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SPECIES_H = "include/constants/species.h"
private const val GFX_H = "src/data/graphics/pokemon.h"
fun marker(id: String) = "// editor: nova espécie $id"

private fun camel(id: String) = id.removePrefix("SPECIES_").lowercase().split('_').joinToString("") { it.replaceFirstChar(Char::uppercase) }

private fun SpeciesViewModel.load(path: String): Pair<String, ByteArray> {
    val b = read(find(path) ?: error("Não achei $path."))
    return text(b) to b
}

private fun SpeciesViewModel.put(path: String, old: ByteArray, lines: List<String>) {
    backupOnce(path, old)
    write(find(path)!!, lines.joinToString("\n").toByteArray())
}

fun SpeciesViewModel.createSpecies(base: Species, id: String, name: String) = launchWork {
    val dest = withContext(Dispatchers.IO) {
        check(Regex("SPECIES_[A-Z0-9_]+").matches(id)) { "ID inválido." }
        check(name.isNotBlank() && name.none { it == '"' || it == '\\' }) { "Nome inválido." }
        // mesmo destino padrão do PC: o último arquivo de famílias
        val destFile = all.map { it.file }.distinct().maxByOrNull { p -> p.substringAfterLast('/').filter(Char::isDigit).toInt() }!!
        val (sh, shB) = load(SPECIES_H)
        val (dt, dtB) = load(destFile)
        val (bt, _) = load(base.file)
        val (gt, gtB) = load(GFX_H)
        check(!Regex("\\b$id\\b").containsMatchIn(sh)) { "$id já existe." }
        val old = camel(base.id); val new = camel(id)
        check(!gt.contains("_$new[]")) { "Já existem gráficos com o nome $new." }

        val spl = sh.split("\n").toMutableList()
        val end = spl.indices.singleOrNull { Regex("^\\s*SPECIES_CUSTOM_END\\s*,").containsMatchIn(spl[it]) }
            ?: error("Não achei SPECIES_CUSTOM_END em species.h.")
        spl.add(end, spl[end].takeWhile { it.isWhitespace() } + id + "," + if (sh.contains("\r\n")) "\r" else "")

        val bl = bt.split("\n").map { it.trimEnd('\r') }
        val b = findBlock(bl, base.id) ?: error("O bloco da base vem de macro; escolha outra.")
        val block = mutableListOf<String>()
        var skip = false; var depth = 0
        for (i in b.s..b.e) {
            var l = bl[i]
            if (!skip && Regex("^\\s*\\.(evolutions|formSpeciesIdTable|formChangeTable)\\s*=").containsMatchIn(l)) { skip = true; depth = 0 }
            if (skip) {
                val code = l.substringBefore("//").trim()
                if (!code.startsWith("#")) {
                    depth += code.count { it == '(' || it == '{' } - code.count { it == ')' || it == '}' }
                    if (depth <= 0 && code.endsWith(",")) skip = false
                }
                continue
            }
            if (i == b.s) l = l.replace("[${base.id}]", "[$id]")
            Regex("^(\\s*\\.speciesName\\s*=\\s*_\\().*(\\)\\s*,.*)$").find(l)?.let { l = it.groupValues[1] + "\"$name\"" + it.groupValues[2] }
            Regex("^(\\s*\\.natDexNum\\s*=\\s*)[^,]+(,.*)$").find(l)?.let { l = it.groupValues[1] + "NATIONAL_DEX_NONE" + it.groupValues[2] }
            block += l.replace(Regex("\\b(gMon(?:FrontPic|BackPic|Palette|ShinyPalette|Icon))_$old\\b"), "$1_$new")
        }
        check(!skip && block.any { "\"$name\"" in it }) { "Bloco da base em formato não suportado." }
        check(block.count { it.trim().startsWith("#if") } == block.count { it.trim().startsWith("#endif") }) { "Bloco da base tem #if incompleto." }

        // gráficos: copia frente, costas, paletas e ícone para a pasta nova
        val folder = id.removePrefix("SPECIES_").lowercase()
        val rootId = find("graphics/pokemon") ?: error("Não achei graphics/pokemon.")
        check(folder !in children(rootId)) { "A pasta graphics/pokemon/$folder já existe." }
        val gfxLines = mutableListOf<String>()
        val copies = linkedMapOf<String, ByteArray>()
        for (kind in listOf("FrontPic", "BackPic", "Palette", "ShinyPalette", "Icon")) {
            val m = Regex("const\\s+\\w+\\s+gMon${kind}_$old\\[\\]\\s*=\\s*INC\\w+\\(\\s*\"([^\"]+)\"[^\\n]*;").findAll(gt)
                .firstOrNull { "_gba" !in it.groupValues[1] } ?: error("Não achei gMon${kind}_$old em pokemon.h.")
            val path = m.groupValues[1]
            val file = path.substringAfterLast('/').substringBefore('.') + if (kind.endsWith("Palette")) ".pal" else ".png"
            copies[file] = load0(path.substringBeforeLast('/') + "/" + file)
            gfxLines += m.value.replace("_$old[", "_$new[").replace(path.substringBeforeLast('/') + "/", "graphics/pokemon/$folder/")
        }
        val dirUri = D.createDocument(cr, doc(rootId), D.Document.MIME_TYPE_DIR, folder) ?: error("Não consegui criar a pasta.")
        for ((file, bytes) in copies) {
            val f = D.createDocument(cr, dirUri, "application/octet-stream", file) ?: error("Não consegui criar $file.")
            write(D.getDocumentId(f), bytes)
        }
        val eol = if (dt.contains("\r\n")) "\r" else ""
        val geol = if (gt.contains("\r\n")) "\r" else ""
        put(GFX_H, gtB, (gt.trimEnd().split("\n").map { it.trimEnd('\r') } + "" + marker(id) + gfxLines + "").map { it + geol })
        put(destFile, dtB, (dt.trimEnd().split("\n").map { it.trimEnd('\r') } + "" + block + "").map { it + eol })
        put(SPECIES_H, shB, spl)
        destFile
    }
    reload()
    message = "Criada $id em $dest. Rode make para compilar."
}

private fun SpeciesViewModel.load0(path: String) = read(find(path) ?: error("Não achei $path."))

fun SpeciesViewModel.deleteSpecies(sp: Species) = launchWork {
    withContext(Dispatchers.IO) {
        val (gt, gtB) = load(GFX_H)
        val gl = gt.split("\n").toMutableList()
        val mark = gl.indexOfFirst { it.trim() == marker(sp.id) }
        check(mark >= 0) { "Esta espécie não foi criada pelo editor." }
        val (sh, shB) = load(SPECIES_H)
        val (ft, ftB) = load(sp.file)
        val fl = ft.split("\n").toMutableList()
        val b = findBlock(fl.map { it.trimEnd('\r') }, sp.id) ?: error("Não achei o bloco da espécie.")

        // não apaga se ainda houver uso
        val ref = Regex("\\b${sp.id}\\b")
        val rest = fl.filterIndexed { i, _ -> i !in b.s..b.e }.joinToString("\n")
        val others = all.map { it.file }.distinct().filter { it != sp.file } +
            listOf("src/data/pokemon/form_species_tables.h", "src/data/pokemon/form_change_tables.h", "src/data/wild_encounters.json", "src/data/trainers.party")
        check(!ref.containsMatchIn(rest)) { "${sp.id} ainda é usada em ${sp.file}." }
        for (p in others) {
            val t = find(p)?.let { String(read(it)) } ?: continue
            val byName = p.endsWith(".party") && Regex("(?m)^" + Regex.escape(sp.name) + "\\s*($|@|\\()").containsMatchIn(t)
            check(!ref.containsMatchIn(t) && !byName) { "${sp.id} ainda é usada em $p." }
        }

        fl.subList(b.s, b.e + 1).clear()
        if (b.s > 0 && fl[b.s - 1].isBlank()) fl.removeAt(b.s - 1)
        var end = mark + 1
        while (end < gl.size && gl[end].contains("_${camel(sp.id)}[")) end++
        gl.subList(mark, end).clear()
        if (mark > 0 && gl[mark - 1].isBlank()) gl.removeAt(mark - 1)
        val spl = sh.split("\n").filterNot { it.trim() == sp.id + "," }

        put(SPECIES_H, shB, spl)
        put(sp.file, ftB, fl)
        put(GFX_H, gtB, gl)
        val folder = "graphics/pokemon/" + sp.id.removePrefix("SPECIES_").lowercase()
        if (gl.none { "\"$folder/" in it }) find(folder)?.let { D.deleteDocument(cr, doc(it)) }
    }
    reload()
    message = "${sp.id} apagada."
}

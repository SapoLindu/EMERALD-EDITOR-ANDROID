package com.sapolindu.emeraldeditor.ow

/*
 * "Remove": apaga o OW do decomp. Porta do owRemoveCommit do owspritepage.cpp.
 * Só monta o plano; quem grava é o OwViewModel (com backup). Sem dependência do Android.
 */

private val DOT = RegexOption.DOT_MATCHES_ALL

/**
 * [files]: .h/.c de src/ e include/. [dataFiles]: arquivos de data/ (mapas e scripts) que citam o ID.
 */
fun planRemoveOw(src: OwSource, files: Map<String, ByteArray>, dataFiles: Map<String, ByteArray>, id: String): OwChange {
    if (!Regex("^[A-Za-z0-9_]+$").matches(id)) throw OwException("ID inválido")
    val t = OwTexts(files)
    val steps = ArrayList<String>()
    val warns = ArrayList<String>()
    val gfxPaths = ArrayList<String>()
    val full = "OBJ_EVENT_GFX_$id"

    // remove a definição de uma variável (1 linha) e os 'extern' dela, se ninguém mais a usa
    fun dropVar(v: String) {
        val n = t.refs(v, skipExtern = true)
        if (n != 1) {
            warns += if (n > 1) "$v é usado em outros lugares: mantido" else "não achei a definição de $v em uma linha: mantido"
            return
        }
        val line = t.cut(Regex("^(?![ \\t]*extern)[^\\n]*\\b$v[ \\t]*\\[[ \\t]*\\][^\\n]*=[^\\n]*;[^\\n]*\\n", OW_ML))
        if (line == null) {
            warns += "a definição de $v não está em uma linha só: mantido"
            return
        }
        Regex("\"(graphics/[^\"]+)\"").find(line)?.let { gfxPaths += it.groupValues[1] }
        val ext = Regex("^[ \\t]*extern[^\\n]*\\b$v\\b[^\\n]*\\n", OW_ML)
        while (t.cut(ext) != null) Unit
        steps += v
    }

    // 1) ponteiro: OBJ_EVENT_GFX_ID -> nome da struct
    val ptr = t.docs[OW_POINTERS] ?: throw OwException("não achei $OW_POINTERS")
    val em = Regex("^[ \\t]*\\[$full\\][ \\t]*=[ \\t]*&gObjectEventGraphicsInfo_(\\w+)[ \\t]*,[^\\n]*\\n", OW_ML).find(ptr.text)
        ?: throw OwException("não achei [$full] em $OW_POINTERS")
    val st = em.groupValues[1]
    ptr.text = ptr.text.removeRange(em.range)
    // a mesma struct pode servir a mais de um ID: nesse caso só o ID sai
    val structShared = t.refs("gObjectEventGraphicsInfo_$st", skipExtern = true, skipLine = { it.startsWith("const struct ObjectEventGraphicsInfo gObjectEventGraphicsInfo_$st") }) > 0
    if (!structShared) {
        t.cut(Regex("^[ \\t]*extern[ \\t]+const[ \\t]+struct[ \\t]+ObjectEventGraphicsInfo[ \\t]+gObjectEventGraphicsInfo_$st[ \\t]*;[^\\n]*\\n", OW_ML))
    }

    // 2) constante: entrada de enum OU "#define OBJ_EVENT_GFX_X <valor>"
    val idRe = Regex("^[ \\t]*$full[ \\t]*,[^\\n]*\\n", OW_ML)
    val defRe = Regex("^[ \\t]*#[ \\t]*define[ \\t]+$full(?:[ \\t][^\\n]*)?\\n", OW_ML)
    // só o enum conta: listas em .c (battle_tower, secret_base...) citam o ID no mesmo formato e são "uso"
    val numLine = Regex("^[ \\t]*NUM_OBJ_EVENT_GFX\\b", OW_ML)
    val idFiles = t.filesMatching(idRe).filter { numLine.containsMatchIn(it.text) }
    val defFiles = t.filesMatching(defRe)
    val total = idFiles.size + defFiles.size
    if (total == 0) throw OwException("não achei a constante $full (nem como entrada de enum, nem como #define)")
    if (total != 1) throw OwException("a constante $full está definida mais de uma vez; resolva antes de remover")
    if (defFiles.isNotEmpty()) {
        val d = defFiles.first()
        val dm = defRe.find(d.text)!!
        d.text = d.text.removeRange(dm.range)
        warns += "formato #define: só a linha do sprite é apagada; os números dos outros OWs não mudam (fica um buraco na numeração, o que é inofensivo)"
        steps += "$full (linha #define)"
    } else {
        val d = idFiles.first()
        val im = idRe.find(d.text)!!
        val num = Regex("^[ \\t]*NUM_OBJ_EVENT_GFX\\b", OW_ML).find(d.text, im.range.last + 1)
            ?: throw OwException("não achei NUM_OBJ_EVENT_GFX depois dele no enum")
        val later = Regex("^[ \\t]*OBJ_EVENT_GFX_\\w+[ \\t]*,", OW_ML)
            .findAll(d.text.substring(im.range.last + 1, num.range.first)).count()
        if (later > 0) warns += "há $later OW(s) depois dele no enum: os IDs deles serão renumerados (saves antigos e valores numéricos de graphics id em vars mudam de significado)"
        d.text = d.text.removeRange(im.range)
        steps += "$full (entrada do enum)"
    }

    // 3) ainda é usado? (src/include já sem as entradas acima; data/ = mapas e scripts)
    val used = sortedSetOf<String>()
    t.refs(full, where = used)
    val wre = word(full)
    for ((rel, raw) in dataFiles) {
        val hit = String(raw, Charsets.UTF_8).split('\n').any { ln ->
            val tr = ln.trim()
            ln.contains(full) && !tr.startsWith("//") && !tr.startsWith("@") && !tr.startsWith("#") && wre.containsMatchIn(ln)
        }
        if (hit) used += rel
    }
    if (used.isNotEmpty()) throw OwException(
        "$full ainda é usado em ${used.size} arquivo(s):\n  " + used.take(12).joinToString("\n  ") + if (used.size > 12) "\n  ..." else "",
    )

    // 4) struct gObjectEventGraphicsInfo_<st>
    var images = ""
    var tag = ""
    if (structShared) {
        warns += "a struct gObjectEventGraphicsInfo_$st é usada por outro ID: struct, imagem e paleta mantidas"
    } else {
        val structRe = Regex("const[ \\t]+struct[ \\t]+ObjectEventGraphicsInfo[ \\t]+gObjectEventGraphicsInfo_$st[ \\t]*=[ \\t]*\\{.*?\\};[ \\t]*\\n?", DOT)
        val found = t.filesMatching(structRe)
        if (found.isEmpty()) throw OwException("não achei a struct gObjectEventGraphicsInfo_$st em src/ ou include/")
        if (found.size != 1) throw OwException("a struct gObjectEventGraphicsInfo_$st está duplicada; resolva antes de remover")
        val block = t.cut(structRe, blank = true)!!
        val f = parseInfoBlocks(block)[st].orEmpty()
        images = f["images"].orEmpty()
        tag = f["paletteTag"].orEmpty()
        steps += "struct gObjectEventGraphicsInfo_$st e o ponteiro dela"
    }

    // 5) tabela de frames (só se ninguém mais a usa) e suas variáveis gObjectEventPic_*
    val picVars = LinkedHashSet<String>()
    if (images.isNotEmpty() && images != "NULL") {
        if (t.refs(images) > 1) {
            warns += "a tabela de frames $images é usada por outra struct: mantida"
        } else {
            val tabRe = Regex("(?:static[ \\t]+)?const[ \\t]+struct[ \\t]+SpriteFrameImage[ \\t]+" + Regex.escape(images) + "[ \\t]*\\[[ \\t]*\\][ \\t]*=[ \\t]*\\{.*?\\};[ \\t]*\\n?", DOT)
            val tab = t.cut(tabRe, blank = true)
            if (tab == null) warns += "não achei a definição da tabela de frames $images: mantida"
            else {
                Regex("\\b(gObjectEventPic_\\w+)\\b").findAll(tab).forEach { picVars += it.groupValues[1] }
                steps += "tabela de frames $images"
            }
        }
    }
    picVars.forEach { dropVar(it) }

    // 6) paleta: só se nada mais usa a tag
    if (tag.isNotEmpty() && tag != "OBJ_EVENT_PAL_TAG_NONE" && tag != "TAG_NONE") {
        val esc = Regex.escape(tag)
        val entry = Regex("^\\{[ \\t]*\\w+[ \\t]*,[ \\t]*$esc[ \\t]*\\}")
        val uses = t.refs(tag, skipLine = { it.startsWith("#define") || entry.containsMatchIn(it) })
        if (uses > 0) {
            warns += "a paleta $tag ainda é usada por $uses referência(s): paleta e #define mantidos"
        } else {
            val entRe = Regex("^[ \\t]*\\{[ \\t]*(\\w+)[ \\t]*,[ \\t]*$esc[ \\t]*\\}[ \\t]*,?[^\\n]*\\n", OW_ML)
            val palVars = ArrayList<String>()
            for (d in t.docs.values) {
                while (true) {
                    val m = entRe.find(d.text) ?: break
                    palVars += m.groupValues[1]
                    d.text = d.text.removeRange(m.range)
                }
            }
            t.cut(Regex("^#define[ \\t]+$esc[ \\t]+[^\\n]*\\n", OW_ML))
            steps += "paleta $tag (entrada na tabela de paletas e #define)"
            if (palVars.isEmpty()) warns += "não achei a entrada de $tag na tabela de paletas"
            palVars.forEach { dropVar(it) }
        }
    }

    // 7) arquivos de imagem citados pelas linhas removidas (só se nada mais os cita)
    val dels = ArrayList<OwFileOut>()
    for (raw in gfxPaths) {
        val gp = sourcePath(raw)
        if (!gp.endsWith(".png") && !gp.endsWith(".pal")) continue
        if (dels.any { it.rel == gp }) continue
        val bytes = src.read(gp) ?: continue
        val stem = gp.substringBeforeLast('.') + "."
        if (t.docs.values.any { it.text.contains(stem) }) {
            warns += "$gp ainda é citado em outro lugar: mantido"
            continue
        }
        dels += OwFileOut(gp, bytes, null)
        steps += "arquivo $gp (vai para o backup)"
    }

    return OwChange(t.docs.values.filter { it.changed }.map { it.out() } + dels, steps, warns)
}

package com.sapolindu.emeraldeditor.ow

/*
 * "Resize": troca o tipo (tamanho), a tabela de anim e/ou a imagem de um OW que já existe.
 * No PC essa janela ainda não grava; as regras de escrita seguem as do "+ Add OW".
 * Só monta o plano; quem grava é o OwViewModel (com backup). Sem dependência do Android.
 */

class OwResizeJob(
    val structName: String,
    val typeIndex: Int,
    /** null = manter a tabela atual. */
    val table: String?,
    /** null = manter a imagem atual. */
    val frames: List<OwImg>?,
)

private const val INFO_H = "$OW_DIR/object_event_graphics_info.h"
private const val GFX_H = "$OW_DIR/object_event_graphics.h"
private const val PIC_H = "$OW_DIR/object_event_pic_tables.h"
private const val MOVEMENT_C = "src/event_object_movement.c"
private const val CONSTS_H = "include/constants/event_objects.h"
private const val RULES = "spritesheet_rules.mk"

fun planResizeOw(src: OwSource, files: Map<String, ByteArray>, job: OwResizeJob): OwChange {
    val t = OwTexts(files)
    val steps = ArrayList<String>()
    val warns = ArrayList<String>()
    val st = job.structName
    val type = OW_TYPES[job.typeIndex]

    val structRe = Regex(
        """const\s+struct\s+ObjectEventGraphicsInfo\s+gObjectEventGraphicsInfo_""" + Regex.escape(st) + """\s*=\s*\{.*?\};""",
        RegexOption.DOT_MATCHES_ALL,
    )
    val doc = t.docs[INFO_H]?.takeIf { structRe.containsMatchIn(it.text) }
        ?: t.filesMatching(structRe).firstOrNull()
        ?: throw OwException("não achei a struct gObjectEventGraphicsInfo_$st")
    var block = structRe.find(doc.text)!!.value
    val original = block
    val f = parseInfoBlocks(block)[st].orEmpty()
    val oldW = f["width"]?.toIntOrNull() ?: throw OwException(".width de $st não é um número; edite à mão")
    val oldH = f["height"]?.toIntOrNull() ?: throw OwException(".height de $st não é um número; edite à mão")

    fun set(field: String, value: String) {
        val re = Regex("""(\.""" + field + """\s*=\s*)[^,\n]+""")
        val m = re.find(block) ?: throw OwException("a struct de $st não tem o campo .$field")
        block = block.replaceRange(m.range, m.groupValues[1] + value)
    }

    val sizeChanged = oldW != type.w || oldH != type.h
    val table = job.table?.takeIf { it != f["anims"] }
    val frames = job.frames
    if (!sizeChanged && table == null && frames == null) throw OwException("nada a alterar")
    if (sizeChanged && frames == null) throw OwException(
        "para mudar o tamanho de ${oldW}x$oldH para ${type.label} escolha também uma imagem nova nesse tamanho",
    )
    if (table != null) {
        set("anims", table)
        steps += "tabela de anim: ${f["anims"]} → $table"
    }
    if (sizeChanged) {
        set("size", (type.w * type.h / 2).toString())
        set("width", type.w.toString())
        set("height", type.h.toString())
        set("oam", "&gObjectEventBaseOam_${type.label}")
        set("subspriteTables", "sOamTables_${type.label}")
        steps += "tipo: ${oldW}x$oldH → ${type.label}"
    }

    val newFiles = ArrayList<OwFileOut>()
    if (frames != null) {
        if (frames.isEmpty() || frames.any { it.w != type.w || it.h != type.h }) throw OwException("frames com tamanho errado")
        val compression = f["compressionMode"]
        if (f["compressed"] == "TRUE" || (compression != null && !compression.endsWith("_NONE") && compression != "0"))
            throw OwException("esse OW usa gráfico comprimido; a troca de imagem não é suportada")
        val images = f["images"].orEmpty()
        val tableMatch = t.tableRe(images)
        val body = t.match(images, tableMatch)
            ?: throw OwException("não achei a tabela de frames ($images) desse OW")
        val vars = Regex("""\bgObjectEventPic_\w+""").findAll(body).map { it.value }.distinct().toList()
        if (vars.isEmpty()) throw OwException("a tabela $images não usa nenhum gObjectEventPic_*")

        val gfx = t.docs[GFX_H] ?: throw OwException("não consegui ler $GFX_H")
        val incgfx = gfx.text.contains("INCGFX_")

        // a tabela / variável / png são só deste OW?
        val tableShared = t.refs(images, skipExtern = true) > 2 // definição + .images deste OW
        val oldVar = vars.first()
        val oldInc = t.incOf(oldVar)
        val rowsInTable = word(oldVar).findAll(body).count()
        val varShared = vars.size > 1 || t.refs(oldVar, skipExtern = true) - rowsInTable > 1
        val pathShared = oldInc != null &&
            t.docs.values.sumOf { d -> Regex(Regex.escape("\"" + oldInc.substringBeforeLast('.') + ".")).findAll(d.text).count() } > 1
        val reuse = !tableShared && !varShared && !pathShared && oldInc != null

        fun findName(): Pair<String, String> {
            var n = 1
            while (true) {
                val name = if (n == 1) st else "${st}_$n"
                val png = "graphics/object_events/pics/people/${name.lowercase()}.png"
                val taken = t.refs("gObjectEventPic_$name") > 0 || t.refs("sPicTable_$name") > (if ("sPicTable_$name" == images && !tableShared) 2 else 0) ||
                    t.refs("gObjectEventPal_$name") > 0 || src.exists(png) ||
                    src.exists("graphics/object_events/palettes/${name.lowercase()}.pal")
                if (!taken) return name to png
                n++
                if (n > 50) throw OwException("não achei um nome livre para a imagem nova")
            }
        }

        // o mesmo nome serve para a paleta e a imagem novas
        val free by lazy { findName() }

        // ---- paleta: mantém se as cores couberem; senão regrava (se for só dele) ou cria uma própria
        val strip = IntArray(type.w * type.h * frames.size)
        for ((i, fr) in frames.withIndex()) System.arraycopy(fr.px, 0, strip, i * type.w * type.h, type.w * type.h)
        val red = reducePalette(type.w, type.h * frames.size, strip)
        var pal = red.pal
        var idx = red.idx

        val tag = f["paletteTag"].orEmpty()
        val current = t.paletteOf(tag)
        val curColors = current?.second?.let { path ->
            src.read(path)?.let { if (path.endsWith(".png")) decodeIndexedPng(it)?.pal else parseJasc(String(it, Charsets.UTF_8)) }
        }
        val map = IntArray(16)
        var fits = curColors != null && curColors.size >= 16
        if (fits) {
            val used = idx.map { it.toInt() }.toSet() - 0
            for (i in used) {
                val at = (1 until 16).firstOrNull { gbaColor(curColors!![it]) == gbaColor(pal[i]) }
                if (at == null) { fits = false; break }
                map[i] = at
            }
        }
        if (fits) {
            idx = ByteArray(idx.size) { map[idx[it].toInt()].toByte() }
            pal = curColors!!.copyOf(16)
            steps += "paleta: a imagem cabe na paleta atual ($tag), nada muda nela"
        } else {
            val entry = Regex("""^\{\s*\w+\s*,\s*""" + Regex.escape(tag) + """\s*\}""")
            val otherUses = t.refs(tag, skipLine = { it.startsWith("#define") || entry.containsMatchIn(it) })
            val palOnlyMine = current != null && current.second.endsWith(".pal") && otherUses == 1 &&
                tag.startsWith("OBJ_EVENT_PAL_TAG_") &&
                t.refs(current.first, skipExtern = true) == 2 && // definição + entrada na tabela
                t.docs.values.sumOf { d -> Regex(Regex.escape("\"" + current.second.substringBeforeLast('.') + ".")).findAll(d.text).count() } == 1
            if (palOnlyMine) {
                newFiles += OwFileOut(current!!.second, src.read(current.second), palText(pal).toByteArray())
                steps += "paleta própria atualizada: ${current.second}"
            } else {
                val name = free.first
                val defTag = Regex("""^#define[ \t]+OBJ_EVENT_PAL_TAG_\w+[ \t]+0x""", OW_ML)
                val consts = listOfNotNull(t.docs[CONSTS_H], t.docs[MOVEMENT_C]).firstOrNull { defTag.containsMatchIn(it.text) }
                    ?: throw OwException("não achei onde as OBJ_EVENT_PAL_TAG_* são definidas")
                var up = owUpper(name)
                var k = 2
                while (t.refs("OBJ_EVENT_PAL_TAG_$up") > 0) up = owUpper(name) + "_" + k++
                val tags = HashSet<Int>()
                var max = 0x1000
                var lastEnd = -1
                for (m in Regex("""^#define[ \t]+OBJ_EVENT_PAL_TAG_\w+[ \t]+0x([0-9A-Fa-f]+).*$""", OW_ML).findAll(consts.text)) {
                    val v = m.groupValues[1].toLong(16).toInt()
                    tags += v
                    if (v < 0x8000) max = maxOf(max, v)
                    lastEnd = m.range.last + 1
                }
                var value = max + 1
                while (value in tags) value++
                if (lastEnd < 0 || value >= 0x8000) throw OwException("não achei uma OBJ_EVENT_PAL_TAG livre")
                val newTag = "OBJ_EVENT_PAL_TAG_$up"
                consts.text = consts.text.substring(0, lastEnd) + "\n#define $newTag          0x" +
                    value.toString(16).uppercase().padStart(4, '0') + consts.text.substring(lastEnd)
                val palRel = "graphics/object_events/palettes/${name.lowercase()}.pal"
                gfx.text = gfx.text.trimEnd('\n') + "\n" + if (incgfx)
                    "const u16 gObjectEventPal_$name[] = INCGFX_U16(\"$palRel\", \".gbapal\");\n"
                else "const u16 gObjectEventPal_$name[] = INCBIN_U16(\"${palRel.removeSuffix(".pal")}.gbapal\");\n"
                val mov = t.docs[MOVEMENT_C] ?: throw OwException("não consegui ler $MOVEMENT_C")
                val pm = Regex("""sObjectEventSpritePalettes\[\]\s*=\s*\{[^\n]*\n""").find(mov.text)
                    ?: throw OwException("não achei sObjectEventSpritePalettes")
                val at = pm.range.last + 1
                mov.text = mov.text.substring(0, at) + "    {gObjectEventPal_$name, $newTag},\n" + mov.text.substring(at)
                set("paletteTag", newTag)
                newFiles += OwFileOut(palRel, null, palText(pal).toByteArray())
                steps += "paleta nova só para este OW: $newTag ($palRel)"
                warns += "o OW continua no mesmo paletteSlot (${f["paletteSlot"]}); confira no jogo se outro OW na tela não disputa esse slot. " +
                    "Reflexos e trocas de paleta especiais da tag antiga não acompanham."
            }
        }

        // ---- imagem e tabela de frames
        val tw = type.w / 8
        val th = type.h / 8
        val png = encodePng4(type.w, type.h * frames.size, idx, pal)
        val pics = t.docs[PIC_H] ?: throw OwException("não consegui ler $PIC_H")
        val picVar: String
        val pngRel: String
        var tableName = images
        if (reuse) {
            picVar = oldVar
            pngRel = sourcePath(oldInc!!)
            newFiles += OwFileOut(pngRel, src.read(pngRel), png)
            if (sizeChanged) {
                val line = Regex("""^.*\b$picVar\s*\[[^\]]*\]\s*=\s*INC.*$""", OW_ML)
                for (d in t.filesMatching(line)) {
                    val m = line.find(d.text)!!
                    d.text = d.text.replaceRange(m.range, sizeFlags(m.value, tw, th))
                }
            }
            steps += "imagem regravada: $pngRel (${frames.size} frames)"
        } else {
            val (name, rel) = free
            picVar = "gObjectEventPic_$name"
            pngRel = rel
            newFiles += OwFileOut(rel, null, png)
            gfx.text = gfx.text.trimEnd('\n') + "\n" + if (incgfx)
                "const u16 $picVar[] = INCGFX_U16(\"$rel\", \".4bpp\", \"-mwidth $tw -mheight $th\");\n"
            else "const u32 $picVar[] = INCBIN_U32(\"${rel.removeSuffix(".png")}.4bpp\");\n"
            if (tableShared) tableName = "sPicTable_$name"
            steps += "imagem nova: $rel (a antiga é usada por outras coisas e foi mantida)"
        }

        // projetos antigos (INCBIN): o tamanho do tile fica no spritesheet_rules.mk
        if (!incgfx) {
            val raw = src.read(RULES) ?: throw OwException("não consegui ler $RULES")
            val rules = OwDoc(RULES, raw)
            val tail = pngRel.removePrefix("graphics/object_events/").removeSuffix(".png") + ".4bpp:"
            val rule = Regex("""^[^\n]*""" + Regex.escape(tail) + """[^\n]*\n[^\n]*-mwidth[^\n]*$""", OW_ML).find(rules.text)
            if (rule != null) rules.text = rules.text.replaceRange(rule.range, sizeFlags(rule.value, tw, th))
            else rules.text = rules.text.trimEnd('\n') + "\n\n\$(OBJEVENTGFXDIR)/${tail.removeSuffix(":")}: %.4bpp: %.png\n\t\$(GFX) \$< \$@ -mwidth $tw -mheight $th\n"
            if (rules.changed) newFiles += rules.out()
        }

        val rows = if (pics.text.contains("overworld_ascending_frames("))
            "    overworld_ascending_frames($picVar, $tw, $th),\n"
        else frames.indices.joinToString("") { "    overworld_frame($picVar, $tw, $th, $it),\n" }
        if (tableName == images) {
            val owner = t.docs.values.first { tableMatch.containsMatchIn(it.text) }
            val m = tableMatch.find(owner.text)!!
            val group = m.groups[1]!!.range
            owner.text = owner.text.replaceRange(group, "\n$rows")
        } else {
            pics.text = pics.text.trimEnd('\n') + "\n\nstatic const struct SpriteFrameImage $tableName[] = {\n$rows};\n"
            set("images", tableName)
        }

        val oldCount = if (body.contains("overworld_ascending_frames(")) {
            oldInc?.let { src.read(sourcePath(it)) }?.let { decodeIndexedPng(it) }?.let { (it.w / oldW) * (it.h / oldH) } ?: 0
        } else Regex("""\bgObjectEventPic_\w+""").findAll(body).count()
        if (frames.size < oldCount) warns += "o OW tinha $oldCount frames e a imagem nova tem ${frames.size}: " +
            "animações que usam os frames que faltam (correr, etc.) vão aparecer erradas"
    }

    // a struct é trocada por último (o arquivo pode ter mudado acima)
    if (block != original) {
        if (!doc.text.contains(original)) throw OwException("não consegui atualizar a struct de $st")
        doc.text = doc.text.replace(original, block)
    }

    val changed = t.docs.values.filter { it.changed }.map { it.out() }
    return OwChange(changed + newFiles, steps, warns)
}

private fun sizeFlags(s: String, tw: Int, th: Int) =
    s.replace(Regex("""-mwidth\s+\d+"""), "-mwidth $tw").replace(Regex("""-mheight\s+\d+"""), "-mheight $th")

/** Compara cores no formato do GBA (5 bits por canal). */
private fun gbaColor(c: Int) = ((c shr 19) and 31 shl 10) or ((c shr 11) and 31 shl 5) or ((c shr 3) and 31)

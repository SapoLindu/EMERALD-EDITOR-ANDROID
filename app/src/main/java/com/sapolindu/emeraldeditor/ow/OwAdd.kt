package com.sapolindu.emeraldeditor.ow

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.math.sqrt

/*
 * "+ Add OW": cria um sprite de overworld novo no projeto (decomp).
 * Porta do owspritepage.cpp (OwSpritePage::validateAddForm / owAddCommit) do Emerald Editor do PC.
 * Sem dependência do Android: tudo aqui é testável na JVM.
 *
 * Regra de ouro (igual ao PC): monta TUDO em memória e só devolve o plano se todas as etapas
 * passarem. Quem chama grava os arquivos (com backup) e desfaz se algum falhar.
 */

class OwType(val w: Int, val h: Int) {
    val label: String get() = "${w}x$h"
}

/** Os 5 tamanhos do PC, na mesma ordem (Tipo 1..5). */
val OW_TYPES = listOf(OwType(16, 32), OwType(32, 32), OwType(16, 16), OwType(64, 64), OwType(128, 64))

val OW_PAL_SLOTS = listOf(
    "PALSLOT_PLAYER", "PALSLOT_NPC_1", "PALSLOT_NPC_2", "PALSLOT_NPC_3", "PALSLOT_NPC_4", "PALSLOT_NPC_SPECIAL",
)

const val OW_NO_REFLECT = "OBJ_EVENT_PAL_TAG_NONE"

class OwException(msg: String) : Exception(msg)

// ---------------------------------------------------------------- imagem

/** Imagem ARGB simples (0xAARRGGBB), sem depender do Android. */
class OwImg(val w: Int, val h: Int, val px: IntArray) {
    fun copy(x: Int, y: Int, cw: Int, ch: Int): OwImg {
        val out = IntArray(cw * ch)
        for (j in 0 until ch) System.arraycopy(px, (y + j) * w + x, out, j * cw, cw)
        return OwImg(cw, ch, out)
    }
}

// ---------------------------------------------------------------- nome

class NameCheck(val name: String, val error: String?, val changed: Boolean)

/** Espaço vira "_"; qualquer outro caractere inválido bloqueia (igual ao normalize_ow_name do py). */
fun normalizeOwName(raw: String): NameCheck {
    val trimmed = raw.trim()
    val name = trimmed.replace(Regex("\\s+"), "_").replace(Regex("_+"), "_").trim('_')
    val changed = name != trimmed
    if (name.isEmpty()) return NameCheck(name, "nome vazio", changed)
    val bad = LinkedHashSet<Char>()
    for (c in name) if (!(c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_')) bad += c
    if (bad.isNotEmpty())
        return NameCheck(name, "caractere(s) inválido(s): " + bad.joinToString(" ") { "'$it'" } + " (use só letras sem acento, números e _)", changed)
    if (name[0].isDigit()) return NameCheck(name, "o nome não pode começar com número", changed)
    return NameCheck(name, null, changed)
}

/** BrendanPijama -> BRENDAN_PIJAMA (OBJ_EVENT_GFX_BRENDAN_PIJAMA) */
fun owUpper(name: String): String = name.replace(Regex("(?<=[^_])(?=[A-Z])"), "_").uppercase()

// ---------------------------------------------------------------- detectar / converter frames

/** Índice do tipo cuja grade fangame 3x4 tem o tamanho da imagem, ou -1. */
fun detectGridType(w: Int, h: Int): Int = OW_TYPES.indexOfFirst { w == 3 * it.w && h == 4 * it.h }

/** Cor do canto (ou alfa < 128) vira transparente. Só para o preview; ao gravar vale o owReduce. */
fun makeTransparent(img: OwImg): OwImg {
    if (img.px.isEmpty()) return img
    val key = img.px[0]
    val cornerClear = (key ushr 24) < 128
    val out = IntArray(img.px.size)
    for (i in out.indices) {
        val p = img.px[i]
        out[i] = if ((p ushr 24) < 128 || (!cornerClear && (p and 0xFFFFFF) == (key and 0xFFFFFF))) 0 else p
    }
    return OwImg(img.w, img.h, out)
}

class Normalized(val frames: List<OwImg>, val summary: String, val error: String?)

/** Linhas da grade fangame na ordem em que o jogo usa: S, N, W, S1, S2, N1, N2, W1, W2. */
private val STRIP = listOf('S' to 0, 'N' to 0, 'W' to 0, 'S' to 1, 'S' to 2, 'N' to 1, 'N' to 2, 'W' to 1, 'W' to 2)

/**
 * Mesma lógica do auto_normalize_sprite_image do py: grade 3x4 / spritesheet horizontal / tira vertical.
 * layout: "auto" | "grid" | "none". order: "SNEW" | "SWEN" | "SNWE" (linhas da grade, de cima p/ baixo).
 */
fun normalizeFrames(src: OwImg, fw: Int, fh: Int, layout: String, order: String): Normalized {
    fun fail(m: String) = Normalized(emptyList(), "", m)
    val w = src.w
    val h = src.h
    val isGrid = w == 3 * fw && h == 4 * fh
    if (layout == "grid" && !isGrid)
        return fail("layout 'grade fangame' exige ${3 * fw}x${4 * fh}px (3 colunas x 4 linhas de ${fw}x${fh}px), mas a imagem tem ${w}x${h}px.")
    if (layout != "none" && isGrid) {
        val out = ArrayList<OwImg>()
        for ((d, c) in STRIP) {
            val r = order.indexOf(d)
            if (r < 0) return fail("ordem de linhas inválida: $order")
            out += src.copy(c * fw, r * fh, fw, fh)
        }
        return Normalized(out, "grade fangame ${w}x${h}px → tira vertical de 9 frames (${fw}x${fh * 9}px), ordem $order", null)
    }
    if (w == fw) {
        if (h <= 0 || h % fh != 0) return fail("altura (${h}px) não é múltiplo de ${fh}px (altura de 1 frame).")
        val out = (0 until h step fh).map { src.copy(0, it, fw, fh) }
        return Normalized(out, "${w}x${h}px → tira vertical, ${out.size} frame(s) de ${fw}x${fh}px", null)
    }
    if (layout != "none" && h == fh && w % fw == 0) {
        val out = (0 until w step fw).map { src.copy(it, 0, fw, fh) }
        return Normalized(out, "${w}x${h}px → spritesheet horizontal convertida para tira vertical, ${out.size} frame(s) de ${fw}x${fh}px", null)
    }
    return fail(
        "a imagem (${w}x${h}px) não bate com o tipo (${fw}x${fh}px por frame): precisa ser tira vertical " +
            "(${fw}px de largura), spritesheet horizontal de 1 linha (${fh}px de altura) ou grade 3x4.",
    )
}

/** Texto de diagnóstico da imagem, igual ao showPngInfo do py. */
fun imageInfo(w: Int, h: Int, typeIndex: Int): String {
    val t = OW_TYPES[typeIndex]
    val fw = t.w
    val fh = t.h
    val s = "Imagem selecionada: ${w}x${h}px. "
    return s + when {
        w == fw && h % fh == 0 -> "✓ tira vertical, ${h / fh} frame(s) detectado(s) (${fw}x${fh}px cada)."
        w == fw -> "⚠ altura (${h}px) não é múltiplo de ${fh}px (altura de 1 frame do tipo ${typeIndex + 1})."
        w == 3 * fw && h == 4 * fh -> "✓ grade fangame 3x4 detectada - será convertida para os 9 frames do jogo."
        h == fh && w % fw == 0 -> "✓ spritesheet horizontal detectada (${w / fw} frame(s) lado a lado) - será convertida automaticamente para tira vertical."
        else -> "⚠ essa imagem não bate nem como tira vertical (precisa ${fw}px de largura) nem como spritesheet horizontal de 1 linha (precisa ${fh}px de altura, múltiplo de ${fw}px de largura)."
    }
}

// ---------------------------------------------------------------- 16 cores (GBA)

/** GBA: 5 bits por canal. Devolve RGB sem alfa. */
private fun snap(c: Int): Int {
    fun e(v: Int): Int { val s = v shr 3; return (s shl 3) or (s shr 2) }
    return (e((c shr 16) and 0xFF) shl 16) or (e((c shr 8) and 0xFF) shl 8) or e(c and 0xFF)
}

private fun dist(a: Int, b: Int): Double {
    val r = ((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)
    val g = ((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)
    val bl = (a and 0xFF) - (b and 0xFF)
    return sqrt((2.0 * r * r + 4.0 * g * g + 3.0 * bl * bl) / 9.0)
}

class Reduced(val pal: IntArray, val idx: ByteArray, val info: String)

private class Cnt(var n: Int, val rgb: Int)

/** 15 cores + fundo (índice 0 = transparente ou cor do canto superior esquerdo). */
fun reducePalette(w: Int, h: Int, px: IntArray): Reduced {
    val corner = px[0]
    val clear = (corner ushr 24) < 128
    fun isBg(p: Int): Boolean {
        if ((p ushr 24) < 128) return true
        return !clear && ((p and 0xFFFFFF) == (corner and 0xFFFFFF) || dist(p and 0xFFFFFF, corner and 0xFFFFFF) <= 6.0)
    }
    val count = HashMap<Int, Int>()
    for (p in px) if (!isBg(p)) { val s = snap(p); count[s] = (count[s] ?: 0) + 1 }
    val more = Comparator<Cnt> { a, b -> if (a.n != b.n) b.n.compareTo(a.n) else a.rgb.compareTo(b.rgb) }
    var c = count.map { Cnt(it.value, it.key) }.sortedWith(more).toMutableList()
    val original = c.size
    if (c.size > 96) c = c.subList(0, 96).toMutableList() // não é pixel art: fica com as 96 mais usadas
    while (c.size > 15) {
        var a = 0
        var b = 1
        var best = 1e9
        for (i in c.indices) for (k in i + 1 until c.size) {
            val d = dist(c[i].rgb, c[k].rgb)
            if (d < best) { best = d; a = i; b = k }
        }
        if (best <= 24.0) { // funde as parecidas, mantendo a mais usada
            if (c[b].n > c[a].n) { val t = a; a = b; b = t }
            c[a].n += c[b].n
            c.removeAt(b)
        } else { // descarta a menos usada
            c.sortWith(more)
            c.removeAt(c.size - 1)
        }
    }
    c.sortWith(more)
    val pal = IntArray(16)
    pal[0] = if (clear) 0 else snap(corner)
    for ((i, e) in c.withIndex()) pal[i + 1] = e.rgb
    val used = c.size + 1
    val idx = ByteArray(w * h)
    if (used >= 2) for (i in px.indices) {
        val p = px[i]
        if (isBg(p)) continue
        val sc = snap(p)
        var best = 1
        for (k in 2 until used) if (dist(sc, pal[k]) < dist(sc, pal[best])) best = k
        idx[i] = best.toByte()
    }
    return Reduced(pal, idx, "$original cor(es) → ${used - 1} + fundo")
}

// ---------------------------------------------------------------- PNG indexado de 4 bits

/** PNG de 4 bits (o Bitmap.compress gravaria 32 bits) + paleta de 16 cores, como o PC grava. */
fun encodePng4(w: Int, h: Int, idx: ByteArray, pal: IntArray): ByteArray {
    require(w % 2 == 0) { "largura precisa ser par" }
    val out = ByteArrayOutputStream()
    val o = DataOutputStream(out)
    o.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
    fun chunk(type: String, data: ByteArray) {
        val td = type.toByteArray(Charsets.US_ASCII) + data
        o.writeInt(data.size)
        o.write(td)
        o.writeInt(CRC32().apply { update(td) }.value.toInt())
    }
    chunk("IHDR", ByteBuffer.allocate(13).putInt(w).putInt(h).put(4).put(3).put(0).put(0).put(0).array())
    chunk("PLTE", ByteArray(48) { (pal[it / 3] shr (16 - 8 * (it % 3))).toByte() })
    val z = ByteArrayOutputStream()
    DeflaterOutputStream(z).use { s ->
        for (y in 0 until h) {
            s.write(0)
            for (x in 0 until w step 2) s.write((idx[y * w + x].toInt() shl 4) or idx[y * w + x + 1].toInt())
        }
    }
    chunk("IDAT", z.toByteArray())
    chunk("IEND", ByteArray(0))
    return out.toByteArray()
}

fun palText(pal: IntArray): String {
    val sb = StringBuilder("JASC-PAL\r\n0100\r\n16\r\n")
    for (c in pal) sb.append((c shr 16) and 0xFF).append(' ').append((c shr 8) and 0xFF).append(' ').append(c and 0xFF).append("\r\n")
    return sb.toString()
}

// ---------------------------------------------------------------- gravação no decomp

/** O que o plano precisa ler do projeto. */
interface OwSource {
    fun read(rel: String): ByteArray?
    fun exists(rel: String): Boolean
}

class OwAddJob(
    val name: String,
    val table: String,
    val palSlot: String,
    val reflect: String,
    val frames: List<OwImg>,
    val fw: Int,
    val fh: Int,
) {
    val upper: String = owUpper(name)
}

/** [orig] != null: arquivo que já existia (vai para o backup). */
class OwFileOut(val rel: String, val orig: ByteArray?, val data: ByteArray)

class OwPlan(val files: List<OwFileOut>, val info: String)

private class Doc(val rel: String, val orig: ByteArray, val crlf: Boolean, var text: String)

private val ML = RegexOption.MULTILINE

private fun has(t: String, pattern: String) = Regex(pattern, ML).containsMatchIn(t)

private fun append(t: String, add: String): String = t.trimEnd('\n') + "\n" + add

fun planAddOw(src: OwSource, j: OwAddJob): OwPlan {
    val low = j.name.lowercase()
    val pngRel = "graphics/object_events/pics/people/$low.png"
    val palRel = "graphics/object_events/palettes/$low.pal"
    val tw = (j.fw / 8).toString()
    val th = (j.fh / 8).toString()
    fun fill(s: String) = s.replace("@NAME@", j.name).replace("@UP@", j.upper).replace("@PNG@", pngRel)
        .replace("@PAL@", palRel).replace("@TW@", tw).replace("@TH@", th)

    if (!Regex("^[A-Za-z_][A-Za-z0-9_]*$").matches(j.reflect)) throw OwException("Reflection Palette Tag inválida")
    if (j.frames.isEmpty()) throw OwException("nenhum frame")

    val docs = ArrayList<Doc>()
    fun load(rel: String): Doc {
        val raw = src.read(rel) ?: throw OwException("não consegui ler $rel")
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString()
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw OwException("$rel não é UTF-8")
        }
        val d = Doc(rel, raw, raw.indices.any { it + 1 < raw.size && raw[it] == '\r'.code.toByte() && raw[it + 1] == '\n'.code.toByte() },
            text.replace("\r\n", "\n"))
        docs += d
        return d
    }
    fun exists(what: String): Nothing = throw OwException("já existe $what no projeto")

    // 1) constantes: id do OW e tag da paleta
    val consts = load("include/constants/event_objects.h")
    var t = consts.text
    if (has(t, fill("\\bOBJ_EVENT_(GFX|PAL_TAG)_@UP@\\b"))) exists(fill("OBJ_EVENT_*_@UP@"))
    val numDef = Regex("^#define[ \\t]+NUM_OBJ_EVENT_GFX[ \\t]+(\\d+)\\b", ML).find(t)
    val numEnum = Regex("^([ \\t]*)NUM_OBJ_EVENT_GFX\\b", ML).find(t)
    if (numDef != null) {
        val n = numDef.groupValues[1].toInt()
        t = t.replaceRange(numDef.range, fill("#define OBJ_EVENT_GFX_@UP@ $n\n#define NUM_OBJ_EVENT_GFX ${n + 1}"))
    } else if (numEnum != null) {
        t = t.substring(0, numEnum.range.first) + numEnum.groupValues[1] + fill("OBJ_EVENT_GFX_@UP@,\n") + t.substring(numEnum.range.first)
    } else {
        val l = Regex("^.*NUM_OBJ_EVENT_GFX.*$", ML).find(t)?.value
        throw OwException("formato de NUM_OBJ_EVENT_GFX não reconhecido: $l")
    }
    val tags = HashSet<Int>()
    var maxTag = 0x1000
    var lastEnd = -1
    for (m in Regex("^#define[ \\t]+OBJ_EVENT_PAL_TAG_\\w+[ \\t]+0x([0-9A-Fa-f]+).*$", ML).findAll(t)) {
        val v = m.groupValues[1].toLong(16).toInt()
        tags += v
        if (v < 0x8000) maxTag = maxOf(maxTag, v) // bit 15 = imune ao dia/noite
        lastEnd = m.range.last + 1
    }
    var tag = maxTag + 1
    while (tag in tags) tag++
    if (lastEnd < 0 || tag >= 0x8000) throw OwException("não achei uma OBJ_EVENT_PAL_TAG livre")
    t = t.substring(0, lastEnd) + fill("\n#define OBJ_EVENT_PAL_TAG_@UP@          0x") +
        tag.toString(16).uppercase().padStart(4, '0') + t.substring(lastEnd)
    consts.text = t

    // 2) gráficos (INCGFX nas versões novas, INCBIN + spritesheet_rules nas antigas)
    val gfx = load("src/data/object_events/object_event_graphics.h")
    t = gfx.text
    if (has(t, fill("\\bgObjectEventP(ic|al)_@NAME@\\b"))) exists(fill("gObjectEventPic/Pal_@NAME@"))
    val incgfx = t.contains("INCGFX_U16")
    t = if (incgfx) append(
        t,
        fill(
            "const u16 gObjectEventPic_@NAME@[] = INCGFX_U16(\"@PNG@\", \".4bpp\", \"-mwidth @TW@ -mheight @TH@\");\n" +
                "const u16 gObjectEventPal_@NAME@[] = INCGFX_U16(\"@PAL@\", \".gbapal\");\n",
        ),
    ) else append(
        t,
        fill("const u32 gObjectEventPic_@NAME@[] = INCBIN_U32(\"@PNG@\");\nconst u16 gObjectEventPal_@NAME@[] = INCBIN_U16(\"@PAL@\");\n")
            .replace(".png", ".4bpp").replace(".pal\"", ".gbapal\""),
    )
    gfx.text = t

    // 3) pic table
    val pics = load("src/data/object_events/object_event_pic_tables.h")
    t = pics.text
    if (has(t, fill("\\bsPicTable_@NAME@\\b"))) exists(fill("sPicTable_@NAME@"))
    val rows = if (t.contains("overworld_ascending_frames("))
        fill("    overworld_ascending_frames(gObjectEventPic_@NAME@, @TW@, @TH@),\n")
    else j.frames.indices.joinToString("") { fill("    overworld_frame(gObjectEventPic_@NAME@, @TW@, @TH@, $it),\n") }
    t = append(t, "\n" + fill("static const struct SpriteFrameImage sPicTable_@NAME@[] = {\n") + rows + "};\n")
    pics.text = t

    // 4) graphics info (acompanha o formato dos structs que o projeto já tem)
    val info = load("src/data/object_events/object_event_graphics_info.h")
    t = info.text
    if (has(t, fill("\\bgObjectEventGraphicsInfo_@NAME@\\b"))) exists(fill("gObjectEventGraphicsInfo_@NAME@"))
    val compMode = t.contains(".compressionMode")
    val compBool = !compMode && t.contains(".compressed")
    val sb = StringBuilder()
    sb.append("\nconst struct ObjectEventGraphicsInfo gObjectEventGraphicsInfo_@NAME@ = {\n")
    sb.append("    .tileTag = TAG_NONE,\n")
    sb.append("    .paletteTag = OBJ_EVENT_PAL_TAG_@UP@,\n")
    sb.append("    .reflectionPaletteTag = ${j.reflect},\n")
    sb.append("    .size = ${j.fw * j.fh / 2},\n")
    sb.append("    .width = ${j.fw},\n")
    sb.append("    .height = ${j.fh},\n")
    sb.append("    .paletteSlot = ${j.palSlot},\n")
    sb.append("    .shadowSize = SHADOW_SIZE_M,\n")
    sb.append("    .inanimate = FALSE,\n")
    if (compBool) sb.append("    .compressed = FALSE,\n")
    sb.append("    .tracks = TRACKS_FOOT,\n")
    if (compMode) sb.append("    .compressionMode = OBJECT_EVENT_COMPRESSION_NONE,\n")
    sb.append("    .oam = &gObjectEventBaseOam_${j.fw}x${j.fh},\n")
    sb.append("    .subspriteTables = sOamTables_${j.fw}x${j.fh},\n")
    sb.append("    .anims = ${j.table},\n")
    sb.append("    .images = sPicTable_@NAME@,\n")
    if (t.contains(".affineAnims") || !(compMode || compBool)) sb.append("    .affineAnims = gDummySpriteAffineAnimTable,\n")
    sb.append("};\n")
    info.text = append(t, fill(sb.toString()))

    // 5) ponteiros
    val ptr = load("src/data/object_events/object_event_graphics_info_pointers.h")
    t = ptr.text
    val decl = t.indexOf("const struct ObjectEventGraphicsInfo *const gObjectEventGraphicsInfoPointers[")
    val close = if (decl < 0) -1 else t.indexOf("\n};", decl)
    if (close < 0) throw OwException("não achei o array gObjectEventGraphicsInfoPointers")
    t = t.substring(0, close + 1) + fill("    [OBJ_EVENT_GFX_@UP@] = &gObjectEventGraphicsInfo_@NAME@,\n") + t.substring(close + 1)
    t = t.substring(0, decl) + fill("extern const struct ObjectEventGraphicsInfo gObjectEventGraphicsInfo_@NAME@;\n") + t.substring(decl)
    ptr.text = t

    // 6) tabela de paletas
    val mov = load("src/event_object_movement.c")
    t = mov.text
    val pm = Regex("sObjectEventSpritePalettes\\[\\]\\s*=\\s*\\{[^\\n]*\\n").find(t) ?: throw OwException("não achei sObjectEventSpritePalettes")
    val at = pm.range.last + 1
    t = t.substring(0, at) + fill("    {gObjectEventPal_@NAME@, OBJ_EVENT_PAL_TAG_@UP@},\n") + t.substring(at)
    mov.text = t

    if (!incgfx) {
        val rules = load("spritesheet_rules.mk")
        rules.text = append(rules.text, "\n" + fill("\$(OBJEVENTGFXDIR)/people/$low.4bpp: %.4bpp: %.png\n\t\$(GFX) \$< \$@ -mwidth @TW@ -mheight @TH@\n"))
    }

    // 7) PNG e .pal
    val strip = IntArray(j.fw * j.fh * j.frames.size)
    for ((i, f) in j.frames.withIndex()) {
        require(f.w == j.fw && f.h == j.fh) { "frame com tamanho errado" }
        System.arraycopy(f.px, 0, strip, i * j.fw * j.fh, j.fw * j.fh)
    }
    val red = reducePalette(j.fw, j.fh * j.frames.size, strip)
    for (rel in listOf(pngRel, palRel)) if (src.exists(rel)) exists(rel)

    val out = ArrayList<OwFileOut>()
    for (d in docs) {
        val s = if (d.crlf) d.text.replace("\n", "\r\n") else d.text
        out += OwFileOut(d.rel, d.orig, s.toByteArray(Charsets.UTF_8))
    }
    out += OwFileOut(pngRel, null, encodePng4(j.fw, j.fh * j.frames.size, red.idx, red.pal))
    out += OwFileOut(palRel, null, palText(red.pal).toByteArray(Charsets.UTF_8))
    return OwPlan(out, red.info)
}

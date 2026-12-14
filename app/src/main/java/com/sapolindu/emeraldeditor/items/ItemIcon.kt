package com.sapolindu.emeraldeditor.items

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.InflaterInputStream
import kotlin.math.abs

/*
 * Ícones de item: PNG indexado 24x24 (4 ou 8 bits) + paleta .pal (JASC, 16 cores).
 * Porta do importIcon/exportIcon/loadIcon do itemspage.cpp. Sem dependência do Android.
 * Regra do PC: importar troca só os ÍNDICES de cor; a paleta do item é mantida.
 */

/** PNG indexado: índices por pixel (um por posição), profundidade original e paleta do PLTE (0xRRGGBB). */
class IconPng(val w: Int, val h: Int, val depth: Int, val idx: IntArray, val pal: IntArray)

/** Lê PNG indexado sem entrelaçamento. Lança ItemException com mensagem em português se não servir. */
fun decodeIconPng(b: ByteArray): IconPng {
    try {
        if (b.size < 8 || b[1].toInt() != 'P'.code || b[2].toInt() != 'N'.code || b[3].toInt() != 'G'.code) throw ItemException("Arquivo não é um PNG.")
        val d = DataInputStream(b.inputStream())
        d.readLong()
        var w = 0
        var h = 0
        var depth = 0
        var type = -1
        var pal = IntArray(0)
        val z = ByteArrayOutputStream()
        while (true) {
            val n = d.readInt()
            val t = String(ByteArray(4).also { d.readFully(it) })
            val c = ByteArray(n).also { d.readFully(it) }
            d.readInt()
            if (t == "IHDR") {
                val i = DataInputStream(c.inputStream())
                w = i.readInt(); h = i.readInt()
                depth = c[8].toInt(); type = c[9].toInt()
                if (type != 3) throw ItemException("O PNG precisa ser indexado (com paleta), não colorido.")
                if (c[12].toInt() != 0) throw ItemException("O PNG não pode ser entrelaçado.")
                if (depth !in setOf(1, 2, 4, 8)) throw ItemException("Profundidade de bits $depth não suportada.")
            }
            if (t == "PLTE") pal = IntArray(n / 3) {
                ((c[it * 3].toInt() and 255) shl 16) or ((c[it * 3 + 1].toInt() and 255) shl 8) or (c[it * 3 + 2].toInt() and 255)
            }
            if (t == "IDAT") z.write(c)
            if (t == "IEND") break
        }
        if (type != 3) throw ItemException("O PNG precisa ser indexado (com paleta).")
        if (w <= 0 || h <= 0 || w > 4096 || h > 4096) throw ItemException("Tamanho do PNG inválido.")
        val raw = DataInputStream(InflaterInputStream(z.toByteArray().inputStream()))
        val stride = (w * depth + 7) / 8
        var prev = IntArray(stride)
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val f = raw.readUnsignedByte()
            val row = IntArray(stride)
            // PNG filtra por byte, com bpp = 1 para todas as profundidades indexadas
            for (x in 0 until stride) {
                val a = if (x > 0) row[x - 1] else 0
                val up = prev[x]
                val ul = if (x > 0) prev[x - 1] else 0
                val p = a + up - ul
                val paeth = if (abs(p - a) <= abs(p - up) && abs(p - a) <= abs(p - ul)) a else if (abs(p - up) <= abs(p - ul)) up else ul
                row[x] = (raw.readUnsignedByte() + when (f) { 1 -> a; 2 -> up; 3 -> (a + up) / 2; 4 -> paeth; else -> 0 }) and 255
            }
            for (x in 0 until w) px[y * w + x] = (row[x * depth / 8] shr (8 - depth - x * depth % 8)) and ((1 shl depth) - 1)
            prev = row
        }
        return IconPng(w, h, depth, px, pal)
    } catch (e: ItemException) {
        throw e
    } catch (e: Exception) {
        throw ItemException("Não consegui ler o PNG (arquivo corrompido ou formato não suportado).")
    }
}

private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
    val o = java.io.DataOutputStream(out)
    o.writeInt(data.size)
    val tb = type.toByteArray(Charsets.US_ASCII)
    o.write(tb)
    o.write(data)
    val crc = CRC32().apply { update(tb); update(data) }
    o.writeInt(crc.value.toInt())
}

/** Grava PNG indexado (filtro 0). [pal] tem 0xRRGGBB e é gravada como PLTE inteira. */
fun encodeIconPng(w: Int, h: Int, depth: Int, idx: IntArray, pal: IntArray): ByteArray {
    require(depth in setOf(1, 2, 4, 8) && idx.size == w * h)
    val out = ByteArrayOutputStream()
    out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
    val ih = java.io.ByteArrayOutputStream().also {
        val o = java.io.DataOutputStream(it)
        o.writeInt(w); o.writeInt(h); o.writeByte(depth); o.writeByte(3); o.writeByte(0); o.writeByte(0); o.writeByte(0)
    }.toByteArray()
    chunk(out, "IHDR", ih)
    chunk(out, "PLTE", ByteArray(pal.size * 3) { ((pal[it / 3] shr (16 - 8 * (it % 3))) and 255).toByte() })
    val stride = (w * depth + 7) / 8
    val rows = ByteArray((stride + 1) * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            val sh = 8 - depth - x * depth % 8
            val p = y * (stride + 1) + 1 + x * depth / 8
            rows[p] = (rows[p].toInt() or ((idx[y * w + x] and ((1 shl depth) - 1)) shl sh)).toByte()
        }
    }
    val def = Deflater(9)
    def.setInput(rows); def.finish()
    val z = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (!def.finished()) z.write(buf, 0, def.deflate(buf))
    def.end()
    chunk(out, "IDAT", z.toByteArray())
    chunk(out, "IEND", ByteArray(0))
    return out.toByteArray()
}

/** Paleta JASC-PAL: 0xRRGGBB por cor; lista vazia se o texto não for um .pal válido. */
fun parseJasc(s: String): IntArray {
    val l = s.replace("\r", "").split('\n')
    if (l.size < 4 || l[0].trim() != "JASC-PAL") return IntArray(0)
    return l.drop(3).mapNotNull { ln ->
        val v = ln.trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
        if (v.size == 3 && v.all { it in 0..255 }) (v[0] shl 16) or (v[1] shl 8) or v[2] else null
    }.toIntArray()
}

/** gItemIcon_X -> caminho do PNG; gItemIconPalette_X -> caminho do .pal (de src/data/graphics/items.h). */
class IconPaths(val png: Map<String, String>, val pal: Map<String, String>)

fun parseIconPaths(graphicsH: String): IconPaths {
    val png = linkedMapOf<String, String>()
    val pal = linkedMapOf<String, String>()
    val re = Regex("""(?m)^\s*const\s+u(?:16|32)\s+(gItemIcon(?:Palette)?_\w+)\s*\[\s*\]\s*=\s*INCGFX_U(?:16|32)\(\s*"([^"]+)"""")
    for (m in re.findAll(graphicsH)) {
        val sym = m.groupValues[1]
        if (sym.startsWith("gItemIconPalette_")) pal.putIfAbsent(sym, m.groupValues[2]) else png.putIfAbsent(sym, m.groupValues[2])
    }
    return IconPaths(png, pal)
}

/** Paleta de 16 cores (completa com preto), do .pal se houver; senão a do próprio PNG. */
fun iconPalette16(palText: String?, png: IconPng): IntArray {
    var p = palText?.let { parseJasc(it) } ?: IntArray(0)
    if (p.isEmpty()) p = png.pal
    return IntArray(16) { p.getOrElse(it) { 0 } }
}

fun iconMaxIndex(i: IconPng) = i.idx.maxOrNull() ?: 0

/** Problema de uma importação (cur = ícone atual no projeto, inp = PNG escolhido), ou null. */
fun iconImportProblem(cur: IconPng, inp: IconPng): String? = when {
    inp.w != cur.w || inp.h != cur.h -> "tamanho ${inp.w}×${inp.h}; este ícone tem ${cur.w}×${cur.h}"
    iconMaxIndex(inp) > 15 -> "o PNG usa o índice de cor ${iconMaxIndex(inp)}; o máximo é 15"
    else -> null
}

/** Ícone final: índices do PNG importado, profundidade e paleta do item. */
fun importIconBytes(cur: IconPng, inp: IconPng, pal16: IntArray): ByteArray {
    iconImportProblem(cur, inp)?.let { throw ItemException("Importar ícone: $it.") }
    return encodeIconPng(cur.w, cur.h, cur.depth, inp.idx, pal16)
}

fun exportIconBytes(cur: IconPng, pal16: IntArray): ByteArray = encodeIconPng(cur.w, cur.h, cur.depth, cur.idx, pal16)

/** ARGB do ícone para mostrar na tela: índice 0 transparente. */
fun iconArgb(i: IconPng, pal16: IntArray): IntArray =
    IntArray(i.idx.size) { k -> val c = i.idx[k]; if (c == 0) 0 else (0xFF shl 24) or (pal16.getOrElse(c) { 0 }) }

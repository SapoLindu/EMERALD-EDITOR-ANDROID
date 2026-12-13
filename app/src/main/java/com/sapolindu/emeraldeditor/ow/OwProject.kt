package com.sapolindu.emeraldeditor.ow

import java.nio.ByteBuffer

/*
 * Textos do projeto em memória + as buscas usadas por Visualizar, Resize e Remove.
 * Sem dependência do Android.
 */

/** Um arquivo alterado: [orig] null = arquivo novo; [data] null = apagar. */
class OwFileOut(val rel: String, val orig: ByteArray?, val data: ByteArray?)

/** O que será gravado, já pronto em memória, com o resumo que aparece na confirmação. */
class OwChange(val files: List<OwFileOut>, val steps: List<String>, val warns: List<String>)

internal class OwDoc(val rel: String, val orig: ByteArray) {
    val crlf: Boolean = String(orig, Charsets.ISO_8859_1).contains("\r\n")
    private val first: String = String(orig, Charsets.UTF_8).replace("\r\n", "\n")
    var text: String = first
    val changed: Boolean get() = text != first

    fun out(): OwFileOut {
        try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(orig))
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw OwException("$rel não é UTF-8; nada foi alterado")
        }
        val s = if (crlf) text.replace("\n", "\r\n") else text
        return OwFileOut(rel, orig, s.toByteArray(Charsets.UTF_8))
    }
}

internal val OW_ML = RegexOption.MULTILINE

internal fun word(w: String) = Regex("\\b" + Regex.escape(w) + "\\b")

internal class OwTexts(files: Map<String, ByteArray>) {
    val docs: Map<String, OwDoc> = files.toSortedMap().mapValues { OwDoc(it.key, it.value) }

    /** 1º grupo de [re] no primeiro arquivo que contém [needle]. */
    fun match(needle: String, re: Regex): String? {
        for (d in docs.values) {
            if (!d.text.contains(needle)) continue
            re.find(d.text)?.let { return it.groupValues[1] }
        }
        return null
    }

    fun filesMatching(re: Regex): List<OwDoc> = docs.values.filter { re.containsMatchIn(it.text) }

    /** Quantas vezes [w] aparece (fora comentário //; opcionalmente fora linhas extern). */
    fun refs(w: String, skipExtern: Boolean = false, where: MutableSet<String>? = null, skipLine: (String) -> Boolean = { false }): Int {
        val re = word(w)
        var n = 0
        for (d in docs.values) {
            if (!d.text.contains(w)) continue
            for (ln in d.text.split('\n')) {
                if (!ln.contains(w)) continue
                val tr = ln.trim()
                if (tr.startsWith("//") || (skipExtern && tr.startsWith("extern")) || skipLine(tr)) continue
                val k = re.findAll(ln).count()
                if (k > 0) where?.add(d.rel)
                n += k
            }
        }
        return n
    }

    /** Remove o 1º trecho que casa; [blank] tira também uma linha em branco antes. */
    fun cut(re: Regex, blank: Boolean = false): String? {
        for (d in docs.values) {
            val m = re.find(d.text) ?: continue
            var start = m.range.first
            if (blank && start >= 2 && d.text[start - 1] == '\n' && d.text[start - 2] == '\n') start--
            d.text = d.text.removeRange(start, m.range.last + 1)
            return m.value
        }
        return null
    }
}

private fun incRe(v: String) = Regex("\\b" + Regex.escape(v) + """\s*\[[^\]]*\]\s*=\s*INC(?:BIN|GFX)_\w+\(\s*"([^"]+)"""")

/** Caminho fonte (.png / .pal) a partir do que está dentro do INCBIN/INCGFX. */
internal fun sourcePath(inc: String): String = when {
    inc.contains(".4bpp") -> inc.substringBefore(".4bpp") + ".png"
    inc.contains(".8bpp") -> inc.substringBefore(".8bpp") + ".png"
    inc.contains(".gbapal") -> inc.substringBefore(".gbapal") + ".pal"
    else -> inc
}

internal fun OwTexts.tableRe(table: String) = Regex("\\b" + Regex.escape(table) + """\s*\[[^\]]*\]\s*=\s*\{([^;]*?)\};""")

private val PIC_WORD = Regex("""\b(gObjectEventPic_\w+)""")

internal fun OwTexts.picVarOf(images: String): String? {
    PIC_WORD.find(images)?.let { return it.groupValues[1] }
    if (images.isEmpty()) return null
    val body = match(images, tableRe(images)) ?: return null
    return PIC_WORD.find(body)?.groupValues?.get(1)
}

internal fun OwTexts.incOf(v: String): String? = match(v, incRe(v))

/** paletteTag -> { gObjectEventPal_X, TAG } -> (variável, caminho do .pal ou .png). */
internal fun OwTexts.paletteOf(tag: String): Pair<String, String>? {
    if (tag.isEmpty()) return null
    val v = match(tag, Regex("""\{\s*(\w+)\s*,\s*""" + Regex.escape(tag) + """\s*\}""")) ?: return null
    var inc = incOf(v)
    if (inc == null) {
        // paleta de runtime (ex.: sPlayerPalette): a base vem de CpuCopy16(gObjectEventPal_X, v, ...)
        val base = match(v, Regex("""CpuCopy16\(\s*(gObjectEventPal_\w+)\s*,\s*""" + Regex.escape(v) + "\\b"))
        if (base != null) inc = incOf(base)
    }
    return inc?.let { v to sourcePath(it) }
}

/** De onde vêm o PNG e a paleta de um OW (para o visualizador). */
class OwVisualPaths(val png: String?, val pal: String?)

fun findVisualPaths(files: Map<String, ByteArray>, images: String, paletteTag: String): OwVisualPaths {
    val t = OwTexts(files)
    val png = t.picVarOf(images)?.let { t.incOf(it) }?.let { sourcePath(it) }
    return OwVisualPaths(png, t.paletteOf(paletteTag)?.second)
}

/** JASC-PAL -> cores 0xRRGGBB. */
fun parseJasc(text: String): IntArray {
    val out = ArrayList<Int>()
    for (ln in text.split('\n').drop(3)) {
        val p = ln.trim().split(Regex("\\s+"))
        if (p.size != 3) continue
        val c = p.map { it.toIntOrNull() ?: return IntArray(0) }
        out += ((c[0] and 255) shl 16) or ((c[1] and 255) shl 8) or (c[2] and 255)
    }
    return out.toIntArray()
}

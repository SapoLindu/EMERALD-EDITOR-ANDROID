package com.sapolindu.emeraldeditor.trainers

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/*
 * Importacao de sprite de frente (64x64, indexado, ate 16 cores): mesma logica do trainerimagetab.h do desktop.
 * O PNG e lido na mao porque o BitmapFactory do Android nao devolve os indices da paleta.
 */

/** [pixels] = 64x64 indices; [palette] = 16 cores ARGB. */
class Sprite(
    val errors: List<String>, val warnings: List<String> = emptyList(),
    val pixels: IntArray = IntArray(0), val palette: IntArray = IntArray(0),
) {
    val ok get() = errors.isEmpty() && pixels.size == 64 * 64
}

private val SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xff
private fun ByteArray.be32(i: Int) = (u8(i) shl 24) or (u8(i + 1) shl 16) or (u8(i + 2) shl 8) or u8(i + 3)

/**
 * Descomprime e desfaz os filtros do PNG. Devolve [w*h] pixels, cada um com os bytes do pixel juntos
 * (ou o indice da paleta). So para profundidade ate 8.
 */
private fun pixels(idat: ByteArray, w: Int, h: Int, depth: Int, channels: Int, interlaced: Boolean): IntArray {
    val inflater = Inflater().apply { setInput(idat) }
    fun take(n: Int): ByteArray {
        val out = ByteArray(n)
        var at = 0
        while (at < n) {
            val read = inflater.inflate(out, at, n - at)
            check(read > 0) { "dados incompletos" }
            at += read
        }
        return out
    }
    val out = IntArray(w * h)
    val step = maxOf(1, depth * channels / 8)
    // (x inicial, y inicial, passo x, passo y): uma passada, ou as 7 do Adam7
    val passes = if (!interlaced) listOf(intArrayOf(0, 0, 1, 1)) else listOf(
        intArrayOf(0, 0, 8, 8), intArrayOf(4, 0, 8, 8), intArrayOf(0, 4, 4, 8), intArrayOf(2, 0, 4, 4),
        intArrayOf(0, 2, 2, 4), intArrayOf(1, 0, 2, 2), intArrayOf(0, 1, 1, 2),
    )
    try {
        for ((x0, y0, dx, dy) in passes) {
            val pw = (w - x0 + dx - 1) / dx
            val ph = (h - y0 + dy - 1) / dy
            if (pw <= 0 || ph <= 0) continue
            val stride = (pw * depth * channels + 7) / 8
            var prev = ByteArray(stride)
            for (row in 0 until ph) {
                val line = take(stride + 1)
                val filter = line.u8(0)
                val cur = line.copyOfRange(1, line.size)
                for (i in 0 until stride) {
                    val a = if (i >= step) cur.u8(i - step) else 0
                    val b = prev.u8(i)
                    val c = if (i >= step) prev.u8(i - step) else 0
                    val add = when (filter) {
                        0 -> 0
                        1 -> a
                        2 -> b
                        3 -> (a + b) / 2
                        4 -> {
                            val p = a + b - c
                            val pa = Math.abs(p - a)
                            val pb = Math.abs(p - b)
                            val pc = Math.abs(p - c)
                            if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                        }
                        else -> error("filtro invalido")
                    }
                    cur[i] = (cur.u8(i) + add).toByte()
                }
                for (x in 0 until pw) {
                    out[(y0 + row * dy) * w + x0 + x * dx] = if (depth == 8) {
                        (0 until channels).fold(0) { v, k -> (v shl 8) or cur.u8(x * channels + k) }
                    } else {
                        val bit = x * depth
                        (cur.u8(bit / 8) shr (8 - depth - bit % 8)) and ((1 shl depth) - 1)
                    }
                }
                prev = cur
            }
        }
    } finally {
        inflater.end()
    }
    return out
}

fun readSprite(d: ByteArray): Sprite {
    fun fail(vararg errors: String) = Sprite(errors.toList())
    if (d.size < 33 || !d.copyOfRange(0, 8).contentEquals(SIGNATURE) || String(d, 12, 4) != "IHDR") {
        return fail("O arquivo não é um PNG válido.")
    }
    val w = d.be32(16)
    val h = d.be32(20)
    val depth = d.u8(24)
    val type = d.u8(25)
    val interlaced = d.u8(28) != 0
    var plte = ByteArray(0)
    var trns = ByteArray(0)
    val idat = ByteArrayOutputStream()
    var at = 8
    while (at + 12 <= d.size) {
        val len = d.be32(at)
        if (len < 0 || len > d.size - at - 12) break
        val data = { d.copyOfRange(at + 8, at + 8 + len) }
        when (String(d, at + 4, 4)) {
            "PLTE" -> plte = data()
            "tRNS" -> trns = data()
            "IDAT" -> idat.write(data())
        }
        at += 12 + len
    }
    val colors = plte.size / 3
    val errors = mutableListOf<String>()
    if (w != 64 || h != 64) errors += "Tamanho errado: ${w}x$h. Precisa ser 64x64."
    if (type != 3) {
        errors += "Imagem não indexada. Converta para o modo indexado com até 16 cores."
        if (w in 1..512 && h in 1..512 && depth == 8 && (type == 2 || type == 6)) runCatching {
            val used = pixels(idat.toByteArray(), w, h, 8, if (type == 2) 3 else 4, interlaced).toHashSet()
            if (used.size > 16) errors += "Mais de 16 cores: a imagem usa ${used.size}."
        }
        return Sprite(errors)
    }
    if (errors.isNotEmpty()) {
        if (colors > 16) errors += "Paleta com $colors cores (máximo 16)."
        return Sprite(errors)
    }
    val px = if (colors == 0 || depth !in listOf(1, 2, 4, 8)) null
    else runCatching { pixels(idat.toByteArray(), w, h, depth, 1, interlaced) }.getOrNull()
    if (px == null) return fail("PNG corrompido: não consegui ler os pixels.")
    val used = px.toHashSet()
    val highest = used.max()
    if (highest > 15) return fail("Mais de 16 cores: há pixels na posição $highest da paleta (só valem 0 a 15).")

    val warnings = mutableListOf<String>()
    if (colors > 16) warnings += "A paleta tinha $colors posições; só as 16 primeiras são usadas e gravadas."
    val palette = IntArray(16) { i ->
        val rgb = if (i < colors) (plte.u8(i * 3) shl 16) or (plte.u8(i * 3 + 1) shl 8) or plte.u8(i * 3 + 2) else 0
        rgb or (0xff shl 24)
    }
    if (0 !in used) warnings += "Nenhum pixel usa a cor 0 da paleta: o sprite vai aparecer sem fundo transparente."
    else if (px[0] != 0) warnings += "O canto superior esquerdo não é a cor 0: confira no preview se o fundo está transparente."
    for (i in 1 until minOf(trns.size, 16)) {
        if (trns.u8(i) == 0 && i in used) warnings += "O PNG marca a cor $i como transparente, mas no jogo só a cor 0 é."
    }
    return Sprite(emptyList(), warnings, px, palette)
}

private fun be(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

private fun chunk(tag: String, data: ByteArray): ByteArray {
    val body = tag.toByteArray() + data
    val crc = CRC32().apply { update(body) }.value.toInt()
    return be(data.size) + body + be(crc)
}

/** PNG indexado de 4 bits com 16 cores, como os sprites do jogo. */
fun spritePng(s: Sprite): ByteArray {
    val ihdr = be(64) + be(64) + byteArrayOf(4, 3, 0, 0, 0)
    val plte = ByteArray(48) { i -> (s.palette[i / 3] ushr (16 - 8 * (i % 3))).toByte() }
    val raw = ByteArrayOutputStream()
    for (y in 0 until 64) {
        raw.write(0)
        for (x in 0 until 64 step 2) raw.write((s.pixels[y * 64 + x] shl 4) or s.pixels[y * 64 + x + 1])
    }
    val deflater = Deflater(9).apply { setInput(raw.toByteArray()); finish() }
    val packed = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    while (!deflater.finished()) packed.write(buf, 0, deflater.deflate(buf))
    deflater.end()
    return SIGNATURE + chunk("IHDR", ihdr) + chunk("PLTE", plte) + chunk("IDAT", packed.toByteArray()) + chunk("IEND", ByteArray(0))
}

fun spriteNameError(name: String) = when {
    name.isEmpty() -> "Digite um nome para o sprite."
    !Regex("""[a-z][a-z0-9]*(_[a-z0-9]+)*""").matches(name) ->
        "O nome \"$name\" não está em snake_case. Use letras minúsculas, números e _ (ex: rival_novo)."
    name == "none" || name == "count" -> "\"$name\" é um nome reservado."
    name.length > 48 -> "Nome grande demais (máximo 48)."
    else -> ""
}

/** Os dois arquivos de codigo ja com o sprite registrado (iguais aos de entrada se ja estava). */
class Registration(val constants: String, val graphics: String, val warning: String?)

/**
 * Registra o sprite em include/constants/trainers.h e src/data/graphics/trainers.h.
 * Falha (sem mudar nada) se o nome ja existe e [overwrite] e falso. Mantem o fim de linha de cada arquivo.
 */
fun registerSprite(consts: String, gfx: String, name: String, overwrite: Boolean, hasFile: Boolean): Registration {
    spriteNameError(name).let { check(it.isEmpty()) { it } }
    val png = "graphics/trainers/front_pics/$name.png"
    val id = "TRAINER_PIC_" + name.uppercase()
    val pascal = name.split('_').joinToString("") { it.replaceFirstChar(Char::uppercase) }
    val pic = "gTrainerFrontPic_$pascal"
    val pal = "gTrainerPalette_$pascal"
    fun has(text: String, pattern: String) = Regex(pattern, RegexOption.MULTILINE).containsMatchIn(text)
    val hasConst = has(consts, """^\s*$id\s*(=[^,\n]*)?,""")
    val hasEntry = has(gfx, """\[\s*$id\s*\]\s*=""")
    val hasPic = has(gfx, """\b$pic\s*\[""")
    val hasPal = has(gfx, """\b$pal\s*\[""")
    check(overwrite || !(hasConst || hasEntry || hasPic || hasPal || hasFile)) {
        "Já existe um sprite registrado com o nome \"$name\". Troque o nome ou marque \"Sobrescrever se existir\"."
    }

    val nlC = if ("\r\n" in consts) "\r\n" else "\n"
    val nlG = if ("\r\n" in gfx) "\r\n" else "\n"
    var newConsts = consts
    var newGfx = gfx
    if (!hasConst) {
        val count = Regex("""^[ \t]*TRAINER_PIC_COUNT\b""", RegexOption.MULTILINE).find(consts)
        checkNotNull(count) { "Não achei TRAINER_PIC_COUNT em include/constants/trainers.h." }
        newConsts = StringBuilder(consts).insert(count.range.first, "    $id,$nlC").toString()
    }
    val tableRx = Regex("""^const\s+struct\s+TrainerPicInfo\s+gTrainerPicInfo\b""", RegexOption.MULTILINE)
    var table = checkNotNull(tableRx.find(newGfx)) { "Não achei gTrainerPicInfo em src/data/graphics/trainers.h." }
    if (!hasEntry) {
        val end = Regex("""^\};""", RegexOption.MULTILINE).find(newGfx, table.range.last + 1)
        checkNotNull(end) { "Não achei o fim de gTrainerPicInfo." }
        val entry = listOf("    [$id] =", "    {", "        .frontPic = TRAINER_FRONT_PIC($pic, $pal),", "    },")
        newGfx = StringBuilder(newGfx).insert(end.range.first, entry.joinToString(nlG) + nlG).toString()
    }
    var decl = ""
    if (!hasPic) decl += "const u32 $pic[] = INCGFX_U32(\"$png\", \".4bpp.smol\");$nlG"
    if (!hasPal) decl += "const u16 $pal[] = INCGFX_U16(\"$png\", \".gbapal\");$nlG"
    if (decl.isNotEmpty()) {
        table = tableRx.find(newGfx)!!
        newGfx = StringBuilder(newGfx).insert(table.range.first, decl + nlG).toString()
    }

    // quando ja registrado, o jogo pode estar usando outro desenho para este nome
    val used = if (!hasEntry) null
    else Regex("""\[\s*$id\s*\]\s*=\s*\{[^;]*?TRAINER_FRONT_PIC\(\s*(\w+)""").find(gfx)?.groupValues?.get(1)
    val warning = used?.takeIf { it != pic }?.let {
        "Atenção: $id desenha $it, não $pic. O arquivo foi gravado, mas o jogo continua mostrando o outro."
    }
    return Registration(newConsts, newGfx, warning)
}

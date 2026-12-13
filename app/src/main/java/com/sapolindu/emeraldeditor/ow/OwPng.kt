package com.sapolindu.emeraldeditor.ow

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.util.zip.InflaterInputStream
import kotlin.math.abs

/** PNG indexado ou em tons de cinza: índices por pixel + paleta (0xRRGGBB). */
class OwIndexed(val w: Int, val h: Int, val idx: IntArray, val pal: IntArray)

/**
 * O Bitmap do Android joga fora os índices, e o visualizador precisa deles para aplicar o .pal.
 * Devolve null para PNG colorido/entrelaçado (a tela usa o BitmapFactory nesse caso).
 */
fun decodeIndexedPng(b: ByteArray): OwIndexed? = runCatching {
    val d = DataInputStream(b.inputStream())
    d.readLong()
    var w = 0
    var h = 0
    var depth = 0
    var type = 0
    var pal = IntArray(0)
    val z = ByteArrayOutputStream()
    while (true) {
        val n = d.readInt()
        val t = String(ByteArray(4).also { d.readFully(it) })
        val c = ByteArray(n).also { d.readFully(it) }
        d.readInt()
        if (t == "IHDR") {
            val i = DataInputStream(c.inputStream())
            w = i.readInt()
            h = i.readInt()
            depth = c[8].toInt()
            type = c[9].toInt()
            if ((type != 3 && type != 0) || c[12].toInt() != 0 || depth > 8) return null
        }
        if (t == "PLTE") pal = IntArray(n / 3) {
            ((c[it * 3].toInt() and 255) shl 16) or ((c[it * 3 + 1].toInt() and 255) shl 8) or (c[it * 3 + 2].toInt() and 255)
        }
        if (t == "IDAT") z.write(c)
        if (t == "IEND") break
    }
    if (type == 0) pal = IntArray(1 shl depth) { (it * 255 / ((1 shl depth) - 1)) * 0x010101 }
    val raw = DataInputStream(InflaterInputStream(z.toByteArray().inputStream()))
    val stride = (w * depth + 7) / 8
    var prev = IntArray(stride)
    val px = IntArray(w * h)
    for (y in 0 until h) {
        val f = raw.readUnsignedByte()
        val row = IntArray(stride)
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
    OwIndexed(w, h, px, pal)
}.getOrNull()

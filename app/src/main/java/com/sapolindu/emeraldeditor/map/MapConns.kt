package com.sapolindu.emeraldeditor.map

import kotlin.math.min

/** Geometria das conexões, como Map::getConnectionRect do Porymap (distância de visão padrão do jogador). */
object MapConn {
    /** Blocos que o jogador enxerga além da borda: ((240-16)/2)/16 = 7 nos lados, 5 em cima e embaixo. */
    const val VX = 7
    const val VY = 5

    fun isCardinal(d: String) = d == "up" || d == "down" || d == "left" || d == "right"
    fun isHorizontal(d: String) = d == "left" || d == "right"

    fun opposite(d: String) = when (d) {
        "up" -> "down"
        "down" -> "up"
        "left" -> "right"
        "right" -> "left"
        "dive" -> "emerge"
        "emerge" -> "dive"
        else -> d
    }

    /** Parte do vizinho (cw x ch blocos) que aparece na tela: só a faixa da borda, até a distância de visão. */
    fun crop(direction: String, cw: Int, ch: Int): StripSpec? = when (direction) {
        "left" -> min(VX, cw).let { StripSpec(0, 0, it, ch, cw - it, 0) }
        "right" -> min(VX, cw).let { StripSpec(0, 0, it, ch, 0, 0) }
        "up" -> min(VY, ch).let { StripSpec(0, 0, cw, it, 0, ch - it) }
        "down" -> min(VY, ch).let { StripSpec(0, 0, cw, it, 0, 0) }
        else -> null
    }
}

object MapConns {
    /** Troca só o valor de "connections" no map.json (null se vazio, como o Porymap); o resto do arquivo fica igual. */
    fun write(text: String, list: List<MapConnection>): String {
        val top = MapHeaders.scanTop(text)
        val nl = if (text.contains("\r\n")) "\r\n" else "\n"
        val r = top.values["connections"]
        val anchor = r ?: top.values["layout"] ?: top.values[top.order.firstOrNull() ?: ""]
            ?: throw MapLoadException("Não achei onde gravar connections no map.json.")
        val lineStart = text.lastIndexOf('\n', anchor.first) + 1
        val ind = text.substring(lineStart).takeWhile { it == ' ' || it == '\t' }
        val sb = StringBuilder()
        if (list.isEmpty()) sb.append("null") else {
            val arr = list.map { c ->
                val m = LinkedHashMap<String, Any?>()
                m["map"] = c.mapId
                m["offset"] = c.offset
                m["direction"] = c.direction
                m.putAll(c.extra)
                m
            }
            MapEvents.write(arr, ind, nl, sb)
        }
        return if (r != null) text.replaceRange(r.first, r.last + 1, sb.toString())
        else text.substring(0, anchor.last + 1) + "," + nl + ind + MapEvents.quote("connections") + ": " + sb + text.substring(anchor.last + 1)
    }
}

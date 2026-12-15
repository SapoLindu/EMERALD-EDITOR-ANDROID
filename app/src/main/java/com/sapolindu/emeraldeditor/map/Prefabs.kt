package com.sapolindu.emeraldeditor.map

import java.util.UUID

/**
 * Um prefab do Porymap (prefabs.json). cells: valor bruto de bloco
 * (metatile | colisão shl 10 | elevação shl 12), um por posição, linha a linha; -1 = posição vazia.
 * primary/secondary: tilesets de onde os metatiles vieram ("" = não usa aquele tileset).
 */
class Prefab(
    val id: String,
    val name: String,
    val width: Int,
    val height: Int,
    val primary: String,
    val secondary: String,
    val cells: IntArray,
) {
    /** Mesma regra do PC: só vale para mapas cujos tilesets são os do prefab (vazio = qualquer). */
    fun fits(primaryLabel: String, secondaryLabel: String): Boolean =
        (primary.isEmpty() || primary == primaryLabel) && (secondary.isEmpty() || secondary == secondaryLabel)

    fun copy(
        id: String = this.id,
        name: String = this.name,
        width: Int = this.width,
        height: Int = this.height,
        primary: String = this.primary,
        secondary: String = this.secondary,
        cells: IntArray = this.cells.copyOf(),
    ) = Prefab(id, name, width, height, primary, secondary, cells)
}

/** Seleção do mapa (ou prefab aberto) enquanto o diálogo de criar/editar está aberto. */
class PrefabDraft(
    val id: String?, // null = prefab novo
    val name: String,
    val w: Int,
    val h: Int,
    val cells: IntArray,
    val primary: String,
    val secondary: String,
)

/** Pedido de "marque a área no mapa": id null = prefab novo; senão, troca a área daquele prefab. */
class AreaRequest(val id: String?, val name: String)

class TrimmedCells(val w: Int, val h: Int, val cells: IntArray)

/** Lê e grava o prefabs.json no mesmo formato do Porymap / Emerald Editor de PC. */
object PrefabCodec {
    fun newId(): String = UUID.randomUUID().toString()

    private fun Map<String, Any?>.int(key: String, def: Int = 0): Int =
        (this[key] as? Double)?.toInt() ?: (this[key] as? String)?.trim()?.toIntOrNull() ?: def

    /** Texto em branco = sem prefabs. JSON que não é uma lista levanta exceção (para não sobrescrever o arquivo). */
    fun parse(text: String): List<Prefab> {
        if (text.isBlank()) return emptyList()
        val root = MiniJson.parse(text).asList() ?: throw IllegalArgumentException("o arquivo não é uma lista de prefabs")
        val out = ArrayList<Prefab>()
        for (e in root) {
            val o = e.asObj() ?: continue
            val w = o.int("width")
            val h = o.int("height")
            if (w <= 0 || h <= 0 || w > 1000 || h > 1000) continue
            val cells = IntArray(w * h) { -1 }
            o["metatiles"].asList()?.forEach { m ->
                val mo = m.asObj() ?: return@forEach
                val x = mo.int("x", -1)
                val y = mo.int("y", -1)
                val id = mo.int("metatile_id", -1)
                if (x !in 0 until w || y !in 0 until h || id !in 0..0x3FF) return@forEach
                cells[y * w + x] = id or ((mo.int("collision") and 3) shl 10) or ((mo.int("elevation") and 15) shl 12)
            }
            out.add(
                Prefab(
                    newId(),
                    o["name"] as? String ?: "",
                    w,
                    h,
                    o["primary_tileset"] as? String ?: "",
                    o["secondary_tileset"] as? String ?: "",
                    cells,
                )
            )
        }
        return out
    }

    private fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    /** Mesmo desenho do arquivo que o Porymap grava (2 espaços, um metatile por objeto). */
    fun toJson(list: List<Prefab>): String {
        if (list.isEmpty()) return "[]\n"
        val sb = StringBuilder("[\n")
        list.forEachIndexed { n, p ->
            sb.append("  {\n")
            sb.append("    \"name\": ").append(quote(p.name)).append(",\n")
            sb.append("    \"width\": ").append(p.width).append(",\n")
            sb.append("    \"height\": ").append(p.height).append(",\n")
            sb.append("    \"primary_tileset\": ").append(quote(p.primary)).append(",\n")
            sb.append("    \"secondary_tileset\": ").append(quote(p.secondary)).append(",\n")
            val items = ArrayList<String>()
            for (y in 0 until p.height) for (x in 0 until p.width) {
                val c = p.cells[y * p.width + x]
                if (c < 0) continue
                items.add(
                    "      {\n" +
                        "        \"x\": $x,\n" +
                        "        \"y\": $y,\n" +
                        "        \"metatile_id\": ${c and 0x3FF},\n" +
                        "        \"collision\": ${(c shr 10) and 3},\n" +
                        "        \"elevation\": ${(c shr 12) and 15}\n" +
                        "      }"
                )
            }
            if (items.isEmpty()) {
                sb.append("    \"metatiles\": []\n")
            } else {
                sb.append("    \"metatiles\": [\n").append(items.joinToString(",\n")).append("\n    ]\n")
            }
            sb.append("  }")
            if (n < list.size - 1) sb.append(',')
            sb.append('\n')
        }
        return sb.append("]\n").toString()
    }

    /** Tira linhas e colunas vazias das bordas. null = não sobrou nenhum bloco. */
    fun trim(w: Int, h: Int, cells: IntArray): TrimmedCells? {
        var x0 = w
        var y0 = h
        var x1 = -1
        var y1 = -1
        for (y in 0 until h) for (x in 0 until w) {
            if (cells[y * w + x] < 0) continue
            x0 = minOf(x0, x)
            y0 = minOf(y0, y)
            x1 = maxOf(x1, x)
            y1 = maxOf(y1, y)
        }
        if (x1 < 0) return null
        val nw = x1 - x0 + 1
        val nh = y1 - y0 + 1
        return TrimmedCells(nw, nh, IntArray(nw * nh) { cells[(y0 + it / nw) * w + x0 + it % nw] })
    }

    /**
     * Quais tilesets os blocos usam (como o PC): metatile abaixo de primaryCount = primário,
     * até total = secundário. O tileset que não é usado fica "".
     */
    fun usedTilesets(cells: IntArray, primaryCount: Int, total: Int, primary: String, secondary: String): Pair<String, String> {
        var p = false
        var s = false
        for (c in cells) {
            if (c < 0) continue
            val id = c and 0x3FF
            if (id < primaryCount) p = true else if (id < total) s = true
        }
        return (if (p) primary else "") to (if (s) secondary else "")
    }

    /** Chave para não importar duas vezes o mesmo prefab padrão. */
    fun key(p: Prefab): String = "${p.name}|${p.primary}|${p.secondary}|${p.width}x${p.height}"
}

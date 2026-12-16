package com.sapolindu.emeraldeditor.map

/**
 * Smart Path, igual ao do Porymap/editor de PC.
 *
 * A seleção de 3x3 metatiles vira um "conjunto de caminho":
 *
 *     0 1 2      0 = canto sup. esq.   1 = borda de cima   2 = canto sup. dir.
 *     3 4 5      3 = borda esquerda    4 = MEIO (aberto)   5 = borda direita
 *     6 7 8      6 = canto inf. esq.   7 = borda de baixo  8 = canto inf. dir.
 *
 * Pincel: põe um quadrado 2x2 do tile do meio e depois reajusta as bordas ao redor,
 * escolhendo o tile certo pelo "marching squares" (quais vizinhos são do conjunto).
 * Balde: enche a região com o tile do meio e reajusta todas as bordas.
 *
 * Não depende de Android; as mudanças são avisadas por [change] (índice, valor antigo) antes de cada escrita.
 */
object SmartPath {
    const val SIZE = 3
    private const val CELLS = SIZE * SIZE
    private const val MIDDLE = 4

    // Posição (0..8) do tile para cada combinação de vizinhos: cima=1, direita=2, baixo=4, esquerda=8
    private val TABLE = intArrayOf(
        4, // 0000
        4, // 0001
        4, // 0010
        6, // 0011
        4, // 0100
        4, // 0101
        0, // 0110
        3, // 0111
        4, // 1000
        8, // 1001
        4, // 1010
        7, // 1011
        2, // 1100
        5, // 1101
        1, // 1110
        4, // 1111
    )

    /** Seleção 3x3 usada como pincel. fromMap: valores são blocos inteiros (com colisão/elevação); senão só o id do metatile. */
    class Brush(val values: IntArray, val fromMap: Boolean) {
        val ids: Set<Int> = values.map { it and 0x3FF }.toHashSet()

        fun block(old: Int, k: Int): Int =
            if (fromMap) values[k] else (old and 0xFC00) or (values[k] and 0x3FF)
    }

    /** 3x3 completa, sem células vazias e com metatiles que existem na folha. */
    fun isValid(values: IntArray, w: Int, h: Int, total: Int): Boolean =
        w == SIZE && h == SIZE && values.size == CELLS && values.all { it >= 0 && (it and 0x3FF) < total }

    /** Pincel: 2x2 do tile do meio com o canto superior esquerdo em (x, y), e bordas reajustadas. */
    fun paint(blocks: IntArray, w: Int, h: Int, b: Brush, x: Int, y: Int, change: (Int, Int) -> Unit) {
        fun inside(px: Int, py: Int) = px in 0 until w && py in 0 until h
        fun smart(px: Int, py: Int) = inside(px, py) && (blocks[py * w + px] and 0x3FF) in b.ids
        fun put(px: Int, py: Int, k: Int) {
            val i = py * w + px
            val new = b.block(blocks[i], k)
            if (new == blocks[i]) return
            change(i, blocks[i])
            blocks[i] = new
        }

        for (dx in 0..1) for (dy in 0..1) {
            if (inside(x + dx, y + dy)) put(x + dx, y + dy, MIDDLE)
        }
        for (dx in -1..2) for (dy in -1..2) {
            // Os 4 cantos da área 4x4 nunca são afetados
            if ((dx == -1 || dx == 2) && (dy == -1 || dy == 2)) continue
            val px = x + dx
            val py = y + dy
            if (!inside(px, py) || !smart(px, py)) continue
            put(px, py, TABLE[mask(px, py, ::smart)])
        }
    }

    /** Balde: enche a região de (x, y) com o tile do meio e reajusta as bordas de todo o caminho. */
    fun fill(blocks: IntArray, w: Int, h: Int, b: Brush, x: Int, y: Int, change: (Int, Int) -> Unit) {
        if (x !in 0 until w || y !in 0 until h) return
        val openId = b.values[MIDDLE] and 0x3FF
        fun smart(px: Int, py: Int) = px in 0 until w && py in 0 until h && (blocks[py * w + px] and 0x3FF) in b.ids

        // 1) enche a região com o tile aberto
        val todo = ArrayDeque<Int>()
        todo.add(y * w + x)
        while (todo.isNotEmpty()) {
            val i = todo.removeFirst()
            val oldId = blocks[i] and 0x3FF
            if (oldId == openId) continue
            change(i, blocks[i])
            blocks[i] = b.block(blocks[i], MIDDLE)
            val px = i % w
            val py = i / w
            for ((nx, ny) in listOf(px + 1 to py, px - 1 to py, px to py + 1, px to py - 1)) {
                if (nx in 0 until w && ny in 0 until h && (blocks[ny * w + nx] and 0x3FF) == oldId) todo.add(ny * w + nx)
            }
        }

        // 2) reajusta as bordas de todo o caminho ligado ao ponto clicado
        val visited = BooleanArray(w * h)
        todo.add(y * w + x)
        while (todo.isNotEmpty()) {
            val i = todo.removeFirst()
            visited[i] = true
            val px = i % w
            val py = i / w
            val new = b.block(blocks[i], TABLE[mask(px, py, ::smart)])
            if (new != blocks[i]) {
                change(i, blocks[i])
                blocks[i] = new
            }
            for ((nx, ny) in listOf(px + 1 to py, px - 1 to py, px to py + 1, px to py - 1)) {
                if (nx !in 0 until w || ny !in 0 until h) continue
                val n = ny * w + nx
                if (!visited[n] && smart(nx, ny)) {
                    todo.add(n)
                    visited[n] = true
                }
            }
        }
    }

    private fun mask(px: Int, py: Int, smart: (Int, Int) -> Boolean): Int =
        (if (smart(px, py - 1)) 1 else 0) +
            (if (smart(px + 1, py)) 2 else 0) +
            (if (smart(px, py + 1)) 4 else 0) +
            (if (smart(px - 1, py)) 8 else 0)
}

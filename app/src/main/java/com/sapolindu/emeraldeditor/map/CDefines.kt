package com.sapolindu.emeraldeditor.map

/**
 * Lê constantes de um header C como o PC faz: tanto `#define NOME valor` quanto itens de `enum { ... }`
 * (com ou sem `= valor`). Projetos recentes declaram MB_*, TILE_TERRAIN_* etc. dentro de enum.
 */
object CDefines {
    private val COMMENTS = Regex("(?s)/\\*.*?\\*/|//[^\\n]*")
    private val ITEM = Regex(
        "(?m)^[ \\t]*#[ \\t]*define[ \\t]+(\\w+)(?![\\w(])[ \\t]*(.*)$" +
            "|\\benum\\b[^{};]*\\{([^}]*)\\}",
    )
    private val TOKEN = Regex("0[xX][0-9A-Fa-f]+[uUlL]*|\\d+[uUlL]*|\\w+|<<|>>|[-+*|&()~]")

    /** Valor → nome, só dos nomes que começam com [prefix]. Valor repetido fica com o primeiro nome. */
    fun read(text: String, prefix: String): Map<Int, String> {
        val clean = text.replace("\r", "").replace(COMMENTS, " ").replace("\\\n", " ")
        val env = HashMap<String, Long>()
        val out = LinkedHashMap<Int, String>()
        fun add(name: String, value: Long?) {
            if (value == null) return
            env[name] = value
            if (name.startsWith(prefix)) out.putIfAbsent(value.toInt(), name)
        }
        for (m in ITEM.findAll(clean)) {
            val body = m.groups[3]?.value
            if (body == null) {
                add(m.groupValues[1], eval(m.groupValues[2], env))
                continue
            }
            var next: Long? = 0L
            val items = body.lineSequence().filterNot { it.trimStart().startsWith("#") }.joinToString("\n").split(',')
            for (item in items) {
                val name = item.substringBefore('=').trim()
                if (name.isEmpty()) continue
                val value = if ('=' in item) eval(item.substringAfter('='), env) else next
                add(name, value)
                next = value?.plus(1)
            }
        }
        return out
    }

    /** Expressão inteira simples (números, nomes já vistos, + - * | & << >> ~ e parênteses); null se não der. */
    private fun eval(expr: String, env: Map<String, Long>): Long? {
        val t = TOKEN.findAll(expr).map { it.value }.toList()
        if (t.isEmpty()) return null
        var i = 0
        val levels = listOf(listOf("|"), listOf("&"), listOf("<<", ">>"), listOf("+", "-"), listOf("*"))
        fun binary(level: Int): Long? {
            if (level == levels.size) {
                val s = t.getOrNull(i++) ?: return null
                return when {
                    s == "(" -> binary(0).also { i++ }
                    s == "-" -> binary(level)?.let { -it }
                    s == "~" -> binary(level)?.inv()
                    s[0].isDigit() -> {
                        val n = s.trimEnd('u', 'U', 'l', 'L')
                        if (n.startsWith("0x", true)) n.substring(2).toLongOrNull(16) else n.toLongOrNull()
                    }
                    else -> env[s]
                }
            }
            var a = binary(level + 1) ?: return null
            while (i < t.size && t[i] in levels[level]) {
                val op = t[i++]
                val b = binary(level + 1) ?: return null
                a = when (op) {
                    "|" -> a or b
                    "&" -> a and b
                    "<<" -> a shl b.toInt()
                    ">>" -> a shr b.toInt()
                    "+" -> a + b
                    "-" -> a - b
                    else -> a * b
                }
            }
            return a
        }
        val v = binary(0)
        return if (i == t.size) v else null
    }
}

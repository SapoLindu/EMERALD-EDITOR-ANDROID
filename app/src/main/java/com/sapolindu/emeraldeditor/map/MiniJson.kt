package com.sapolindu.emeraldeditor.map

/**
 * Leitor de JSON minusculo (sem depender do org.json do Android, para a logica do mapa
 * rodar e ser testada em qualquer JVM). Devolve Map / List / String / Double / Boolean / null.
 */
object MiniJson {
    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skip()
        val v = p.value()
        return v
    }

    private class Parser(val s: String) {
        var i = 0

        fun skip() {
            while (i < s.length && s[i].isWhitespace()) i++
            // BOM
            if (i < s.length && s[i] == '\uFEFF') { i++; skip() }
        }

        fun value(): Any? {
            skip()
            if (i >= s.length) error("JSON incompleto")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> if (c == '-' || c.isDigit()) num() else error("JSON invalido na posicao $i")
            }
        }

        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++ // {
            skip()
            if (s[i] == '}') { i++; return m }
            while (true) {
                skip()
                val k = str()
                skip()
                if (s[i] != ':') error("JSON invalido: esperava ':' na posicao $i")
                i++
                m[k] = value()
                skip()
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return m }
                error("JSON invalido na posicao $i")
            }
        }

        fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++ // [
            skip()
            if (s[i] == ']') { i++; return l }
            while (true) {
                l.add(value())
                skip()
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return l }
                error("JSON invalido na posicao $i")
            }
        }

        fun str(): String {
            if (s[i] != '"') error("JSON invalido: esperava texto na posicao $i")
            i++
            val sb = StringBuilder()
            while (true) {
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        when (val e = s[i++]) {
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            'r' -> sb.append('\r')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        fun num(): Double {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(st, i).toDouble()
        }
    }
}

@Suppress("UNCHECKED_CAST")
fun Any?.asObj(): Map<String, Any?>? = this as? Map<String, Any?>

@Suppress("UNCHECKED_CAST")
fun Any?.asList(): List<Any?>? = this as? List<Any?>

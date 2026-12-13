package com.sapolindu.emeraldeditor.trainers

/** Porta do findClassHits/applyClassHits do desktop. Devolve so os arquivos alterados. */
fun addClass(files: Map<String, String>, ref: String, name: String, display: String): Map<String, String> {
    fun const(n: String) = "TRAINER_CLASS_" + n.trim().replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').uppercase()
    val old = const(ref)
    val new = const(name)
    val disp = display.ifBlank { name }.trim().uppercase()
    check(name.isNotBlank() && ref.isNotBlank()) { "Informe o nome e a classe de referência." }
    check(disp.length <= 12 && '"' !in disp && '\\' !in disp) { "Nome exibido: máximo 12 letras, sem aspas." }
    val header = "include/constants/trainers.h"
    val th = files[header] ?: error("Não achei $header.")
    check(!Regex("\\b$new\\b").containsMatchIn(th)) { "$new já existe." }
    val count = Regex("(?m)^([ \\t]*)TRAINER_CLASS_COUNT\\s*,").find(th) ?: error("TRAINER_CLASS_COUNT não encontrado.")
    val eol = if ("\r\n" in th) "\r\n" else "\n"
    val out = linkedMapOf(header to th.substring(0, count.range.first) + count.groupValues[1] + "$new," + eol +
        th.substring(count.range.first))
    val row = Regex("\\[\\s*$old\\s*]")
    fun depth(s: String) = s.count { it == '{' } - s.count { it == '}' }
    for ((path, text) in files) {
        if (path == header || !row.containsMatchIn(text)) continue
        val lines = text.split("\n").toMutableList()
        var i = 0
        while (i < lines.size) {
            if (!row.containsMatchIn(lines[i])) { i++; continue }
            var j = i
            var d = depth(lines[i])
            if (d == 0 && lines[i].trim().endsWith("=") && lines.getOrNull(i + 1)?.trim()?.startsWith("{") == true) {
                j = i + 1
                d = depth(lines[j])
            }
            while (d > 0 && j < lines.lastIndex && j - i < 40) d += depth(lines[++j])
            check(d == 0) { "Não entendi a linha de $old em $path." }
            val copy = lines.subList(i, j + 1).map {
                it.replace(Regex("\\b$old\\b"), new).replace(Regex("_\\(\"[^\"]*\"\\)")) { "_(\"$disp\")" }
            }
            lines.addAll(j + 1, copy)
            i = j + 1 + copy.size
        }
        out[path] = lines.joinToString("\n")
    }
    check(out.size > 1) { "Não achei linhas [$old] para copiar." }
    return out
}

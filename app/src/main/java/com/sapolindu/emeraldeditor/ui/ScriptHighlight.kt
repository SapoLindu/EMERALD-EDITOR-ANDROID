package com.sapolindu.emeraldeditor.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/**
 * Cores do editor de script, iguais às do ScriptHighlighter do editor de PC (scriptpage.cpp).
 * Só colore; não altera o texto.
 */
object ScriptColors {
    val bg = Color(0xFF1E1E1E)
    val text = Color(0xFF9FB0C0)
    val comment = Color(0xFFFFFFFF)
    val string = Color(0xFFFFA040)
    val func = Color(0xFF4FA8FF)
    val bracket = Color(0xFFFFFFFF)
    val flag = Color(0xFF5FD35F)
    val keyword = Color(0xFFC586C0)
    val constant = Color(0xFFE5C07B)
    val number = Color(0xFFB5CEA8)
    val label = Color(0xFF4EC9D4)
    val marker = Color(0xFFFFD700)
}

private val KEYWORDS = setOf(
    "script", "text", "movement", "raw", "mapscripts", "if", "elif", "else", "while", "do",
    "switch", "case", "default", "break", "continue", "return", "end", "const", "format",
)

private fun stringEnd(t: String, from: Int, limit: Int): Int {
    var j = from
    while (j < limit) {
        val c = t[j]
        if (c == '\\') { j += 2; continue }
        if (c == '"') return j
        j++
    }
    return -1
}

private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '_'

/** Estados entre linhas: 0 normal, 1 dentro de string, 2 dentro de comentário de bloco. */
fun highlightScript(t: String): AnnotatedString {
    val spans = ArrayList<AnnotatedString.Range<SpanStyle>>()
    fun put(s: Int, e: Int, st: SpanStyle) { if (e > s) spans.add(AnnotatedString.Range(st, s, e)) }
    val sComment = SpanStyle(color = ScriptColors.comment, fontStyle = FontStyle.Italic)
    val sString = SpanStyle(color = ScriptColors.string)
    val sFunc = SpanStyle(color = ScriptColors.func)
    val sBracket = SpanStyle(color = ScriptColors.bracket, fontWeight = FontWeight.Bold)
    val sFlag = SpanStyle(color = ScriptColors.flag)
    val sKeyword = SpanStyle(color = ScriptColors.keyword, fontWeight = FontWeight.Bold)
    val sConst = SpanStyle(color = ScriptColors.constant)
    val sNumber = SpanStyle(color = ScriptColors.number)
    val sLabel = SpanStyle(color = ScriptColors.label)
    val sMarker = SpanStyle(color = ScriptColors.marker, fontWeight = FontWeight.Bold)

    var state = 0
    var ls = 0
    val len = t.length
    while (ls <= len) {
        var le = t.indexOf('\n', ls)
        if (le < 0) le = len
        // a linha é [ls, le); o '\r' final (se houver) fica de fora da análise
        val n = if (le > ls && t[le - 1] == '\r') le - 1 else le

        if (state == 0 && t.startsWith("//===== ", ls) && t.indexOf(" | ", ls).let { it in ls until n }) {
            put(ls, n, sMarker)
        } else {
            var i = ls
            var done = false
            if (state == 2) {
                val e = t.indexOf("*/", ls)
                if (e < 0 || e >= n) { put(ls, n, sComment); done = true }
                else { put(ls, e + 2, sComment); i = e + 2; state = 0 }
            } else if (state == 1) {
                val e = stringEnd(t, ls, n)
                if (e < 0) { put(ls, n, sString); done = true }
                else { put(ls, e + 1, sString); i = e + 1; state = 0 }
            }
            while (!done && i < n) {
                val c = t[i]
                if (c == '"') {
                    val e = stringEnd(t, i + 1, n)
                    if (e < 0) { put(i, n, sString); state = 1; done = true }
                    else { put(i, e + 1, sString); i = e + 1 }
                    continue
                }
                if (c == '/' && i + 1 < n && t[i + 1] == '/') { put(i, n, sComment); break }
                if (c == '/' && i + 1 < n && t[i + 1] == '*') {
                    val e = t.indexOf("*/", i + 2)
                    if (e < 0 || e >= n) { put(i, n, sComment); state = 2; done = true }
                    else { put(i, e + 2, sComment); i = e + 2 }
                    continue
                }
                if (c == '{' || c == '}' || c == '(' || c == ')' || c == '[' || c == ']') {
                    put(i, i + 1, sBracket); i++; continue
                }
                if (c.isDigit()) {
                    var j = i
                    while (j < n && isWordChar(t[j])) j++
                    put(i, j, sNumber); i = j; continue
                }
                if (c.isLetter() || c == '_') {
                    var j = i
                    while (j < n && isWordChar(t[j])) j++
                    val w = t.substring(i, j)
                    var k = j
                    while (k < n && t[k] == ' ') k++
                    val isCall = k < n && t[k] == '('
                    when {
                        w in KEYWORDS -> put(i, j, sKeyword)
                        w.startsWith("FLAG_") || w.startsWith("VAR_") -> put(i, j, sFlag)
                        isCall -> put(i, j, sFunc)
                        w.contains("_EventScript_") || w.contains("_Text_") || w.contains("_Movement_") || w.contains("_MapScripts") -> put(i, j, sLabel)
                        w.length > 1 && w.contains('_') && w == w.uppercase() -> put(i, j, sConst)
                    }
                    i = j; continue
                }
                i++
            }
        }
        if (le >= len) break
        ls = le + 1
    }
    return AnnotatedString(t, spans)
}

/** Aplica [highlightScript] no BasicTextField sem mexer nas posições do texto. */
class ScriptHighlightTransformation : VisualTransformation {
    private var lastIn: String? = null
    private var lastOut: AnnotatedString? = null
    override fun filter(text: AnnotatedString): TransformedText {
        val s = text.text
        val out = if (s == lastIn) lastOut!! else highlightScript(s).also { lastIn = s; lastOut = it }
        return TransformedText(out, OffsetMapping.Identity)
    }
}

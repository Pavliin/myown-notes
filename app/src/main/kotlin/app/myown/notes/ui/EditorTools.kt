package app.myown.notes.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/** Opérations de la barre d'outils Markdown sur le texte en cours d'édition. */
object EditorTools {
    private val listPrefix = Regex("^(\\s*)([-*+] \\[[ xX]] |[-*+] |(\\d+)[.)] |> )")

    /** Entoure la sélection (ou insère la paire et place le curseur au milieu). */
    fun wrap(v: TextFieldValue, marker: String): TextFieldValue {
        val s = v.selection.min; val e = v.selection.max
        val sel = v.text.substring(s, e)
        if (sel.startsWith(marker) && sel.endsWith(marker) && sel.length >= 2 * marker.length) {
            val inner = sel.substring(marker.length, sel.length - marker.length)
            return v.copy(text = v.text.replaceRange(s, e, inner), selection = TextRange(s, s + inner.length))
        }
        val t = v.text.replaceRange(s, e, marker + sel + marker)
        return v.copy(text = t, selection = if (sel.isEmpty()) TextRange(s + marker.length) else TextRange(s + marker.length, e + marker.length))
    }

    /** Ajoute, remplace ou retire un préfixe de ligne (titre, liste, case, citation) sur les lignes sélectionnées. */
    fun linePrefix(v: TextFieldValue, prefix: String): TextFieldValue {
        val text = v.text
        val start = text.lastIndexOf('\n', (v.selection.min - 1).coerceAtLeast(0)).let { if (v.selection.min == 0) 0 else it + 1 }
        val endNl = text.indexOf('\n', v.selection.max).let { if (it < 0) text.length else it }
        val block = text.substring(start, endNl)
        val lines = block.split('\n')
        val allHave = lines.all { strip(it).second == prefix || (prefix.startsWith("#") && it.startsWith(prefix)) }
        val newLines = lines.map { l ->
            if (prefix.startsWith("#")) {
                val bare = l.replace(Regex("^#{1,6}\\s+"), "")
                if (allHave) bare else prefix + bare
            } else {
                val (indent, old, rest) = strip(l).let { Triple(it.first, it.second, it.third) }
                if (allHave) indent + rest else indent + prefix + if (old.isEmpty()) rest else rest
            }
        }
        val replaced = newLines.joinToString("\n")
        val t = text.replaceRange(start, endNl, replaced)
        val delta = replaced.length - block.length
        val cursor = if (v.selection.collapsed) (v.selection.start + delta).coerceIn(start, start + replaced.length) else start + replaced.length
        return v.copy(text = t, selection = if (v.selection.collapsed) TextRange(cursor) else TextRange(start, start + replaced.length))
    }

    private fun strip(l: String): Triple<String, String, String> {
        val m = listPrefix.find(l) ?: return Triple(l.takeWhile { it == ' ' }, "", l.trimStart(' '))
        return Triple(m.groupValues[1], m.groupValues[2].replace(Regex("\\[[xX]]"), "[ ]").replace(Regex("^\\d+"), "1"), l.substring(m.range.last + 1))
    }

    fun link(v: TextFieldValue): TextFieldValue {
        val s = v.selection.min; val e = v.selection.max
        val sel = v.text.substring(s, e)
        val isUrl = sel.startsWith("http")
        val ins = if (isUrl) "[]($sel)" else "[$sel](https://)"
        val cursor = if (isUrl) s + 1 else s + sel.length + 3 + 8
        return v.copy(text = v.text.replaceRange(s, e, ins), selection = TextRange(cursor))
    }

    fun indent(v: TextFieldValue, out: Boolean): TextFieldValue {
        val text = v.text
        val start = if (v.selection.min == 0) 0 else text.lastIndexOf('\n', v.selection.min - 1) + 1
        return if (out) {
            val n = text.substring(start).takeWhile { it == ' ' }.length.coerceAtMost(2)
            if (n == 0) v else v.copy(text = text.removeRange(start, start + n), selection = TextRange((v.selection.start - n).coerceAtLeast(start)))
        } else v.copy(text = text.replaceRange(start, start, "  "), selection = TextRange(v.selection.start + 2, v.selection.end + 2))
    }

    /**
     * Retour à la ligne dans une liste : continue la liste (case non cochée pour une liste de
     * courses), ou termine la liste si l'élément était vide.
     */
    fun onChange(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
        if (new.text.length != old.text.length + 1 || !new.selection.collapsed) return new
        val at = new.selection.start - 1
        if (at < 0 || new.text[at] != '\n' || new.text.removeRange(at, at + 1) != old.text) return new
        val lineStart = if (at == 0) 0 else new.text.lastIndexOf('\n', at - 1) + 1
        val prev = new.text.substring(lineStart, at)
        val m = listPrefix.find(prev) ?: return new
        val content = prev.substring(m.range.last + 1)
        if (content.isBlank()) {
            // Élément vide : on sort de la liste.
            val t = new.text.removeRange(lineStart, at + 1)
            return new.copy(text = t, selection = TextRange(lineStart))
        }
        val next = m.groupValues[1] + when {
            m.groupValues[3].isNotEmpty() -> "${m.groupValues[3].toInt() + 1}. "
            m.groupValues[2].contains('[') -> m.groupValues[2].replace(Regex("\\[[xX]]"), "[ ]")
            else -> m.groupValues[2]
        }
        val t = new.text.replaceRange(at + 1, at + 1, next)
        return new.copy(text = t, selection = TextRange(at + 1 + next.length))
    }
}

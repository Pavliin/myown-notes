package app.myown.notes.ui

import app.myown.core.android.util.tr
import app.myown.notes.R
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.outlined.Image
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/** Analyse Markdown ligne à ligne : chaque bloc garde l'index de sa ligne (cases à cocher, surlignage). */
sealed class MdBlock(open val line: Int) {
    data class Heading(override val line: Int, val level: Int, val text: String) : MdBlock(line)
    data class Task(override val line: Int, val indent: Int, val checked: Boolean, val text: String) : MdBlock(line)
    data class Bullet(override val line: Int, val indent: Int, val text: String) : MdBlock(line)
    data class Ordered(override val line: Int, val indent: Int, val number: String, val text: String) : MdBlock(line)
    data class Quote(override val line: Int, val text: String) : MdBlock(line)
    data class Code(override val line: Int, val lines: List<String>) : MdBlock(line)
    data class Rule(override val line: Int) : MdBlock(line)
    /** [rows] : l'en-tête puis les lignes, toutes complétées au même nombre de colonnes. */
    data class Table(override val line: Int, val align: List<Align>, val rows: List<List<String>>) : MdBlock(line) {
        enum class Align { START, CENTER, END }
        /** Ligne du texte d'où vient la rangée [row] : la ligne de tirets, sous l'en-tête, n'en est pas une. */
        fun lineOf(row: Int) = if (row == 0) line else line + row + 1
    }
    data class Image(override val line: Int, val alt: String, val src: String) : MdBlock(line)
    data class Para(override val line: Int, val text: String) : MdBlock(line)
    data class Blank(override val line: Int) : MdBlock(line)
}

object Md {
    private val heading = Regex("^(#{1,6})\\s+(.*)$")
    private val task = Regex("^(\\s*)[-*+]\\s+\\[([ xX])]\\s?(.*)$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val ordered = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val rule = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")

    private val delimiter = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")
    private val image = Regex("!\\[([^]]*)]\\(<?((?:[^()\\s>]|\\([^()\\s]*\\))+)>?(?:\\s+\"[^\"]*\")?\\)")

    fun parse(text: String): List<MdBlock> {
        val lines = text.split('\n')
        val out = ArrayList<MdBlock>()
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            if (l.trimStart().startsWith("```")) {
                val start = i
                val code = ArrayList<String>()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) { code += lines[i]; i++ }
                out += MdBlock.Code(start, code)
                i++
                continue
            }
            val table = table(lines, i)
            if (table != null) { out += table; i += table.rows.size + 1; continue }
            if (image.containsMatchIn(l) && task.find(l) == null && bullet.find(l) == null && ordered.find(l) == null && !l.startsWith(">") && !l.startsWith("#")) {
                var pos = 0
                for (m in image.findAll(l)) {
                    l.substring(pos, m.range.first).takeIf { it.isNotBlank() }?.let { out += MdBlock.Para(i, it.trim()) }
                    out += MdBlock.Image(i, m.groupValues[1], m.groupValues[2])
                    pos = m.range.last + 1
                }
                l.substring(pos).takeIf { it.isNotBlank() }?.let { out += MdBlock.Para(i, it.trim()) }
                i++
                continue
            }
            out += task.find(l)?.let { MdBlock.Task(i, it.groupValues[1].length / 2, it.groupValues[2] != " ", it.groupValues[3]) }
                ?: heading.find(l)?.let { MdBlock.Heading(i, it.groupValues[1].length, it.groupValues[2]) }
                ?: if (rule.matches(l)) MdBlock.Rule(i) else null
                ?: bullet.find(l)?.let { MdBlock.Bullet(i, it.groupValues[1].length / 2, it.groupValues[2]) }
                ?: ordered.find(l)?.let { MdBlock.Ordered(i, it.groupValues[1].length / 2, it.groupValues[2], it.groupValues[3]) }
                ?: if (l.startsWith(">")) MdBlock.Quote(i, l.removePrefix(">").trimStart()) else null
                ?: if (l.isBlank()) MdBlock.Blank(i) else MdBlock.Para(i, l)
            i++
        }
        return out
    }

    /** Tableau dont l'en-tête est à la ligne [i], ou null : un tableau mal formé reste du texte. */
    private fun table(lines: List<String>, i: Int): MdBlock.Table? {
        val dashes = lines.getOrNull(i + 1) ?: return null
        if ('|' !in lines[i] || '|' !in dashes || !delimiter.matches(dashes)) return null
        val head = cells(lines[i])
        val align = cells(dashes).map { d ->
            when { d.startsWith(":") && d.endsWith(":") -> MdBlock.Table.Align.CENTER; d.endsWith(":") -> MdBlock.Table.Align.END; else -> MdBlock.Table.Align.START }
        }
        if (head.size != align.size) return null
        val body = lines.drop(i + 2).takeWhile { it.isNotBlank() && '|' in it }.map { l -> cells(l).let { c -> List(head.size) { c.getOrElse(it) { "" } } } }
        return MdBlock.Table(i, align, listOf(head) + body)
    }

    /** Cellules d'une ligne. « \\| » est une barre écrite dans la cellule. */
    private fun cells(l: String): List<String> {
        val t = l.trim().removePrefix("|").let { if (it.endsWith("|") && !it.endsWith("\\|")) it.dropLast(1) else it }
        return t.split(Regex("(?<!\\\\)\\|")).map { it.replace("\\|", "|").trim() }
    }

    /** Coche ou décoche la case de la ligne [line]. */
    fun toggleTask(text: String, line: Int): String {
        val lines = text.split('\n').toMutableList()
        if (line !in lines.indices) return text
        lines[line] = task.find(lines[line])?.let { m ->
            val r = m.groups[2]!!.range
            lines[line].replaceRange(r, if (m.groupValues[2] == " ") "x" else " ")
        } ?: return text
        return lines.joinToString("\n")
    }

    /** Lignes des cases cochées, blocs de code exclus. */
    private fun checkedLines(text: String): Set<Int> =
        parse(text).filterIsInstance<MdBlock.Task>().filter { it.checked }.map { it.line }.toSet()

    /** Décoche toutes les cases, sans toucher au reste du texte ni aux blocs de code. */
    fun uncheckAll(text: String): String = checkedLines(text).fold(text, ::toggleTask)

    /** Retire les lignes dont la case est cochée, sans toucher au reste du texte ni aux blocs de code. */
    fun removeChecked(text: String): String {
        val checked = checkedLines(text)
        return text.split('\n').filterIndexed { i, _ -> i !in checked }.joinToString("\n")
    }

    private val inline = Regex("(\\*\\*|__)(.+?)\\1|~~(.+?)~~|(?<![\\w*])[*_](?![\\s*_])(.+?)(?<![\\s*_])[*_](?![\\w*])|`([^`]+)`|\\[([^]]+)]\\(([^)\\s]+)\\)|(https?://[^\\s)]+)")

    fun inline(text: String, linkColor: Color, codeBg: Color): AnnotatedString = buildAnnotatedString {
        // Image au milieu d'une liste ou d'une citation : son texte de remplacement.
        @Suppress("NAME_SHADOWING") val text = text.replace(image, "$1")
        var pos = 0
        for (m in inline.findAll(text)) {
            append(text.substring(pos, m.range.first))
            val g = m.groups
            when {
                g[2] != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(inline(g[2]!!.value, linkColor, codeBg)) }
                g[3] != null -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(inline(g[3]!!.value, linkColor, codeBg)) }
                g[4] != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(inline(g[4]!!.value, linkColor, codeBg)) }
                g[5] != null -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(" ${g[5]!!.value} ") }
                g[6] != null -> withLink(LinkAnnotation.Url(g[7]!!.value, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) { append(g[6]!!.value) }
                g[8] != null -> withLink(LinkAnnotation.Url(g[8]!!.value, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) { append(g[8]!!.value) }
            }
            pos = m.range.last + 1
        }
        append(text.substring(pos))
    }

    /** Aperçu d'une ligne pour les cartes de la liste (sans syntaxe). */
    fun plain(line: String): String {
        task.find(line)?.let { return (if (it.groupValues[2] != " ") "☑ " else "☐ ") + strip(it.groupValues[3]) }
        heading.find(line)?.let { return strip(it.groupValues[2]) }
        if (line.trimStart().startsWith("|")) return cells(line).filter { it.isNotEmpty() }.joinToString(" · ", transform = ::strip)
        bullet.find(line)?.let { return "• " + strip(it.groupValues[2]) }
        return strip(line.trimStart().removePrefix(">"))
    }

    /** Lignes sans contenu lisible en aperçu : séparateurs et clôtures de code. */
    fun isDecoration(line: String): Boolean = line.trim().let { it.startsWith("```") || it.matches(Regex("([-*_])\\s*(\\1\\s*){2,}")) || ('|' in it && delimiter.matches(it)) }

    private val mdLink = Regex("!?\\[([^\\]]*)]\\([^)]*\\)")
    private fun strip(s: String) = s.replace(mdLink, "$1").replace(Regex("[*_`~]"), "").trim()
}

/**
 * Rendu Markdown. [highlight] : lignes modifiées depuis la dernière visite (fond teinté).
 * [onToggle] : coche une case (null en lecture seule).
 */
@Composable
fun MarkdownView(text: String, highlight: Set<Int>, onToggle: ((Int) -> Unit)?, modifier: Modifier = Modifier, title: String? = null,
                 loadImage: suspend (String) -> ImageBitmap? = { null }) {
    // Un « # Titre » en tête qui répète le titre affiché au-dessus est masqué (convention de Nextcloud Notes).
    val blocks = remember(text, title) {
        Md.parse(text).let { bs -> if (title != null && (bs.firstOrNull() as? MdBlock.Heading)?.text?.trim() == title.trim()) bs.drop(1) else bs }
    }
    val cs = MaterialTheme.colorScheme
    val ty = MaterialTheme.typography
    val hl = cs.tertiaryContainer.copy(alpha = 0.55f)
    Column(modifier) {
        for (b in blocks) {
            val marked = b.line in highlight || (b is MdBlock.Code && (b.line..b.line + b.lines.size + 1).any { it in highlight })
            val rowMod = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(if (marked) hl else Color.Transparent)
            when (b) {
                is MdBlock.Heading -> Text(Md.inline(b.text, cs.primary, cs.surfaceVariant),
                    style = when (b.level) { 1 -> ty.headlineSmall; 2 -> ty.titleLarge; 3 -> ty.titleMedium; else -> ty.titleSmall },
                    fontWeight = FontWeight.SemiBold, modifier = rowMod.padding(top = if (b.level <= 2) 12.dp else 8.dp, bottom = 4.dp))
                is MdBlock.Task -> Row(rowMod.padding(start = (b.indent * 20).dp).then(if (onToggle != null) Modifier.clickable { onToggle(b.line) } else Modifier).padding(vertical = 3.dp),
                    verticalAlignment = Alignment.Top) {
                    Icon(if (b.checked) Icons.Filled.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, if (b.checked) tr(R.string.checked) else tr(R.string.unchecked),
                        tint = if (b.checked) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(Md.inline(b.text, cs.primary, cs.surfaceVariant), style = ty.bodyLarge,
                        color = if (b.checked) cs.onSurfaceVariant else cs.onSurface,
                        textDecoration = if (b.checked) TextDecoration.LineThrough else null)
                }
                is MdBlock.Bullet -> Row(rowMod.padding(start = (b.indent * 20 + 4).dp, top = 2.dp, bottom = 2.dp)) {
                    Text(if (b.indent % 2 == 0) "•" else "◦", style = ty.bodyLarge, color = cs.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(Md.inline(b.text, cs.primary, cs.surfaceVariant), style = ty.bodyLarge)
                }
                is MdBlock.Ordered -> Row(rowMod.padding(start = (b.indent * 20).dp, top = 2.dp, bottom = 2.dp)) {
                    Text("${b.number}.", style = ty.bodyLarge, color = cs.primary, modifier = Modifier.width(26.dp))
                    Text(Md.inline(b.text, cs.primary, cs.surfaceVariant), style = ty.bodyLarge)
                }
                is MdBlock.Quote -> Row(rowMod.padding(vertical = 2.dp).height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).padding(vertical = 2.dp).background(cs.outline, RoundedCornerShape(2.dp)).height(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(Md.inline(b.text, cs.primary, cs.surfaceVariant), style = ty.bodyLarge, fontStyle = FontStyle.Italic, color = cs.onSurfaceVariant)
                }
                is MdBlock.Code -> Box(rowMod.padding(vertical = 4.dp).clip(RoundedCornerShape(8.dp)).background(cs.surfaceVariant).horizontalScroll(rememberScrollState()).padding(12.dp)) {
                    Text(b.lines.joinToString("\n"), fontFamily = FontFamily.Monospace, style = ty.bodyMedium)
                }
                is MdBlock.Table -> TableView(b, highlight, hl)
                is MdBlock.Image -> NoteImage(b, rowMod.padding(vertical = 4.dp), loadImage)
                is MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 12.dp))
                is MdBlock.Para -> Text(Md.inline(b.text, cs.primary, cs.surfaceVariant), style = ty.bodyLarge, modifier = rowMod.padding(vertical = 2.dp))
                is MdBlock.Blank -> Spacer(rowMod.height(10.dp))
            }
        }
    }
}

/** Colonnes à la largeur de leur contenu (240 dp au plus) ; un tableau plus large que l'écran défile. */
@Composable
private fun TableView(t: MdBlock.Table, highlight: Set<Int>, hl: Color) {
    val cs = MaterialTheme.colorScheme
    val cols = t.align.size
    Layout(
        modifier = Modifier.padding(vertical = 6.dp).horizontalScroll(rememberScrollState()).clip(RoundedCornerShape(6.dp)).border(1.dp, cs.outlineVariant, RoundedCornerShape(6.dp)),
        content = {
            t.rows.forEachIndexed { r, cells ->
                val bg = when { t.lineOf(r) in highlight -> hl; r == 0 -> cs.surfaceVariant; else -> Color.Transparent }
                cells.forEachIndexed { c, cell ->
                    Box(
                        Modifier.background(bg).border(0.5.dp, cs.outlineVariant.copy(alpha = 0.5f)).padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = when (t.align[c]) { MdBlock.Table.Align.START -> Alignment.TopStart; MdBlock.Table.Align.CENTER -> Alignment.TopCenter; else -> Alignment.TopEnd },
                    ) {
                        Text(Md.inline(cell, cs.primary, cs.surfaceVariant), style = MaterialTheme.typography.bodyMedium, fontWeight = if (r == 0) FontWeight.SemiBold else null)
                    }
                }
            }
        },
    ) { cells, _ ->
        val max = 240.dp.roundToPx()
        val widths = IntArray(cols) { c -> t.rows.indices.maxOf { r -> cells[r * cols + c].maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(max) } }
        val heights = IntArray(t.rows.size) { r -> (0 until cols).maxOf { c -> cells[r * cols + c].maxIntrinsicHeight(widths[c]) } }
        val placed = cells.mapIndexed { i, m -> m.measure(Constraints.fixed(widths[i % cols], heights[i / cols])) }
        layout(widths.sum(), heights.sum()) {
            placed.forEachIndexed { i, p -> p.placeRelative(widths.take(i % cols).sum(), heights.take(i / cols).sum()) }
        }
    }
}

/** Image de la note, ou son texte de remplacement si elle manque. */
@Composable
private fun NoteImage(b: MdBlock.Image, modifier: Modifier, load: suspend (String) -> ImageBitmap?) {
    var loaded by remember(b.src) { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(null, b.src) { value = load(b.src); loaded = true }
    val alt = b.alt.ifBlank { b.src.substringBefore('?').substringAfterLast('/') }
    Box(modifier) {
        image?.let { Image(it, alt, Modifier.widthIn(max = 600.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)), contentScale = if (it.width < 400) ContentScale.Inside else ContentScale.FillWidth) }
            ?: Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Image, if (loaded) tr(R.string.image_not_available) else tr(R.string.loading_image), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text(alt, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
    }
}

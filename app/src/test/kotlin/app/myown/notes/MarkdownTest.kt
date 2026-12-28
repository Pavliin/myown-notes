package app.myown.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.myown.notes.data.NoteImages
import app.myown.notes.ui.EditorTools
import app.myown.notes.ui.Md
import app.myown.notes.ui.MdBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    @Test fun parsesBlocks() {
        val b = Md.parse("# Courses\n- [ ] lait\n- [x] pain\n- œufs\n\n1. un\n> cité\n---\n```\ncode\n```\ntexte")
        assertTrue(b[0] is MdBlock.Heading)
        assertEquals(MdBlock.Task(1, 0, false, "lait"), b[1])
        assertEquals(MdBlock.Task(2, 0, true, "pain"), b[2])
        assertTrue(b[3] is MdBlock.Bullet)
        assertTrue(b[4] is MdBlock.Blank)
        assertTrue(b[5] is MdBlock.Ordered)
        assertTrue(b[6] is MdBlock.Quote)
        assertTrue(b[7] is MdBlock.Rule)
        assertEquals(MdBlock.Code(8, listOf("code")), b[8])
        assertEquals(MdBlock.Para(11, "texte"), b[9])
    }

    @Test fun togglesCheckbox() {
        val t = "- [ ] lait\n  - [x] demi-écrémé"
        assertEquals("- [x] lait\n  - [x] demi-écrémé", Md.toggleTask(t, 0))
        assertEquals("- [ ] lait\n  - [ ] demi-écrémé", Md.toggleTask(t, 1))
    }

    @Test fun uncheckAll() {
        val t = "- [x] lait\n- [ ] pain\n- [X] beurre\n\n```python\n- [x] faux\n```\n- [x] vrai"
        assertEquals("- [ ] lait\n- [ ] pain\n- [ ] beurre\n\n```python\n- [x] faux\n```\n- [ ] vrai", Md.uncheckAll(t))
    }

    @Test fun removeChecked() {
        val t = "- [x] lait\n- [ ] pain\n- [X] beurre\n\n```python\n- [x] faux\n```\n- [x] vrai"
        assertEquals("- [ ] pain\n\n```python\n- [x] faux\n```", Md.removeChecked(t))
    }

    @Test fun inlineStylesAndLinks() {
        val s = Md.inline("du **gras**, de l'*italique*, `code` et [lien](https://ex.fr)", androidx.compose.ui.graphics.Color.Blue, androidx.compose.ui.graphics.Color.Gray)
        assertEquals("du gras, de l'italique,  code  et lien", s.text)
        assertEquals(1, s.getLinkAnnotations(0, s.length).size)
    }

    @Test fun enterContinuesChecklist() {
        val old = TextFieldValue("- [x] pain", TextRange(10))
        val typed = TextFieldValue("- [x] pain\n", TextRange(11))
        val r = EditorTools.onChange(old, typed)
        assertEquals("- [x] pain\n- [ ] ", r.text)
        assertEquals(17, r.selection.start)
        // Entrée sur un élément vide : fin de la liste.
        val r2 = EditorTools.onChange(r, TextFieldValue(r.text + "\n", TextRange(r.text.length + 1)))
        assertEquals("- [x] pain\n", r2.text)
    }

    @Test fun numberedListIncrements() {
        val r = EditorTools.onChange(TextFieldValue("1. un", TextRange(5)), TextFieldValue("1. un\n", TextRange(6)))
        assertEquals("1. un\n2. ", r.text)
    }

    @Test fun toolbarPrefixAndWrap() {
        val v = EditorTools.linePrefix(TextFieldValue("lait\npain", TextRange(0, 9)), "- [ ] ")
        assertEquals("- [ ] lait\n- [ ] pain", v.text)
        assertEquals("lait\npain", EditorTools.linePrefix(v, "- [ ] ").text)
        assertEquals("**gras**", EditorTools.wrap(TextFieldValue("gras", TextRange(0, 4)), "**").text)
        assertEquals("## Titre", EditorTools.linePrefix(TextFieldValue("Titre", TextRange(2)), "## ").text)
    }

    @Test fun plainPreview() {
        assertEquals("• Livre de dessin", Md.plain("- Livre de **dessin**"))
        assertEquals("Voir le dépôt et la doc", Md.plain("Voir [le dépôt](https://x) et la doc"))
        assertEquals("☐ Lait frais", Md.plain("- [ ] Lait *frais*"))
        assertTrue(Md.isDecoration("---") && Md.isDecoration("```kotlin") && !Md.isDecoration("-- note"))
    }

    // ------------------------------------------------------------ Tableaux (NOT-16)

    @Test fun parsesATable() {
        val t = Md.parse("avant\n| Plat | Prix |\n|:--|--:|\n| Riz \\| pâtes | 3 |\n| Soupe |\n\naprès")
        val table = t[1] as MdBlock.Table
        assertEquals(listOf(listOf("Plat", "Prix"), listOf("Riz | pâtes", "3"), listOf("Soupe", "")), table.rows)
        assertEquals(listOf(MdBlock.Table.Align.START, MdBlock.Table.Align.END), table.align)
        // Lignes du texte, pour le surlignage des changements.
        assertEquals(listOf(1, 3, 4), table.rows.indices.map(table::lineOf))
        assertEquals(MdBlock.Blank(5), t[2])
        assertEquals(MdBlock.Para(6, "après"), t[3])
    }

    @Test fun tableWithoutOuterBars() =
        assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), (Md.parse("a | b\n--- | ---\n1 | 2")[0] as MdBlock.Table).rows)

    @Test fun malformedTableStaysText() {
        for (t in listOf("| a | b |\n| 1 | 2 |", "| a | b |\n|---|\n| 1 | 2 |", "| a | b |"))
            assertTrue(t, Md.parse(t).all { it is MdBlock.Para })
        // Un trait sous une ligne ordinaire n'est pas un tableau.
        assertTrue(Md.parse("a | b\n---")[1] is MdBlock.Rule)
    }

    @Test fun tablePreviewHidesTheSyntax() {
        assertEquals("Plat · Prix", Md.plain("| Plat | **Prix** |"))
        assertTrue(Md.isDecoration("|---|:-:|"))
    }

    // ------------------------------------------------------------ Images (NOT-17)

    @Test fun parsesImages() {
        assertEquals(listOf(MdBlock.Para(0, "Vue :"), MdBlock.Image(0, "le port", ".attachments.12/port%20(1).png"), MdBlock.Para(0, "belle"), MdBlock.Image(1, "", "a.jpg")),
            Md.parse("Vue : ![le port](.attachments.12/port%20(1).png) belle\n![](a.jpg \"titre\")"))
        assertEquals("voir plan", Md.inline("voir ![plan](p.png)", androidx.compose.ui.graphics.Color.Blue, androidx.compose.ui.graphics.Color.Gray).text)
    }

    @Test fun imagePathsStayInsideTheUsersFiles() {
        fun r(src: String) = NoteImages.resolve("Notes/Maison/Travaux.md", src)
        assertEquals("Notes/Maison/.attachments.12/port (1).png", r(".attachments.12/port%20(1).png?fileId=4#mimetype=image%2Fpng"))
        assertEquals("Notes/plan.png", r("../plan.png"))
        assertEquals("Photos/a+b.png", r("/Photos/a+b.png"))
        for (src in listOf("https://ailleurs.example/x.png", "//ailleurs.example/x.png", "data:image/png;base64,AA", "file:///etc/passwd", "../../../x.png", ""))
            assertEquals(src, null, r(src).takeIf { src.isNotEmpty() })
    }
}

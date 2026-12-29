package app.myown.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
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
}

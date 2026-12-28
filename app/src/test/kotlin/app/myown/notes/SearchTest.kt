package app.myown.notes

import app.myown.notes.data.Search
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    @Test
    fun testAccents() {
        assertTrue(Search.matches("creme", "Crème brûlée"))
        assertTrue(Search.matches("creme", "CREME"))
        assertTrue(Search.matches("brulee", "Crème brûlée"))
    }

    @Test
    fun testMultipleWords() {
        assertTrue(Search.matches("lait pain", "Recette: pain et lait"))
        assertTrue(Search.matches("pain lait", "Recette: pain et lait"))
        assertTrue(Search.matches("lait pain", " lait \n pain "))
        // Un mot dans le titre, l'autre dans le texte : la recherche porte sur les deux réunis.
        assertTrue(Search.matches("lait courses", "Courses\n- [ ] lait"))
        assertFalse(Search.matches("lait beurre", "Recette: pain et lait"))
    }

    @Test
    fun testEmptyQuery() {
        assertTrue(Search.matches("", "n'importe quoi"))
        assertTrue(Search.matches("   ", "n'importe quoi"))
    }
}

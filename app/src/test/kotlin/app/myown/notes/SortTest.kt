package app.myown.notes

import app.myown.notes.data.Note
import org.junit.Assert.assertEquals
import org.junit.Test

class SortTest {

    private fun note(title: String, modified: Long, favorite: Boolean = false) = Note(
        path = title,
        title = title,
        category = "",
        content = "",
        baseContent = null,
        etag = null,
        modified = modified,
        favorite = favorite,
        pending = 0
    )

    @Test
    fun testSortByModifiedDescending() {
        val notes = listOf(
            note("A", 100),
            note("B", 300),
            note("C", 200)
        )
        val sorted = sortNotes(notes, SortOrder.MODIFIED)
        assertEquals(listOf("B", "C", "A"), sorted.map { it.title })
    }

    @Test
    fun testSortByModifiedAscending() {
        val notes = listOf(
            note("A", 100),
            note("B", 300),
            note("C", 200)
        )
        val sorted = sortNotes(notes, SortOrder.MODIFIED_ASC)
        assertEquals(listOf("A", "C", "B"), sorted.map { it.title })
    }

    @Test
    fun testSortByTitleAToZ() {
        val notes = listOf(
            note("Banana", 100),
            note("Apple", 200),
            note("Cherry", 300)
        )
        val sorted = sortNotes(notes, SortOrder.TITLE)
        assertEquals(listOf("Apple", "Banana", "Cherry"), sorted.map { it.title })
    }

    @Test
    fun testSortByTitleZToA() {
        val notes = listOf(
            note("Banana", 100),
            note("Apple", 200),
            note("Cherry", 300)
        )
        val sorted = sortNotes(notes, SortOrder.TITLE_DESC)
        assertEquals(listOf("Cherry", "Banana", "Apple"), sorted.map { it.title })
    }

    @Test
    fun testSortByTitleCaseInsensitive() {
        val notes = listOf(
            note("apple", 100),
            note("Banana", 200),
            note("Cherry", 300)
        )
        val sorted = sortNotes(notes, SortOrder.TITLE)
        assertEquals(listOf("apple", "Banana", "Cherry"), sorted.map { it.title })
    }

    @Test
    fun testSortByTitleZToACaseInsensitive() {
        val notes = listOf(
            note("apple", 100),
            note("Banana", 200),
            note("Cherry", 300)
        )
        val sorted = sortNotes(notes, SortOrder.TITLE_DESC)
        assertEquals(listOf("Cherry", "Banana", "apple"), sorted.map { it.title })
    }

    @Test
    fun testFavoritesAlwaysFirst() {
        val notes = listOf(
            note("A", 100, favorite = false),
            note("B", 300, favorite = true),
            note("C", 200, favorite = false)
        )

        // MODIFIED
        val sortedMod = sortNotes(notes, SortOrder.MODIFIED)
        assertEquals(listOf("B", "C", "A"), sortedMod.map { it.title })

        // MODIFIED_ASC
        val sortedModAsc = sortNotes(notes, SortOrder.MODIFIED_ASC)
        assertEquals(listOf("B", "A", "C"), sortedModAsc.map { it.title })

        // TITLE
        val sortedTitle = sortNotes(notes, SortOrder.TITLE)
        assertEquals(listOf("B", "A", "C"), sortedTitle.map { it.title })

        // TITLE_DESC
        val sortedTitleDesc = sortNotes(notes, SortOrder.TITLE_DESC)
        assertEquals(listOf("B", "C", "A"), sortedTitleDesc.map { it.title })
    }

    @Test
    fun testFavoritesAlwaysFirstWithMultipleFavorites() {
        val notes = listOf(
            note("A", 100, favorite = false),
            note("B", 300, favorite = true),
            note("C", 200, favorite = true),
            note("D", 400, favorite = false)
        )

        // MODIFIED
        val sortedMod = sortNotes(notes, SortOrder.MODIFIED)
        assertEquals(listOf("B", "C", "D", "A"), sortedMod.map { it.title })

        // MODIFIED_ASC
        val sortedModAsc = sortNotes(notes, SortOrder.MODIFIED_ASC)
        assertEquals(listOf("C", "B", "A", "D"), sortedModAsc.map { it.title })

        // TITLE
        val sortedTitle = sortNotes(notes, SortOrder.TITLE)
        assertEquals(listOf("B", "C", "A", "D"), sortedTitle.map { it.title })

        // TITLE_DESC
        val sortedTitleDesc = sortNotes(notes, SortOrder.TITLE_DESC)
        assertEquals(listOf("C", "B", "D", "A"), sortedTitleDesc.map { it.title })
    }

    @Test
    fun testEmptyList() {
        val notes = emptyList<Note>()
        assertEquals(emptyList<Note>(), sortNotes(notes, SortOrder.MODIFIED))
        assertEquals(emptyList<Note>(), sortNotes(notes, SortOrder.MODIFIED_ASC))
        assertEquals(emptyList<Note>(), sortNotes(notes, SortOrder.TITLE))
        assertEquals(emptyList<Note>(), sortNotes(notes, SortOrder.TITLE_DESC))
    }

    @Test
    fun testSingleElement() {
        val notes = listOf(note("A", 100))
        assertEquals(listOf("A"), sortNotes(notes, SortOrder.MODIFIED).map { it.title })
        assertEquals(listOf("A"), sortNotes(notes, SortOrder.MODIFIED_ASC).map { it.title })
        assertEquals(listOf("A"), sortNotes(notes, SortOrder.TITLE).map { it.title })
        assertEquals(listOf("A"), sortNotes(notes, SortOrder.TITLE_DESC).map { it.title })
    }
}

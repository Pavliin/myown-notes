package app.myown.notes.data

import java.text.Normalizer

/**
 * Recherche insensible aux accents, multi-mots.
 * Chaque mot de la requête doit apparaître dans le texte (dans n'importe quel ordre).
 */
object Search {
    private val spaces = Regex("\\s+")
    private val marks = Regex("\\p{Mn}+")

    /**
     * Retourne true si tous les mots de [query] sont trouvés dans [text],
     * en ignorant les accents et la casse.
     */
    fun matches(query: String, text: String): Boolean {
        if (query.isBlank()) return true
        val normalizedText = normalize(text)
        val words = query.trim().split(spaces)
        return words.all { word ->
            normalizedText.contains(normalize(word))
        }
    }

    /**
     * Normalise une chaîne :
     * 1. Passe en minuscules.
     * 2. Enlève les accents (diacritiques).
     */
    private fun normalize(s: String): String {
        return Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(marks, "")
            .lowercase()
    }
}

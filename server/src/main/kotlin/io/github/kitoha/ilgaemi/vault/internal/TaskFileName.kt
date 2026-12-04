package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.TaskId
import java.text.Normalizer

object TaskFileName {

    private const val MAX_SLUG_BYTES = 120
    private val SEPARATORS = Regex("[\\s/\\\\:*?\"<>|\\[\\]#^\\p{Cntrl}.-]+")

    fun of(id: TaskId, title: String): String {
        val slug = shorten(Normalizer.normalize(title, Normalizer.Form.NFC).replace(SEPARATORS, "-").trim('-'))
        return if (slug.isEmpty()) "$id.md" else "$id-$slug.md"
    }

    private fun shorten(slug: String): String {
        val kept = StringBuilder()
        var bytes = 0
        for (codePoint in slug.codePoints().toArray()) {
            val character = String(Character.toChars(codePoint))
            bytes += character.toByteArray(Charsets.UTF_8).size
            if (bytes > MAX_SLUG_BYTES) break
            kept.append(character)
        }
        return kept.toString().trimEnd('-')
    }
}

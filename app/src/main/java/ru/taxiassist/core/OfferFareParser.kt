package ru.taxiassist.core

/** Conservative parser for explicit RUB amounts in visible offer text. */
object OfferFareParser {
    private val patterns = listOf(
        Regex("""(?i)(\d[\d\s ]*(?:[,.]\d{1,2})?)\s*(?:₽|руб(?:\.|лей|ля)?)"""),
        Regex("""(?:₽|руб(?:\.|лей|ля)?)\s*(\d[\d\s ]*(?:[,.]\d{1,2})?)""", RegexOption.IGNORE_CASE)
    )

    fun extractFare(text: String): Double? {
        for (pattern in patterns) {
            val match = pattern.find(text) ?: continue
            val raw = match.groupValues[1]
                .filterNot { it.isWhitespace() || it == '\u00A0' || it == '\u202F' }
                .replace(',', '.')
            raw.toDoubleOrNull()?.takeIf { it in 10.0..100000.0 }?.let { return it }
        }
        return null
    }
}

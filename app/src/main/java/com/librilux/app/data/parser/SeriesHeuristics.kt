package com.librilux.app.data.parser

/**
 * Extracts Series Name, Series Index (Book/Volume number), and cleaned Book Title from
 * embedded titles, filenames, and folder paths, and provides fuzzy series matching
 * across the library.
 *
 * Handles real-world patterns such as:
 * - "Ascension: The Beginning After the End (Book 8)"
 * - "Apotheosis: The Beginning After the End, Book 12"
 * - "The Beginning After the End: Book 8 - Ascension"
 * - "The Beginning After the End, Vol. 12: Apotheosis"
 * - "Dune (Dune Chronicles, Book 1)"
 * - "Dune [Dune Chronicles #1]"
 * - "08 - Ascension" (inside a series folder)
 */
object SeriesHeuristics {

    data class ParsedTitleAndSeries(
        val cleanTitle: String,
        val seriesName: String?,
        val seriesIndex: Double?
    )

    // Matches: "Book 12", "Book #12", "Vol. 12", "Volume 12", "Part 12", "#12"
    private const val INDEX_MARKER = """(?:Book|Vol\.?|Volume|Part|Entry)\s*#?\s*(\d+(?:\.\d+)?)|#(\d+(?:\.\d+)?)"""

    /**
     * Inspects a raw title string (from EPUB `<dc:title>`, MOBI EXTH 503, or filename) and extracts
     * series name and book number if embedded in the title.
     */
    fun extractFromTitle(rawTitle: String): ParsedTitleAndSeries {
        val trimmed = rawTitle
            .replace(Regex("""\s*\(\d+\)\s*$"""), "") // Strip Calibre trailing numeric ID e.g. "(142)"
            .replace(Regex("""\s+"""), " ")
            .trim()

        if (trimmed.isEmpty()) {
            return ParsedTitleAndSeries(cleanTitle = rawTitle, seriesName = null, seriesIndex = null)
        }

        // Pattern 1: "<Title>: <Series Name>, Book <N>" or "<Title> - <Series Name>, Book <N>"
        // Example: "Apotheosis: The Beginning After the End, Book 12"
        // Example: "Ascension: The Beginning After the End - Book 8"
        val p1 = Regex(
            """^(.+?)\s*[:\-–—]\s*(.+?)\s*(?:,\s*|\s+-\s+|\s+)(?:Book|Vol\.?|Volume|Part)\s*#?\s*(\d+(?:\.\d+)?)\s*$""",
            RegexOption.IGNORE_CASE
        )
        p1.matchEntire(trimmed)?.let { m ->
            val part1 = cleanSeriesLabel(m.groupValues[1])
            val part2 = cleanSeriesLabel(m.groupValues[2])
            val idx = m.groupValues[3].toDoubleOrNull()
            if (part1.isNotEmpty() && part2.isNotEmpty() && idx != null) {
                return ParsedTitleAndSeries(
                    cleanTitle = part1,
                    seriesName = part2,
                    seriesIndex = idx
                )
            }
        }

        // Pattern 2: "<Title>: <Series Name> (Book <N>)" or "<Title> (<Series Name>, Book <N>)" or "<Title> [<Series Name> #<N>]"
        // Example: "Ascension: The Beginning After the End (Book 8)"
        val p2 = Regex(
            """^(.+?)\s*[:\-–—]\s*(.+?)\s*[\(\[]\s*(?:Book|Vol\.?|Volume|Part|#)\s*#?\s*(\d+(?:\.\d+)?)\s*[\)\]]\s*$""",
            RegexOption.IGNORE_CASE
        )
        p2.matchEntire(trimmed)?.let { m ->
            val titlePart = cleanSeriesLabel(m.groupValues[1])
            val seriesPart = cleanSeriesLabel(m.groupValues[2])
            val idx = m.groupValues[3].toDoubleOrNull()
            if (titlePart.isNotEmpty() && seriesPart.isNotEmpty() && idx != null) {
                return ParsedTitleAndSeries(
                    cleanTitle = titlePart,
                    seriesName = seriesPart,
                    seriesIndex = idx
                )
            }
        }

        // Pattern 3: "<Title> (<Series Name>, Book <N>)" or "<Title> (<Series Name> Book <N>)" or "<Title> [<Series Name> #N]"
        // Example: "Ascension (The Beginning After the End, Book 8)"
        val p3 = Regex(
            """^(.+?)\s*[\(\[]\s*([^\]\)]+?)\s*(?:,\s*|\s+)(?:(?:Book|Vol\.?|Volume|Part)\s*#?\s*|#)(\d+(?:\.\d+)?)\s*(?:Series)?\s*[\)\]]\s*$""",
            RegexOption.IGNORE_CASE
        )
        p3.matchEntire(trimmed)?.let { m ->
            val titlePart = cleanSeriesLabel(m.groupValues[1])
            val seriesPart = cleanSeriesLabel(m.groupValues[2])
            val idx = m.groupValues[3].toDoubleOrNull()
            if (titlePart.isNotEmpty() && seriesPart.isNotEmpty() && idx != null) {
                return ParsedTitleAndSeries(
                    cleanTitle = titlePart,
                    seriesName = seriesPart,
                    seriesIndex = idx
                )
            }
        }

        // Pattern 4: "<Series Name>, Book <N>: <Title>" or "<Series Name> (Book <N>): <Title>" or "<Series Name> - Book <N> - <Title>"
        // Example: "The Beginning After the End, Book 12: Apotheosis"
        val p4 = Regex(
            """^(.+?)\s*(?:,\s*|\s+-\s+|\s+|\s*\(\s*)(?:Book|Vol\.?|Volume|Part|#)\s*#?\s*(\d+(?:\.\d+)?)\s*\)?\s*[:\-–—]\s*(.+)$""",
            RegexOption.IGNORE_CASE
        )
        p4.matchEntire(trimmed)?.let { m ->
            val seriesPart = cleanSeriesLabel(m.groupValues[1])
            val idx = m.groupValues[2].toDoubleOrNull()
            val titlePart = cleanSeriesLabel(m.groupValues[3])
            if (seriesPart.isNotEmpty() && titlePart.isNotEmpty() && idx != null) {
                return ParsedTitleAndSeries(
                    cleanTitle = titlePart,
                    seriesName = seriesPart,
                    seriesIndex = idx
                )
            }
        }

        // Pattern 5: "<Series Name>, Book <N>" or "<Series Name>: Book <N>" or "<Series Name> (Book <N>)" (no separate subtitle)
        // Example: "The Beginning After the End, Book 12" or "The Beginning After the End (Book 8)"
        val p5 = Regex(
            """^(.+?)\s*(?:,\s*|:\s*|\s+-\s+|\s*\(\s*|\s+)(?:Book|Vol\.?|Volume|Part)\s*#?\s*(\d+(?:\.\d+)?)\s*\)?\s*$""",
            RegexOption.IGNORE_CASE
        )
        p5.matchEntire(trimmed)?.let { m ->
            val seriesPart = cleanSeriesLabel(m.groupValues[1])
            val idx = m.groupValues[2].toDoubleOrNull()
            if (seriesPart.isNotEmpty() && idx != null) {
                return ParsedTitleAndSeries(
                    cleanTitle = trimmed,
                    seriesName = seriesPart,
                    seriesIndex = idx
                )
            }
        }

        return ParsedTitleAndSeries(cleanTitle = trimmed, seriesName = null, seriesIndex = null)
    }

    /**
     * Extracts a standalone book number from a title if present (e.g. "Book 12", "(Book 8)", "Vol. 3"),
     * used when fuzzy-matching a book against a known series in the library.
     */
    fun extractBookNumberOnly(text: String): Double? {
        val m = Regex(INDEX_MARKER, RegexOption.IGNORE_CASE).find(text) ?: return null
        val numStr = m.groupValues[1].ifEmpty { m.groupValues[2] }
        return numStr.toDoubleOrNull()
    }

    /**
     * Normalizes a series name into a canonical key for fuzzy grouping:
     * - Lowercase
     * - Removes leading "the ", "a ", "an "
     * - Removes trailing " series", " saga", " chronicles", " trilogy", " cycle"
     * - Strips all non-alphanumeric characters
     */
    fun fuzzySeriesKey(seriesName: String): String {
        var working = seriesName.lowercase().trim()
        working = working
            .replace(Regex("""^(?:the|a|an)\s+"""), "")
            .replace(Regex("""\s+(?:series|saga|chronicles|trilogy|cycle|collection)$"""), "")
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return working.replace(" ", "")
    }

    /**
     * Computes fuzzy similarity (0.0 to 1.0) between two normalized series keys or strings
     * using token overlap + Levenshtein/Dice bigrams so minor typos or subtitle differences still match.
     */
    fun areSeriesNamesFuzzyMatch(seriesA: String, seriesB: String): Boolean {
        val keyA = fuzzySeriesKey(seriesA)
        val keyB = fuzzySeriesKey(seriesB)
        if (keyA.isEmpty() || keyB.isEmpty()) return false
        if (keyA == keyB) return true

        // Check if one contains the other (for keys at least 8 chars long)
        if (keyA.length >= 8 && keyB.length >= 8) {
            if (keyA.contains(keyB) || keyB.contains(keyA)) return true
        }

        val dice = diceCoefficient(keyA, keyB)
        return dice >= 0.84
    }

    /**
     * Checks if a book's title contains a known series name (fuzzy token match).
     * For example, if the library has series "The Beginning After the End", and a book has title
     * "Apotheosis: The Beginning After the End, Book 12", this returns true.
     */
    fun doesTitleContainSeries(title: String, knownSeriesName: String): Boolean {
        val normTitle = title.lowercase()
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val normSeries = knownSeriesName.lowercase()
            .replace(Regex("""\s+(?:series|saga)$"""), "")
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        if (normSeries.length < 4) return false
        if (normTitle.contains(normSeries)) return true

        // Also check without leading "the "
        val seriesWithoutArticle = normSeries.removePrefix("the ").trim()
        if (seriesWithoutArticle.length >= 6 && normTitle.contains(seriesWithoutArticle)) {
            return true
        }
        return false
    }

    private fun cleanSeriesLabel(raw: String): String {
        return raw
            .trim(' ', ':', '-', '–', '—', ',', '.', '(', ')', '[', ']')
            .replace(Regex("""\s+(?:Series)$""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun diceCoefficient(s1: String, s2: String): Double {
        if (s1 == s2) return 1.0
        if (s1.length < 2 || s2.length < 2) return 0.0
        val bigrams1 = HashMap<String, Int>()
        for (i in 0 until s1.length - 1) {
            val bg = s1.substring(i, i + 2)
            bigrams1[bg] = (bigrams1[bg] ?: 0) + 1
        }
        var intersection = 0
        for (i in 0 until s2.length - 1) {
            val bg = s2.substring(i, i + 2)
            val count = bigrams1[bg] ?: 0
            if (count > 0) {
                bigrams1[bg] = count - 1
                intersection++
            }
        }
        return (2.0 * intersection) / ((s1.length - 1) + (s2.length - 1))
    }
}


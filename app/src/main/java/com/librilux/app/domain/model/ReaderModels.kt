package com.librilux.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ReaderScrollMode(val label: String) {
    PAGED("Paged"),
    INFINITE_SCROLL("Infinite Scroll")
}

@Serializable
enum class ReaderFontFamily(val label: String) {
    SERIF("Serif"),
    SANS_SERIF("Sans-Serif"),
    MONOSPACE("Monospace")
}

@Serializable
enum class ReaderFontWeight(val label: String) {
    REGULAR("Regular"),
    MEDIUM("Medium"),
    BOLD("Bold")
}

@Serializable
enum class ReaderTextAlign(val label: String) {
    LEFT("Left"),
    JUSTIFY("Justified")
}

@Serializable
enum class ReaderThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    OLED("Black"),
    SEPIA("Sepia")
}

/**
 * User-configurable typography and layout settings for the Reader.
 */
@Serializable
data class ReaderSettings(
    val themeMode: ReaderThemeMode = ReaderThemeMode.DARK, // Dark mode default
    val scrollMode: ReaderScrollMode = ReaderScrollMode.PAGED,
    val fontFamily: ReaderFontFamily = ReaderFontFamily.SERIF,
    val fontWeight: ReaderFontWeight = ReaderFontWeight.REGULAR,
    val fontSizeSp: Float = 18f, // 12..32
    val lineHeightMultiplier: Float = 1.55f, // 1.1..2.2
    val paragraphSpacingDp: Int = 10, // 0..24
    val horizontalMarginDp: Int = 20, // 8..48
    val textAlign: ReaderTextAlign = ReaderTextAlign.JUSTIFY,
    val hyphenation: Boolean = true,
    val pdfInvertInDarkMode: Boolean = false
)

/**
 * A single chapter or section in a reflowable book.
 */
data class BookChapter(
    val index: Int,
    val title: String,
    val paragraphs: List<String>
) {
    val totalChars: Int = paragraphs.sumOf { it.length }
}

/**
 * Full parsed content of a reflowable book (`EPUB`, `MOBI`, `AZW`, `AZW3`, `TXT`, `HTML`).
 */
data class ParsedBookContent(
    val chapters: List<BookChapter>,
    val isDrmProtected: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Represents a single search match inside a book.
 */
data class InBookSearchResult(
    val chapterIndex: Int,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val snippet: String,
    val matchQuery: String
)


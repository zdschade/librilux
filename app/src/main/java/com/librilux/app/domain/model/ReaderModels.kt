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
    val paragraphSpacingDp: Int = 8, // 0..24
    val horizontalMarginDp: Int = 20, // 8..48
    val topMarginDp: Int = 12, // 0..64
    val bottomMarginDp: Int = 12, // 0..64
    val textAlign: ReaderTextAlign = ReaderTextAlign.JUSTIFY,
    val hyphenation: Boolean = true,
    val firstLineIndent: Boolean = false,
    val immersiveFullscreen: Boolean = true, // Hide status & nav bars by default
    val pdfInvertInDarkMode: Boolean = false
)

/**
 * Bitflag constants for inline rich text formatting (`<b>`, `<i>`, `<u>`, `<s>`, `<code>`, etc.).
 */
object RichTextStyles {
    const val BOLD = 1
    const val ITALIC = 2
    const val UNDERLINE = 4
    const val STRIKETHROUGH = 8
    const val MONOSPACE = 16
    const val SUPERSCRIPT = 32
    const val SUBSCRIPT = 64
}

/**
 * A range `[start, end)` within a paragraph's plain text with [styleFlags] from [RichTextStyles].
 */
@Serializable
data class InlineStyleSpan(
    val start: Int,
    val end: Int,
    val styleFlags: Int
)

/**
 * A single structured block inside a [BookChapter]: either a rich-formatted text paragraph
 * (with [spans]) or an embedded image (`<img>` / `<svg><image>`) keyed by [imageEntryPath].
 */
@Serializable
data class ChapterBlock(
    val text: String = "",
    val spans: List<InlineStyleSpan> = emptyList(),
    val imageEntryPath: String? = null,
    val imageAspectRatio: Float = 0.75f,
    val isSubheading: Boolean = false
) {
    val isImage: Boolean get() = !imageEntryPath.isNullOrBlank()
}

/**
 * A single chapter or section in a reflowable book.
 */
@Serializable
data class BookChapter(
    val index: Int,
    val title: String,
    val paragraphs: List<String>,
    val blocks: List<ChapterBlock> = paragraphs.map { ChapterBlock(text = it) }
) {
    val totalChars: Int = blocks.sumOf { it.text.length }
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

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

@Serializable
enum class ReaderTextColorPreset(val label: String, val hexColor: String?) {
    DEFAULT("Default", null),
    SOFT_GRAY("Soft Gray", "#C2C2C6"),
    DIM_GRAY("Dim Gray", "#ADADAD"),
    WARM_CREAM("Warm Gray", "#D6CEC2"),
    AMBER("Amber", "#D49B54"),
    PURE_WHITE("Pure White", "#FFFFFF")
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
    val breakParagraphsAcrossPages: Boolean = true,
    val textColorPreset: ReaderTextColorPreset = ReaderTextColorPreset.DEFAULT,
    val textBrightnessPercent: Int = 100, // 45..100
    val immersiveFullscreen: Boolean = true, // Hide status & nav bars by default
    val pdfInvertInDarkMode: Boolean = false
) {
    /**
     * Clamps numeric typography and layout properties into safe bounds (used when restoring backups).
     */
    fun sanitized(): ReaderSettings = copy(
        fontSizeSp = if (fontSizeSp.isFinite()) fontSizeSp.coerceIn(12f, 32f) else 18f,
        lineHeightMultiplier = if (lineHeightMultiplier.isFinite()) lineHeightMultiplier.coerceIn(1.1f, 2.2f) else 1.55f,
        paragraphSpacingDp = paragraphSpacingDp.coerceIn(0, 28),
        horizontalMarginDp = horizontalMarginDp.coerceIn(8, 48),
        topMarginDp = topMarginDp.coerceIn(0, 64),
        bottomMarginDp = bottomMarginDp.coerceIn(0, 64),
        textBrightnessPercent = textBrightnessPercent.coerceIn(45, 100)
    )
}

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
    const val ALIGN_LEFT = 128
    const val ALIGN_CENTER = 256
    const val ALIGN_RIGHT = 512
}

/**
 * Detects whether [text] is a scene-break asterism / ornament indicator (e.g. `* * *`, `***`, `• • •`).
 */
fun isAsterismIndicator(text: String): Boolean {
    val t = text.trim()
    return t.isNotEmpty() && t.length <= 30 &&
        t.all { it == '*' || it == ' ' || it == '•' || it == '·' || it == '◆' || it == '-' || it == '—' || it == '~' || it == '_' }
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
    val imageIntrinsicWidth: Int = 0,
    val imageIntrinsicHeight: Int = 0,
    val isSubheading: Boolean = false,
    val textAlignOverride: String? = null
) {
    val isImage: Boolean get() = !imageEntryPath.isNullOrBlank()
    val isAsterism: Boolean get() = !isImage && isAsterismIndicator(text)
    val isOrnament: Boolean get() = isImage && (
        (imageIntrinsicHeight in 1..220 && imageIntrinsicWidth > 0) ||
        imageAspectRatio >= 2.0f
    )
}

/**
 * A single chapter or section in a reflowable book.
 */
@Serializable
data class BookChapter(
    val index: Int,
    val title: String,
    val paragraphs: List<String>,
    val blocks: List<ChapterBlock> = paragraphs.map { ChapterBlock(text = it) },
    val headingAlignOverride: String? = null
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
    val matchQuery: String,
    val matchOffsetInParagraph: Int = 0
)

package com.librilux.app.data.storage

import android.content.Context
import android.net.Uri
import android.util.LruCache
import com.librilux.app.data.parser.BookContentParser
import com.librilux.app.domain.ReaderPage
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.ParsedBookContent
import com.librilux.app.domain.model.ReaderFontFamily
import com.librilux.app.domain.model.ReaderFontWeight
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.ReaderTextAlign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * Key uniquely identifying a pagination layout for a book at a given viewport and typography configuration.
 */
data class PaginationLayoutKey(
    val fileHash: String,
    val fontFamily: ReaderFontFamily,
    val fontWeight: ReaderFontWeight,
    val fontSizeSp: Float,
    val lineHeightMultiplier: Float,
    val paragraphSpacingDp: Int,
    val horizontalMarginDp: Int,
    val topMarginDp: Int,
    val bottomMarginDp: Int,
    val textAlign: ReaderTextAlign,
    val hyphenation: Boolean,
    val firstLineIndent: Boolean,
    val breakParagraphsAcrossPages: Boolean,
    val immersiveFullscreen: Boolean,
    val usableWidthPx: Int,
    val usableHeightPx: Int
) {
    companion object {
        fun from(
            fileHash: String,
            settings: ReaderSettings,
            usableWidthPx: Int,
            usableHeightPx: Int
        ): PaginationLayoutKey = PaginationLayoutKey(
            fileHash = fileHash,
            fontFamily = settings.fontFamily,
            fontWeight = settings.fontWeight,
            fontSizeSp = settings.fontSizeSp,
            lineHeightMultiplier = settings.lineHeightMultiplier,
            paragraphSpacingDp = settings.paragraphSpacingDp,
            horizontalMarginDp = settings.horizontalMarginDp,
            topMarginDp = settings.topMarginDp,
            bottomMarginDp = settings.bottomMarginDp,
            textAlign = settings.textAlign,
            hyphenation = settings.hyphenation,
            firstLineIndent = settings.firstLineIndent,
            breakParagraphsAcrossPages = settings.breakParagraphsAcrossPages,
            immersiveFullscreen = settings.immersiveFullscreen,
            usableWidthPx = usableWidthPx,
            usableHeightPx = usableHeightPx
        )
    }
}

@Serializable
private data class PersistedRecentBookChapters(
    val fileHash: String,
    val chapters: List<BookChapter>
)

/**
 * Fast cache for the most recently read books so resuming a book from the Library
 * or on app startup is immediate without waiting for full book parsing or re-pagination.
 */
object RecentBookCache {

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    // Keep up to 3 parsed books in memory
    private val parsedBookLru = object : LruCache<String, ParsedBookContent>(3) {}

    // Keep the most recent full pagination per book fileHash
    private val paginationCache = ConcurrentHashMap<String, Pair<PaginationLayoutKey, List<ReaderPage>>>()

    // Track in-flight preloads to avoid duplicate work
    private val preloadingHashes = ConcurrentHashMap.newKeySet<String>()

    fun getMemoryParsedContent(fileHash: String): ParsedBookContent? {
        if (fileHash.isBlank()) return null
        synchronized(parsedBookLru) {
            return parsedBookLru.get(fileHash)
        }
    }

    fun getOrLoadCachedChapters(context: Context, fileHash: String): ParsedBookContent? {
        if (fileHash.isBlank()) return null
        getMemoryParsedContent(fileHash)?.let { return it }

        val prefs = context.applicationContext.getSharedPreferences(PREFS_RECENT_BOOK, Context.MODE_PRIVATE)
        val savedHash = prefs.getString(KEY_RECENT_HASH, null)
        if (savedHash != fileHash) return null
        val rawJson = prefs.getString(KEY_RECENT_CHAPTERS_JSON, null) ?: return null

        val decoded = runCatching {
            json.decodeFromString<PersistedRecentBookChapters>(rawJson)
        }.getOrNull() ?: return null

        if (decoded.chapters.isEmpty()) return null
        val content = ParsedBookContent(chapters = decoded.chapters)
        synchronized(parsedBookLru) {
            parsedBookLru.put(fileHash, content)
        }
        return content
    }

    fun putParsedContent(context: Context, fileHash: String, content: ParsedBookContent, persistAsMostRecent: Boolean = true) {
        if (fileHash.isBlank() || content.chapters.isEmpty()) return
        synchronized(parsedBookLru) {
            parsedBookLru.put(fileHash, content)
        }
        if (persistAsMostRecent) {
            backgroundScope.launch {
                runCatching {
                    // Only persist text-focused chapter snapshot if reasonably sized (< 1.8 MB)
                    // Embedded images are loaded on-demand or refreshed in background.
                    val hasImages = content.chapters.any { ch -> ch.blocks.any { it.isImage } }
                    if (!hasImages) {
                        val payload = json.encodeToString(
                            PersistedRecentBookChapters(fileHash = fileHash, chapters = content.chapters)
                        )
                        if (payload.length <= 1_800_000) {
                            val prefs = context.applicationContext.getSharedPreferences(PREFS_RECENT_BOOK, Context.MODE_PRIVATE)
                            prefs.edit()
                                .putString(KEY_RECENT_HASH, fileHash)
                                .putString(KEY_RECENT_CHAPTERS_JSON, payload)
                                .apply()
                        }
                    }
                }
            }
        }
    }

    fun getCachedPages(key: PaginationLayoutKey): List<ReaderPage>? {
        val pair = paginationCache[key.fileHash] ?: return null
        return if (pair.first == key && pair.second.isNotEmpty()) pair.second else null
    }

    fun getAnyCachedPagesForBook(fileHash: String, currentSettings: ReaderSettings): List<ReaderPage>? {
        val pair = paginationCache[fileHash] ?: return null
        val k = pair.first
        val sameTypography = k.fontFamily == currentSettings.fontFamily &&
            k.fontWeight == currentSettings.fontWeight &&
            k.fontSizeSp == currentSettings.fontSizeSp &&
            k.lineHeightMultiplier == currentSettings.lineHeightMultiplier &&
            k.paragraphSpacingDp == currentSettings.paragraphSpacingDp &&
            k.horizontalMarginDp == currentSettings.horizontalMarginDp &&
            k.topMarginDp == currentSettings.topMarginDp &&
            k.bottomMarginDp == currentSettings.bottomMarginDp &&
            k.textAlign == currentSettings.textAlign &&
            k.hyphenation == currentSettings.hyphenation &&
            k.firstLineIndent == currentSettings.firstLineIndent &&
            k.breakParagraphsAcrossPages == currentSettings.breakParagraphsAcrossPages &&
            k.immersiveFullscreen == currentSettings.immersiveFullscreen
        return if (sameTypography && pair.second.isNotEmpty()) pair.second else null
    }

    fun putCachedPages(key: PaginationLayoutKey, pages: List<ReaderPage>) {
        if (key.fileHash.isBlank() || pages.isEmpty()) return
        if (paginationCache.size > 4 && !paginationCache.containsKey(key.fileHash)) {
            paginationCache.clear()
        }
        paginationCache[key.fileHash] = key to pages
    }

    /**
     * Pre-parses the user's most recently read book in the background so that tapping it
     * in the Library opens immediately with zero parse wait.
     */
    fun preloadBookInBackground(context: Context, book: BookItem) {
        if (book.format == BookFormat.PDF || book.fileHash.isBlank()) return
        if (getMemoryParsedContent(book.fileHash) != null) return
        if (!preloadingHashes.add(book.fileHash)) return

        val appContext = context.applicationContext
        backgroundScope.launch {
            try {
                // Warm from persisted snapshot first if available
                getOrLoadCachedChapters(appContext, book.fileHash)

                // Always parse the actual file in the background so embedded images are in EpubImageCache
                // and chapters are verified in memory
                val parsed = BookContentParser.parseBookContent(
                    contentResolver = appContext.contentResolver,
                    uri = Uri.parse(book.fileUri),
                    format = book.format,
                    fallbackTitle = book.title
                )
                if (parsed.chapters.isNotEmpty()) {
                    putParsedContent(appContext, book.fileHash, parsed, persistAsMostRecent = true)
                }
            } finally {
                preloadingHashes.remove(book.fileHash)
            }
        }
    }

    private const val PREFS_RECENT_BOOK = "librilux_recent_book_cache"
    private const val KEY_RECENT_HASH = "recent_book_hash"
    private const val KEY_RECENT_CHAPTERS_JSON = "recent_book_chapters_json"
}


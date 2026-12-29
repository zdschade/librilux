package com.librilux.app.data.backup

import com.librilux.app.data.integrations.ShelfMarkRequestItem
import com.librilux.app.data.local.entity.ReadingStatsBucketEntity
import com.librilux.app.domain.model.ReaderSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupStatsMergeTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `v3 payload round trips all sections and v1 payload remains backwards compatible without wiping stats`() {
        val v1Json = """
            {
              "schemaVersion": 1,
              "appVersion": "0.3.0",
              "exportedAt": 1700000000000,
              "shelves": [],
              "books": []
            }
        """.trimIndent()

        val validatedV1 = BackupManager.parseAndValidateBackupJson(v1Json)
        assertFalse("v1 backup must not claim to have a stats section", validatedV1.hasStatsSection)
        assertTrue(validatedV1.payload.readingStatsBuckets.isEmpty())
        assertTrue(validatedV1.payload.bookCompletions.isEmpty())
        assertTrue(validatedV1.payload.shelfMarkHistory.isEmpty())

        val v3 = LibriluxBackupPayload(
            schemaVersion = CURRENT_BACKUP_SCHEMA_VERSION,
            exportedAt = 1795615200000L,
            preferences = BackupPreferencesRecord(
                statsChartTypeName = "BAR",
                storyGraphEnabled = false,
                goodreadsEnabled = true,
                autoPromptTrackerSyncOnFinish = false
            ),
            books = listOf(
                BackupBookRecord(
                    fileHash = "hash1",
                    title = "Dune",
                    author = "Frank Herbert",
                    externalIdsJson = """{"starRating":5.0,"readingStatus":"READ"}"""
                )
            ),
            archivedProgress = listOf(
                BackupArchivedProgressRecord(
                    fileHash = "hash_arch",
                    normalizedTitleAuthor = "hyperion|dan simmons",
                    title = "Hyperion",
                    author = "Dan Simmons",
                    releaseDate = "1989",
                    externalIdsJson = """{"starRating":4.5}""",
                    shelfNames = listOf("Sci-Fi", "Favorites")
                )
            ),
            readingStatsBuckets = listOf(
                BackupReadingStatsBucket(
                    dateIso = "2026-11-26",
                    dateEpochDay = 20783L,
                    hourOfDay = 14,
                    bookHash = "hash1",
                    bookTitle = "Dune",
                    bookAuthor = "Frank Herbert",
                    readingTimeMs = 1_800_000L,
                    pagesRead = 22,
                    wordsRead = 6_400,
                    wordsHighlighted = 35,
                    updatedAt = 1795615200000L
                )
            ),
            bookCompletions = listOf(
                BackupBookCompletionRecord(
                    bookHash = "hash1",
                    bookTitle = "Dune",
                    bookAuthor = "Frank Herbert",
                    completedAt = 1795615200000L,
                    completedDateIso = "2026-11-26",
                    completedEpochDay = 20783L,
                    completedHour = 14,
                    totalReadingTimeMs = 36_000_000L
                )
            ),
            shelfMarkHistory = listOf(
                ShelfMarkRequestItem(
                    id = "req-1",
                    title = "Dune Messiah",
                    author = "Frank Herbert",
                    requestedAt = 1795615000000L
                )
            )
        )
        val encoded = json.encodeToString(v3)
        val validatedV3 = BackupManager.parseAndValidateBackupJson(encoded)
        assertTrue(validatedV3.hasStatsSection)
        assertEquals(1, validatedV3.payload.readingStatsBuckets.size)
        assertEquals(6_400, validatedV3.payload.readingStatsBuckets[0].wordsRead)
        assertEquals(1, validatedV3.payload.bookCompletions.size)
        assertEquals(1, validatedV3.payload.shelfMarkHistory.size)
        assertEquals(listOf("Sci-Fi", "Favorites"), validatedV3.payload.archivedProgress[0].shelfNames)
        assertEquals("BAR", validatedV3.payload.preferences?.statsChartTypeName)
        assertEquals("""{"starRating":5.0,"readingStatus":"READ"}""", validatedV3.payload.books[0].externalIdsJson)
    }

    @Test
    fun `parseAndValidateBackupJson rejects unrelated JSON objects, empty input, and future schemas`() {
        val invalidInputs = listOf(
            "",
            "   ",
            "not json",
            "[]",
            "{}",
            """{"name": "my-app", "version": "1.0.0"}""",
            """{"schemaVersion": 2}""",
            """{"schemaVersion": 2, "exportedAt": 0, "books": []}""",
            """{"schemaVersion": 2, "exportedAt": 1700000000000}""",
            """{"schemaVersion": 0, "exportedAt": 1700000000000, "books": []}""",
            """{"schemaVersion": 99, "exportedAt": 1700000000000, "books": []}"""
        )

        for (bad in invalidInputs) {
            try {
                BackupManager.parseAndValidateBackupJson(bad)
                fail("Expected parseAndValidateBackupJson to reject: $bad")
            } catch (_: IllegalStateException) {
                // Expected
            }
        }
    }

    @Test
    fun `shouldApplyBackupProgress respects newer re-read timestamps in Smart Merge`() {
        // User finished book on Jan 1 (100%) and started re-reading on Feb 1 (15%).
        // Importing older Jan 1 backup must NOT clobber the active Feb 1 re-read.
        assertFalse(
            BackupManager.shouldApplyBackupProgress(
                mode = BackupImportMode.SMART_MERGE,
                backupProgressPercent = 100f,
                backupLastReadAt = 1_000L,
                localProgressPercent = 15f,
                localLastReadAt = 2_000L
            )
        )

        // Newer backup position at 15% DOES apply over older local 100% (re-read synced from other device)
        assertTrue(
            BackupManager.shouldApplyBackupProgress(
                mode = BackupImportMode.SMART_MERGE,
                backupProgressPercent = 15f,
                backupLastReadAt = 3_000L,
                localProgressPercent = 100f,
                localLastReadAt = 1_000L
            )
        )

        // When timestamps are missing, higher progress wins
        assertTrue(
            BackupManager.shouldApplyBackupProgress(
                mode = BackupImportMode.SMART_MERGE,
                backupProgressPercent = 45f,
                backupLastReadAt = null,
                localProgressPercent = 20f,
                localLastReadAt = null
            )
        )

        // Overwrite always applies backup progress
        assertTrue(
            BackupManager.shouldApplyBackupProgress(
                mode = BackupImportMode.OVERWRITE,
                backupProgressPercent = 5f,
                backupLastReadAt = 100L,
                localProgressPercent = 90f,
                localLastReadAt = 9_999L
            )
        )
    }

    @Test
    fun `smart merge takes max per bucket and coalesces duplicate incoming buckets without double counting`() {
        val existing = ReadingStatsBucketEntity(
            dateIso = "2026-11-26",
            dateEpochDay = 20783L,
            hourOfDay = 14,
            bookHash = "hash1",
            bookTitle = "Dune",
            bookAuthor = "Frank Herbert",
            readingTimeMs = 1_200_000L,
            pagesRead = 15,
            wordsRead = 4_200,
            wordsHighlighted = 10,
            updatedAt = 100L
        )
        val incoming = listOf(
            BackupReadingStatsBucket(
                dateIso = "2026-11-26",
                dateEpochDay = 20783L,
                hourOfDay = 14,
                bookHash = "hash1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                readingTimeMs = 1_800_000L, // higher in backup
                pagesRead = 12,             // lower in backup -> keep local 15
                wordsRead = 5_000,          // higher in backup
                wordsHighlighted = 10,
                updatedAt = 200L
            ),
            // Second incoming bucket mapped onto the same key (e.g. after hash remapping)
            BackupReadingStatsBucket(
                dateIso = "2026-11-26",
                dateEpochDay = 20783L,
                hourOfDay = 14,
                bookHash = "hash1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                readingTimeMs = 1_500_000L,
                pagesRead = 18,             // highest -> becomes 18
                wordsRead = 4_800,
                wordsHighlighted = 12,      // highest -> becomes 12
                updatedAt = 250L
            ),
            BackupReadingStatsBucket(
                dateIso = "2026-11-25",
                dateEpochDay = 20782L,
                hourOfDay = 21,
                bookHash = "hash2",
                bookTitle = "Foundation",
                bookAuthor = "Isaac Asimov",
                readingTimeMs = 900_000L,
                pagesRead = 10,
                wordsRead = 3_000,
                wordsHighlighted = 0,
                updatedAt = 150L
            )
        )

        val merged = BackupManager.mergeStatsBucketsSmart(
            existingByKey = mapOf(Triple("2026-11-26", 14, "hash1") to existing),
            incoming = incoming
        )

        assertEquals(2, merged.size)
        val mergedDune = merged.first { it.bookHash == "hash1" }
        assertEquals(1_800_000L, mergedDune.readingTimeMs)
        assertEquals(18, mergedDune.pagesRead)
        assertEquals(5_000, mergedDune.wordsRead)
        assertEquals(12, mergedDune.wordsHighlighted)
    }

    @Test
    fun `auto backup pruning matcher excludes manual backups and handles SAF suffixes and filename timestamps`() {
        assertTrue(BackupManager.isAutoBackupFileName("librilux_auto_backup_20261228_120000.librilux.json"))
        assertTrue(BackupManager.isAutoBackupFileName("librilux_auto_backup_20261228_120000.librilux.json (1)"))
        assertFalse("Manual backups must never be pruned by auto-backup retention", BackupManager.isAutoBackupFileName("librilux_backup_20261228_120000.librilux.json"))
        assertFalse(BackupManager.isAutoBackupFileName("notes.json"))

        assertTrue(BackupManager.isLibriluxBackupFileName("librilux_backup_20261228_120000.librilux.json"))
        assertTrue(BackupManager.isLibriluxBackupFileName("librilux_auto_backup_20261228_120000.librilux.json (1)"))
        assertFalse(BackupManager.isLibriluxBackupFileName("random_export.txt"))

        val ts1 = BackupManager.extractBackupTimestampFromFileName("librilux_auto_backup_20261227_080000.librilux.json")
        val ts2 = BackupManager.extractBackupTimestampFromFileName("librilux_backup_20261228_093000.librilux.json")
        assertNotNull(ts1)
        assertNotNull(ts2)
        assertTrue(ts2!! > ts1!!)
        assertNull(BackupManager.extractBackupTimestampFromFileName("librilux_manual.json"))
    }

    @Test
    fun `ReaderSettings sanitized clamps extreme or non-finite values safely`() {
        val corrupted = ReaderSettings(
            fontSizeSp = -10f,
            lineHeightMultiplier = Float.NaN,
            paragraphSpacingDp = 500,
            horizontalMarginDp = -20,
            topMarginDp = 999,
            bottomMarginDp = -5,
            textBrightnessPercent = 300
        )
        val safe = corrupted.sanitized()
        assertEquals(12f, safe.fontSizeSp, 0.001f)
        assertEquals(1.55f, safe.lineHeightMultiplier, 0.001f)
        assertEquals(28, safe.paragraphSpacingDp)
        assertEquals(8, safe.horizontalMarginDp)
        assertEquals(64, safe.topMarginDp)
        assertEquals(0, safe.bottomMarginDp)
        assertEquals(100, safe.textBrightnessPercent)
    }
}

package com.librilux.app.data.backup

import com.librilux.app.data.local.entity.ReadingStatsBucketEntity
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupStatsMergeTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `v2 payload round trips reading stats and v1 payload remains backwards compatible`() {
        val v1Json = """
            {
              "schemaVersion": 1,
              "appVersion": "0.3.0",
              "exportedAt": 1700000000000,
              "shelves": [],
              "books": []
            }
        """.trimIndent()

        val decodedV1 = json.decodeFromString<LibriluxBackupPayload>(v1Json)
        assertTrue(decodedV1.readingStatsBuckets.isEmpty())
        assertTrue(decodedV1.bookCompletions.isEmpty())

        val v2 = LibriluxBackupPayload(
            schemaVersion = 2,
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
            )
        )
        val encoded = json.encodeToString(v2)
        val roundTripped = json.decodeFromString<LibriluxBackupPayload>(encoded)
        assertEquals(1, roundTripped.readingStatsBuckets.size)
        assertEquals(6_400, roundTripped.readingStatsBuckets[0].wordsRead)
        assertEquals(1, roundTripped.bookCompletions.size)
    }

    @Test
    fun `smart merge takes max per bucket without double counting`() {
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
        assertEquals(15, mergedDune.pagesRead)
        assertEquals(5_000, mergedDune.wordsRead)
        assertEquals(10, mergedDune.wordsHighlighted)
    }
}

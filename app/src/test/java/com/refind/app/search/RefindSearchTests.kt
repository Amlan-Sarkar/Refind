package com.refind.app.search

import com.refind.app.data.VaultBackupEntry
import com.refind.app.data.VaultBackupManager
import com.refind.app.model.FileKind
import com.refind.app.model.IndexedDocument
import com.refind.app.model.SortMode
import com.refind.app.ui.RefindViewModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RefindSearchTests {

    @Test
    fun entityExtractorDetectsReceiptCuesAndGroupKey() {
        val text = "BESCOM Electricity Bill Invoice Total: ₹1,420.50 Due 15/08/2026 Consumer ID 482910 kWh"
        val meta = EntityExtractor.extract(
            fileName = "Screenshot_20260815_bill.png",
            extractedText = text,
            fileKind = FileKind.SCREENSHOT,
            modifiedAtMillis = 1_755_216_000_000L
        )

        assertEquals("Receipts & Bills", meta.categoryHint)
        assertTrue(meta.entities.any { it.contains("1,420.50") })
        assertTrue(meta.groupKey.contains("electricity"))
    }

    @Test
    fun entityExtractorDetectsRegistrationFormIds() {
        val text = "University Examination Registration Form Registration No: REG-2026-88412 Candidate Amlan"
        val meta = EntityExtractor.extract(
            fileName = "exam_slip.pdf",
            extractedText = text,
            fileKind = FileKind.PDF,
            modifiedAtMillis = 1_755_216_000_000L
        )

        assertEquals("IDs & Forms", meta.categoryHint)
        assertTrue(meta.entities.any { it.contains("REG-2026-88412") })
    }

    @Test
    fun queryProcessorExtractsFormatHintAndCoreTokens() {
        val parsed = QueryProcessor.parse("Find that electricity bill screenshot")
        assertEquals(FileKind.SCREENSHOT, parsed.formatHint)
        assertEquals(listOf("electricity", "bill"), parsed.coreTokens)
        assertTrue(parsed.expandedTerms.contains("kwh"))
        val fts = QueryProcessor.toFtsQuery(parsed)
        assertTrue(fts.contains("electricity*"))
    }

    @Test
    fun hybridRankerPrioritizesRelevantDocumentOverDistractors() {
        val docs = listOf(
            IndexedDocument(
                id = 1L,
                docUri = "content://doc/1",
                treeUri = "content://tree/1",
                fileName = "IMG_8812.png",
                mimeType = "image/png",
                fileKind = FileKind.SCREENSHOT,
                sizeBytes = 120_000L,
                modifiedAt = 1_755_200_000_000L,
                indexedAt = 1_755_200_100_000L,
                extractedText = "Monthly Electricity Bill Consumer No 99421 Total Rs 1420 paid via UPI",
                entities = listOf("Rs 1420"),
                categoryHint = "Receipts & Bills",
                groupKey = "receipts & bills:electricity"
            ),
            IndexedDocument(
                id = 2L,
                docUri = "content://doc/2",
                treeUri = "content://tree/1",
                fileName = "warranty_laptop.pdf",
                mimeType = "application/pdf",
                fileKind = FileKind.PDF,
                sizeBytes = 420_000L,
                modifiedAt = 1_755_100_000_000L,
                indexedAt = 1_755_100_100_000L,
                extractedText = "Hardware Warranty Certificate Serial SN99812 valid for 24 months",
                entities = listOf("SN99812"),
                categoryHint = "Receipts & Bills",
                groupKey = "receipts & bills:warranty"
            )
        )

        val parsed = QueryProcessor.parse("eletricity bill screenshot")
        val ranked = HybridRanker.rank(parsed, docs, nowMillis = 1_755_300_000_000L)

        assertTrue(ranked.isNotEmpty())
        assertEquals(1L, ranked.first().document.id)
        assertTrue(ranked.first().snippet.contains("Electricity", ignoreCase = true))
        assertTrue(ranked.first().matchReason.isNotBlank())
    }

    @Test
    fun conceptSemanticEngineMatchesRelatedUtilityConcepts() {
        val parsed = QueryProcessor.parse("internet bill")
        val result = ConceptSemanticEngine.score(
            query = parsed,
            documentText = "Fiber Broadband Monthly Plan Invoice Paid Rs 999 due 01/09/2026 kWh meter none",
            fileName = "fiber_receipt.pdf",
            categoryHint = "Receipts & Bills"
        )

        assertTrue(result.matchedConcepts.contains("Utility & Home Bills"))
        assertTrue(result.trigramCosine > 0.0)
    }

    @Test
    fun hybridRankerProducesConceptualMatchAndReasonWithoutExactPhrase() {
        val docs = listOf(
            IndexedDocument(
                id = 10L,
                docUri = "content://doc/10",
                treeUri = "refind://shared-vault",
                fileName = "broadband_statement.pdf",
                mimeType = "application/pdf",
                fileKind = FileKind.PDF,
                sizeBytes = 95_000L,
                modifiedAt = 1_755_250_000_000L,
                indexedAt = 1_755_250_100_000L,
                extractedText = "Airtel Fiber Broadband Wifi Recharge Invoice Paid Rs 799 due date 12/09/2026",
                entities = listOf("Rs 799"),
                categoryHint = "Receipts & Bills",
                groupKey = "receipts & bills:broadband"
            )
        )

        val parsed = QueryProcessor.parse("wifi recharge")
        val ranked = HybridRanker.rank(parsed, docs, nowMillis = 1_755_300_000_000L)

        assertEquals(1, ranked.size)
        assertTrue(ranked.first().matchReason.isNotBlank())
    }

    @Test
    fun hybridRankerMatchesPersonalNoteAndOrdersPinnedAndNewest() {
        val olderPinned = IndexedDocument(
            id = 20L,
            docUri = "content://doc/20",
            treeUri = "content://tree/1",
            fileName = "IMG_0012.png",
            mimeType = "image/png",
            fileKind = FileKind.SCREENSHOT,
            sizeBytes = 64_000L,
            modifiedAt = 1_750_000_000_000L,
            indexedAt = 1_750_000_100_000L,
            extractedText = "SSID HOME_5G WPA2 Key 88192011",
            isPinned = true,
            userNote = "Mom router guest wifi"
        )
        val newerRegular = IndexedDocument(
            id = 21L,
            docUri = "content://doc/21",
            treeUri = "content://tree/1",
            fileName = "IMG_0099.png",
            mimeType = "image/png",
            fileKind = FileKind.SCREENSHOT,
            sizeBytes = 70_000L,
            modifiedAt = 1_755_000_000_000L,
            indexedAt = 1_755_000_100_000L,
            extractedText = "Office guest wifi login instructions",
            isPinned = false,
            userNote = ""
        )

        val parsed = QueryProcessor.parse("mom router")
        val byNote = HybridRanker.rank(parsed, listOf(olderPinned, newerRegular), nowMillis = 1_755_300_000_000L)
        assertEquals(1, byNote.size)
        assertEquals(20L, byNote.first().document.id)
        assertTrue(byNote.first().matchReason.contains("Pinned"))

        val newestFirst = HybridRanker.rank(
            QueryProcessor.parse(""),
            listOf(olderPinned, newerRegular),
            sortMode = SortMode.NEWEST
        )
        assertEquals(21L, newestFirst.first().document.id)
    }

    @Test
    fun mergeRecentQueriesDeduplicatesAndCapsAtFive() {
        val updated = RefindViewModel.mergeRecentQueries(
            existing = listOf("electricity bill", "warranty", "pan card", "flight pnr", "rent receipt"),
            candidate = "Warranty"
        )
        assertEquals(5, updated.size)
        assertEquals("Warranty", updated.first())
        assertEquals(1, updated.count { it.equals("warranty", ignoreCase = true) })
    }

    @Test
    fun hybridRankerFindsPhotosViaVisualTagsAndHumanSynonyms() {
        val portraitDoc = IndexedDocument(
            id = 30L,
            docUri = "content://doc/30",
            treeUri = "content://tree/1",
            fileName = "1776789865232.jpg",
            mimeType = "image/jpeg",
            fileKind = FileKind.IMAGE,
            sizeBytes = 2_500_000L,
            modifiedAt = 1_755_200_000_000L,
            indexedAt = 1_755_200_100_000L,
            extractedText = "Grok",
            visualTags = listOf("Face", "Person", "Human", "Portrait", "Selfie", "Smiling"),
            categoryHint = "Documents",
            groupKey = "images:2026-04"
        )
        val billDoc = IndexedDocument(
            id = 31L,
            docUri = "content://doc/31",
            treeUri = "content://tree/1",
            fileName = "receipt.png",
            mimeType = "image/png",
            fileKind = FileKind.SCREENSHOT,
            sizeBytes = 140_000L,
            modifiedAt = 1_755_210_000_000L,
            indexedAt = 1_755_210_100_000L,
            extractedText = "Electricity bill payment Rs 950",
            visualTags = listOf("Screenshot", "Document"),
            categoryHint = "Receipts & Bills",
            groupKey = "receipts & bills:electricity"
        )

        for (queryWord in listOf("portrait", "human", "guy", "face")) {
            val ranked = HybridRanker.rank(
                QueryProcessor.parse(queryWord),
                listOf(portraitDoc, billDoc),
                nowMillis = 1_755_300_000_000L
            )
            assertTrue("Expected portrait match for '$queryWord'", ranked.isNotEmpty())
            assertEquals("Expected portraitDoc first for '$queryWord'", 30L, ranked.first().document.id)
            assertTrue(ranked.first().matchReason.contains("Visual"))
        }
    }

    @Test
    fun vaultBackupManagerEncryptsAndRestoresEntriesSafely() {
        val sampleBytes = byteArrayOf(1, 2, 3, 4, 42, -5)
        val entry = VaultBackupEntry(
            document = IndexedDocument(
                id = 55L,
                docUri = "file:///shared_vault/123_bill.png",
                treeUri = "refind://shared-vault",
                fileName = "123_bill.png",
                mimeType = "image/png",
                fileKind = FileKind.SCREENSHOT,
                sizeBytes = sampleBytes.size.toLong(),
                modifiedAt = 1_755_200_000_000L,
                indexedAt = 1_755_200_100_000L,
                extractedText = "BESCOM Bill Rs 1420",
                entities = listOf("Rs 1420"),
                visualTags = listOf("Screenshot", "Document"),
                categoryHint = "Receipts & Bills",
                groupKey = "receipts & bills:electricity",
                isPinned = true,
                userNote = "Home electricity account",
                locationSpot = "Study Desk Drawer"
            ),
            vaultFileBytes = sampleBytes
        )

        val out = ByteArrayOutputStream()
        VaultBackupManager.exportEncrypted(listOf(entry), "super-secret-pass", out)
        val encrypted = out.toByteArray()

        val restored = VaultBackupManager.importEncrypted(ByteArrayInputStream(encrypted), "super-secret-pass")
        assertEquals(1, restored.size)
        assertEquals("Home electricity account", restored.first().document.userNote)
        assertEquals("Study Desk Drawer", restored.first().document.locationSpot)
        assertTrue(restored.first().document.isPinned)
        assertEquals(listOf("Screenshot", "Document"), restored.first().document.visualTags)
        assertArrayEquals(sampleBytes, restored.first().vaultFileBytes)

        try {
            VaultBackupManager.importEncrypted(ByteArrayInputStream(encrypted), "wrong-pass")
            fail("Expected AEAD decryption failure on wrong passphrase")
        } catch (_: Exception) {
            // Expected tampered / wrong-key rejection
        }
    }

    @Test
    fun hybridRankerFindsPhysicalSpotsByThingAndLocationSynonym() {
        val passportSpot = IndexedDocument(
            id = 70L,
            docUri = "file:///shared_vault/spot_1.jpg",
            treeUri = "refind://spots",
            fileName = "Passport & Locker Key",
            mimeType = "image/jpeg",
            fileKind = FileKind.SPOT,
            sizeBytes = 320_000L,
            modifiedAt = 1_755_220_000_000L,
            indexedAt = 1_755_220_100_000L,
            extractedText = "REPUBLIC OF INDIA PASSPORT",
            visualTags = listOf("Document", "Passport", "Book"),
            categoryHint = "Spots",
            groupKey = "spot:almirah top shelf",
            locationSpot = "Almirah Top Shelf",
            userNote = "Inside blue pouch"
        )
        val distractor = IndexedDocument(
            id = 71L,
            docUri = "content://doc/71",
            treeUri = "content://tree/1",
            fileName = "grocery_bill.png",
            mimeType = "image/png",
            fileKind = FileKind.SCREENSHOT,
            sizeBytes = 90_000L,
            modifiedAt = 1_755_210_000_000L,
            indexedAt = 1_755_210_100_000L,
            extractedText = "Supermarket milk bread Rs 210",
            categoryHint = "Receipts & Bills"
        )

        val naturalItemQuery = QueryProcessor.parse("where did i keep my passport")
        assertEquals(listOf("passport"), naturalItemQuery.coreTokens)
        val itemMatches = HybridRanker.rank(naturalItemQuery, listOf(passportSpot, distractor))
        assertEquals(70L, itemMatches.first().document.id)

        val roomSynonymQuery = QueryProcessor.parse("wardrobe")
        val roomMatches = HybridRanker.rank(roomSynonymQuery, listOf(passportSpot, distractor))
        assertEquals(1, roomMatches.size)
        assertEquals(70L, roomMatches.first().document.id)
        assertTrue(roomMatches.first().matchReason.contains("Spot"))
    }
}

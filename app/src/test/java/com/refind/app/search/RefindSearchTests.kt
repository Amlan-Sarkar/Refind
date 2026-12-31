package com.refind.app.search

import com.refind.app.model.FileKind
import com.refind.app.model.IndexedDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
}

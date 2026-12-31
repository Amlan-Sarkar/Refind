package com.refind.app.search

import com.refind.app.model.FileKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExtractedMetadata(
    val entities: List<String>,
    val categoryHint: String,
    val groupKey: String
)

/**
 * Extracts structured offline memory cues (currency totals, reference/registration IDs,
 * dates, and category/group hints) directly from OCR/PDF text without network calls.
 */
object EntityExtractor {

    private val CURRENCY_REGEX = Regex(
        """(?i)(?:₹|rs\.?|inr|\$|usd|eur|€)\s?[0-9][0-9,]*(?:\.[0-9]{1,2})?"""
    )

    private val ID_REGEX = Regex(
        """(?i)\b(?:reg(?:istration)?|inv(?:oice)?|order|policy|ref(?:erence)?|roll|pnr|ticket|app(?:lication)?|serial|imei)(?:\s+(?:no\.?|number|id))?[\s#:.-]{1,5}([A-Z0-9][A-Z0-9/-]{3,24})"""
    )

    private val STANDALONE_CODE_REGEX = Regex(
        """\b[A-Z]{2,5}[-/][A-Z0-9-]{4,20}\b"""
    )

    private val DATE_REGEX = Regex(
        """(?i)\b(?:\d{1,2}[/-]\d{1,2}[/-]\d{2,4}|\d{4}-\d{2}-\d{2}|\d{1,2}\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\s+\d{2,4})\b"""
    )

    private val RECEIPT_KEYWORDS = setOf(
        "invoice", "receipt", "bill", "total", "subtotal", "gst", "cgst", "sgst",
        "paid", "payment", "electricity", "kwh", "tariff", "meter", "consumer",
        "warranty", "guarantee", "order", "upi", "transaction", "rs", "inr"
    )

    private val FORM_ID_KEYWORDS = setOf(
        "registration", "enrollment", "enrolment", "application", "certificate",
        "admit card", "roll no", "passport", "license", "licence", "pan",
        "aadhaar", "aadhar", "form", "candidate", "semester", "marksheet"
    )

    private val TICKET_KEYWORDS = setOf(
        "pnr", "boarding", "flight", "train", "irctc", "ticket", "seat",
        "gate", "departure", "arrival", "check-in", "hotel", "booking", "itinerary"
    )

    private val ADDRESS_NOTE_KEYWORDS = setOf(
        "address", "pincode", "pin code", "postal", "street", "road", "apartment",
        "flat", "sector", "floor", "near", "landmark", "wifi", "note"
    )

    fun extract(
        fileName: String,
        extractedText: String,
        fileKind: FileKind,
        modifiedAtMillis: Long
    ): ExtractedMetadata {
        val combined = "$fileName\n$extractedText"
        val lower = combined.lowercase(Locale.ROOT)
        val found = LinkedHashSet<String>()

        CURRENCY_REGEX.findAll(combined).take(4).forEach { match ->
            found += match.value.trim().replace(Regex("""\s+"""), " ")
        }

        ID_REGEX.findAll(combined).take(4).forEach { match ->
            val code = match.groupValues.getOrNull(1)?.trim()
            if (!code.isNullOrBlank() && code.any { it.isDigit() }) {
                found += code.uppercase(Locale.ROOT)
            }
        }

        STANDALONE_CODE_REGEX.findAll(combined).take(3).forEach { match ->
            val code = match.value.uppercase(Locale.ROOT)
            if (code.any { it.isDigit() }) {
                found += code
            }
        }

        DATE_REGEX.findAll(combined).take(2).forEach { match ->
            found += match.value.trim()
        }

        val categoryHint = classifyCategory(lower, fileKind)
        val groupKey = buildGroupKey(categoryHint, lower, found, modifiedAtMillis)

        return ExtractedMetadata(
            entities = found.take(6).toList(),
            categoryHint = categoryHint,
            groupKey = groupKey
        )
    }

    private fun classifyCategory(lower: String, fileKind: FileKind): String {
        val ticketHits = TICKET_KEYWORDS.count { it in lower }
        val formHits = FORM_ID_KEYWORDS.count { it in lower }
        val receiptHits = RECEIPT_KEYWORDS.count { it in lower }
        val addressHits = ADDRESS_NOTE_KEYWORDS.count { it in lower }

        return when {
            ticketHits >= 2 -> "Tickets & Passes"
            formHits >= 2 || ("registration" in lower && ("number" in lower || "no" in lower || "id" in lower)) -> "IDs & Forms"
            receiptHits >= 2 || (receiptHits >= 1 && CURRENCY_REGEX.containsMatchIn(lower)) -> "Receipts & Bills"
            addressHits >= 2 -> "Notes & Addresses"
            fileKind == FileKind.SCREENSHOT -> "Screenshots"
            fileKind == FileKind.PDF -> "PDFs"
            else -> "Images"
        }
    }

    private fun buildGroupKey(
        categoryHint: String,
        lower: String,
        entities: Collection<String>,
        modifiedAtMillis: Long
    ): String {
        val sharedId = entities.firstOrNull { token ->
            token.any { it.isLetter() } && token.any { it.isDigit() }
        }
        if (sharedId != null) {
            return "${categoryHint.lowercase(Locale.ROOT)}:${sharedId.lowercase(Locale.ROOT)}"
        }

        val topicHint = when {
            "electricity" in lower || "kwh" in lower || "meter" in lower -> "electricity"
            "warranty" in lower || "serial" in lower || "imei" in lower -> "warranty"
            "amazon" in lower -> "amazon"
            "flipkart" in lower -> "flipkart"
            "swiggy" in lower || "zomato" in lower -> "food-orders"
            "flight" in lower || "irctc" in lower || "boarding" in lower -> "travel"
            else -> {
                val month = SimpleDateFormat("yyyy-MM", Locale.US).format(Date(modifiedAtMillis))
                month
            }
        }
        return "${categoryHint.lowercase(Locale.ROOT)}:$topicHint"
    }
}

package com.refind.app.search

import com.refind.app.model.FileKind
import java.util.Locale

data class ParsedQuery(
    val rawQuery: String,
    val coreTokens: List<String>,
    val expandedTerms: Set<String>,
    val formatHint: FileKind?,
    val exactPhrase: String
)

/**
 * Parses natural-language human memory queries ("that electricity bill screenshot",
 * "form with my registration number") into weighted keywords, format hints, and synonyms.
 */
object QueryProcessor {

    private val FILLER_WORDS = setOf(
        "a", "an", "the", "that", "this", "those", "these", "my", "our", "your",
        "with", "for", "from", "of", "in", "on", "at", "to", "and", "or",
        "find", "search", "look", "show", "get", "give", "where", "is", "was",
        "did", "do", "have", "i", "put", "keep", "kept", "stored", "placed", "left",
        "me", "file", "files", "document", "docs", "doc", "photo", "image", "pic",
        "picture", "saved", "remember", "about"
    )

    private val SYNONYM_MAP: Map<String, List<String>> = mapOf(
        "electricity" to listOf("power", "electric", "kwh", "meter", "tariff", "bescom", "discom", "unit", "bill"),
        "bill" to listOf("invoice", "receipt", "statement", "due", "payable", "amount", "total"),
        "receipt" to listOf("invoice", "bill", "paid", "order", "payment", "subtotal", "gst"),
        "warranty" to listOf("guarantee", "serial", "imei", "service", "purchase", "invoice", "coverage"),
        "registration" to listOf("reg", "enrollment", "enrolment", "application", "roll", "candidate", "id"),
        "form" to listOf("application", "registration", "enrollment", "declaration", "receipt"),
        "number" to listOf("no", "id", "code", "ref", "reference"),
        "address" to listOf("pincode", "pin", "street", "road", "apartment", "flat", "sector", "landmark"),
        "ticket" to listOf("pnr", "boarding", "flight", "train", "irctc", "seat", "booking"),
        "flight" to listOf("boarding", "pnr", "airline", "terminal", "gate", "ticket"),
        "train" to listOf("irctc", "pnr", "coach", "berth", "ticket"),
        "bank" to listOf("account", "ifsc", "statement", "upi", "neft", "transaction"),
        "tax" to listOf("gst", "tds", "pan", "itr", "challan"),
        "salary" to listOf("payslip", "pay", "ctc", "earnings", "deduction"),
        "id" to listOf("card", "passport", "license", "pan", "aadhaar", "voter", "roll"),
        "wifi" to listOf("ssid", "password", "router", "network"),
        // Visual & portrait memory cues
        "portrait" to listOf("face", "person", "human", "selfie", "smiling", "headshot"),
        "human" to listOf("face", "person", "portrait", "selfie", "people"),
        "person" to listOf("face", "human", "portrait", "selfie", "people"),
        "people" to listOf("face", "person", "human", "group", "portrait"),
        "guy" to listOf("face", "person", "human", "portrait", "selfie", "man"),
        "man" to listOf("face", "person", "human", "portrait", "selfie", "beard"),
        "boy" to listOf("face", "person", "human", "portrait", "selfie"),
        "woman" to listOf("face", "person", "human", "portrait", "selfie"),
        "girl" to listOf("face", "person", "human", "portrait", "selfie"),
        "face" to listOf("portrait", "person", "human", "selfie", "smiling"),
        "selfie" to listOf("face", "portrait", "person", "human", "smiling"),
        "dog" to listOf("pet", "animal", "puppy", "mammal"),
        "cat" to listOf("pet", "animal", "kitten", "mammal"),
        "car" to listOf("vehicle", "automobile", "wheel", "road"),
        "bike" to listOf("bicycle", "motorcycle", "vehicle", "helmet"),
        "food" to listOf("meal", "dish", "cuisine", "plate", "tableware"),
        // Physical item & home storage synonyms
        "wardrobe" to listOf("almirah", "closet", "cupboard", "shelf", "cabinet"),
        "almirah" to listOf("wardrobe", "closet", "cupboard", "shelf", "cabinet"),
        "closet" to listOf("wardrobe", "almirah", "cupboard", "shelf"),
        "cupboard" to listOf("almirah", "wardrobe", "cabinet", "shelf", "drawer"),
        "drawer" to listOf("desk", "cabinet", "table", "bedside", "organizer"),
        "backpack" to listOf("bag", "pouch", "rucksack", "luggage", "suitcase"),
        "bag" to listOf("backpack", "pouch", "luggage", "handbag", "suitcase"),
        "charger" to listOf("adapter", "cable", "wire", "plug", "usb", "powerbank", "cord"),
        "cable" to listOf("charger", "wire", "cord", "usb", "adapter"),
        "keys" to listOf("key", "keychain", "locker", "padlock"),
        "earbuds" to listOf("headphones", "earphones", "airpods", "tws", "audio"),
        "headphones" to listOf("earbuds", "earphones", "headset", "audio"),
        "glasses" to listOf("spectacles", "sunglasses", "eyewear", "specs")
    )

    fun parse(rawInput: String): ParsedQuery {
        val cleaned = rawInput
            .lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}\s-]"""), " ")
            .trim()

        if (cleaned.isEmpty()) {
            return ParsedQuery(rawInput, emptyList(), emptySet(), null, "")
        }

        val allWords = cleaned.split(Regex("""\s+""")).filter { it.isNotBlank() }

        val formatHint = when {
            allWords.any { it == "screenshot" || it == "screenshots" } -> FileKind.SCREENSHOT
            allWords.any { it == "pdf" || it == "pdfs" } -> FileKind.PDF
            else -> null
        }

        val withoutFormatWords = allWords.filterNot {
            it in setOf("screenshot", "screenshots", "pdf", "pdfs")
        }

        val coreTokens = withoutFormatWords
            .filter { it !in FILLER_WORDS && it.length >= 2 }
            .ifEmpty { allWords.filter { it.length >= 2 } }
            .distinct()

        val expanded = LinkedHashSet<String>()
        coreTokens.forEach { token ->
            SYNONYM_MAP[token]?.let { expanded.addAll(it) }
        }
        expanded.removeAll(coreTokens.toSet())

        val phrase = coreTokens.takeIf { it.size >= 2 }?.joinToString(" ") ?: ""

        return ParsedQuery(
            rawQuery = rawInput.trim(),
            coreTokens = coreTokens,
            expandedTerms = expanded,
            formatHint = formatHint,
            exactPhrase = phrase
        )
    }

    /** Builds a safe SQLite FTS5/FTS4 MATCH expression using prefix matching. */
    fun toFtsQuery(parsed: ParsedQuery): String {
        val terms = (parsed.coreTokens + parsed.expandedTerms.take(10))
            .map { it.replace(Regex("""[^a-z0-9]"""), "") }
            .filter { it.length >= 2 }
            .distinct()

        if (terms.isEmpty()) return ""
        return terms.joinToString(" OR ") { "$it*" }
    }
}

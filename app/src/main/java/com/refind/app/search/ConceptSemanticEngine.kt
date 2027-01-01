package com.refind.app.search

import java.util.Locale
import kotlin.math.sqrt

data class ConceptMatchResult(
    val trigramCosine: Double,
    val matchedConcepts: List<String>
)

/**
 * Pure-Kotlin on-device conceptual similarity engine.
 * Combines character-trigram vector cosine similarity (for morphological/stem overlap
 * like "confirm/confirmation", "warranties/warranty") with curated life-admin concept
 * clusters so memory queries match related files even without identical words.
 */
object ConceptSemanticEngine {

    private val CONCEPT_CLUSTERS: Map<String, Set<String>> = mapOf(
        "Utility & Home Bills" to setOf(
            "electricity", "electric", "power", "water", "gas", "broadband", "wifi",
            "internet", "meter", "kwh", "tariff", "discom", "bescom", "bill", "due", "recharge"
        ),
        "Purchases & Warranty" to setOf(
            "warranty", "guarantee", "serial", "imei", "invoice", "receipt", "order",
            "amazon", "flipkart", "purchase", "gst", "refund", "replacement", "service"
        ),
        "Identity & Forms" to setOf(
            "registration", "enrollment", "application", "admit", "roll", "passport",
            "license", "licence", "pan", "aadhaar", "voter", "marksheet", "certificate", "candidate"
        ),
        "Travel & Stays" to setOf(
            "flight", "train", "irctc", "pnr", "boarding", "ticket", "seat", "gate",
            "terminal", "hotel", "booking", "itinerary", "departure", "arrival"
        ),
        "Banking & Payments" to setOf(
            "bank", "upi", "ifsc", "neft", "imps", "statement", "account", "salary",
            "payslip", "tax", "tds", "itr", "challan", "transaction", "paid"
        ),
        "Locations & Addresses" to setOf(
            "address", "pincode", "postal", "street", "road", "apartment", "flat",
            "sector", "landmark", "delivery", "shipping"
        ),
        "People & Portraits" to setOf(
            "face", "portrait", "selfie", "person", "human", "people", "guy", "man",
            "boy", "woman", "girl", "friend", "smiling", "smile", "beard", "headshot", "group"
        ),
        "Animals & Pets" to setOf(
            "dog", "cat", "pet", "puppy", "kitten", "animal", "bird", "mammal"
        ),
        "Vehicles & Rides" to setOf(
            "car", "bike", "motorcycle", "bicycle", "vehicle", "truck", "bus", "wheel"
        ),
        "Food & Dining" to setOf(
            "food", "meal", "dish", "snack", "cake", "coffee", "tea", "fruit", "restaurant"
        ),
        "Nature & Outdoors" to setOf(
            "plant", "flower", "tree", "sky", "mountain", "beach", "sunset", "garden"
        ),
        "Home & Storage Spots" to setOf(
            "drawer", "shelf", "wardrobe", "almirah", "closet", "cupboard", "cabinet",
            "desk", "table", "bedside", "backpack", "bag", "box", "kitchen", "bedroom",
            "living", "garage", "car", "glovebox", "locker", "pouch"
        ),
        "Everyday Carry & Gear" to setOf(
            "keys", "key", "charger", "adapter", "cable", "wallet", "passport", "glasses",
            "spectacles", "watch", "earbuds", "headphones", "remote", "laptop", "umbrella"
        )
    )

    fun score(
        query: ParsedQuery,
        documentText: String,
        fileName: String,
        categoryHint: String,
        visualTags: List<String> = emptyList(),
        locationSpot: String = ""
    ): ConceptMatchResult {
        val queryTokens = (query.coreTokens + query.expandedTerms).distinct()
        if (queryTokens.isEmpty()) return ConceptMatchResult(0.0, emptyList())

        val docSource = "$fileName $categoryHint $locationSpot ${visualTags.joinToString(" ")} $documentText"
            .lowercase(Locale.ROOT)
        val docWords = docSource
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 2 }
            .toSet()

        val qVec = buildTrigramVector(queryTokens.joinToString(" "))
        val dVec = buildTrigramVector(docWords.take(240).joinToString(" "))
        val cosine = cosineSimilarity(qVec, dVec)

        val matchedConcepts = ArrayList<String>()
        for ((conceptName, vocab) in CONCEPT_CLUSTERS) {
            val qHits = queryTokens.count { it in vocab }
            if (qHits == 0) continue
            val dHits = docWords.count { it in vocab }
            if (dHits >= 2 || (qHits >= 1 && dHits >= 1 && cosine >= 0.14)) {
                matchedConcepts += conceptName
            }
        }

        return ConceptMatchResult(
            trigramCosine = cosine,
            matchedConcepts = matchedConcepts
        )
    }

    internal fun buildTrigramVector(text: String): Map<String, Double> {
        val normalized = text.lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
        val counts = HashMap<String, Double>()
        for (word in normalized.split(Regex("""\s+"""))) {
            if (word.length < 3) continue
            val padded = "^$word$"
            for (i in 0..padded.length - 3) {
                val gram = padded.substring(i, i + 3)
                counts[gram] = (counts[gram] ?: 0.0) + 1.0
            }
        }
        return counts
    }

    private fun cosineSimilarity(a: Map<String, Double>, b: Map<String, Double>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for ((k, v) in a) {
            normA += v * v
            b[k]?.let { bv -> dot += v * bv }
        }
        for (v in b.values) {
            normB += v * v
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 0.0) dot / denom else 0.0
    }
}

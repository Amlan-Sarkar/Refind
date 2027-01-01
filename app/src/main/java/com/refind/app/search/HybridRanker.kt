package com.refind.app.search

import com.refind.app.model.IndexedDocument
import com.refind.app.model.SearchMatch
import com.refind.app.model.SortMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * Ranks local documents using hybrid signals:
 * exact phrase matches, multi-field token weights (filename/entities/body),
 * synonym expansion, bounded typo-fuzzy matching, format intent, and recency.
 */
object HybridRanker {

    fun rank(
        query: ParsedQuery,
        candidates: List<IndexedDocument>,
        sortMode: SortMode = SortMode.RELEVANCE,
        nowMillis: Long = System.currentTimeMillis()
    ): List<SearchMatch> {
        if (query.coreTokens.isEmpty() && query.formatHint == null) {
            val sorted = when (sortMode) {
                SortMode.RELEVANCE -> candidates.sortedWith(
                    compareByDescending<IndexedDocument> { it.isPinned }
                        .thenByDescending { it.modifiedAt }
                )
                SortMode.NEWEST -> candidates.sortedByDescending { it.modifiedAt }
            }
            return sorted.map { doc ->
                val defaultSnippet = doc.userNote.ifBlank {
                    when {
                        doc.extractedText.isNotBlank() -> buildFallbackSnippet(doc.extractedText)
                        doc.visualTags.isNotEmpty() -> "Visual: ${doc.visualTags.take(5).joinToString(", ")}"
                        doc.locationSpot.isNotBlank() -> "Saved at ${doc.locationSpot}"
                        else -> "Ready to preview"
                    }
                }
                SearchMatch(
                    document = doc,
                    score = if (doc.isPinned) 2.0 else 1.0,
                    snippet = defaultSnippet,
                    matchedTerms = emptyList(),
                    matchReason = when {
                        doc.isPinned && doc.locationSpot.isNotBlank() -> "Pinned · Spot"
                        doc.isPinned -> "Pinned"
                        doc.locationSpot.isNotBlank() -> "Spot"
                        else -> ""
                    }
                )
            }
        }

        val results = ArrayList<SearchMatch>(candidates.size)

        for (doc in candidates) {
            val fileLower = doc.fileName.lowercase(Locale.ROOT)
            val spotLower = doc.locationSpot.lowercase(Locale.ROOT)
            val spotWords = spotLower
                .split(Regex("""[^\p{L}\p{N}]+"""))
                .filter { it.length >= 2 }
                .toHashSet()
            val entityLower = doc.entities.joinToString(" ").lowercase(Locale.ROOT)
            val visualLower = doc.visualTags.joinToString(" ").lowercase(Locale.ROOT)
            val visualWords = visualLower
                .split(Regex("""[^\p{L}\p{N}]+"""))
                .filter { it.length >= 2 }
                .toHashSet()
            val noteLower = doc.userNote.lowercase(Locale.ROOT)
            val catLower = doc.categoryHint.lowercase(Locale.ROOT)
            val bodyLower = doc.extractedText.lowercase(Locale.ROOT)
            val bodyWords = bodyLower
                .split(Regex("""[^\p{L}\p{N}]+"""))
                .filter { it.length >= 2 }
                .toHashSet()

            var score = 0.0
            val matchedTerms = LinkedHashSet<String>()

            if (query.exactPhrase.isNotEmpty() &&
                (query.exactPhrase in bodyLower ||
                    query.exactPhrase in fileLower ||
                    query.exactPhrase in noteLower ||
                    query.exactPhrase in spotLower ||
                    query.exactPhrase in visualLower)
            ) {
                score += 12.0
            }

            if (query.formatHint != null && doc.fileKind == query.formatHint) {
                score += 4.5
            }

            var directTokenHits = 0
            var matchedFile = false
            var matchedCue = false
            var matchedNote = false
            var matchedVisual = false
            var matchedSpot = false
            for (token in query.coreTokens) {
                var hitThisToken = false
                if (token in spotWords || (spotLower.isNotEmpty() && token in spotLower)) {
                    score += 8.5
                    hitThisToken = true
                    matchedSpot = true
                }
                if (token in visualWords || token in visualLower) {
                    score += 7.5
                    hitThisToken = true
                    matchedVisual = true
                }
                if (token in fileLower) {
                    score += 7.0
                    hitThisToken = true
                    matchedFile = true
                }
                if (token in noteLower) {
                    score += 6.5
                    hitThisToken = true
                    matchedNote = true
                }
                if (token in entityLower) {
                    score += 6.0
                    hitThisToken = true
                    matchedCue = true
                }
                if (token in catLower) {
                    score += 4.0
                    hitThisToken = true
                }
                if (token in bodyWords || token in bodyLower) {
                    score += 4.5
                    hitThisToken = true
                }

                if (!hitThisToken && token.length >= 4) {
                    val maxDist = if (token.length >= 7) 2 else 1
                    val fuzzyHit = (bodyWords + visualWords + spotWords).any { word ->
                        abs(word.length - token.length) <= maxDist && editDistance(token, word, maxDist) <= maxDist
                    }
                    if (fuzzyHit) {
                        score += 2.2
                        hitThisToken = true
                    }
                }

                if (hitThisToken) {
                    directTokenHits += 1
                    matchedTerms += token
                }
            }

            if (query.coreTokens.isNotEmpty()) {
                val coverage = directTokenHits.toDouble() / query.coreTokens.size.toDouble()
                score += coverage * 6.0
            }

            var synonymHits = 0
            for (syn in query.expandedTerms) {
                if (syn in spotWords || (spotLower.isNotEmpty() && syn in spotLower)) {
                    score += 4.0
                    synonymHits += 1
                    matchedSpot = true
                    if (matchedTerms.size < 6) matchedTerms += syn
                } else if (syn in visualWords || syn in visualLower) {
                    score += 3.2
                    synonymHits += 1
                    matchedVisual = true
                    if (matchedTerms.size < 6) matchedTerms += syn
                } else if (syn in bodyWords || syn in fileLower || syn in catLower || syn in noteLower) {
                    score += 1.6
                    synonymHits += 1
                    if (matchedTerms.size < 6) matchedTerms += syn
                }
            }

            val conceptResult = ConceptSemanticEngine.score(
                query = query,
                documentText = "${doc.userNote} ${doc.extractedText}",
                fileName = doc.fileName,
                categoryHint = doc.categoryHint,
                visualTags = doc.visualTags,
                locationSpot = doc.locationSpot
            )
            score += conceptResult.trigramCosine * 5.0
            score += conceptResult.matchedConcepts.size * 2.4

            val hasMeaningfulMatch =
                directTokenHits > 0 ||
                    synonymHits >= 2 ||
                    matchedVisual ||
                    matchedSpot ||
                    conceptResult.matchedConcepts.isNotEmpty() ||
                    conceptResult.trigramCosine >= 0.28 ||
                    (query.coreTokens.isEmpty() && query.formatHint != null && doc.fileKind == query.formatHint)

            if (!hasMeaningfulMatch) continue

            if (doc.isPinned) {
                score += 1.5
            }

            // Gentle recency tie-breaker (up to +0.5 for very recent files)
            val ageDays = ((nowMillis - doc.modifiedAt).coerceAtLeast(0L) / 86_400_000.0)
            score += 0.5 / (1.0 + ageDays / 30.0)

            val visualSummary = if (doc.visualTags.isNotEmpty()) {
                "Visual: ${doc.visualTags.joinToString(", ")}"
            } else {
                ""
            }
            val snippetSource = when {
                matchedNote && doc.userNote.isNotBlank() -> "${doc.userNote} — ${doc.extractedText}"
                matchedSpot && doc.userNote.isNotBlank() -> "${doc.userNote} · Saved at ${doc.locationSpot}"
                matchedSpot -> "Saved at ${doc.locationSpot}" + if (visualSummary.isNotBlank()) " · $visualSummary" else ""
                matchedVisual && visualSummary.isNotBlank() -> {
                    if (doc.extractedText.isNotBlank()) "$visualSummary · ${doc.extractedText}" else visualSummary
                }
                doc.extractedText.isBlank() && doc.userNote.isNotBlank() -> doc.userNote
                doc.extractedText.isBlank() && visualSummary.isNotBlank() -> visualSummary
                else -> doc.extractedText
            }
            val snippet = buildContextSnippet(snippetSource, matchedTerms.toList())
            val reason = buildMatchReason(
                isPinned = doc.isPinned,
                matchedSpot = matchedSpot,
                matchedNote = matchedNote,
                matchedVisual = matchedVisual,
                matchedFile = matchedFile,
                matchedCue = matchedCue,
                directHits = directTokenHits,
                concepts = conceptResult.matchedConcepts,
                formatMatched = query.formatHint != null && doc.fileKind == query.formatHint
            )
            results += SearchMatch(
                document = doc,
                score = score,
                snippet = snippet,
                matchedTerms = matchedTerms.toList(),
                matchReason = reason
            )
        }

        return when (sortMode) {
            SortMode.RELEVANCE -> results.sortedWith(
                compareByDescending<SearchMatch> { it.score }
                    .thenByDescending { it.document.modifiedAt }
            )
            SortMode.NEWEST -> results.sortedWith(
                compareByDescending<SearchMatch> { it.document.modifiedAt }
                    .thenByDescending { it.score }
            )
        }
    }

    internal fun buildContextSnippet(text: String, matchedTerms: List<String>, maxLen: Int = 155): String {
        val clean = text.replace(Regex("""\s+"""), " ").trim()
        if (clean.isEmpty()) return "No text extracted from this file yet."

        val lower = clean.lowercase(Locale.ROOT)
        val firstIndex = matchedTerms
            .mapNotNull { term -> lower.indexOf(term.lowercase(Locale.ROOT)).takeIf { it >= 0 } }
            .minOrNull()

        if (firstIndex == null || clean.length <= maxLen) {
            return if (clean.length <= maxLen) clean else clean.take(maxLen - 1).trimEnd() + "…"
        }

        val start = (firstIndex - 42).coerceAtLeast(0)
        val end = (start + maxLen).coerceAtMost(clean.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < clean.length) "…" else ""
        return prefix + clean.substring(start, end).trim() + suffix
    }

    private fun buildFallbackSnippet(text: String, maxLen: Int = 140): String {
        val clean = text.replace(Regex("""\s+"""), " ").trim()
        if (clean.isEmpty()) return "Ready to preview"
        return if (clean.length <= maxLen) clean else clean.take(maxLen - 1).trimEnd() + "…"
    }

    internal fun editDistance(a: String, b: String, limit: Int): Int {
        if (abs(a.length - b.length) > limit) return limit + 1
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            var rowMin = curr[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                if (curr[j] < rowMin) rowMin = curr[j]
            }
            if (rowMin > limit) return limit + 1
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    private fun buildMatchReason(
        isPinned: Boolean,
        matchedSpot: Boolean,
        matchedNote: Boolean,
        matchedVisual: Boolean,
        matchedFile: Boolean,
        matchedCue: Boolean,
        directHits: Int,
        concepts: List<String>,
        formatMatched: Boolean
    ): String {
        val parts = ArrayList<String>(6)
        if (isPinned) parts += "Pinned"
        if (matchedSpot) parts += "Spot"
        if (matchedNote) parts += "Note"
        if (matchedVisual) parts += "Visual"
        if (matchedCue) parts += "Cue"
        if (matchedFile) parts += "Filename"
        if (directHits > 0 && !matchedFile && !matchedCue && !matchedNote && !matchedVisual && !matchedSpot) parts += "Content"
        if (concepts.isNotEmpty()) parts += concepts.first()
        if (formatMatched) parts += "Format"
        return parts.distinct().take(2).joinToString(" · ")
    }
}

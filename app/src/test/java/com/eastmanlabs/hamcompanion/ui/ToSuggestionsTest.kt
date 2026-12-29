package com.eastmanlabs.hamcompanion.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ToSuggestionsTest {
    private val recent = listOf("W8AK-9", "KD8FRE", "w8ak-9", "N8PC-10", "KB8ABC", "W8JES")

    @Test fun emptyShowsRecentDeduped() = assertEquals(listOf("W8AK-9", "KD8FRE", "N8PC-10", "KB8ABC", "W8JES"), toSuggestions("", recent))
    @Test fun prefixMatchesFirstThenContains() = assertEquals(listOf("KD8FRE", "KB8ABC", "W8AK-9"), toSuggestions("k", recent))
    @Test fun containsKeepsRecencyOrder() = assertEquals(listOf("W8AK-9", "KD8FRE", "N8PC-10", "KB8ABC", "W8JES"), toSuggestions("8", recent))
    @Test fun exactMatchHidesList() = assertEquals(emptyList<String>(), toSuggestions("KD8FRE", recent))
    @Test fun capsAtMax() = assertEquals(2, toSuggestions("", recent, max = 2).size)
}

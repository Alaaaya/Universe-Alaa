package com.alaa.universe

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Parity with live channels: movies and series categories must select, stay selected,
 * show their own items and counter, and never bounce back to All.
 * Covers both the unpacked (Xtream plural category_ids) and packed (M3U) browse paths.
 */
class SeriesMoviesSelectionIndexTest {

    @Test fun selectingSeriesCategoryListsPluralMembershipItems() {
        val entries = listOf(
            MediaEntry("e1", "Series Alpha", "prim", "series", categoryIds = setOf("prim", "ev77")),
            MediaEntry("e2", "Series Beta", "prim", "series", categoryIds = setOf("prim", "ev77")),
            MediaEntry("e3", "Series Gamma", "ev77", "series"),
            MediaEntry("e4", "Series Delta", "other", "series")
        )
        val cats = listOf(
            MediaCategory("prim", "UK| SERIES", "series"),
            MediaCategory("ev77", "UK| SERIES EVENT 77", "series"),
            MediaCategory("other", "UK| Drama", "series")
        )
        val index = BrowseIndex(ProviderSnapshot("t", null, entries, cats), { true })
        assertEquals(
            listOf("e1", "e2", "e3"),
            index.select("series", "ev77", emptySet(), emptySet()).map { it.id }
        )
        assertEquals(listOf("e1", "e2"), index.select("series", "prim", emptySet(), emptySet()).map { it.id })
        assertEquals(listOf("e4"), index.select("series", "other", emptySet(), emptySet()).map { it.id })
        assertEquals(4, index.select("series", "", emptySet(), emptySet()).size)
    }

    @Test fun selectingMovieCategoryListsPluralMembershipItems() {
        val entries = listOf(
            MediaEntry("m1", "Movie Alpha", "prim", "movie", categoryIds = setOf("prim", "ev77")),
            MediaEntry("m2", "Movie Beta", "ev77", "movie"),
            MediaEntry("m3", "Movie Delta", "other", "movie")
        )
        val cats = listOf(
            MediaCategory("prim", "UK| MOVIES", "movie"),
            MediaCategory("ev77", "UK| MOVIES EVENT 77", "movie"),
            MediaCategory("other", "UK| Cinema", "movie")
        )
        val index = BrowseIndex(ProviderSnapshot("t", null, entries, cats), { true })
        assertEquals(
            listOf("m1", "m2"),
            index.select("movie", "ev77", emptySet(), emptySet()).map { it.id }
        )
        assertEquals(listOf("m1"), index.select("movie", "prim", emptySet(), emptySet()).map { it.id })
        assertEquals(listOf("m3"), index.select("movie", "other", emptySet(), emptySet()).map { it.id })
        assertEquals(3, index.select("movie", "", emptySet(), emptySet()).size)
    }

    @Test fun packedSeriesAndMovieCategoriesSelectByMembership() {
        val builder = PackedM3uEntries.Builder()
        builder.add("id1", "Series 1", "series:UK| SERIES EVENT 77", "series", "", "http://x/1")
        builder.add("id2", "Series 2", "series:UK| SERIES EVENT 77", "series", "", "http://x/2")
        builder.add("id3", "Series 3", "series:UK| Drama", "series", "", "http://x/3")
        builder.add("id4", "Movie 1", "movie:UK| MOVIES EVENT 77", "movie", "", "http://x/4")
        builder.add("id5", "Movie 2", "movie:UK| Cinema", "movie", "", "http://x/5")
        val cats = listOf(
            MediaCategory("series:UK| SERIES EVENT 77", "UK| SERIES EVENT 77", "series"),
            MediaCategory("series:UK| Drama", "UK| Drama", "series"),
            MediaCategory("movie:UK| MOVIES EVENT 77", "UK| MOVIES EVENT 77", "movie"),
            MediaCategory("movie:UK| Cinema", "UK| Cinema", "movie")
        )
        val index = BrowseIndex(ProviderSnapshot("packed", null, builder.finish(), cats), { true })
        assertEquals(2, index.select("series", "series:UK| SERIES EVENT 77", emptySet(), emptySet()).size)
        assertEquals(1, index.select("series", "series:UK| Drama", emptySet(), emptySet()).size)
        assertEquals(1, index.select("movie", "movie:UK| MOVIES EVENT 77", emptySet(), emptySet()).size)
        assertEquals(1, index.select("movie", "movie:UK| Cinema", emptySet(), emptySet()).size)
        assertEquals(3, index.select("series", "", emptySet(), emptySet()).size)
        assertEquals(2, index.select("movie", "", emptySet(), emptySet()).size)
    }

    @Test fun seriesUnknownCategoryIsEmptyAndAllStillListsEverything() {
        val entries = listOf(MediaEntry("e1", "Alpha", "a", "series"))
        val index = BrowseIndex(ProviderSnapshot("t", null, entries, emptyList()), { true })
        assertEquals(0, index.select("series", "missing", emptySet(), emptySet()).size)
        assertEquals(1, index.select("series", "", emptySet(), emptySet()).size)
    }
}

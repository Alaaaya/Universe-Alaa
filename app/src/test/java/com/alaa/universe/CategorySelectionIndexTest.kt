package com.alaa.universe

import org.junit.Assert.assertEquals
import org.junit.Test

class CategorySelectionIndexTest {

    @Test fun selectingCategoryListsStreamsWhosePluralMembershipIncludesIt() {
        val entries = listOf(
            MediaEntry("s1", "Alpha", "prim", "live", categoryIds = setOf("prim", "ev77")),
            MediaEntry("s2", "Beta", "prim", "live", categoryIds = setOf("prim", "ev77")),
            MediaEntry("s3", "Gamma", "ev77", "live"),
            MediaEntry("s4", "Delta", "other", "live")
        )
        val cats = listOf(
            MediaCategory("prim", "UK| PPV", "live"),
            MediaCategory("ev77", "UK| PPV EVENT 77", "live"),
            MediaCategory("other", "News", "live")
        )
        val index = BrowseIndex(ProviderSnapshot("t", null, entries, cats), { true })
        // s1/s2 are primarily in "prim" but also belong to "ev77"; selecting ev77
        // must list them. Primary-only grouping showed this category empty.
        assertEquals(
            listOf("s1", "s2", "s3"),
            index.select("live", "ev77", emptySet(), emptySet()).map { it.id }
        )
        assertEquals(listOf("s1", "s2"), index.select("live", "prim", emptySet(), emptySet()).map { it.id })
        assertEquals(listOf("s4"), index.select("live", "other", emptySet(), emptySet()).map { it.id })
        assertEquals(4, index.select("live", "", emptySet(), emptySet()).size)
    }

    @Test fun categoryIdMatchIsExactNotTrimmedOrCaseFolded() {
        val entries = listOf(MediaEntry("s1", "Alpha", "live:UK| PPV EVENT 77", "live"))
        val cats = listOf(MediaCategory("live:UK| PPV EVENT 77", "UK| PPV EVENT 77", "live"))
        val index = BrowseIndex(ProviderSnapshot("t", null, entries, cats), { true })
        assertEquals(1, index.select("live", "live:UK| PPV EVENT 77", emptySet(), emptySet()).size)
        assertEquals(0, index.select("live", "live:uk| ppv event 77", emptySet(), emptySet()).size)
        assertEquals(0, index.select("live", " live:UK| PPV EVENT 77", emptySet(), emptySet()).size)
    }

    @Test fun playlistCategoryWithPipeAndSpacesIsSelectable() {
        val builder = PackedM3uEntries.Builder()
        builder.add("id1", "Chan 1", "live:UK| PPV EVENT 77", "live", "", "http://x/1")
        builder.add("id2", "Chan 2", "live:UK| PPV EVENT 77", "live", "", "http://x/2")
        builder.add("id3", "Chan 3", "live:News", "live", "", "http://x/3")
        val cats = listOf(MediaCategory("live:UK| PPV EVENT 77", "UK| PPV EVENT 77", "live"))
        val index = BrowseIndex(ProviderSnapshot("packed", null, builder.finish(), cats), { true })
        assertEquals(2, index.select("live", "live:UK| PPV EVENT 77", emptySet(), emptySet()).size)
        assertEquals(1, index.select("live", "live:News", emptySet(), emptySet()).size)
    }

    @Test fun unknownCategoryIsEmptyAndAllStillListsEverything() {
        val entries = listOf(MediaEntry("s1", "Alpha", "a", "live"))
        val index = BrowseIndex(ProviderSnapshot("t", null, entries, emptyList()), { true })
        assertEquals(0, index.select("live", "missing", emptySet(), emptySet()).size)
        assertEquals(1, index.select("live", "", emptySet(), emptySet()).size)
    }
}

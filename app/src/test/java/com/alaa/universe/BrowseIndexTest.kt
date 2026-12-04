package com.alaa.universe

import org.junit.Assert.*
import org.junit.Test

class BrowseIndexTest {
    private fun snapshot()=ProviderSnapshot("Large fixture",null,
        (0 until 9175).map{MediaEntry("$it","Channel $it","${it%20}","live")}+
            (0 until 10).map{MediaEntry("m$it","Movie $it","0","movie")},
        (0 until 20).map{MediaCategory("$it","Group $it","live")})
    @Test fun indexedChannelLookupNeverRereadsRowsAndKeepsFirstDuplicate() {
        var reads=0
        val rows=object:AbstractList<MediaEntry>() {
            override val size=100_000
            override fun get(index:Int):MediaEntry {
                reads++
                val id=if(index==size-1) "1" else "$index"
                return MediaEntry(id,"Channel $index","0","live")
            }
        }
        val indexed=BrowseIndex.indexLive(rows)
        assertEquals(rows.size,reads)
        repeat(1000) {
            assertEquals(1,BrowseIndex.positionOf(indexed,"1"))
            assertEquals(99_998,BrowseIndex.positionOf(indexed,"99998"))
            assertEquals(-1,BrowseIndex.positionOf(indexed,"missing"))
        }
        assertEquals(rows.size,reads)
    }

    @Test fun indexFiltersOnceAndOrdinaryPagesNeverRescanCatalogue() {
        var visibilityChecks=0
        val index=BrowseIndex(snapshot(),{visibilityChecks++;it.categoryId!="19"})
        assertEquals(9185,visibilityChecks)
        val all=index.select("live","",emptySet(),emptySet())
        val group=index.select("live","2",emptySet(),emptySet())
        repeat(1000){
            assertSame(all,index.select("live","",emptySet(),emptySet()))
            assertSame(group,index.select("live","2",emptySet(),emptySet()))
            assertEquals(12,BrowseIndex.page(all,7000,12).size)
        }
        assertEquals(9185,visibilityChecks)
        assertEquals(10,index.count("movie"));assertEquals(6,index.home.size)
        assertTrue(group.all{it.categoryId=="2"})
    }
    @Test fun tenThousandChannelIndexBuildAndPageStayBounded() {
        val source=ProviderSnapshot("10k fixture",null,
            (0 until 10_000).map{MediaEntry("$it","Channel $it","${it%100}","live")},
            (0 until 100).map{MediaCategory("$it","Group $it","live")})
        val buildRuns=20
        val buildStart=System.nanoTime()
        repeat(buildRuns){BrowseIndex(source,{true})}
        val buildMs=(System.nanoTime()-buildStart)/1_000_000.0/buildRuns
        val index=BrowseIndex(source,{true})
        val all=index.select("live","",emptySet(),emptySet())
        var pageRows=0
        val pageStart=System.nanoTime()
        repeat(1000){pageRows+=BrowseIndex.page(all,(it*12)%10_000,12).size}
        val pageMs=(System.nanoTime()-pageStart)/1_000_000.0
        assertEquals(10_000,index.count("live"))
        assertEquals(4,BrowseIndex.page(all,9_996,12).size)
        assertEquals(11_992,pageRows)
        System.out.println("10k index build mean: ${"%.3f".format(java.util.Locale.ROOT,buildMs)} ms (host JVM); 1000 bounded 12-row pages: ${"%.3f".format(java.util.Locale.ROOT,pageMs)} ms (host JVM)")
    }

    @Test fun pageAccessIsBoundedAtDeepOffsetsAndEnds() {
        var reads=0
        val source=object:AbstractList<Int>(){
            override val size=9175
            override fun get(index:Int):Int { reads++;return index }
        }
        assertEquals((9000..9011).toList(),BrowseIndex.page(source,9000,12).toList())
        assertEquals(12,reads)
        assertEquals(5,BrowseIndex.page(source,9170,12).size)
        assertTrue(BrowseIndex.page(source,20000,12).isEmpty())
    }
    @Test fun favoritesRecentsAndSavedOrderKeepKindAndPrimaryCategorySemantics() {
        val index=BrowseIndex(snapshot(),{true})
        val f=index.select("live","favorites",setOf("live:1","live:21","movie:m1"),emptySet())
        assertEquals(listOf("1","21"),f.map{it.id})
        assertEquals(listOf("21","1"),BrowseIndex.ordered(f,listOf("21","missing","1")).map{it.id})
        assertEquals(listOf("2"),index.select("live","recent",emptySet(),setOf("live:2")).map{it.id})
        assertTrue(index.select("series","",emptySet(),emptySet()).isEmpty())
    }
    @Test fun visibilityAndHiddenCategoryNamesAreBothExcluded() {
        val s=snapshot()
        val index=BrowseIndex(s,{it.categoryId!="1"},{it.id!="1"})
        assertFalse(index.all.any{it.categoryId=="1"})
        assertFalse(index.categories["live"]!!.any{it.id=="1"})
    }
    @Test fun sortAvailabilityTracksVisibleKindsWithoutRescanning() {
        val entries = listOf(
            MediaEntry("l", "Live", "visible", "live", viewCount=100),
            MediaEntry("m1", "Movie", "visible", "movie", releaseYear=2020),
            MediaEntry("m2", "Hidden movie", "hidden", "movie", viewCount=2),
            MediaEntry("s", "Series", "visible", "series", addedTimestamp=42),
            MediaEntry("e", "Episode", "visible", "episode", viewCount=10)
        )
        val index = BrowseIndex(ProviderSnapshot("test",null,entries,emptyList()), { it.categoryId != "hidden" })
        repeat(1000) {
            assertTrue(index.hasSortData("movie", "year"))
            assertFalse(index.hasSortData("movie", "popular"))
            assertFalse(index.hasSortData("movie", "newest"))
            assertTrue(index.hasSortData("series", "newest"))
            assertFalse(index.hasSortData("series", "year"))
            assertFalse(index.hasSortData("episode", "popular"))
            assertFalse(index.hasSortData("movie", "unknown"))
        }
    }
    @Test fun packedPlaylistWithoutMetadataDoesNotOfferMetadataSorting() {
        val builder=PackedM3uEntries.Builder()
        repeat(100_000) { builder.add("$it", "Channel $it", "1", "live", "", "https://example.com/$it") }
        builder.add("m", "Movie", "2", "movie", "", "https://example.com/m")
        val index=BrowseIndex(ProviderSnapshot("packed",null,builder.finish(),emptyList()), { true })
        assertFalse(index.hasSortData("movie", "year"))
        assertFalse(index.hasSortData("movie", "newest"))
        assertFalse(index.hasSortData("movie", "popular"))
        assertEquals(100_000,index.count("live"))
    }
}

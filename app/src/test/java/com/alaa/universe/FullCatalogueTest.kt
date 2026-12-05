package com.alaa.universe

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Full-catalogue bulk load: three unfiltered stream calls place every row by its declared
 * category_ids, so All is the whole library and each category counts its own channels.
 * The bounded fast path (fullCatalogue=false) is covered by the existing panel tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FullCatalogueTest {
    private fun fixtureVault(): CredentialVault {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return CredentialVault(context) { key }
    }

    private val liveBulk = """[
        {"stream_id":"101","name":"Chan A","category_id":"1","category_ids":["1","2"],"stream_icon":"","container_extension":"ts"},
        {"stream_id":"102","name":"Chan B","category_id":"1","category_ids":["1"],"stream_icon":"","container_extension":"ts"},
        {"stream_id":"103","name":"Unknown","category_id":"","stream_icon":"","container_extension":"ts"},
        {"stream_id":"104","name":"Chan C","category_id":"2","category_ids":["2"],"stream_icon":"","container_extension":"ts"}
    ]"""
    private val vodBulk = """[
        {"stream_id":"201","name":"Film","category_id":"10","category_ids":["10"],"container_extension":"mp4"}
    ]"""
    private val seriesBulk = """[
        {"series_id":"301","name":"Show","category_id":"20","cover":"","container_extension":"mp4"}
    ]"""

    @Test fun bulkLoadsWholeLibraryInThreeCallsWithPluralMemberships() {
        val vault = fixtureVault().also { it.clear() }
        val requests = mutableListOf<String>()
        val repo = ProviderRepository(vault) { url ->
            requests += url
            when {
                url.contains("action=get_live_categories") -> """[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sports"}]"""
                url.contains("action=get_vod_categories") -> """[{"category_id":"10","category_name":"Movies"}]"""
                url.contains("action=get_series_categories") -> """[{"category_id":"20","category_name":"Series"}]"""
                url.contains("action=get_live_streams") && !url.contains("category_id=") -> liveBulk
                url.contains("action=get_vod_streams") && !url.contains("category_id=") -> vodBulk
                url.contains("action=get_series") && !url.contains("category_id=") -> seriesBulk
                url.contains("action=") -> error("Per-category fetch must not run in bulk mode: $url")
                else -> """{"user_info":{"auth":1,"status":"Active"}}"""
            }
        }
        val login = ProviderLogin("Bulk", "https://example.test", "u", "p")
        val snapshot = repo.prepareConnect(login, loadAllCategories = false, fullCatalogue = true)()

        // auth + 3 category metadata + 3 bulk stream calls, nothing per-category.
        assertEquals(7, requests.size)
        assertFalse(requests.any { it.contains("category_id=") })
        assertEquals(4, snapshot.categories.size)

        val live = snapshot.entries.filter { it.kind == "live" }
        assertEquals(3, live.size) // 101, 102, 104; blank-membership 103 excluded
        assertEquals(setOf("1", "2"), live.first { it.id == "101" }.categoryIds)
        assertEquals(setOf("1"), live.first { it.id == "102" }.categoryIds)
        assertEquals(setOf("2"), live.first { it.id == "104" }.categoryIds)
        assertEquals(1, snapshot.entries.count { it.kind == "movie" })
        assertEquals(1, snapshot.entries.count { it.kind == "series" })

        // Totals are consistent: every loaded entry belongs to a listed category.
        val listed = snapshot.categories.map { it.kind to it.id }.toSet()
        assertTrue(snapshot.entries.all { e -> e.categoryIds.all { (e.kind to it) in listed || e.kind == "movie" && ("movie" to it) in listed } })

        assertEquals(snapshot, ProviderRepository(vault).cached())
        repo.clear()
    }

    @Test fun bulkEmptyLiveFallsBackToFirstCategoryLoad() {
        val vault = fixtureVault().also { it.clear() }
        val requests = mutableListOf<String>()
        val repo = ProviderRepository(vault) { url ->
            requests += url
            when {
                url.contains("categories") -> """[{"category_id":"1","category_name":"News"}]"""
                url.contains("action=get_live_streams") && url.contains("category_id=1") ->
                    """[{"stream_id":"101","name":"Chan A","category_id":"1","stream_icon":"","container_extension":"ts"}]"""
                url.contains("action=get_live_streams") -> "[]"
                url.contains("action=get_vod_streams") -> vodBulk
                url.contains("action=get_series") -> seriesBulk
                url.contains("action=") -> "[]"
                else -> """{"user_info":{"auth":1,"status":"Active"}}"""
            }
        }
        val login = ProviderLogin("Bulk", "https://example.test", "u", "p")
        val snapshot = repo.prepareConnect(login, loadAllCategories = false, fullCatalogue = true)()
        assertTrue(requests.any { it.contains("category_id=1") })
        assertTrue(snapshot.entries.any { it.kind == "live" && it.id == "101" })
        repo.clear()
    }
}

package com.alaa.universe

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class MoviePlaybackTest {
    private val login=ProviderLogin("Fixture","https://provider.invalid","u","p",allowHttp=false)
    private fun vault(name:String="movie-test")=CredentialVault(org.robolectric.RuntimeEnvironment.getApplication(),{SecretKeySpec(ByteArray(16){7},"AES")},name)
    private fun response(url:String):String=when {
        url.contains("get_vod_info") -> """{"info":{"container_extension":"mkv","movie_image":"https://cdn.invalid/x.jpg","plot":"Plot","rating":"7.5"}}"""
        url.contains("categories") -> """[{"category_id":"1","category_name":"Movies"}]"""
        url.contains("action=") -> """[{"stream_id":"42","category_id":"1","name":"Pitch Black","stream_icon":"https://cdn.invalid/p.jpg","container_extension":"mp4"}]"""
        else -> """{"user_info":{"auth":1,"status":"Active"}}"""
    }
    private fun repo(name:String="movie-test", v:CredentialVault?=null): ProviderRepository {
        val vault = v ?: vault(name).also{it.clear()}
        return ProviderRepository(vault, ::response)
    }
    @Test fun movieStreamUrlUsesExtensionAndMime() {
        val r = repo()
        r.connect(login)
        val m = MediaEntry("42","Pitch Black","1","movie","https://cdn.invalid/p.jpg",extension="mp4",categoryIds=setOf("1"))
        assertTrue("movie visible", r.isVisible(m))
        val url = r.streamUrl(m)
        println("movie streamUrl=$url")
        assertTrue(url.endsWith("/movie/u/p/42.mp4"))
        assertEquals("video/mp4", r.mimeTypeFor(m))
        assertEquals("video/x-matroska", r.mimeTypeForExtension("mkv"))
        assertEquals("video/x-msvideo", r.mimeTypeForExtension("AVI"))
        assertEquals("video/webm", r.mimeTypeForExtension("webm"))
        assertEquals("application/vnd.apple.mpegurl", r.mimeTypeForExtension("m3u8"))
        assertNull(r.mimeTypeForExtension("ts"))
        assertNull(r.mimeTypeForExtension("xyz"))
    }
    @Test fun movieStreamUrlHonorsUppercaseExtensionLowercaseAndLiveTs() {
        val r = repo("movie-upper")
        val m = MediaEntry("42","M","1","movie",extension="MP4",categoryIds=setOf("1"))
        assertEquals("mp4", r.effectiveExtension(m))
        val live = MediaEntry("11","Live","1","live",extension="mp4",categoryIds=setOf("1"))
        // live streamUrl needs visible login; just check ts via direct call after connect
        r.connect(login)
        assertTrue(r.streamUrl(live).endsWith("/11.ts"))
        assertTrue(r.streamUrl(m).endsWith("/movie/u/p/42.mp4"))
    }
    @Test fun vodInfoOverridesExtensionAndStreamUrlFollows() {
        val r = repo("movie-vodinfo")
        r.connect(login)
        val m = MediaEntry("42","Pitch Black","1","movie","https://cdn.invalid/p.jpg",extension="mp4",categoryIds=setOf("1"))
        val info = r.parseVodInfo(response("get_vod_info"))
        assertNotNull(info)
        assertEquals("mkv", info!!.containerExtension)
        assertEquals("https://cdn.invalid/x.jpg", info.movieImage)
        // Simulate UI flow: fetch vod info then play enriched entry
        val enriched = r.vodInfo(m)
        assertEquals("mkv", enriched.extension)
        assertTrue(r.streamUrl(enriched).endsWith("/42.mkv"))
        assertEquals("video/x-matroska", r.mimeTypeFor(enriched))
        println("vodInfo streamUrl=${r.streamUrl(enriched)} mime=${r.mimeTypeFor(enriched)}")
    }
    @Test fun oneShotRetrySwapsMp4MkvAndPersists() {
        val r = repo("movie-retry")
        r.connect(login)
        val m = MediaEntry("42","Pitch Black","1","movie",extension="mp4",categoryIds=setOf("1"))
        assertEquals("mkv", r.retryExtensionFor(m))
        r.rememberVodExtension("movie","42","mkv")
        assertEquals("mkv", r.effectiveExtension(m))
        assertTrue(r.streamUrl(m).endsWith("/42.mkv"))
        val m2 = MediaEntry("43","Other","1","movie",extension="mkv",categoryIds=setOf("1"))
        assertEquals("mp4", r.retryExtensionFor(m2))
        // MediaItem with mime builds (Robolectric)
        val item = androidx.media3.common.MediaItem.Builder().setUri(r.streamUrl(m)).setMimeType(r.mimeTypeFor(m)).build()
        assertEquals("video/x-matroska", item.localConfiguration?.mimeType)
        assertEquals(r.streamUrl(m), item.localConfiguration?.uri?.toString())
    }
    @Test fun liveAndEpisodeMimeUnchanged() {
        val r = repo("movie-live")
        r.connect(login)
        val ep = MediaEntry("55","E1","1","episode",extension="mp4",categoryIds=setOf("1"))
        assertEquals("video/mp4", r.mimeTypeFor(ep))
        assertTrue(r.streamUrl(ep).endsWith("/series/u/p/55.mp4"))
    }
}

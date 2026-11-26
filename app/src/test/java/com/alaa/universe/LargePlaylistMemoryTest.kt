package com.alaa.universe

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.zip.GZIPOutputStream
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LargePlaylistMemoryTest {
    @Test fun importsAndBrowses225kWithOldAndNewCataloguesAlive() {
        val count = 225_000
        val wire = File.createTempFile("m3u-memory-", ".gz")
        var rawBytes = 0L
        GZIPOutputStream(wire.outputStream(), 65536).writer(Charsets.UTF_8).buffered(65536).use { output ->
            output.append("#EXTM3U\r\n"); rawBytes += 9
            repeat(count) { i ->
                val kind = if (i % 3 == 0) "movie" else "live"
                val ext = if (kind == "movie") "mp4" else "ts"
                val group = i % 193
                val row = "#EXTINF:-1 tvg-id=\"fixture-$i\" tvg-name=\"Synthetic multilingual Test Channel $i\" tvg-logo=\"https://example.test/image/default/logos/$i-image-large.png?version=fixture\" group-title=\"Group $group, HD\",Test Channel $i - a longer generated channel name\r\n" +
                    "https://example.test/$kind/fixture/long-path-for-a-provider/$i.$ext?token=fixture-${i * 362817L}&extra=abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUV\r\n"
                output.append(row); rawBytes += row.length
            }
        }
        val server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 120_000 }
        val served = java.util.concurrent.atomic.AtomicInteger()
        val worker = Thread {
            try {
                repeat(2) {
                    server.accept().use { socket ->
                        socket.soTimeout = 30_000
                        val headers = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                        while (!headers.readLine().isNullOrEmpty()) {}
                        val output = socket.getOutputStream().buffered(65536)
                        output.write("HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Length: ${wire.length()}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                        wire.inputStream().use { it.copyTo(output, 65536) }; output.flush(); served.incrementAndGet()
                    }
                }
            } finally { server.close() }
        }.apply { isDaemon = true; start() }
        val vault = CredentialVault(RuntimeEnvironment.getApplication(), { SecretKeySpec(ByteArray(16) { 7 }, "AES") }, "playlist-memory-test")
        fun elapsed(start: Long) = (System.nanoTime() - start) / 1_000_000
        try {
            // Approximate memory pressure beyond Robolectric and repository objects, not a device memory measurement.
            val headroom = ByteArray(28 * 1024 * 1024).apply { this[lastIndex] = 29 }
            val login = ProviderLogin("Fixture 225K", "", m3uUrl = "http://127.0.0.1:${server.localPort}/fixture", allowHttp = true)
            val repo = ProviderRepository(vault)
            val start = System.nanoTime()
            val imported = repo.connect(login)
            val importMs = elapsed(start)
            assertEquals(count, imported.entries.size)
            assertEquals("Group 0, HD", imported.categories.first().name)
            assertTrue(imported.entries.last().directUrl.endsWith("ABCDEFGHIJKLMNOPQRSTUV"))
            val restoreStart = System.nanoTime()
            val reopened = ProviderRepository(vault)
            val restored = reopened.cached()!!
            val restoreMs = elapsed(restoreStart)
            assertEquals(count, restored.entries.size)
            assertEquals(imported.entries[187654], restored.entries[187654])
            assertEquals(login, reopened.login())
            val indexStart = System.nanoTime()
            val index = BrowseIndex(restored, { true })
            val indexMs = elapsed(indexStart)
            val orderStart = System.nanoTime()
            val lives = BrowseIndex.orderedPacked(index.select("live", "", emptySet(), emptySet()), emptyList())
            val orderMs = elapsed(orderStart)
            assertEquals(150_000, lives.size)
            assertEquals(75_000, index.count("movie"))
            assertTrue(index.select("live", "live:Group 7, HD", emptySet(), emptySet()).size > 700)
            val pageStart = System.nanoTime()
            val page = BrowseIndex.page(lives, lives.size - 25, 25).map { it.name }
            val pageMs = elapsed(pageStart)
            assertTrue(page.last().startsWith("Test Channel 224999"))
            val searchStart = System.nanoTime()
            assertEquals(imported.entries.last().id, MediaQuickSearch.search(index.all, "Test Channel 224999").single().id)
            val searchMs = elapsed(searchStart)
            val refreshStart = System.nanoTime()
            assertEquals(count, reopened.refresh().entries.size)
            val refreshMs = elapsed(refreshStart)
            assertEquals(2, served.get())
            assertEquals(29, headroom.last().toInt())
            println("M3U_225K items=$count heapMax=${Runtime.getRuntime().maxMemory()} rawBytes=$rawBytes wireBytes=${wire.length()} importSaveMs=$importMs restoreMs=$restoreMs indexMs=$indexMs orderMs=$orderMs page25Ms=$pageMs searchMs=$searchMs refreshSaveMs=$refreshMs")
        } finally { server.close(); worker.join(5000); vault.clear(); wire.delete() }
    }

    @Test fun longLineDoesNotReplaceExistingPlaylist() {
        val vault = CredentialVault(RuntimeEnvironment.getApplication(), { SecretKeySpec(ByteArray(16) { 7 }, "AES") }, "playlist-line-test")
        val login = ProviderLogin("Fixture", "", m3uUrl = "https://example.test/playlist")
        var text = "#EXTM3U\r#EXTINF:-1,Kept\rhttps://example.test/live.ts"
        val repo = ProviderRepository(vault) { text }
        try {
            val original = repo.connect(login)
            text = "#EXTM3U\n#EXTINF:-1,Big\nhttps://example.test/" + "x".repeat(PackedM3uEntries.MAX_LINE)
            try { repo.refresh(); fail("Expected safe line limit") }
            catch (e: IllegalStateException) { assertTrue(e.message.orEmpty().contains("line that's too long")) }
            assertEquals(original, ProviderRepository(vault).cached())
        } finally { vault.clear() }
    }
}

package com.alaa.universe

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.net.Socket
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.util.Collections
import java.util.UUID
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProviderHttp884FallbackTest {
    private data class Request(val path: String, val action: String?, val userAgent: String?)
    private class Headers(private val values: Map<String, String>) {
        fun getFirst(name: String) = values[name.lowercase()]
    }
    private class HttpExchange(val socket: Socket, val requestURI: URI, val requestHeaders: Headers)
    private class Fixture(private val handler: (HttpExchange) -> Unit) : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val error = java.util.concurrent.atomic.AtomicReference<Throwable?>()
        @Volatile private var closed = false
        private val worker = Thread {
            while (!closed) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val reader = socket.getInputStream().bufferedReader()
                        val line = reader.readLine() ?: return@use
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val header = reader.readLine().orEmpty()
                            if (header.isEmpty()) break
                            headers[header.substringBefore(':').lowercase()] = header.substringAfter(':').trim()
                        }
                        handler(HttpExchange(socket, URI(line.split(' ')[1]), Headers(headers)))
                    }
                } catch (failure: Throwable) {
                    if (!closed) error.compareAndSet(null, failure)
                }
            }
        }.apply { isDaemon = true; start() }
        val base get() = "http://127.0.0.1:${server.localPort}"
        override fun close() {
            closed = true
            server.close()
            worker.join(6000)
            check(!worker.isAlive)
            error.get()?.let { throw AssertionError("Local fixture failed", it) }
        }
    }
    private fun reply(exchange: HttpExchange, status: Int = 200, body: String = "") {
        val bytes = body.toByteArray()
        exchange.socket.getOutputStream().apply {
            write("HTTP/1.1 $status Fixture\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes)
            flush()
        }
    }
    private fun redirect(exchange: HttpExchange, target: String) {
        exchange.socket.getOutputStream().apply {
            write("HTTP/1.1 302 Fixture\r\nLocation: $target\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            flush()
        }
    }
    private fun query(uri: URI): Map<String, String> = uri.rawQuery.orEmpty().split('&').associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
    }
    private fun vault() = CredentialVault(RuntimeEnvironment.getApplication(),
        { SecretKeySpec(ByteArray(16), "AES") }, "http884-" + UUID.randomUUID())
    private fun input(base: String, path: String = "/iptv/get.php?username=demo+user&password=p%2B%26%3D%252F&type=m3u_plus") =
        ProviderLogin("Fixture", "", m3uUrl = base + path, allowHttp = true)
    private fun response(action: String?): String = when (action) {
        null -> """{"user_info":{"auth":1,"status":"Active","exp_date":"2000000000"}}"""
        "get_live_categories" -> """[{"category_id":"1","category_name":"Live"},{"category_id":"2","category_name":"More"}]"""
        "get_vod_categories" -> """[{"category_id":"3","category_name":"Movies"}]"""
        "get_series_categories" -> """[{"category_id":"4","category_name":"Shows"}]"""
        "get_live_streams" -> """[{"stream_id":"11","category_id":"1","name":"Channel"}]"""
        "get_vod_streams" -> """[{"stream_id":"31","category_id":"3","name":"Film"}]"""
        "get_series" -> """[{"series_id":"41","category_id":"4","name":"Show"}]"""
        "get_series_info" -> """{"episodes":{"1":[{"id":"42","title":"Episode","season":1,"container_extension":"mp4"}]}}"""
        "get_short_epg" -> """{"epg_listings":[]}"""
        else -> "[]"
    }

    @Test fun refusalAutomaticallyResolvesAndPersistsXtreamForPlaybackPagingEpisodesAndRefresh() {
        val requests = Collections.synchronizedList(mutableListOf<Request>())
        Fixture { exchange ->
            val uri = exchange.requestURI
            val action = query(uri)["action"]
            requests += Request(uri.path, action, exchange.requestHeaders.getFirst("User-Agent"))
            when (uri.path) {
                "/iptv/get.php" -> redirect(exchange, "/iptv/refused.php?" + uri.rawQuery)
                "/iptv/refused.php" -> reply(exchange, 884, "#EXTM3U")
                "/iptv/player_api.php" -> redirect(exchange, "/catalog/player_api.php?" + uri.rawQuery)
                "/catalog/player_api.php" -> {
                    val fields = query(uri)
                    if (fields["username"] != "demo user" || fields["password"] != "p+&=%2F") reply(exchange, 401)
                    else reply(exchange, body = response(action))
                }
                else -> reply(exchange, 404)
            }
        }.use { fixture ->
            val vault = vault()
            val original = input(fixture.base)
            val repo = ProviderRepository(vault)
            val snapshot = repo.connect(original)
            assertEquals(setOf("live", "movie", "series"), snapshot.entries.map { it.kind }.toSet())
            assertEquals("", repo.login()!!.m3uUrl)
            assertEquals(fixture.base + "/iptv", repo.login()!!.server)
            assertTrue(repo.matchesLogin(original))
            assertFalse(repo.matchesLogin(original.copy(m3uUrl = original.m3uUrl + "&password=duplicate")))
            assertTrue(repo.streamUrl(snapshot.entries.first { it.kind == "live" }).endsWith("/live/demo%20user/p%2B%26%3D%252F/11.ts"))

            val restored = ProviderRepository(vault)
            assertTrue(restored.matchesLogin(original))
            assertTrue(restored.matchesLogin(original.copy(name = " Fixture  ")))
            assertFalse(restored.matchesLogin(original.copy(m3uUrl = original.m3uUrl.replace("demo+user", "changed"))))
            assertFalse(restored.matchesLogin(original.copy(m3uUrl = original.m3uUrl.replace("p%2B%26%3D%252F", "changed"))))
            assertEquals("", restored.login()!!.m3uUrl)
            assertEquals(3, restored.cached()!!.entries.size)
            val series = restored.cached()!!.entries.first { it.kind == "series" }
            val episodes = restored.episodes(series)
            assertEquals("42", episodes.single().id)
            assertTrue(restored.streamUrl(episodes.single()).endsWith("/series/demo%20user/p%2B%26%3D%252F/42.mp4"))
            assertEquals(episodes, restored.cachedEpisodes(series))
            restored.loadCategory("movie", "3")
            restored.refreshCategories()
            restored.prepareEpg(restored.cached()!!.entries.first { it.kind == "live" }).invoke()
            val before = requests.count { it.path.endsWith("get.php") }
            restored.refresh()
            assertEquals(before, requests.count { it.path.endsWith("get.php") })
            assertTrue(requests.all { it.userAgent == ProviderRepository.PROVIDER_USER_AGENT })
            assertTrue(requests.any { it.action == "get_series_info" })
            assertTrue(requests.any { it.action == "get_short_epg" })
        }
    }

    @Test fun lazyFallbackRetainsCategoryPagingAndDoesNotBulkLoad() {
        val actions = mutableListOf<String?>()
        Fixture { exchange ->
            val action = query(exchange.requestURI)["action"]
            actions += action
            if (exchange.requestURI.path.endsWith("get.php")) reply(exchange, 884)
            else reply(exchange, body = response(action))
        }.use { fixture ->
            val repo = ProviderRepository(vault())
            val snapshot = repo.prepareConnect(input(fixture.base), loadAllCategories = false).invoke()
            assertEquals(listOf("live"), snapshot.entries.map { it.kind })
            assertFalse(actions.contains("get_series"))
            assertFalse(actions.contains("get_vod_streams"))
            repo.loadCategory("series", "4")
            assertTrue(repo.cached()!!.entries.any { it.kind == "series" })
        }
    }

    @Test fun arbitraryPathsMissingOrAmbiguousCredentialsAndAuthenticationStatusesNeverFallback() {
        for (path in listOf("/list.m3u?username=u&password=p", "/get.php?username=u",
            "/get.php?username=u&password=p&password=q", "/get.php?username=u&password=%",
            "/not-get.php?username=u&password=p")) {
            var requests = 0
            Fixture { exchange -> requests++; reply(exchange, 884) }.use { fixture ->
                val repo = ProviderRepository(vault())
                assertThrows(Exception::class.java) { repo.connect(input(fixture.base, path)) }
                assertTrue(requests <= 1)
                assertNull(repo.login())
            }
        }
        for (status in listOf(401, 403, 404, 429, 500)) {
            var requests = 0
            Fixture { exchange -> requests++; reply(exchange, status) }.use { fixture ->
                val repo = ProviderRepository(vault())
                val failure = assertThrows(ProviderHttpFailure::class.java) { repo.connect(input(fixture.base)) }
                assertEquals(status, failure.status)
                assertEquals(1, requests)
                assertNull(repo.login())
            }
        }
    }

    @Test fun unsuccessfulFallbackPreservesPreviousEncryptedLoginAndCatalogue() {
        val vault = vault()
        val saved = ProviderLogin("Saved", "", m3uUrl = "https://example.test/list.m3u")
        ProviderRepository(vault) { "#EXTM3U\n#EXTINF:-1,Saved\nhttps://example.test/live.ts\n" }.connect(saved)
        var requests = 0
        Fixture { exchange ->
            requests++
            if (exchange.requestURI.path.endsWith("get.php")) reply(exchange, 884)
            else reply(exchange, body = """{"user_info":{"auth":0,"status":"Disabled"}}""")
        }.use { fixture ->
            val repo = ProviderRepository(vault)
            val failure = assertThrows(IllegalStateException::class.java) { repo.connect(input(fixture.base)) }
            assertFalse(failure.message.orEmpty().contains("127.0.0.1"))
            assertFalse(failure.message.orEmpty().contains("password"))
            assertEquals(2, requests)
            assertEquals(saved, ProviderRepository(vault).login())
            assertEquals("Saved", ProviderRepository(vault).cached()!!.entries.single().name)
        }
    }

    @Test fun hiddenPolicyKeepsPackedCatalogueAndEpisodeMetadataAcrossReopen() {
        val vault = vault()
        val repo = ProviderRepository(vault) {
            "#EXTM3U\n#EXTINF:-1 group-title=\"Hidden\",Hidden\nhttps://example.test/live.ts\n" +
                "#EXTINF:-1 group-title=\"Shows\",Show S02E03\nhttps://example.test/series/u/p/42.mp4\n"
        }
        val original = ProviderLogin("Fixture", "", m3uUrl = "https://example.test/list.m3u")
        val policy = CategoryPolicy("device", "playlist", "provider", "revision",
            mapOf("live" to emptySet(), "vod" to emptySet(), "series" to emptySet()))
        repo.applyCategoryPolicy(policy)
        assertTrue(repo.connect(original).entries is PackedM3uEntries)
        repo.applyCategoryPolicy(policy.copy(revision = "next", hidden = policy.hidden + ("live" to setOf("7"))))
        val rows = repo.cached()!!.entries
        assertTrue(rows is PackedM3uEntries)
        assertEquals(setOf("live", "series", "episode"), rows.map { it.kind }.toSet())
        val episode = rows.first { it.kind == "episode" }
        assertEquals(2, episode.season)
        assertEquals(3, episode.episodeNumber)
        assertEquals(rows.first { it.kind == "series" }.id, episode.parentSeriesId)
        val restored = ProviderRepository(vault).cached()!!.entries
        assertTrue(restored is PackedM3uEntries)
        assertEquals(episode, restored.first { it.kind == "episode" })
    }

    @Test fun cancelledFallbackKeepsPreviousLoginAndCache() {
        val vault = vault()
        val saved = ProviderLogin("Saved", "", m3uUrl = "https://example.test/list.m3u")
        ProviderRepository(vault) { "#EXTM3U\n#EXTINF:-1,Saved\nhttps://example.test/live.ts\n" }.connect(saved)
        lateinit var repo: ProviderRepository
        var requests = 0
        Fixture { exchange ->
            requests++
            if (exchange.requestURI.path.endsWith("get.php")) reply(exchange, 884)
            else {
                repo.cancelConnect()
                reply(exchange, body = response(null))
            }
        }.use { fixture ->
            repo = ProviderRepository(vault)
            assertThrows(ProviderFailure::class.java) { repo.connect(input(fixture.base)) }
            assertEquals(2, requests)
            assertEquals(saved, repo.login())
            assertEquals(saved, ProviderRepository(vault).login())
            assertEquals("Saved", ProviderRepository(vault).cached()!!.entries.single().name)
        }
    }

    @Test fun credentialParsingRequiresCanonicalPathUniqueNonblankFieldsAndTransportConsent() {
        val original = ProviderLogin("Fixture", "", m3uUrl =
            "https://example.test:8443/sub/get.php?username=a%2Bb+c&password=p%26%3D%252F")
        val converted = ProviderRepository.xtreamFormFromM3u(original)!!
        assertEquals("https://example.test:8443/sub", converted.server)
        assertEquals("a+b c", converted.username)
        assertEquals("p&=%2F", converted.password)
        assertFalse(converted.allowHttp)
        for (url in listOf(
            original.m3uUrl + "&username=duplicate",
            original.m3uUrl.replace("a%2Bb+c", ""),
            original.m3uUrl.replace("p%26%3D%252F", "%20"),
            original.m3uUrl.replace("get.php", "get.php/extra"),
            original.m3uUrl.replace("get.php", "%67et.php"),
            original.m3uUrl.replace("https:", "http:"),
            original.m3uUrl + "#fragment")) {
            assertNull(ProviderRepository.xtreamFormFromM3u(original.copy(m3uUrl = url)))
        }
    }

    @Test fun crossOriginCatalogueRedirectCannotForwardCredentials() {
        var targetRequests = 0
        Fixture { exchange -> targetRequests++; reply(exchange, body = response(null)) }.use { target ->
            Fixture { exchange ->
                if (exchange.requestURI.path.endsWith("get.php")) reply(exchange, 884)
                else redirect(exchange, target.base + "/player_api.php?" + exchange.requestURI.rawQuery)
            }.use { fixture ->
                val repo = ProviderRepository(vault())
                assertThrows(ProviderFailure::class.java) { repo.connect(input(fixture.base)) }
                assertEquals(0, targetRequests)
                assertNull(repo.login())
            }
        }
    }

    @Test fun crossOriginPlaylistRedirectWithPrivateQueryIsStillBlocked() {
        var targetRequests = 0
        Fixture { exchange -> targetRequests++; reply(exchange, 884) }.use { target ->
            Fixture { exchange -> redirect(exchange, target.base + "/get.php?username=u&password=p") }.use { fixture ->
                assertThrows(ProviderFailure::class.java) { ProviderRepository(vault()).connect(input(fixture.base)) }
                assertEquals(0, targetRequests)
            }
        }
    }

    @Test fun catalogueRedirectLoopsAreBoundedAndDoNotPublish() {
        var apiRequests = 0
        Fixture { exchange ->
            if (exchange.requestURI.path.endsWith("get.php")) reply(exchange, 884)
            else { apiRequests++; redirect(exchange, exchange.requestURI.toASCIIString()) }
        }.use { fixture ->
            val repo = ProviderRepository(vault())
            assertThrows(ProviderFailure::class.java) { repo.connect(input(fixture.base)) }
            assertEquals(6, apiRequests)
            assertNull(repo.login())
        }
    }

    @Test fun successfulM3uDoesNotProbeXtreamAndKeepsPlaylistIdentity() {
        var requests = 0
        Fixture { exchange ->
            requests++
            assertEquals(ProviderRepository.PROVIDER_USER_AGENT, exchange.requestHeaders.getFirst("User-Agent"))
            reply(exchange, body = "#EXTM3U\n#EXTINF:-1,Channel\nhttps://example.test/live.ts\n")
        }.use { fixture ->
            val repo = ProviderRepository(vault())
            val original = input(fixture.base)
            repo.connect(original)
            assertEquals(1, requests)
            assertEquals(original, repo.login())
        }
    }
}

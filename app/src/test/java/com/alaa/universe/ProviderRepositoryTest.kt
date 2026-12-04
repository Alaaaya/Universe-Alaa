package com.alaa.universe

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProviderRepositoryTest {
    @Test fun http884StopsBeforeParsingAndKeepsSavedPlaylistWithoutLeakingDetails() {
        val vault=fixtureVault().also { it.clear() }
        val saved=ProviderLogin("Saved","",m3uUrl="https://example.test/saved.m3u")
        ProviderRepository(vault){"#EXTM3U\n#EXTINF:-1,Saved channel\nhttps://example.test/live.ts\n"}.connect(saved)
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val worker=Thread {
                server.accept().use { socket ->
                    val reader=socket.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val body="#EXTM3U\n#EXTINF:-1,Rejected channel\nhttps://example.test/rejected.ts\n"
                    socket.getOutputStream().write(("HTTP/1.1 884 Custom\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n"+body).toByteArray())
                }
                server.soTimeout=500
                try { server.accept().close(); error("Unexpected retry") } catch (_:java.net.SocketTimeoutException) {}
            }
            val workerError=java.util.concurrent.atomic.AtomicReference<Throwable?>()
            worker.setUncaughtExceptionHandler { _, error -> workerError.set(error) }
            worker.isDaemon=true;worker.start()
            val repo=ProviderRepository(vault)
            val link="http://127.0.0.1:${server.localPort}/get.php?username=fixture&password=fixture-secret"
            val error=assertThrows(ProviderHttpFailure::class.java) {
                repo.connect(ProviderLogin("Rejected","",m3uUrl=link,allowHttp=true))
            }
            assertEquals(884,error.status)
            assertTrue(error.message.orEmpty().contains("before import"))
            assertTrue(error.message.orEmpty().contains("Xtream"))
            assertFalse(error.message.orEmpty().contains("fixture-secret"))
            assertFalse(error.message.orEmpty().contains("127.0.0.1"))
            assertEquals(saved,repo.login())
            assertEquals(listOf("Saved channel"),repo.cached()!!.entries.map{it.name})
            worker.join(4000)
            assertFalse(worker.isAlive)
            assertNull(workerError.get())
        }
    }
    @Test fun xtreamPrefillPreservesHostPathAndTransportConsent() {
        val input=ProviderLogin("Fixture","",m3uUrl="https://example.test:8443/iptv/get.php?username=demo+user&password=a%2Bb&output=ts")
        val form=ProviderRepository.xtreamFormFromM3u(input)!!
        assertEquals("https://example.test:8443/iptv",form.server)
        assertEquals("demo user",form.username)
        assertEquals("a+b",form.password)
        assertEquals("",form.m3uUrl)
        assertFalse(form.allowHttp)
        assertNull(ProviderRepository.xtreamFormFromM3u(input.copy(m3uUrl=input.m3uUrl.replace("https:","http:"))))
        assertNull(ProviderRepository.xtreamFormFromM3u(input.copy(m3uUrl=input.m3uUrl+"&password=duplicate")))
        assertNull(ProviderRepository.xtreamFormFromM3u(input.copy(m3uUrl=input.m3uUrl.replace("get.php","other.php"))))
    }
    @Test fun livePublicHttpsM3uStreamsAndPersistsWithoutCredentials() {
        val repo=ProviderRepository(fixtureVault())
        val result=repo.connect(ProviderLogin("Public live test","",m3uUrl="https://iptv-org.github.io/iptv/index.m3u"))
        assertTrue("Expected thousands of supported HTTPS channels",result.entries.size>1000)
        assertTrue(result.entries.all { it.directUrl.startsWith("https://") })
        assertEquals(result.entries.size,repo.cached()!!.entries.size)
        java.io.File("build/test-artifacts/live-public-049.txt").apply{parentFile.mkdirs();writeText("Real HTTPS connect and encrypted cache roundtrip succeeded; supported HTTPS entries="+result.entries.size)}
    }
    @Test fun malformedEntryDoesNotRejectOrCorruptOtherChannelsAndPersists() {
        val vault=fixtureVault().also { it.clear() }
        val playlist="""#EXTM3U
#EXTINF:-1 group-title="News",First
http://example.test/first
#EXTINF:-1 group-title="Broken"
http://example.test/bad
#EXTINF:-1 group-title="News",Last
http://example.test/last
""".trimIndent()
        val login=ProviderLogin("Fixture","",m3uUrl="http://example.test/get.php?username=fake&password=fake&type=m3u_plus&output=ts",allowHttp=true)
        val snapshot=ProviderRepository(vault){playlist}.connect(login)
        assertEquals(listOf("First","Last"),snapshot.entries.map{it.name})
        assertEquals(listOf("First","Last"),ProviderRepository(vault).cached()!!.entries.map{it.name})
    }
    @Test fun xtreamCancellationStopsBeforeFurtherRequests() {
        val vault=fixtureVault().also { it.clear() }
        var requests=0
        lateinit var repo: ProviderRepository
        repo=ProviderRepository(vault) {
            requests++
            if(requests == 1) {
                repo.cancelConnect()
                """{"user_info":{"auth":1,"status":"Active"}}"""
            } else "[]"
        }
        try {
            repo.connect(ProviderLogin("Fixture", "http://example.test", "fake", "fake", allowHttp=true))
            fail("expected cancellation")
        } catch (_: IllegalStateException) {}
        assertEquals(1, requests)
        assertNull(repo.login())
        val deadline=ProviderRepository::class.java.getDeclaredField("operationDeadline").apply { isAccessible=true }.getLong(repo)
        assertEquals(Long.MAX_VALUE,deadline)
    }
    @Test fun xtreamShowsMeaningfulProgressWhileLoadingCategories() {
        val vault=fixtureVault().also { it.clear() }
        val stages=mutableListOf<String>()
        lateinit var repo: ProviderRepository
        repo=ProviderRepository(vault) { url ->
            stages += repo.progress
            if(!url.contains("action=")) """{"user_info":{"auth":1,"status":"Active"}}"""
            else "[]"
        }
        repo.connect(ProviderLogin("Fixture", "http://example.test", "fake", "fake", allowHttp=true))
        assertTrue(stages.any { it.contains("categories", ignoreCase=true) })
    }
    @Test fun largeM3uOverHttpSupportsGzipAndIdentity() {
        val data=buildString {
            append("#EXTM3U\n")
            repeat(100000) { i ->
                append("#EXTINF:-1 tvg-id=\"id$i\" tvg-name=\"Channel $i\" tvg-logo=\"https://example.test/logo.png\" group-title=\"News, world\",Channel $i\nhttps://example.test/live/$i.ts?token=fixture\n")
            }
        }.toByteArray(Charsets.UTF_8)
        val buffer=java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(buffer).use { it.write(data) }
        val compressed=buffer.toByteArray()
        val server=java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))
        val requests=java.util.Collections.synchronizedList(mutableListOf<String>())
        val worker=Thread {
            repeat(2) {
                server.accept().use { socket ->
                    val reader=socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val first=reader.readLine()
                    var encoding=""
                    while(true) {
                        val line=reader.readLine() ?: break
                        if(line.isEmpty())break
                        if(line.startsWith("Accept-Encoding:",true))encoding=line.substringAfter(':').trim()
                    }
                    requests.add(encoding)
                    val gz=first.contains("/gzip ")
                    val bytes=if(gz)compressed else data
                    val headers="HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\n" +
                        (if(gz)"Content-Encoding: gzip\r\n" else "") + "Connection: close\r\n\r\n"
                    socket.getOutputStream().apply { write(headers.toByteArray(Charsets.ISO_8859_1)); write(bytes); flush() }
                }
            }
        }.apply { isDaemon=true; start() }
        try {
            for(mode in listOf("identity","gzip")) {
                val vault=fixtureVault().also { it.clear() }
                val start=System.nanoTime()
                val url="http://127.0.0.1:${server.localPort}/$mode"
                val repo=ProviderRepository(vault)
                val result=repo.connect(ProviderLogin("Synthetic","",m3uUrl=url,allowHttp=true))
                val end=System.nanoTime()
                assertEquals(100000,result.entries.size)
                assertEquals("News, world",result.categories[0].name)
                assertEquals("Channel 99999",result.entries.last().name)
                assertEquals(100000,ProviderRepository(vault).cached()!!.entries.size)
                println("M3U_HTTP mode=$mode decodedBytes=${data.size} wireBytes=${if(mode=="gzip") compressed.size else data.size} connectMs=${(end-start)/1_000_000}")
                vault.clear()
            }
            assertEquals(listOf("gzip","gzip"),requests)
        } finally { server.close(); worker.join(5000) }
    }
    @Test fun benchmarkLargeM3uParseAndPersist() {
        val vault=fixtureVault().also { it.clear() }
        val text=buildString {
            append("#EXTM3U\n")
            repeat(100000) { i ->
                append("#EXTINF:-1 tvg-id=\"id$i\" tvg-name=\"Channel $i\" tvg-logo=\"https://example.test/logo.png\" group-title=\"News, world\",Channel $i\nhttps://example.test/live/$i.ts?token=fixture\n")
            }
        }
        val login=ProviderLogin("Synthetic","",m3uUrl="https://example.test/playlist")
        val started=System.nanoTime()
        val repo=ProviderRepository(vault) { text }
        val result=repo.connect(login)
        val connected=System.nanoTime()
        assertEquals(100000,result.entries.size)
        assertEquals(100000,ProviderRepository(vault).cached()!!.entries.size)
        println("BENCH_M3U_BYTES=${text.toByteArray().size} CONNECT_MS=${(connected-started)/1_000_000} CONNECT_RESTORE_MS=${(System.nanoTime()-started)/1_000_000}")
        vault.clear()
    }
    @Test fun hundredThousandMixedXtreamItemsLoadAndRestore() {
        val vault=fixtureVault().also { it.clear() }
        val n=100000
        val perKind=listOf(33334,33333,33333)
        val started=System.nanoTime()
        val repo=ProviderRepository(vault) { url ->
            val action=Regex("[?&]action=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            when(action) {
                "" -> """{"user_info":{"auth":1,"status":"Active"}}"""
                "get_live_categories", "get_vod_categories", "get_series_categories" -> """[{"category_id":"1","category_name":"Fixture"}]"""
                "get_live_streams", "get_vod_streams", "get_series" -> {
                    val i=if(action=="get_live_streams") 0 else if(action=="get_vod_streams") 1 else 2
                    val key=if(i==2) "series_id" else "stream_id"
                    (0 until perKind[i]).joinToString(prefix="[",postfix="]") { "{\"$key\":\"$it\",\"category_id\":\"1\",\"name\":\"Entry $it\"}" }
                }
                else -> error("unexpected synthetic action")
            }
        }
        val snap=repo.connect(ProviderLogin("Fixture", "http://example.test", "fake", "fake", allowHttp=true))
        assertEquals(n,snap.entries.size)
        assertEquals(perKind,listOf("live","movie","series").map { kind -> snap.entries.count { it.kind==kind } })
        assertEquals(n,ProviderRepository(vault).cached()!!.entries.size)
        println("SYNTHETIC_100K_MIXED_XTREAM_CONNECT_RESTORE_MS="+(System.nanoTime()-started)/1_000_000)
        vault.clear()
    }
    @Test fun mixedM3uSkipsUnsupportedInsteadOfRejectingWholeList() {
        val text="#EXTM3U\n#EXTINF:-1,HTTP\nhttp://example.test/live\n#EXTINF:-1,Bad\nudp://224.0.0.1:1234\n#EXTINF:-1,HTTPS\nhttps://example.test/live"
        val clean=ProviderRepository.parseM3u(text,ProviderLogin("Mixed","",m3uUrl="https://example.test/list"))
        assertEquals(listOf("HTTPS"),clean.entries.map{it.name})
        val permitted=ProviderRepository.parseM3u(text,ProviderLogin("Mixed","",m3uUrl="https://example.test/list",allowHttp=true))
        assertEquals(2,permitted.entries.size)
    }
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Expected rejection") } catch (_: IllegalArgumentException) {} catch (_: IllegalStateException) {}
    }
    @Test fun expiryAndRoundTrip() {
        val s = ProviderSnapshot("Fixture", 200000L, listOf(MediaEntry("7", "A", "2", "movie")), listOf(MediaCategory("2", "Movies", "movie")), 123L)
        assertEquals(1L, s.daysLeft(199999000))
        assertEquals(0L, s.daysLeft(200001000))
        assertEquals(s, ProviderSnapshot.fromJson(s.toJson()))
        assertNull(s.copy(expires = null).daysLeft())
    }
    @Test fun authRejectsInvalidAndExpired() {
        for (json in listOf("{}", """{"user_info":{"auth":0,"status":"Active"}}""", """{"user_info":{"auth":1,"status":"Expired"}}""")) {
            rejects { ProviderRepository.validateAuth(JSONObject(json)) }
        }
        assertEquals("Active", ProviderRepository.validateAuth(JSONObject("""{"user_info":{"auth":1,"status":"Active"}}""")).getString("status"))
    }
    @Test fun rejectsUnsafeUrlsAndRequiresHttpOptIn() {
        for (url in listOf("file:///tmp/a", "https://user:pass@example.test/a", "https://example.test/a#token", "http://example.test/a", "javascript:alert(1)")) {
            rejects { ProviderRepository.validatedUrl(url, false) }
        }
        assertEquals("http", ProviderRepository.validatedUrl("http://example.test:8080/a", true).scheme)
        rejects { ProviderRepository.validateLogin(ProviderLogin("x", "https://example.test?bad=1", "u", "p")) }
        assertFalse(ProviderLogin("x", "https://example.test", "private-user", "private-pass").toString().contains("private"))
    }
    @Test fun quotedM3uPreservesCommasGroupsAndQuery() {
        val text = """
            #EXTM3U
            #EXTINF:-1 tvg-name="A" tvg-logo="https://example.test/logo.png" group-title="News, world",Channel, One
            https://example.test/live.ts?token=fake&x=a%2Fb
            #EXTINF:-1 group-title='Cinema' tvg-name="Film",Film name
            https://example.test/a.mp4?token=fake
        """.trimIndent()
        val s = ProviderRepository.parseM3u(text, ProviderLogin("Fixture", "", m3uUrl = "https://example.test/list"))
        assertEquals(2, s.entries.size)
        assertEquals("Channel, One", s.entries[0].name)
        assertEquals("News, world", s.categories[0].name)
        assertEquals("https://example.test/live.ts?token=fake&x=a%2Fb", s.entries[0].directUrl)
        assertEquals("movie", s.entries[1].kind)
        assertNull(s.expires)
    }
    @Test fun m3uNeverFakesSeriesAndRejectsUnsafeStreams() {
        val l = ProviderLogin("Fixture", "", m3uUrl = "https://example.test/list")
        val s = ProviderRepository.parseM3u("#EXTM3U\n#EXTINF:-1 group-title=\"Series\",Episode 1\nhttps://example.test/episode.mkv", l)
        assertTrue(s.entries.none { it.kind == "series" || it.kind == "episode" })
        rejects { ProviderRepository.parseM3u("#EXTM3U\n#EXTINF:-1,X\nfile:///secret", l) }
        rejects { ProviderRepository.parseM3u("<html>not a playlist</html>", l) }
        rejects { ProviderRepository.parseM3u("#EXTM3U", l) }
    }

    @Test fun m3uSeriesAppearInBrowseAndRestoreSortedPlayableEpisodesOffline() {
        val vault = fixtureVault().also { it.clear() }
        val login = ProviderLogin("Mixed fixture", "", m3uUrl = "https://example.test/list")
        val second = "https://example.test/series/test/test/8.mkv?token=fixture%2Fonly"
        val playlist = """
            #EXTM3U
            #EXTINF:-1 group-title="News",Live News S01E02
            https://example.test/live/test/test/3.ts
            #EXTINF:-1 group-title="Films",Feature p2
            https://example.test/movie/test/test/4.mp4
            #EXTINF:-1 group-title="Films",Special S01E01
            https://example.test/movie/test/test/5.mp4
            #EXTINF:-1 group-title="Arabic, drama",رحلة S02E02
            $second
            #EXTINF:-1 group-title="Arabic, drama",رحلة S01E11
            https://example.test/series/test/test/11.mkv
            #EXTINF:-1 group-title="Arabic, drama",رحلة 1x02 – Arrival
            https://example.test/delivery/video-2.mp4
            #EXTINF:-1 group-title="French",رحلة S01E03
            https://example.test/series/test/test/9.mkv
            #EXTINF:-1 group-title="Specials",A provider-labelled episode
            https://example.test/series/test/test/10
        """.trimIndent()
        var fetches = 0
        try {
            ProviderRepository(vault) { fetches++; playlist }.connect(login)
            val restoredRepo = ProviderRepository(vault) { error("No network needed for M3U episodes") }
            val restored = restoredRepo.cached()!!
            val index = BrowseIndex(restored, { true })
            assertEquals(1, index.count("live")); assertEquals(2, index.count("movie")); assertEquals(3, index.count("series"))
            assertEquals(0, index.count("episode"))
            assertTrue(index.all.none { it.kind == "episode" })
            val series = index.select("series", "series:Arabic, drama", emptySet(), emptySet()).single()
            assertEquals("رحلة", series.name)
            val episodes = restoredRepo.episodes(series)
            assertEquals(listOf(1 to 2, 1 to 11, 2 to 2), episodes.map { it.season to it.episodeNumber })
            assertEquals(second, restoredRepo.streamUrl(episodes.last()))
            assertEquals(episodes, restoredRepo.cachedEpisodes(series))
            val typed = index.select("series", "series:Specials", emptySet(), emptySet()).single()
            assertEquals(-1, restoredRepo.episodes(typed).single().season)
            assertEquals(1, fetches)
        } finally { vault.clear() }
    }

    private fun fixtureVault(): CredentialVault {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return CredentialVault(context) { key }
    }
    @Test fun encryptedNetworkFixtureRoundTripAndTampering() {
        val vault = fixtureVault().also { it.clear() }
        var requests = 0
        val repo = ProviderRepository(vault) { url ->
            requests++
            when {
                url.contains("action=get_series_info") -> """{"episodes":{"2":[{"id":"21","title":"Second","season":2}],"1":[{"id":"11","title":"First","season":1}]}}"""
                url.contains("categories") -> """[{"category_id":"7","category_name":"Fixture"}]"""
                url.contains("get_series") -> """[{"series_id":"9","name":"Series","category_id":"7"}]"""
                url.contains("action=") -> """[{"stream_id":"8","name":"Channel","category_id":"7"}]"""
                else -> """{"user_info":{"auth":1,"status":"Active","exp_date":"200000"}}"""
            }
        }
        val snapshot = repo.connect(ProviderLogin("", "https://example.test", "fixture-user", "fixture-password"))
        assertEquals("example.test", snapshot.name)
        assertEquals(7, requests)
        val disk = java.io.File(org.robolectric.RuntimeEnvironment.getApplication().noBackupFilesDir, "provider-v1/state")
        assertFalse(disk.readBytes().toString(Charsets.ISO_8859_1).contains("fixture-password"))
        val reopened = ProviderRepository(vault)
        assertEquals(snapshot, reopened.cached())
        assertEquals("fixture-user", reopened.login()!!.username)
        repeat(100) { assertTrue(repo.streamUrl(snapshot.entries.first()).contains("/live/")) }
        assertEquals(7, requests)
        repo.refresh()
        assertEquals(14, requests)
        val series = snapshot.entries.first { it.kind == "series" }
        assertEquals(listOf(1, 2), repo.episodes(series).map { it.season })
        assertEquals(2, reopened.cachedEpisodes(series).size)
        val encrypted = disk.readBytes()
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        disk.writeBytes(encrypted)
        rejects { ProviderRepository(vault).cached() }
        repo.clear()
        assertNull(repo.login())
    }
    @Test fun m3uLoginIsEncryptedAndRestoredForAutomaticReopen() {
        val vault=fixtureVault().also{it.clear()}
        val playlist="""#EXTM3U
#EXTINF:-1 group-title="News",Fixture Channel
https://stream.example.test/live.m3u8?token=fixture-stream-token
"""
        val login=ProviderLogin("Fixture M3U","","","","https://playlist.example.test/list.m3u?auth=fixture-login-token")
        val connected=ProviderRepository(vault){playlist}.connect(login)
        val file=java.io.File(org.robolectric.RuntimeEnvironment.getApplication().noBackupFilesDir,"provider-v1/state")
        val disk=file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(disk.contains("fixture-login-token"));assertFalse(disk.contains("fixture-stream-token"))
        val reopened=ProviderRepository(vault)
        assertEquals(login,reopened.login())
        assertEquals(connected,reopened.cached())
        assertEquals("https://playlist.example.test/list.m3u?auth=fixture-login-token",reopened.login()!!.m3uUrl)
    }

    @Test fun refreshDoesNotBlockZappingAndClearCancelsPublication() {
        val vault = fixtureVault().also { it.clear() }
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        var block = false
        val repo = ProviderRepository(vault) {
            if (block) { entered.countDown(); check(release.await(5, java.util.concurrent.TimeUnit.SECONDS)) }
            "#EXTM3U\n#EXTINF:-1,Fixture\nhttps://example.test/stream?token=fake"
        }
        val entry = repo.connect(ProviderLogin("Chosen Name", "", m3uUrl = "https://example.test/list")).entries.first()
        block = true
        val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val refresh = executor.submit<Boolean> { try { repo.refresh(); false } catch (_: IllegalStateException) { true } }
            assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
            val zap = executor.submit<String> { repo.streamUrl(entry) }
            assertEquals(entry.directUrl, zap.get(1, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals("Chosen Name", repo.cached()!!.name)
            assertFalse(entry.toString().contains("token"))
            repo.clear()
            release.countDown()
            assertTrue(refresh.get(3, java.util.concurrent.TimeUnit.SECONDS))
            assertNull(repo.cached())
            assertNull(ProviderRepository(vault).login())
        } finally { release.countDown(); executor.shutdownNow() }
    }

    @Test fun vaultUsesRandomNonceAndAuthenticatesFileIdentity() {
        val vault = fixtureVault().also { it.clear() }
        val directory = java.io.File(org.robolectric.RuntimeEnvironment.getApplication().noBackupFilesDir, "provider-v1")
        vault.write("sample", "private fixture")
        val first = java.io.File(directory, "sample").readBytes()
        assertEquals("private fixture", vault.read("sample"))
        vault.write("sample", "private fixture")
        val second = java.io.File(directory, "sample").readBytes()
        assertFalse(first.contentEquals(second))
        java.io.File(directory, "swapped").writeBytes(second)
        rejects { vault.read("swapped") }
        vault.clear()
    }
    @Test fun rejectedConnectionKeepsPreviouslySavedAccount() {
        val vault = fixtureVault().also { it.clear() }
        ProviderRepository(vault) { "#EXTM3U\n#EXTINF:-1,Fixture\nhttps://example.test/live" }
            .connect(ProviderLogin("My List", "", m3uUrl = "https://example.test/list"))
        val rejected = ProviderRepository(vault) { """{"user_info":{"auth":0,"status":"Disabled"}}""" }
        rejects { rejected.connect(ProviderLogin("Rejected", "https://example.test", "fake", "fake")) }
        assertEquals("My List", rejected.login()!!.name)
        assertEquals("My List", rejected.cached()!!.name)
    }

    @Test fun streamedLargeCatalogueUsesEncryptedChunksAndLazyLogin() {
        val vault = fixtureVault().also { it.clear() }
        val catalogue = org.json.JSONArray()
        repeat(18000) { i ->
            catalogue.put(JSONObject().put("stream_id", i).put("name", "Fixture " + "x".repeat(220))
                .put("category_id", "7").put("unused_nested", JSONObject().put("ignored", "value")))
        }
        val body = catalogue.toString()
        val repo = ProviderRepository(vault) { url ->
            when {
                url.contains("get_live_streams") -> body
                url.contains("get_live_categories") -> """[{"category_id":"7","category_name":"Large fixture"}]"""
                url.contains("action=") -> "[]"
                else -> """{"user_info":{"auth":1,"status":"Active"}}"""
            }
        }
        val snapshot = repo.connect(ProviderLogin("Large Fixture", "https://example.test", "fake", "fake"))
        assertEquals(18000, snapshot.entries.size)
        val state = JSONObject(vault.read("state")!!)
        assertFalse(state.has("snapshot"))
        assertTrue(state.getJSONArray("chunks").length() > 1)
        val chunkNames = state.getJSONArray("chunks")
        val directory = java.io.File(org.robolectric.RuntimeEnvironment.getApplication().noBackupFilesDir, "provider-v1")
        for (i in 0 until chunkNames.length()) {
            val filename = chunkNames.getJSONObject(i).getString("file")
            assertTrue(java.io.File(directory, filename).length() <= 2L * 1024 * 1024)
        }
        assertEquals(snapshot, ProviderRepository(vault).cached())
        val firstChunk = chunkNames.getJSONObject(0).getString("file")
        val reopened = ProviderRepository(vault)
        // A broken catalogue must not make credential reads or zapping deserialize the catalogue.
        vault.delete(firstChunk)
        assertEquals("fake", reopened.login()!!.username)
        assertTrue(reopened.streamUrl(snapshot.entries.first()).contains("/live/"))
        rejects { reopened.cached() }
        repo.clear()
    }

    @Test fun streamsActualAccountScaleWithoutBuildingWholeJsonResponse() {
        val vault = fixtureVault().also { it.clear() }
        val repository = ProviderRepository(vault)
        val total = 290851
        // Generated incrementally, exceeds the real 88,782,114-byte response with no giant String.
        val row = """{"stream_id":"8","name":"Fixture","category_id":"7","unused":{"padding":"PLACEHOLDER"}}"""
            .replace("PLACEHOLDER", "x".repeat(280))
        var nextRow = 0
        var pending = "["
        var offset = 0
        var emitted = 0L
        val source = object : java.io.Reader() {
            override fun read(buffer: CharArray, start: Int, length: Int): Int {
                if (length == 0) return 0
                if (offset == pending.length) {
                    if (nextRow < total) {
                        pending = (if (nextRow++ == 0) "" else ",") + row
                    } else if (nextRow++ == total) pending = "]" else return -1
                    offset = 0
                }
                val n = minOf(length, pending.length - offset)
                pending.toCharArray(buffer, start, offset, offset + n)
                offset += n; emitted += n
                return n
            }
            override fun close() {}
        }
        var parsed = 0
        android.util.JsonReader(source).use { reader ->
            repository.readRows(reader) { objectRow ->
                parsed++
                assertFalse(objectRow.has("unused"))
            }
        }
        assertEquals(total, parsed)
        assertTrue(emitted > 88782114L)
        vault.clear()
    }
    @Test fun panelStartupBoundsThousandsOfCategoriesAndRetainsLazyCacheOnRefresh() {
        val vault = fixtureVault().also { it.clear() }
        val requests = mutableListOf<String>()
        val categories = (1..900).joinToString(",", "[", "]") {
            """{"category_id":"$it","category_name":"Fixture"}"""
        }
        val repo = ProviderRepository(vault) { url ->
            requests += url
            when {
                url.contains("categories") -> categories
                url.contains("action=") -> {
                    val id = url.substringAfterLast("category_id=")
                    """[{"stream_id":$id,"series_id":$id,"category_id":"$id","category_ids":[$id],"name":"Fixture"}]"""
                }
                else -> """{"user_info":{"auth":1,"status":"Active"}}"""
            }
        }
        val login = ProviderLogin("Panel","https://example.test","u","p")
        val snapshot = repo.prepareConnect(login,loadAllCategories=false)()
        assertEquals(2700,snapshot.categories.size)
        assertEquals(5,requests.size) // auth, three metadata requests, first live category
        assertEquals(1,snapshot.entries.size)
        assertEquals(setOf("1"),snapshot.entries.single().categoryIds)
        repo.loadCategory("movie","2")
        repo.loadCategory("series","3")
        requests.clear()
        val refreshed=repo.refresh(loadAllCategories=false)
        assertEquals(5,requests.size)
        assertEquals(setOf("live","movie","series"),refreshed.entries.map { it.kind }.toSet())
        assertEquals(refreshed,ProviderRepository(vault).cached())
        repo.clear()
    }

}

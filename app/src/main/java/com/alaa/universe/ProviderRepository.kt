package com.alaa.universe

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest

data class ProviderLogin(val name: String, val server: String, val username: String = "", val password: String = "", val m3uUrl: String = "", val allowHttp: Boolean = false) {
    override fun toString() = "ProviderLogin(redacted)"
}
data class MediaEntry(val id: String, val name: String, val categoryId: String, val kind: String, val icon: String = "", val extension: String = "mp4", val directUrl: String = "", val season: Int = 0, val plot: String = "", val categoryIds: Set<String> = setOf(categoryId), val releaseYear: Int? = null, val addedTimestamp: Long? = null, val viewCount: Long? = null, val rating: Double? = null, val durationSeconds: Long? = null, val parentSeriesId: String = "", val episodeNumber: Int? = null) {
    override fun toString() = "MediaEntry(redacted)"
}
data class MediaCategory(val id: String, val name: String, val kind: String)
data class EpgProgram(val title:String,val description:String,val startTimestamp:Long?,val endTimestamp:Long?)
data class ProviderSnapshot(val name: String, val expires: Long?, val entries: List<MediaEntry>, val categories: List<MediaCategory>, val updated: Long = System.currentTimeMillis()) {
    /** Expiry is Unix seconds, as supplied by Xtream. Null means unknown/unlimited, not expired. */
    fun daysLeft(nowMillis: Long = System.currentTimeMillis()): Long? =
        expires?.let { ((it - nowMillis / 1000).coerceAtLeast(0) + 86399) / 86400 }
    fun toJson(): JSONObject = JSONObject().put("name", name).put("expires", expires ?: JSONObject.NULL)
        .put("updated", updated).put("entries", JSONArray(entries.map { entryJson(it) }))
        .put("categories", JSONArray(categories.map { JSONObject().put("id", it.id).put("name", it.name).put("kind", it.kind) }))
    companion object {
        fun fromJson(j: JSONObject) = ProviderSnapshot(j.getString("name"), if (j.isNull("expires")) null else j.getLong("expires"),
            objects(j.getJSONArray("entries")).map { entryFromJson(it) },
            objects(j.getJSONArray("categories")).map { MediaCategory(it.getString("id"), it.getString("name"), it.getString("kind")) }, j.getLong("updated"))
    }
}
private fun objects(a: JSONArray): List<JSONObject> = (0 until a.length()).map { a.getJSONObject(it) }
private fun entryJson(e: MediaEntry) = JSONObject().put("id", e.id).put("name", e.name).put("categoryId", e.categoryId)
    .put("kind", e.kind).put("icon", e.icon).put("extension", e.extension).put("directUrl", e.directUrl).put("season", e.season).put("plot", e.plot).put("categoryIds", JSONArray(e.categoryIds.toList()))
    .put("releaseYear",e.releaseYear?:JSONObject.NULL).put("addedTimestamp",e.addedTimestamp?:JSONObject.NULL).put("viewCount",e.viewCount?:JSONObject.NULL)
    .put("rating",e.rating?:JSONObject.NULL).put("durationSeconds",e.durationSeconds?:JSONObject.NULL)
    .put("parentSeriesId", e.parentSeriesId).put("episodeNumber", e.episodeNumber ?: JSONObject.NULL)
private fun entryFromJson(j: JSONObject) = MediaEntry(j.getString("id"), j.getString("name"), j.getString("categoryId"), j.getString("kind"),
    j.optString("icon"), j.optString("extension", "mp4"), j.optString("directUrl"), j.optInt("season"), j.optString("plot"), j.optJSONArray("categoryIds")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: setOf(j.getString("categoryId")),
    j.optInt("releaseYear").takeIf{j.has("releaseYear")&&!j.isNull("releaseYear")},
    j.optLong("addedTimestamp").takeIf{j.has("addedTimestamp")&&!j.isNull("addedTimestamp")},
    j.optLong("viewCount").takeIf{j.has("viewCount")&&!j.isNull("viewCount")},
    j.optDouble("rating").takeIf{j.has("rating")&&!j.isNull("rating")},
    j.optLong("durationSeconds").takeIf{j.has("durationSeconds")&&!j.isNull("durationSeconds")}, j.optString("parentSeriesId"),
    j.optInt("episodeNumber").takeIf { j.has("episodeNumber") && !j.isNull("episodeNumber") })

/** Blocking API. Call on an IO worker, never the Android main thread. No network response is logged. */
class ProviderRepository internal constructor(private val vault: CredentialVault, private val testFetch: ((String) -> String)? = null) {
    constructor(context: Context) : this(CredentialVault(context.applicationContext))
    private val stateLock = Any()
    @Volatile internal var progress:String="Ready"; private set
    @Volatile private var operationDeadline=Long.MAX_VALUE
    internal fun cancelConnect() { operationDeadline=0L }
    @Volatile private var operationTimeoutSeconds=90L
    private fun checkDeadline() { if(System.nanoTime()>operationDeadline) throw ProviderFailure("Connection timed out after $operationTimeoutSeconds seconds. Please retry.") }

    // UI indexes are valid only for this exact visibility epoch. Changes invalidate before IO.
    @Volatile internal var visibilityRevision = 0L; private set
    internal data class Visibility(val revision: Long, val policy: CategoryPolicy?, val hidden: Map<String, Set<String>>, val memberships: Map<String, Set<String>>) {
        private fun hiddenType(kind: String) = when(kind) { "movie" -> "vod"; "episode" -> "series"; else -> kind }
        fun allows(entry: MediaEntry): Boolean {
            val ids = entry.categoryIds + memberships[entry.kind+":"+entry.id].orEmpty()
            if (policy?.allows(entry.kind, ids) == false) return false
            return ids.none { it in hidden[hiddenType(entry.kind)].orEmpty() }
        }
        fun allowsCategory(kind: String, id: String): Boolean {
            if (policy?.allows(kind, listOf(id)) == false) return false
            return id !in hidden[hiddenType(kind)].orEmpty()
        }
    }
    internal fun visibility(): Visibility = synchronized(stateLock) {
        ensureLoaded(); Visibility(visibilityRevision, policy, hiddenLocal.mapValues { it.value.keys.toSet() }, memberships.toMap())
    }
    private var initialized = false
    private var manifest: JSONObject? = null
    private var activeLogin: ProviderLogin? = null
    private var activeSnapshot: ProviderSnapshot? = null
    private var generation = 0L
    private var policy: CategoryPolicy? = null
    // Payload-free ownership tombstones prevent refresh from resurrecting shared hidden items.
    private var memberships = linkedMapOf<String,Set<String>>()
    // Local hides (long-press > Hide): id -> display name, keyed by panel type live/vod/series.
    private var hiddenLocal: Map<String, Map<String, String>> = emptyMap()
    private fun memberKey(e:MediaEntry)=e.kind+":"+e.id
    private val connections = mutableSetOf<HttpURLConnection>()
    private fun invalidate() { ++generation; connections.toList().forEach { it.disconnect() }; connections.clear() }
    internal fun categoryPolicy(): CategoryPolicy? = synchronized(stateLock) { ensureLoaded(); policy }
    private fun hiddenType(kind: String) = when(kind) { "movie" -> "vod"; "episode" -> "series"; else -> kind }
    internal fun isVisible(entry: MediaEntry): Boolean = synchronized(stateLock) {
        ensureLoaded(); val ids = entry.categoryIds+memberships[memberKey(entry)].orEmpty()
        policy?.allows(entry.kind, ids) != false && ids.none { it in hiddenLocal[hiddenType(entry.kind)].orEmpty() }
    }
    private fun checkTicket(ticket: Long) = synchronized(stateLock) { check(ticket == generation) }
    private fun allowed(kind: String, ids: Collection<String>, ticket: Long): Boolean = synchronized(stateLock) {
        check(ticket == generation); policy?.allows(kind, ids) != false && ids.none { it in hiddenLocal[hiddenType(kind)].orEmpty() }
    }
    internal fun hiddenLocalSnapshot(): Map<String, Map<String, String>> = synchronized(stateLock) { ensureLoaded(); hiddenLocal.mapValues { it.value.toMap() } }
    internal fun isHiddenCategory(kind: String, id: String): Boolean = synchronized(stateLock) { ensureLoaded(); hiddenLocal[hiddenType(kind)]?.containsKey(id) == true }
    private fun hiddenLocalToJson(): String {
        val j = JSONObject()
        for (k in listOf("live","vod","series")) {
            val o = JSONObject()
            hiddenLocal[k]?.forEach { (id, name) -> o.put(id, name) }
            j.put(k, o)
        }
        return j.toString()
    }
    private fun persistHiddenLocalLocked() { vault.write("hidden-local", hiddenLocalToJson()) }
    internal fun hideCategory(kind: String, id: String, name: String): Boolean = safe { synchronized(stateLock) {
        ensureLoaded()
        if (id.isBlank() || id == "favorites" || id == "recent") return@synchronized false
        val t = hiddenType(kind)
        if (hiddenLocal[t]?.containsKey(id) == true) return@synchronized false
        val before = cached()
        ++visibilityRevision
        val next = hiddenLocal.toMutableMap()
        val m = LinkedHashMap(hiddenLocal[t].orEmpty()); m[id] = name.ifBlank { id }; next[t] = m
        hiddenLocal = next
        persistHiddenLocalLocked()
        invalidate()
        vault.deletePrefix("episodes_")
        if (before != null && activeLogin != null) {
            val cleanHidden = hiddenLocal
            val clean = before.copy(
                entries = filterEntries(before.entries) { (policy?.allows(it.kind, it.categoryIds) != false) && it.categoryIds.none { cid -> cid in cleanHidden[hiddenType(it.kind)].orEmpty() } },
                categories = before.categories.filter { (policy?.allows(it.kind, listOf(it.id)) != false) && it.id !in cleanHidden[hiddenType(it.kind)].orEmpty() })
            persist(activeLogin!!, clean, generation)
        } else {
            activeSnapshot = null
        }
        true
    } }
    internal fun unhideCategory(kind: String, id: String): Boolean = safe { synchronized(stateLock) {
        ensureLoaded()
        val t = hiddenType(kind)
        if (hiddenLocal[t]?.containsKey(id) != true) return@synchronized false
        ++visibilityRevision
        val next = hiddenLocal.toMutableMap()
        val m = LinkedHashMap(hiddenLocal[t].orEmpty()); m.remove(id); next[t] = m
        hiddenLocal = next
        persistHiddenLocalLocked()
        invalidate()
        vault.deletePrefix("episodes_")
        activeSnapshot = null
        true
    } }
    internal fun hiddenCategoriesForSettings(): Map<String, List<Pair<String, String>>> = synchronized(stateLock) {
        ensureLoaded(); hiddenLocal.mapValues { (_, m) -> m.entries.map { it.key to it.value }.sortedBy { it.second } }
    }
    /** Serial reconciliation precedes every cache read/publication and invalidates ALL stale jobs. */
    internal fun applyCategoryPolicy(next: CategoryPolicy): Boolean = safe { synchronized(stateLock) {
        ensureLoaded()
        if (policy == next) return@synchronized false
        ++visibilityRevision
        val old = policy
        val sameScope = old?.scope == next.scope
        val snapshot = if (sameScope || old == null) cached() else null
        invalidate()
        // Remove episodes even when not present in the open screen; payload membership is inherited.
        vault.deletePrefix("episodes_")
        policy = next
        // Durable policy FIRST. A crash cannot restore a more permissive old catalogue.
        vault.write("category-policy", next.toJson().toString())
        if (!sameScope && (old != null || manifest != null)) {
            vault.delete("state"); vault.deletePrefix("catalog_")
            manifest = null; activeSnapshot = null; activeLogin = null
            memberships.clear();vault.delete("category-memberships")
        } else if (snapshot != null && activeLogin != null) {
            val clean = snapshot.copy(entries = filterEntries(snapshot.entries) { next.allows(it.kind, it.categoryIds) },
                categories = snapshot.categories.filter { next.allows(it.kind, listOf(it.id)) })
            persist(activeLogin!!, clean, generation)
        }
        true
    } }
    /** Malformed/unknown policy can retain ONLY a known policy for this exact identity/subscription. */
    internal fun hasCompatiblePolicy(device: String, playlist: String, provider: String?): Boolean = synchronized(stateLock) {
        ensureLoaded(); policy?.let { it.device == device && it.playlist == playlist && (provider == null || it.provider == provider) } == true
    }
    private fun ensureLoaded() {
        if (initialized) return
        policy = vault.read("category-policy")?.let { CategoryPolicy.restore(JSONObject(it)) }
        hiddenLocal = runCatching {
            val raw = vault.read("hidden-local") ?: return@runCatching emptyMap<String, Map<String, String>>()
            val j = JSONObject(raw)
            listOf("live", "vod", "series").associateWith { k ->
                val o = j.optJSONObject(k)
                if (o == null) emptyMap<String, String>() else {
                    val m = linkedMapOf<String, String>()
                    val names = o.names()
                    if (names != null) for (i in 0 until names.length()) { val cid = names.getString(i); m[cid] = o.optString(cid, cid) }
                    m
                }
            }
        }.getOrDefault(emptyMap())
        memberships = linkedMapOf()
        vault.read("category-memberships")?.let { raw ->
            val record=JSONObject(raw)
            val scope=record.optJSONArray("scope")
            val expected=policy?.scope.orEmpty()
            if(scope!=null && (0 until scope.length()).map{scope.getString(it)}==expected) {
                val rows=record.getJSONObject("rows")
                for(k in rows.keys()) { val a=rows.getJSONArray(k);memberships[k]=(0 until a.length()).map{a.getString(it)}.toSet() }
            } else vault.delete("category-memberships")
        }
        val state = vault.read("state")?.let { JSONObject(it) }
        val l = state?.getJSONObject("login")
        activeLogin = l?.let { ProviderLogin(it.getString("name"), it.getString("server"), it.optString("username"),
            it.optString("password"), it.optString("m3uUrl"), it.optBoolean("allowHttp")) }
        val previousPolicy=state?.optString("policyKey")?.takeIf { it.isNotBlank() }?.let { CategoryPolicy.restore(JSONObject(it)) }
        if (policy!=null && state!=null && (previousPolicy==null || policy!!.scope!=previousPolicy.scope)) {
            // Recover a crash after a scope-changing policy write but before old subscription removal.
            vault.delete("state");vault.deletePrefix("catalog_");vault.deletePrefix("episodes_")
            activeLogin=null;manifest=null;memberships.clear();vault.delete("category-memberships")
        } else manifest = state
        // Login must not deserialize the catalogue. The snapshot is loaded lazily by cached().
        initialized = true
    }
    fun login(): ProviderLogin? = safe { synchronized(stateLock) { ensureLoaded(); activeLogin } }
    /** A get.php source may have been resolved to Xtream without changing its assignment. */
    internal fun matchesLogin(incoming: ProviderLogin): Boolean {
        val active = login() ?: return false
        val normalized = incoming.copy(name = incoming.name.trim().ifBlank {
            validatedUrl(incoming.m3uUrl.ifBlank { incoming.server }, incoming.allowHttp).host
        })
        return active == normalized || normalized.m3uUrl.isNotBlank() && active == xtreamFormFromM3u(normalized)
    }
    private fun filterEntries(entries: List<MediaEntry>, allows: (MediaEntry) -> Boolean): List<MediaEntry> {
        if (entries !is PackedM3uEntries) return entries.filter(allows)
        val packed = PackedM3uEntries.Builder()
        for (entry in entries) if (allows(entry)) {
            packed.add(entry.id, entry.name, entry.categoryId, entry.kind, entry.icon, entry.directUrl,
                entry.parentSeriesId, entry.season, entry.episodeNumber)
        }
        return packed.finish()
    }
    fun cached(): ProviderSnapshot? = safe { synchronized(stateLock) {
        ensureLoaded()
        if (activeSnapshot == null) manifest?.let { state ->
            activeSnapshot = if (state.has("snapshot")) ProviderSnapshot.fromJson(state.getJSONObject("snapshot")) else {
                val entries: List<MediaEntry> = if (state.optString("format") == "m3u-packed-1") {
                    var retained = 0L
                    val blocks = ArrayList<PackedM3uEntries.Block>()
                    for (row in objects(state.getJSONArray("chunks"))) {
                        val bytes = vault.readBytes(row.getString("file")) ?: error("Missing catalogue chunk.")
                        java.io.DataInputStream(bytes.inputStream()).use { input ->
                            while (input.available() > 0) {
                                val count = input.readInt()
                                val length = input.readInt()
                                check(length in 1..input.available())
                                retained += length
                                PackedM3uEntries.checkBudget(retained)
                                val block = PackedM3uEntries.Block(count, ByteArray(length).also { input.readFully(it) })
                                PackedM3uEntries.checkBlock(block)
                                blocks.add(block)
                            }
                        }
                    }
                    PackedM3uEntries(blocks)
                } else {
                    val packed = if (activeLogin?.m3uUrl?.isNotBlank() == true) PackedM3uEntries.Builder() else null
                    val rows = ArrayList<MediaEntry>()
                    for (chunk in objects(state.getJSONArray("chunks"))) {
                        val plaintext = vault.read(chunk.getString("file")) ?: error("Missing catalogue chunk.")
                        JsonReader(java.io.StringReader(plaintext)).use { reader ->
                            readCachedEntries(reader) { item ->
                                if (packed != null) packed.add(item.id, item.name, item.categoryId, item.kind, item.icon, item.directUrl, item.parentSeriesId, item.season, item.episodeNumber)
                                else rows.add(item)
                            }
                        }
                    }
                    packed?.finish() ?: rows
                }
                ProviderSnapshot(state.getString("name"), if (state.isNull("expires")) null else state.getLong("expires"), entries,
                    objects(state.getJSONArray("categories")).map { MediaCategory(it.getString("id"), it.getString("name"), it.getString("kind")) }, state.getLong("updated"))
            }
        }
        activeSnapshot = activeSnapshot?.let { snap ->
            val p = policy?.takeIf { it.hasHides }
            if (p == null && hiddenLocal.values.none { it.isNotEmpty() }) snap else snap.copy(
                entries = filterEntries(snap.entries) { (p?.allows(it.kind, it.categoryIds) != false) && it.categoryIds.none { cid -> cid in hiddenLocal[hiddenType(it.kind)].orEmpty() } },
                categories = snap.categories.filter { (p?.allows(it.kind, listOf(it.id)) != false) && it.id !in hiddenLocal[hiddenType(it.kind)].orEmpty() })
        }
        // Recover an interrupted policy rewrite before exposing any old disk payload.
        if (policy != null && activeSnapshot != null && activeLogin != null && manifest?.optString("policyKey") != policy!!.toJson().toString()) {
            vault.deletePrefix("episodes_")
            persist(activeLogin!!, activeSnapshot!!, generation)
        }
        activeSnapshot
    } }
    fun connect(login: ProviderLogin): ProviderSnapshot = prepareConnect(login).invoke()
    internal fun prepareConnect(login: ProviderLogin, loadAllCategories: Boolean = true, fullCatalogue: Boolean = false): () -> ProviderSnapshot = safe {
        validateLogin(login)
        operationTimeoutSeconds=if (login.m3uUrl.isNotBlank() || fullCatalogue) 600L else 90L
        operationDeadline=System.nanoTime()+operationTimeoutSeconds*1_000_000_000L;progress="Starting connection…"
        val normalized = login.copy(name = login.name.trim().ifBlank {
            validatedUrl(login.m3uUrl.ifBlank { login.server }, login.allowHttp).host
        })
        val ticket = synchronized(stateLock) { ensureLoaded(); ++generation }
        val operation: () -> ProviderSnapshot = {
            try { safe { loadAndPublish(normalized, ticket, loadAllCategories, fullCatalogue) } }
            finally { synchronized(stateLock) { if (ticket == generation) operationDeadline = Long.MAX_VALUE } }
        }
        operation
    }
    private fun loadAndPublish(login: ProviderLogin, ticket: Long, loadAllCategories: Boolean = true, fullCatalogue: Boolean = false): ProviderSnapshot {
        operationTimeoutSeconds=if (login.m3uUrl.isNotBlank() || fullCatalogue) 600L else 90L
        operationDeadline=System.nanoTime()+operationTimeoutSeconds*1_000_000_000L
        var resolvedLogin = login
        val result = if (login.m3uUrl.isNotBlank()) {
            try { loadM3u(login, ticket) }
            catch (failure: ProviderHttpFailure) {
                // Only the provider-specific playlist refusal can switch protocols. Authentication
                // failures, arbitrary playlist URLs and malformed credentials never trigger probes.
                val xtream = if (failure.status == 884) xtreamFormFromM3u(login) else null
                if (xtream == null) throw failure
                checkTicket(ticket); checkDeadline()
                resolvedLogin = xtream
                loadXtream(xtream, ticket, loadAllCategories, fullCatalogue)
            }
        } else loadXtream(login, ticket, loadAllCategories, fullCatalogue)
        checkDeadline();progress="Saving "+result.entries.size+" channels…"
        persist(resolvedLogin, result, ticket)
        progress="Ready · "+result.entries.size+" channels"
        return result
    }
    private fun persist(login: ProviderLogin, result: ProviderSnapshot, ticket: Long) {
        val prefix = "catalog_" + java.util.UUID.randomUUID().toString().replace("-", "")
        val chunks = JSONArray()
        val staged = mutableListOf<String>()
        var committed = false
        try {
            val packed = result.entries as? PackedM3uEntries
            if (packed != null) {
                // Group several independently decodable blocks per encrypted file; avoid hundreds of fsyncs.
                val data = java.io.ByteArrayOutputStream(1024 * 1024)
                val output = java.io.DataOutputStream(data)
                fun flushPacked() {
                    if (data.size() == 0) return
                    checkDeadline()
                    val file = prefix + "_" + staged.size
                    staged += file
                    synchronized(stateLock) {
                        check(ticket == generation)
                        vault.writeBytes(file, data.toByteArray())
                    }
                    chunks.put(JSONObject().put("file", file))
                    data.reset()
                }
                packed.forEachBlock { block ->
                    if (data.size() + 8 + block.bytes.size > 1024 * 1024) flushPacked()
                    output.writeInt(block.count); output.writeInt(block.bytes.size); output.write(block.bytes)
                }
                flushPacked()
            } else {
                // Serialize one bounded chunk at a time, never build a JSON tree for the entire account.
                var chunk = JSONArray()
                var bytes = 2
                fun flush() {
                    if (chunk.length() == 0) return
                    val file = prefix + "_" + staged.size
                    synchronized(stateLock) {
                        check(ticket == generation)
                        vault.write(file, chunk.toString())
                    }
                    staged += file
                    chunks.put(JSONObject().put("file", file))
                    chunk = JSONArray(); bytes = 2
                }
                for (entry in result.entries) {
                    checkDeadline()
                    val row = entryJson(entry)
                    val size = row.toString().toByteArray(Charsets.UTF_8).size + 1
                    require(size < 2 * 1024 * 1024 - 64)
                    if (bytes + size > 2 * 1024 * 1024 - 64) flush()
                    chunk.put(row); bytes += size
                }
                flush()
            }
            val state = JSONObject().put("login", JSONObject().put("name", login.name).put("server", login.server)
                .put("username", login.username).put("password", login.password).put("m3uUrl", login.m3uUrl).put("allowHttp", login.allowHttp))
                .put("name", result.name).put("expires", result.expires ?: JSONObject.NULL).put("updated", result.updated)
                .put("policyKey", policy?.toJson()?.toString() ?: "")
                .put("format", if (packed != null) "m3u-packed-1" else "json-chunks").put("chunks", chunks).put("categories", JSONArray(result.categories.map {
                    JSONObject().put("id", it.id).put("name", it.name).put("kind", it.kind)
                }))
            synchronized(stateLock) {
                check(ticket == generation) { "Provider changed while loading." }
                val old = manifest?.optJSONArray("chunks")
                vault.write("state", state.toString()) // Sole atomic commit point.
                committed = true
                manifest = state; activeLogin = login; activeSnapshot = result; initialized = true
                if (old != null) for (i in 0 until old.length()) runCatching { vault.delete(old.getJSONObject(i).getString("file")) }
            }
        } finally {
            // A failed or cancelled transaction never replaces the previous state.
            if (!committed) staged.forEach { runCatching { vault.delete(it) } }
        }
    }
    fun refresh(loadAllCategories: Boolean = true, fullCatalogue: Boolean = false): ProviderSnapshot = safe {
        val request = synchronized(stateLock) {
            ensureLoaded()
            (activeLogin ?: error("Connect a provider first.")) to ++generation
        }
        loadAndPublish(request.first, request.second, loadAllCategories, fullCatalogue)
    }
    fun cachedEpisodes(series: MediaEntry): List<MediaEntry> {
        val ticket = synchronized(stateLock) {
            ensureLoaded()
            if (!isVisible(series)) return emptyList()
            val login = activeLogin ?: return emptyList()
            if (login.m3uUrl.isBlank()) {
                return vault.read(episodeKey(login, series))?.let { objects(JSONArray(it)).map { j -> entryFromJson(j) }.filter { isVisible(it) } } ?: emptyList()
            }
            generation
        }
        return m3uEpisodes(series, ticket)
    }
    // Scan the compact catalogue on the worker, retaining only the selected show's episodes.
    private fun m3uEpisodes(series: MediaEntry, ticket: Long): List<MediaEntry> {
        val (rows, visibility) = synchronized(stateLock) {
            checkTicket(ticket); check(isVisible(series))
            (cached()?.entries ?: return emptyList()) to visibility()
        }
        val result = rows.asSequence().filter { it.kind == "episode" && it.parentSeriesId == series.id && visibility.allows(it) }
            .distinctBy { it.id }.sortedWith(compareBy({ it.season }, { it.episodeNumber ?: Int.MAX_VALUE })).toList()
        checkTicket(ticket)
        return result
    }
    /** Explicit network refresh for Xtream; M3U episodes come from the imported catalogue. */
    fun episodes(series: MediaEntry): List<MediaEntry> = prepareEpisodes(series).invoke()
    internal fun prepareEpisodes(series: MediaEntry): () -> List<MediaEntry> = safe {
        require(series.kind == "series") { "Select a series." }
        val request = synchronized(stateLock) { ensureLoaded(); (activeLogin ?: error("Connect a provider first.")) to generation }
        val l = request.first
        check(allowed(series.kind, series.categoryIds, request.second) && isVisible(series))
        if (l.m3uUrl.isNotBlank()) return@safe { safe { m3uEpisodes(series, request.second) } }
        val operation: () -> List<MediaEntry> = { safe {
        checkTicket(request.second)
        val response = JSONObject(fetch(api(l, "get_series_info", "series_id" to series.id), l, request.second))
        val seasons = response.optJSONObject("episodes") ?: error("Provider returned no episode catalogue.")
        val episodes = mutableListOf<MediaEntry>()
        for (key in seasons.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }) {
            val rows = seasons.optJSONArray(key) ?: continue
            for (row in objects(rows)) {
                val info = row.optJSONObject("info")
                episodes += MediaEntry(row.get("id").toString(), row.optString("title", "Episode"), series.categoryId, "episode",
                    info?.optString("movie_image") ?: series.icon, extension(row.optString("container_extension", "mp4")),
                    season = row.optInt("season", key.toIntOrNull() ?: 0), plot = info?.optString("plot") ?: "", categoryIds = series.categoryIds)
            }
        }
        val serialized = JSONArray(episodes.map { entryJson(it) }).toString()
        synchronized(stateLock) {
            check(generation == request.second) { "Provider changed while loading." }
            vault.write(episodeKey(l, series), serialized)
        }
        episodes
        } }
        operation
    }
    internal fun prepareEpg(entry:MediaEntry):()->List<EpgProgram> = safe {
        require(entry.kind=="live") { "Program guide is only available for live channels." }
        val request=synchronized(stateLock){ensureLoaded();(activeLogin?:error("Connect a provider first.")) to generation}
        val login=request.first;val ticket=request.second
        require(login.m3uUrl.isBlank()) { "This M3U source does not provide a program guide." }
        check(isVisible(entry)) { "Channel is no longer available." }
        val operation:()->List<EpgProgram> = { safe {
            checkTicket(ticket)
            val json=JSONObject(fetch(api(login,"get_short_epg","stream_id" to entry.id)+"&limit=10",login,ticket))
            val rows=json.optJSONArray("epg_listings")?:return@safe emptyList()
            fun decoded(raw:String):String=runCatching{String(java.util.Base64.getDecoder().decode(raw),Charsets.UTF_8)}.getOrDefault(raw).ifBlank{raw}
            (0 until rows.length()).mapNotNull{i->
                val row=rows.optJSONObject(i)?:return@mapNotNull null
                val title=decoded(row.optString("title")).ifBlank{"برنامج"}
                val description=decoded(row.optString("description"))
                EpgProgram(title,description,row.optString("start_timestamp").toLongOrNull(),row.optString("stop_timestamp").toLongOrNull())
            }
        } }
        operation
    }
    // One-shot container-extension overrides from get_vod_info / error retry.
    private val vodExtensionOverrides = linkedMapOf<String, String>()
    internal fun effectiveExtension(entry: MediaEntry): String {
        val override = synchronized(stateLock) { vodExtensionOverrides[entry.kind + ":" + entry.id] }
        return extension(override ?: entry.extension)
    }
    internal fun rememberVodExtension(kind: String, id: String, ext: String) {
        if (kind != "movie" && kind != "episode") return
        val clean = ext.trim().lowercase().takeIf { Regex("[A-Za-z0-9]{1,10}").matches(it) } ?: return
        synchronized(stateLock) { vodExtensionOverrides[kind + ":" + id] = clean }
    }
    internal fun retryExtensionFor(entry: MediaEntry): String = if (effectiveExtension(entry) == "mp4") "mkv" else "mp4"
    internal fun mimeTypeForExtension(extRaw: String): String? = when (extRaw.trim().lowercase()) {
        "mp4", "m4v", "mov", "3gp", "3gpp" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "avi" -> "video/x-msvideo"
        "m3u8" -> "application/vnd.apple.mpegurl"
        "ts" -> null
        else -> null
    }
    internal fun mimeTypeFor(entry: MediaEntry): String? = mimeTypeForExtension(effectiveExtension(entry))
    data class VodInfo(val containerExtension: String?, val movieImage: String?, val plot: String?, val rating: Double?)
    internal fun parseVodInfo(body: String): VodInfo? = runCatching {
        val j = JSONObject(body)
        val info = j.optJSONObject("info") ?: j
        val extRaw = info.optString("container_extension", "").ifBlank { j.optString("container_extension", "") }
        val ext = extRaw.trim().lowercase().takeIf { Regex("[A-Za-z0-9]{1,10}").matches(it) }
        val image = info.optString("movie_image", "").ifBlank { j.optString("movie_image", "") }.ifBlank { null }
        val plot = info.optString("plot", "").ifBlank { j.optString("plot", "") }.ifBlank { null }
        val rating = info.optString("rating", "").ifBlank { j.optString("rating", "") }.toDoubleOrNull()
        VodInfo(ext, image, plot, rating)
    }.getOrNull()
    fun vodInfo(movie: MediaEntry): MediaEntry = prepareVodInfo(movie).invoke()
    internal fun prepareVodInfo(movie: MediaEntry): () -> MediaEntry = safe {
        require(movie.kind == "movie") { "VOD info is only available for movies." }
        val request = synchronized(stateLock) { ensureLoaded(); (activeLogin ?: error("Connect a provider first.")) to generation }
        val l = request.first
        check(allowed(movie.kind, movie.categoryIds, request.second) && isVisible(movie))
        require(l.m3uUrl.isBlank()) { "Playlist source has no VOD info." }
        val operation: () -> MediaEntry = { safe {
            checkTicket(request.second)
            val body = fetch(api(l, "get_vod_info", "vod_id" to movie.id), l, request.second)
            val info = parseVodInfo(body) ?: return@safe movie
            var out = movie
            if (info.containerExtension != null) {
                rememberVodExtension(movie.kind, movie.id, info.containerExtension)
                out = out.copy(extension = info.containerExtension)
            }
            if (!info.movieImage.isNullOrBlank() && info.movieImage != movie.icon) out = out.copy(icon = info.movieImage)
            if (!info.plot.isNullOrBlank() && info.plot != movie.plot) out = out.copy(plot = info.plot)
            if (info.rating != null && info.rating != movie.rating) out = out.copy(rating = info.rating)
            out
        } }
        operation
    }
    fun streamUrl(entry: MediaEntry): String = safe {
        check(isVisible(entry))
        val l = login() ?: error("Connect a provider first.")
        if (entry.directUrl.isNotBlank()) return@safe validatedUrl(entry.directUrl, l.allowHttp).toASCIIString()
        check(l.m3uUrl.isBlank()) { "Playlist stream URL is unavailable." }
        val type = when (entry.kind) { "live" -> "live"; "movie" -> "movie"; "episode" -> "series"; else -> error("Select an episode first.") }
        val ext = if (entry.kind == "live") "ts" else effectiveExtension(entry)
        base(l) + "/$type/" + encode(l.username) + "/" + encode(l.password) + "/" + encode(entry.id) + "." + ext
    }
    fun clear() = synchronized(stateLock) {
        ++visibilityRevision; invalidate(); vault.clear(); memberships.clear(); policy = null; hiddenLocal = emptyMap(); vodExtensionOverrides.clear(); activeLogin = null; activeSnapshot = null; manifest = null; initialized = true
    }

    private fun loadXtream(l: ProviderLogin, ticket: Long, loadAllCategories: Boolean, fullCatalogue: Boolean = false): ProviderSnapshot {
        checkDeadline(); progress="Connecting to server…"
        val user = validateAuth(JSONObject(fetch(api(l), l, ticket)))
        val categories = mutableListOf<MediaCategory>()
        val entries = mutableListOf<MediaEntry>()
        for ((kind, catAction, streamAction) in actions) {
            checkDeadline(); progress="Loading $kind categories…"
            val visible = mutableListOf<MediaCategory>()
            arrayRows(api(l, catAction), l, ticket) {
                val id = it.get("category_id").toString()
                require(Regex("[0-9]{1,64}").matches(id))
                // Immediately after get_*_categories, before scheduling any item work.
                if (allowed(kind, listOf(id), ticket)) visible += MediaCategory(id, it.optString("category_name", "Other"), kind)
            }
            categories += visible.distinctBy { it.id }
            if (loadAllCategories) for (category in visible.distinctBy { it.id }) entries += loadCategoryEntries(l, category, streamAction, ticket)
            else if (fullCatalogue) {
                // Full catalogue in three bulk calls (no category_id filter): each row carries
                // its own category_ids, so All is the whole library and every category counts
                // its own channels. A kind whose bulk call returns nothing falls back to the
                // first-category load for live; movies/series stay with on-demand category load.
                val bulk = loadBulkEntries(l, kind, streamAction, ticket)
                if (bulk.isNotEmpty()) entries += bulk
                else if (kind == "live") visible.distinctBy { it.id }.firstOrNull()?.let {
                    entries += loadCategoryEntries(l, it, streamAction, ticket)
                }
            }
        }
        if (!loadAllCategories && !fullCatalogue) {
            // Panel accounts can expose thousands of categories. Publish metadata and one
            // live category promptly; category-open already fetches the rest on demand.
            val previous = synchronized(stateLock) {
                checkTicket(ticket)
                if (activeLogin == l) cached() else null
            }
            val visible = categories.mapTo(HashSet()) { it.kind to it.id }
            entries += previous?.entries.orEmpty().filter {
                (it.kind to it.categoryId) in visible && allowed(it.kind, it.categoryIds, ticket)
            }
            val first = categories.firstOrNull { it.kind == "live" }
            if (first != null) {
                entries.removeAll { it.kind == first.kind && it.categoryId == first.id }
                entries += loadCategoryEntries(l, first, "get_live_streams", ticket)
            }
        }
        val expiry = user.optString("exp_date").toLongOrNull()?.takeIf { it > 0 }
        return ProviderSnapshot(l.name, expiry, mergeMemberships(entries,ticket).filter { allowed(it.kind,it.categoryIds,ticket) }, categories)
    }
    /** One bulk call for a whole kind (no category_id): rows are placed by their declared
     *  category_ids memberships. Blank/unknown memberships are never accepted. */
    private fun loadBulkEntries(l: ProviderLogin, kind: String, action: String, ticket: Long): List<MediaEntry> {
        checkDeadline(); progress="Loading all $kind content…"
        val rows = mutableListOf<MediaEntry>()
        arrayRows(api(l, action), l, ticket) { row ->
            val membership = row.optString("category_id")
            val rawIds = row.optJSONArray("category_ids")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                    ?.takeIf { it.isNotEmpty() }
            val ids = rawIds ?: setOf(membership)
            if (ids.none { it.isBlank() } && allowed(kind, ids, ticket)) rows += MediaEntry(
                    row.get(if (kind == "series") "series_id" else "stream_id").toString(), row.optString("name", "Untitled"),
                    membership.ifBlank { ids.first() }, kind, row.optString(if (kind == "series") "cover" else "stream_icon"),
                    extension(row.optString("container_extension", "mp4")), plot = row.optString("plot"), categoryIds = ids,
                    releaseYear = (row.optString("year").ifBlank{row.optString("releaseDate")}).take(4).toIntOrNull(),
                    addedTimestamp = row.optString("added").toLongOrNull(),
                    viewCount = row.optString("views").toLongOrNull(),
                    rating = row.optString("rating").toDoubleOrNull(),
                    durationSeconds = parseDurationSeconds(row.optString("duration_secs").ifBlank{row.optString("duration")}))
        }
        return rows
    }
    private fun loadCategoryEntries(l: ProviderLogin, category: MediaCategory, action: String, ticket: Long): List<MediaEntry> {
        checkDeadline(); progress="Loading " + category.kind + " channels…"
        require(category.id.isNotBlank())
        check(allowed(category.kind, listOf(category.id), ticket))
        val rows = mutableListOf<MediaEntry>()
        arrayRows(api(l, action, "category_id" to category.id), l, ticket) { row ->
            val membership = row.optString("category_id")
            val rawIds = row.optJSONArray("category_ids")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                    ?.takeIf { it.isNotEmpty() }
            // With a plural list, ids is that list; without one, the sole membership is the
            // primary id itself. A blank primary with no list means UNKNOWN (""), which can
            // never assert membership in a non-blank requested category.
            val ids = rawIds ?: setOf(membership)
            // Providers may ignore category_id, and a stream can be served from several
            // categories at once: accept a row only when it explicitly asserts membership
            // in the requested category (category.id inside category_ids, or the primary
            // equals it) and the primary, when present, is among the declared memberships.
            // Never accept other categories' rows, unknown/blank rows, or a bulk fallback.
            val assertsMembership = category.id in ids && (membership.isBlank() || membership in ids)
            if (!assertsMembership) {
                synchronized(stateLock) { checkTicket(ticket); vault.write("fullcatalog-" + category.kind, "true") }
            } else if (allowed(category.kind, ids, ticket)) rows += MediaEntry(
                    row.get(if (category.kind == "series") "series_id" else "stream_id").toString(), row.optString("name", "Untitled"),
                    membership.ifBlank { category.id }, category.kind, row.optString(if (category.kind == "series") "cover" else "stream_icon"),
                    extension(row.optString("container_extension", "mp4")), plot = row.optString("plot"), categoryIds = ids,
                    releaseYear = (row.optString("year").ifBlank{row.optString("releaseDate")}).take(4).toIntOrNull(),
                    addedTimestamp = row.optString("added").toLongOrNull(),
                    viewCount = row.optString("views").toLongOrNull(),
                    rating = row.optString("rating").toDoubleOrNull(),
                    durationSeconds = parseDurationSeconds(row.optString("duration_secs").ifBlank{row.optString("duration")}))
        }
        return rows
    }
    /** Reconcile metadata without fetching newly unhidden content. Fetch it only on category open. */
    internal fun refreshCategories(): ProviderSnapshot = safe {
        val request = synchronized(stateLock) { ensureLoaded(); (activeLogin ?: error("No provider")) to generation }
        val (l,ticket) = request
        val categories = mutableListOf<MediaCategory>()
        for ((kind,catAction,_) in actions) arrayRows(api(l,catAction),l,ticket) {
            val id = it.get("category_id").toString(); require(Regex("[0-9]{1,64}").matches(id))
            if (allowed(kind,listOf(id),ticket)) categories += MediaCategory(id,it.optString("category_name","Other"),kind)
        }
        synchronized(stateLock) {
            checkTicket(ticket)
            val old = cached() ?: ProviderSnapshot(l.name,null,emptyList(),emptyList())
            val next = old.copy(categories=categories.distinctBy { it.kind to it.id })
            persist(l,next,ticket); next
        }
    }
    internal fun loadCategory(kind: String, id: String): ProviderSnapshot = prepareCategoryLoad(kind,id).invoke()
    /** Capture the identity/policy ticket at scheduling, NOT when a queued worker eventually runs. */
    internal fun prepareCategoryLoad(kind: String, id: String): () -> ProviderSnapshot = safe {
        val request = synchronized(stateLock) { ensureLoaded(); (activeLogin ?: error("No provider")) to generation }
        val (l,ticket) = request
        val category = synchronized(stateLock) { cached()?.categories?.firstOrNull { it.kind == kind && it.id == id } } ?: error("Unavailable category")
        check(allowed(kind,listOf(id),ticket))
        val operation: () -> ProviderSnapshot = { safe {
        checkTicket(ticket)
        val entries = loadCategoryEntries(l,category,actions.first { it.first == kind }.third,ticket)
        synchronized(stateLock) {
            checkTicket(ticket)
            val old = cached() ?: error("No catalogue")
            val known=old.entries.associateBy { it.kind to it.id }
            val owned=entries.map { it.copy(categoryIds=it.categoryIds+known[it.kind to it.id]?.categoryIds.orEmpty()) }
            val next = old.copy(entries=mergeMemberships(old.entries.filterNot { it.kind == kind && it.categoryId == id } + owned,ticket)
                .filter { allowed(it.kind,it.categoryIds,ticket) })
            persist(l,next,ticket); next
        }
        } }
        operation
    }
    private fun mergeMemberships(entries: List<MediaEntry>,ticket:Long): List<MediaEntry> = synchronized(stateLock) {
        checkTicket(ticket)
        ++visibilityRevision
        val merged=linkedMapOf<Pair<String,String>,MediaEntry>()
        for(entry in entries) {
            val key=entry.kind to entry.id
            val previous=merged[key]
            val ids=entry.categoryIds+memberships[memberKey(entry)].orEmpty()+previous?.categoryIds.orEmpty()
            memberships[memberKey(entry)]=ids
            merged[key]=(previous?:entry).copy(categoryIds=ids,
                releaseYear=entry.releaseYear?:previous?.releaseYear,
                addedTimestamp=entry.addedTimestamp?:previous?.addedTimestamp,
                viewCount=entry.viewCount?:previous?.viewCount,
                rating=entry.rating?:previous?.rating,
                durationSeconds=entry.durationSeconds?:previous?.durationSeconds)
        }
        val saved=JSONObject();memberships.forEach{(k,v)->saved.put(k,JSONArray(v.toList()))}
        vault.write("category-memberships",JSONObject().put("scope",JSONArray(policy?.scope.orEmpty())).put("rows",saved).toString())
        merged.values.toList()
    }
    internal fun fullCatalogOnly(kind: String): Boolean = synchronized(stateLock) { vault.read("fullcatalog-" + kind) == "true" }
    private val actions = listOf(Triple("live", "get_live_categories", "get_live_streams"), Triple("movie", "get_vod_categories", "get_vod_streams"), Triple("series", "get_series_categories", "get_series"))
    /** Streaming arrays retain only one provider object at a time, skipping nested unused fields. */
    private fun arrayRows(url: String, l: ProviderLogin, ticket: Long, consume: (JSONObject) -> Unit) {
        checkTicket(ticket); checkDeadline()
        val uri = validatedUrl(url, l.allowHttp)
        val guarded: (JSONObject) -> Unit = { checkTicket(ticket); checkDeadline(); consume(it) }
        val fake = testFetch
        if (fake != null) {
            JsonReader(java.io.StringReader(fake(url))).use { readRows(it, guarded) }
            return
        }
        val connection = openCatalogueConnection(uri, l, ticket)
        try {
            check(connection.responseCode in 200..299)
            check(connection.contentLengthLong <= ARRAY_MAX_BYTES)
            val deadline = System.nanoTime() + 300_000_000_000L
            val bounded = object : java.io.FilterInputStream(connection.inputStream) {
                var count = 0L
                private fun tally(n: Int): Int {
                    if (n > 0) count += n
                    checkDeadline()
                    check(count <= ARRAY_MAX_BYTES && System.nanoTime() < deadline)
                    return n
                }
                override fun read(): Int { val n = super.read(); tally(if (n < 0) 0 else 1); return n }
                override fun read(b: ByteArray, off: Int, len: Int): Int = tally(`in`.read(b, off, len))
            }
            JsonReader(java.io.InputStreamReader(bounded, Charsets.UTF_8)).use { readRows(it, guarded) }
        } finally { synchronized(stateLock) { connections.remove(connection) }; connection.disconnect() }
    }
    /** Chunk restore does not materialize a JSONArray, even for an individual encrypted chunk. */
    private fun readCachedEntries(reader: JsonReader, consume: (MediaEntry) -> Unit) {
        reader.beginArray()
        while (reader.hasNext()) {
            var id = ""; var name = ""; var category = ""; var kind = ""
            var icon = ""; var extension = "mp4"; var direct = ""; var season = 0; var plot = ""; var year:Int?=null;var added:Long?=null;var views:Long?=null;var rating:Double?=null;var duration:Long?=null;var memberships: Set<String>? = null
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "id" -> id = reader.nextString()
                    "name" -> name = reader.nextString()
                    "categoryId" -> category = reader.nextString()
                    "kind" -> kind = reader.nextString()
                    "icon" -> icon = reader.nextString()
                    "extension" -> extension = reader.nextString()
                    "directUrl" -> direct = reader.nextString()
                    "season" -> season = reader.nextInt()
                    "plot" -> plot = reader.nextString()
                    "releaseYear" -> year = if(reader.peek()==JsonToken.NULL){reader.nextNull();null}else reader.nextInt()
                    "addedTimestamp" -> added = if(reader.peek()==JsonToken.NULL){reader.nextNull();null}else reader.nextLong()
                    "viewCount" -> views = if(reader.peek()==JsonToken.NULL){reader.nextNull();null}else reader.nextLong()
                    "rating" -> rating = if(reader.peek()==JsonToken.NULL){reader.nextNull();null}else reader.nextDouble()
                    "durationSeconds" -> duration = if(reader.peek()==JsonToken.NULL){reader.nextNull();null}else reader.nextLong()
                    "categoryIds" -> { val ids = mutableSetOf<String>(); reader.beginArray(); while(reader.hasNext())ids.add(reader.nextString()); reader.endArray(); memberships=ids }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            consume(MediaEntry(id, name, category, kind, icon, extension, direct, season, plot, memberships ?: setOf(category),year,added,views,rating,duration))
        }
        reader.endArray()
        check(reader.peek() == JsonToken.END_DOCUMENT)
    }
    internal fun readRows(reader: JsonReader, consume: (JSONObject) -> Unit) {
        val wanted = setOf("category_id", "category_name", "series_id", "stream_id", "name", "cover", "stream_icon", "container_extension", "plot", "year", "releaseDate", "added", "views", "rating", "duration", "duration_secs")
        reader.beginArray()
        var count = 0
        while (reader.hasNext()) {
            check(++count <= 1000000)
            val row = JSONObject()
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                if (key == "info") {
                    if(reader.peek()==JsonToken.BEGIN_OBJECT){
                        val info=JSONObject();reader.beginObject()
                        while(reader.hasNext()){
                            val k=reader.nextName()
                            if(k in setOf("plot","rating","duration","duration_secs","year","releaseDate")){
                                when(reader.peek()){
                                    JsonToken.STRING,JsonToken.NUMBER->info.put(k,reader.nextString())
                                    else->reader.skipValue()
                                }
                            } else reader.skipValue()
                        }
                        reader.endObject()
                        for(k in info.keys())if(!row.has(k))row.put(k,info.get(k))
                    } else reader.skipValue()
                    continue
                }
                if (key == "category_ids") {
                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                        val ids = JSONArray(); reader.beginArray()
                        while (reader.hasNext()) { require(ids.length() < 10000); ids.put(reader.nextString()) }
                        reader.endArray(); row.put(key,ids)
                    } else reader.skipValue()
                    continue
                }
                if (key !in wanted) { reader.skipValue(); continue }
                when (reader.peek()) {
                    JsonToken.STRING, JsonToken.NUMBER -> {
                        val value = reader.nextString()
                        require(value.length <= 1024 * 1024)
                        row.put(key, value)
                    }
                    JsonToken.BOOLEAN -> row.put(key, reader.nextBoolean().toString())
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            consume(row)
        }
        reader.endArray()
        check(reader.peek() == JsonToken.END_DOCUMENT)
    }
    private fun parseDurationSeconds(raw:String):Long? {
        val value=raw.trim()
        value.toLongOrNull()?.let{return it.takeIf{n->n>0}}
        val parts=value.split(":").map{it.toLongOrNull()?:return null}
        if(parts.size !in 2..3)return null
        val seconds=if(parts.size==3)parts[0]*3600+parts[1]*60+parts[2] else parts[0]*60+parts[1]
        return seconds.takeIf{it>0}
    }

    private fun api(l: ProviderLogin, action: String = "", extra: Pair<String, String>? = null): String =
        base(l) + "/player_api.php?username=" + encode(l.username) + "&password=" + encode(l.password) +
            (if (action.isEmpty()) "" else "&action=" + encode(action)) + (extra?.let { "&" + it.first + "=" + encode(it.second) } ?: "")
    private fun base(l: ProviderLogin): String = validatedUrl(l.server, l.allowHttp).toASCIIString().trimEnd('/')
    private fun fetch(url: String, l: ProviderLogin, ticket: Long): String {
        checkTicket(ticket); checkDeadline()
        val uri = validatedUrl(url, l.allowHttp)
        testFetch?.let { return it(url).also { body -> checkTicket(ticket); checkDeadline(); check(body.toByteArray().size <= MAX_BYTES) } }
        val c = openCatalogueConnection(uri, l, ticket)
        try {
            check(c.responseCode in 200..299) { "Provider request failed." }
            check(c.contentLengthLong <= MAX_BYTES) { "Provider response is too large." }
            val deadline = System.nanoTime() + 90_000_000_000L
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    checkDeadline()
                    check(System.nanoTime() < deadline) { "Provider request timed out." }
                    val n = input.read(buffer); if (n < 0) break
                    check(out.size().toLong() + n <= MAX_BYTES) { "Provider response is too large." }
                    out.write(buffer, 0, n)
                }
            }
            return out.toString("UTF-8")
        } finally { synchronized(stateLock) { connections.remove(c) }; c.disconnect() }
    }
    /** API redirects are manual and same-origin only, including credentials embedded in paths. */
    private fun openCatalogueConnection(initial: URI, login: ProviderLogin, ticket: Long): HttpURLConnection {
        var url = initial
        repeat(6) {
            checkTicket(ticket); checkDeadline()
            val connection = url.toURL().openConnection() as HttpURLConnection
            var handedOff = false
            try {
                synchronized(stateLock) { checkTicket(ticket); connections.add(connection) }
                connection.connectTimeout = 15000; connection.readTimeout = 25000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", PROVIDER_USER_AGENT)
                connection.setRequestProperty("Accept", "application/json, application/x-mpegURL, text/plain")
                if (connection.responseCode !in REDIRECT_STATUSES) {
                    handedOff = true
                    return connection
                }
                val target = validatedUrl(url.resolve(connection.getHeaderField("Location")
                    ?: throw ProviderFailure("Provider redirect has no destination.")).toASCIIString(), login.allowHttp)
                fun port(uri: URI) = if (uri.port != -1) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
                if (!url.scheme.equals(target.scheme, true) || !url.host.equals(target.host, true) || port(url) != port(target))
                    throw ProviderFailure("Provider redirect to a different origin was blocked.")
                url = target
            } finally {
                if (!handedOff) {
                    synchronized(stateLock) { connections.remove(connection) }
                    connection.disconnect()
                }
            }
        }
        throw ProviderFailure("Provider redirected too many times.")
    }
    private fun loadM3u(l: ProviderLogin, ticket: Long): ProviderSnapshot {
        testFetch?.let { return parseM3u(it(l.m3uUrl), l) }
        progress="Contacting playlist server…"
        var url = validatedUrl(l.m3uUrl, l.allowHttp)
        val deadline = System.nanoTime() + 600_000_000_000L
        repeat(6) {
            checkTicket(ticket);checkDeadline()
            val c = url.toURL().openConnection() as HttpURLConnection
            synchronized(stateLock) { checkTicket(ticket); connections.add(c) }
            try {
                c.connectTimeout=20000; c.readTimeout=45000; c.instanceFollowRedirects=false
                c.setRequestProperty("Accept", "application/x-mpegURL, audio/x-mpegurl, text/plain")
                c.setRequestProperty("User-Agent", PROVIDER_USER_AGENT)
                c.setRequestProperty("Accept-Encoding", "gzip")
                val status=c.responseCode
                if(status in REDIRECT_STATUSES) {
                    val target=url.resolve(c.getHeaderField("Location") ?: throw ProviderFailure("Playlist redirect has no destination."))
                    // Never forward query credentials cross-origin or downgrade HTTPS.
                    if(url.scheme=="https" && target.scheme!="https") throw ProviderFailure("Playlist redirected to insecure HTTP.")
                    if((url.host!=target.host || url.port!=target.port) && (url.rawQuery!=null || target.rawQuery!=null))
                        throw ProviderFailure("Playlist redirect with private query credentials was blocked.")
                    url=validatedUrl(target.toASCIIString(),l.allowHttp)
                } else {
                    if(status !in 200..299) throw playlistHttpFailure(status, url.path)
                    val compressed=c.contentEncoding?.equals("gzip",ignoreCase=true)==true
                    if(!compressed && c.contentLengthLong>M3U_MAX_BYTES) throw ProviderFailure("Playlist exceeds the 128 MB limit.")
                    var count=0L
                    val source=if(compressed) java.util.zip.GZIPInputStream(c.inputStream, 65536) else c.inputStream
                    val bounded=object:java.io.FilterInputStream(source) {
                        override fun read(b:ByteArray,off:Int,len:Int):Int {
                            checkTicket(ticket)
                            if(System.nanoTime()>deadline)throw ProviderFailure("Playlist download timed out.")
                            checkDeadline()
                            val n=super.read(b,off,len)
                            if(n>0)count+=n
                            if(count>M3U_MAX_BYTES)throw ProviderFailure("Playlist exceeds the 128 MB limit.")
                            return n
                        }
                    }
                    return java.io.BufferedReader(java.io.InputStreamReader(bounded, Charsets.UTF_8),65536).use { parseM3uReader(it,l) { n -> checkDeadline();progress="Reading playlist · $n channels…" } }
                }
            } finally { synchronized(stateLock){connections.remove(c)};c.disconnect() }
        }
        throw ProviderFailure("Playlist redirected too many times.")
    }
    private fun episodeKey(l: ProviderLogin, e: MediaEntry): String {
        val bytes = (l.server + "\u0000" + l.username + "\u0000" + l.password + "\u0000" + l.m3uUrl + "\u0000" + e.id).toByteArray()
        return "episodes_" + MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
    private fun <T> safe(block: () -> T): T = try { block() } catch (_: OutOfMemoryError) { throw ProviderFailure("Not enough memory to load this playlist. Try a smaller list from your provider.")
    } catch (e: ProviderFailure) { throw e
    } catch (_: java.net.SocketTimeoutException) { throw ProviderFailure("Playlist server timed out. Try again.")
    } catch (_: java.net.UnknownHostException) { throw ProviderFailure("Server hostname could not be resolved. Check your connection and URL.")
    } catch (_: javax.net.ssl.SSLException) { throw ProviderFailure("The server TLS certificate could not be verified.")
    } catch (_: java.net.ConnectException) { throw ProviderFailure("Could not reach the server. Check your connection.")
    } catch (_: Exception) {
        // No raw parser/network exceptions, causes or URL-bearing messages reach UI/crash reporters.
        throw IllegalStateException("Provider operation failed. Check connection, credentials and HTTP permission.")
    }
    companion object {
        private val vodExtensions = setOf("mp4", "mkv", "avi", "mov", "m4v", "webm")
        // Only an episode marker with a real title, or a provider's typed stream path, is evidence of a show.
        private val episodeMarker = Regex("""(?i)(?:^|[\s._\-\[(])(?:s(\d{1,3})[ ._-]*e(\d{1,4})|(\d{1,3})x(\d{1,4}))(?=$|[\s._\-:)\]])""")
        private val typedVodPath = Regex("""(?i)/(series|movie)/[^/]+/[^/]+/\d+(?:\.[a-z0-9]+)?$""")
        private data class EpisodeLabel(val show: String, val season: Int, val episode: Int)
        private fun episodeLabel(name: String): EpisodeLabel? {
            val marker = episodeMarker.find(name) ?: return null
            val show = name.substring(0, marker.range.first).trim { it.isWhitespace() || it in "-._[(" }
            if (show.isBlank()) return null
            return EpisodeLabel(show, (marker.groups[1] ?: marker.groups[3])!!.value.toInt(),
                (marker.groups[2] ?: marker.groups[4])!!.value.toInt())
        }
        private const val ARRAY_MAX_BYTES = 256L * 1024 * 1024
        private const val MAX_BYTES = 32L * 1024 * 1024
        private const val M3U_MAX_BYTES = 128L * 1024 * 1024
        private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
        internal const val PROVIDER_USER_AGENT = "VLC/3.0.21 LibVLC/3.0.21"
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        // Used by form prefill and by HTTP 884 recovery; parsing never sends a request.
        internal fun xtreamFormFromM3u(login: ProviderLogin): ProviderLogin? = runCatching {
            val uri = validatedUrl(login.m3uUrl, login.allowHttp)
            val rawPath = uri.rawPath
            require(rawPath.endsWith("/get.php"))
            val values = mutableMapOf<String, String>()
            for (pair in uri.rawQuery.orEmpty().split('&')) {
                val key = java.net.URLDecoder.decode(pair.substringBefore('='), "UTF-8")
                if (key == "username" || key == "password") {
                    val value = java.net.URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
                    require(value.isNotBlank() && values.put(key, value) == null)
                }
            }
            val server = "${uri.scheme}://${uri.rawAuthority}${rawPath.removeSuffix("/get.php")}"
            login.copy(server = server, username = values.getValue("username"),
                password = values.getValue("password"), m3uUrl = "").also(::validateLogin)
        }.getOrNull()

        internal fun playlistHttpFailure(status: Int, path: String?): ProviderFailure {
            val detail = when (status) {
                -1 -> "The playlist server sent an invalid HTTP response."
                401 -> "The playlist server requires authentication (HTTP 401). Check the link or login."
                403 -> "The playlist server denied access (HTTP 403). Check your access with the provider."
                404 -> "The playlist link was not found (HTTP 404). Check it with the provider."
                429 -> "The playlist server is limiting requests (HTTP 429). Try again later."
                884 -> "No playlist received: server returned HTTP 884 before import."
                else -> "Playlist server returned HTTP $status."
            }
            val hint = if (status == 884 && path?.endsWith("/get.php") == true)
                " Use Xtream in Change Source if your provider supports it." else ""
            return ProviderHttpFailure(status, detail + hint)
        }
        private fun extension(value: String): String = value.trim().lowercase().takeIf { Regex("[A-Za-z0-9]{1,10}").matches(it) } ?: "mp4"
        internal fun validatedUrl(url: String, allowHttp: Boolean): URI {
            val u = try { URI(url) } catch (_: Exception) { throw IllegalArgumentException("Invalid provider URL.") }
            require((u.scheme.equals("https", true) || allowHttp && u.scheme.equals("http", true)) &&
                !u.host.isNullOrEmpty() && u.rawUserInfo == null && u.rawFragment == null && u.port in -1..65535) { "Invalid provider URL or HTTP permission required." }
            return u
        }
        internal fun validateLogin(l: ProviderLogin) {
            if (l.m3uUrl.isNotBlank()) validatedUrl(l.m3uUrl, l.allowHttp)
            else {
                val u = validatedUrl(l.server, l.allowHttp)
                require(u.rawQuery == null) { "Server URL must not contain a query." }
                require(l.username.isNotBlank() && l.password.isNotBlank()) { "Credentials required." }
            }
        }
        internal fun validateAuth(j: JSONObject): JSONObject {
            val user = j.optJSONObject("user_info")
            check(user != null && user.optString("auth") == "1" && user.optString("status").equals("Active", true)) { "Provider authentication rejected." }
            return user
        }
        internal fun parseM3u(text: String, login: ProviderLogin): ProviderSnapshot =
            text.reader().buffered().use { parseM3uReader(it,login) }
        private fun parseM3uReader(reader: java.io.BufferedReader, login: ProviderLogin, report:(Int)->Unit={}): ProviderSnapshot {
            val lines = M3uLines(reader)
            val header=lines.next().orEmpty().trimStart('\uFEFF',' ')
            if(!header.startsWith("#EXTM3U")) throw ProviderFailure("The server did not return an M3U playlist.")
            val entries = PackedM3uEntries.Builder()
            val groups = linkedMapOf<String, MediaCategory>()
            var categoryChars = 0
            val attributes=Regex("""([\w-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s,]+))""")
            val digest=MessageDigest.getInstance("SHA-256")
            val hex="0123456789abcdef"
            fun stableId(value: String): String {
                val hash = digest.digest(value.toByteArray())
                val chars = CharArray(hash.size * 2)
                hash.forEachIndexed { i, b -> val n = b.toInt() and 255; chars[i*2] = hex[n ushr 4]; chars[i*2+1] = hex[n and 15] }
                return String(chars)
            }
            // Fingerprints alone are retained; the titles and original stream URLs stay in packed blocks.
            val seriesSeen = HashSet<String>()
            var inputs = 0
            var title: String? = null
            var attrs = emptyMap<String, String>()
            var skipMalformedStream = false
            while (true) {
                val line = (lines.next() ?: break).trim()
                if (line.startsWith("#EXTINF:", true)) {
                    // Find the title separator outside quoted attributes, including commas in group names.
                    var quote: Char? = null
                    var separator = -1
                    for (i in line.indices) {
                        val ch = line[i]
                        if (quote != null) { if (ch == quote) quote = null }
                        else if (ch == '"' || ch == '\'') quote = ch
                        else if (ch == ',') { separator = i; break }
                    }
                    if (separator < 0) {
                        // A damaged entry must not make every otherwise usable channel fail.
                        title = null; attrs = emptyMap(); skipMalformedStream = true
                        continue
                    }
                    skipMalformedStream = false
                    val selected = mutableMapOf<String,String>()
                    for (match in attributes.findAll(line.substring(0, separator))) {
                        val key=match.groups[1]!!.value.lowercase()
                        if(key=="group-title" || key=="tvg-name" || key=="tvg-logo") {
                            selected[key]=match.groups[2]?.value?.takeIf { it.isNotEmpty() }
                                ?: match.groups[3]?.value?.takeIf { it.isNotEmpty() }
                                ?: match.groups[4]?.value.orEmpty()
                        }
                    }
                    attrs = selected
                    title = line.substring(separator + 1).trim()
                } else if (line.startsWith("#EXTGRP:", true)) {
                    attrs = attrs + ("group-title" to line.substringAfter(':').trim())
                } else if (line.isNotEmpty() && !line.startsWith("#")) {
                    if (skipMalformedStream) {
                        skipMalformedStream = false; title = null; attrs = emptyMap(); continue
                    }
                    // Preserve the full URL, including query tokens; never attempt filename reconstruction.
                    val uri = try { validatedUrl(line, login.allowHttp) } catch (_:IllegalArgumentException) {
                        // One unsupported or HTTP-only stream must not reject a mixed public list.
                        title=null;attrs=emptyMap();continue
                    }
                    val group = attrs["group-title"].orEmpty().ifBlank { "Other" }
                    val path = uri.path.orEmpty()
                    val rawPath = uri.rawPath.orEmpty()
                    val typed = if (rawPath.contains("/series/", true) || rawPath.contains("/movie/", true))
                        typedVodPath.find(rawPath)?.groups?.get(1)?.value?.lowercase(java.util.Locale.ROOT) else null
                    val video = path.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in vodExtensions
                    val tvgName = attrs["tvg-name"].orEmpty()
                    val name = title.orEmpty().ifBlank { tvgName.ifBlank { "Untitled" } }
                    val label = if (typed == "series" || typed == null && video)
                        episodeLabel(name) ?: tvgName.takeIf { it.isNotEmpty() && it != name }?.let(::episodeLabel) else null
                    val kind = when { typed == "series" || label != null -> "series"; typed == "movie" || video -> "movie"; else -> "live" }
                    val category = "$kind:$group"
                    groups.getOrPut(category) {
                        categoryChars += category.length
                        if (categoryChars > 1_000_000 || groups.size >= 16_384) throw ProviderFailure("This playlist has too many categories to import.")
                        MediaCategory(category, group, kind)
                    }
                    val id = stableId(line)
                    val icon = attrs["tvg-logo"].orEmpty()
                    if (inputs % 100 == 0) report(inputs)
                    inputs++
                    if (kind == "series") {
                        val show = label?.show ?: name
                        val key = show.lowercase(java.util.Locale.ROOT)
                        val parent = stableId("m3u-series\u0000$category\u0000$key" + if (show == "Untitled") "\u0000$id" else "")
                        if (seriesSeen.add(parent)) entries.add(parent, show, category, "series", icon, "")
                        entries.add(id, name, category, "episode", icon, line, parent, label?.season ?: -1, label?.episode)
                    } else entries.add(id, name, category, kind, icon, line)
                    title = null; attrs = emptyMap()
                }
            }
            if(entries.size == 0) throw ProviderFailure("Playlist has no supported streams. If it contains HTTP-only channels, enable insecure HTTP.")
            return ProviderSnapshot(login.name, null, entries.finish(), groups.values.toList())
        }
    }
}

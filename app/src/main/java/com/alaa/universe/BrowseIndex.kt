package com.alaa.universe

/** Immutable, worker-built catalogue. Normal page redraws only take a bounded subList. */
internal class BrowseIndex(snapshot: ProviderSnapshot, allows: (MediaEntry) -> Boolean, categoryAllows: (MediaCategory) -> Boolean = { true }) {
    val all: List<MediaEntry>
    private val kinds: Map<String, List<MediaEntry>>
    private val groups: Map<Pair<String, String>, List<MediaEntry>>
    val categories = snapshot.categories.filter(categoryAllows).groupBy { it.kind }
    val home: List<MediaEntry>
    private val live: List<MediaEntry>
    // Computed once on the indexing worker, not by scanning the catalogue on a UI click.
    private val sortData = mutableMapOf<String, Int>()
    private fun noteSortData(entry: MediaEntry) {
        var flags = sortData[entry.kind] ?: 0
        if (entry.releaseYear != null) flags = flags or 1
        if (entry.addedTimestamp != null) flags = flags or 2
        if (entry.viewCount != null) flags = flags or 4
        if (flags != 0) sortData[entry.kind] = flags
    }
    fun hasSortData(kind: String, sort: String): Boolean {
        val flag = when (sort) { "year" -> 1; "newest" -> 2; "popular" -> 4; else -> return false }
        return (sortData[kind] ?: 0) and flag != 0
    }
    init {
        val rows = snapshot.entries
        if (rows is PackedM3uEntries) {
            val visible = Positions()
            val byKind = linkedMapOf<String, Positions>()
            val byGroup = linkedMapOf<String, MutableMap<String, Positions>>()
            val seenByGroup = linkedMapOf<String, MutableMap<String, MutableSet<String>>>()
            val featured = ArrayList<MediaEntry>(6)
            rows.forEachIndexed { i, entry ->
                if (entry.kind == "episode" || !allows(entry)) return@forEachIndexed
                noteSortData(entry)
                visible.add(i)
                byKind.getOrPut(entry.kind) { Positions() }.add(i)
                // Same plural-membership rule as the unpacked branch below: an entry
                // belongs to every category in categoryIds (deduped per group), so
                // selecting any of its categories lists it. M3U rows carry a single
                // membership; this keeps packed/live/movie/series parity.
                val memberships = entry.categoryIds.takeIf { it.isNotEmpty() } ?: setOf(entry.categoryId)
                val seenForKind = seenByGroup.getOrPut(entry.kind) { linkedMapOf() }
                val kindGroups = byGroup.getOrPut(entry.kind) { linkedMapOf() }
                for (id in memberships) {
                    if (seenForKind.getOrPut(id) { linkedSetOf() }.add(entry.id)) {
                        kindGroups.getOrPut(id) { Positions() }.add(i)
                    }
                }
                if (featured.size < 6 && (entry.kind == "movie" || entry.kind == "series")) featured.add(entry)
            }
            all = if (visible.size == rows.size) rows else visible.view(rows)
            kinds = byKind.mapValues { it.value.view(rows) }
            groups = buildMap { byGroup.forEach { (kind, values) ->
                values.forEach { (id, positions) -> put(kind to id, positions.view(rows)) }
            } }
            home = featured
        } else {
            all = rows.filter { it.kind != "episode" && allows(it) }
            all.forEach(::noteSortData)
            kinds = all.groupBy { it.kind }
            // A stream can belong to several categories (Xtream category_ids).
            // Selecting any of its categories must list it, deduplicated per group.
            val expanded = linkedMapOf<Pair<String, String>, MutableList<MediaEntry>>()
            val seen = linkedMapOf<Pair<String, String>, MutableSet<String>>()
            for (entry in all) {
                val memberships = entry.categoryIds.takeIf { it.isNotEmpty() } ?: setOf(entry.categoryId)
                for (id in memberships) {
                    val key = entry.kind to id
                    if (seen.getOrPut(key) { linkedSetOf() }.add(entry.id)) {
                        expanded.getOrPut(key) { mutableListOf() } += entry
                    }
                }
            }
            groups = expanded
            home = all.asSequence().filter { it.kind == "movie" || it.kind == "series" }.take(6).toList()
        }
        live = indexLive(kinds["live"].orEmpty())
    }
    fun count(kind: String) = kinds[kind].orEmpty().size
    fun select(kind: String, category: String, favorites: Set<String>, recents: Set<String>): List<MediaEntry> =
        when(category) {
            "" -> if(kind=="live")live else kinds[kind].orEmpty()
            "favorites", "recent" -> {
                val ids = if(category == "favorites") favorites else recents
                if (ids.isEmpty()) emptyList() else kinds[kind].orEmpty().filter { it.kind+":"+it.id in ids }
            }
            else -> groups[kind to category].orEmpty()
        }
    companion object {
        fun indexLive(list:List<MediaEntry>):List<MediaEntry> =
            if(list.isEmpty() || list is IndexedLiveList) list else IndexedLiveList(list)
        fun positionOf(list:List<MediaEntry>, id:String?):Int = when {
            id==null -> -1
            list is IndexedLiveList -> list.position(id)
            else -> list.indexOfFirst { it.id==id }
        }
        fun <T> page(list: List<T>, offset: Int, count: Int): List<T> {
            val start = offset.coerceIn(0, list.size)
            return list.subList(start, (start + count).coerceAtMost(list.size))
        }
        fun isPacked(values: List<MediaEntry>): Boolean = values is PackedM3uEntries || values is EntryPositions || (values is IndexedLiveList && isPacked(values.source))
        fun orderedPacked(values: List<MediaEntry>, preferred: List<String>): List<MediaEntry> {
            // Preserve the old order: first occurrence fixes position, last supplies the entry.
            // Store only IDs and primitive positions, not decoded rows for the entire catalogue.
            if (values.isEmpty()) return values
            val positions = LinkedHashMap<String, Int>((values.size * 4 / 3) + 1)
            values.forEachIndexed { i, entry -> positions[entry.id] = i }
            if (preferred.isEmpty() && positions.size == values.size) return values
            val ordered = Positions(positions.size)
            preferred.forEach { positions.remove(it)?.let(ordered::add) }
            positions.values.forEach(ordered::add)
            return ordered.view(values)
        }
        fun ordered(values: List<MediaEntry>, ids: List<String>): List<MediaEntry> {
            val byId = values.associateBy { it.id }
            return ids.mapNotNull { byId[it] }
        }
    }
}

private class Positions(initialCapacity: Int = 16) {
    private var entries = IntArray(initialCapacity)
    var size = 0; private set
    fun add(index: Int) {
        if (size == entries.size) entries = entries.copyOf((size * 2).coerceAtLeast(1))
        entries[size++] = index
    }
    fun view(source: List<MediaEntry>): List<MediaEntry> = EntryPositions(source, entries, size)
}
private class EntryPositions(private val source: List<MediaEntry>, private val positions: IntArray, override val size: Int)
    : AbstractList<MediaEntry>(), java.util.RandomAccess {
    override fun get(index: Int): MediaEntry {
        if (index !in 0 until size) throw IndexOutOfBoundsException()
        return source[positions[index]]
    }
}

private class IndexedLiveList(val source:List<MediaEntry>):AbstractList<MediaEntry>(),java.util.RandomAccess {
    private val lookup=HashMap<String,Int>().apply {
        source.forEachIndexed { i, entry -> if(!containsKey(entry.id)) put(entry.id,i) }
    }
    override val size get()=source.size
    override fun get(index:Int)=source[index]
    fun position(id:String)=lookup[id]?:-1
}

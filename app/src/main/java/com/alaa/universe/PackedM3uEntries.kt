package com.alaa.universe

import java.io.*
import java.util.RandomAccess
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** Compact immutable M3U catalogue; only a few blocks of MediaEntry objects exist at once. */
internal class PackedM3uEntries(private val blocks: List<Block>) : AbstractList<MediaEntry>(), RandomAccess {
    internal class Block(val count: Int, val bytes: ByteArray)
    private val ends = IntArray(blocks.size).also { a ->
        var total = 0
        for (i in a.indices) { total += blocks[i].count; a[i] = total }
    }
    override val size: Int get() = ends.lastOrNull() ?: 0
    private val decoded = object : LinkedHashMap<Int, List<MediaEntry>>(4, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, List<MediaEntry>>?) = size > 3
    }
    @Synchronized override fun get(index: Int): MediaEntry {
        if (index !in 0 until size) throw IndexOutOfBoundsException()
        val match = ends.binarySearch(index + 1)
        val block = if (match >= 0) match else -match - 1
        val start = if (block == 0) 0 else ends[block - 1]
        return decoded.getOrPut(block) { decode(blocks[block]) }[index - start]
    }
    fun forEachBlock(block: (Block) -> Unit) = blocks.forEach(block)

    internal class Builder {
        private val blocks = ArrayList<Block>()
        private val raw = ByteArrayOutputStream(BLOCK_BYTES)
        private val out = DataOutputStream(raw)
        private var count = 0
        private var retained = 0L
        var size = 0; private set
        fun add(id: String, name: String, category: String, kind: String, icon: String, url: String,
                parentSeriesId: String = "", season: Int = 0, episodeNumber: Int? = null) {
            // Keep 0/1 binary-compatible with older caches of live/movie entries.
            val type = when (kind) { "live" -> 0; "movie" -> 1; "series" -> 2; "episode" -> 3; else -> error("Invalid M3U media kind.") }
            out.text(id); out.text(name); out.text(category); out.writeByte(type); out.text(icon); out.text(url)
            if (type == 3) { out.text(parentSeriesId); out.writeInt(season); out.writeInt(episodeNumber ?: -1) }
            count++; size++
            if (count == BLOCK_ROWS || raw.size() >= BLOCK_BYTES) flush()
        }
        private fun flush() {
            if (count == 0) return
            val encoded = ByteArrayOutputStream(raw.size() / 3)
            // Platform-independent zlib format, moderate compression without delaying imports.
            val deflater = Deflater(Deflater.BEST_SPEED)
            try { DeflaterOutputStream(encoded, deflater, 8192).use { raw.writeTo(it) } }
            finally { deflater.end() }
            retained += encoded.size()
            checkBudget(retained)
            blocks.add(Block(count, encoded.toByteArray()))
            raw.reset(); count = 0
        }
        fun finish(): PackedM3uEntries { flush(); return PackedM3uEntries(blocks.toList()) }
    }

    companion object {
        private const val BLOCK_ROWS = 384
        private const val BLOCK_BYTES = 256 * 1024
        const val MAX_LINE = 32 * 1024
        fun checkBudget(bytes: Long) {
            if (bytes > minOf(Runtime.getRuntime().maxMemory() / 4, 48L * 1024 * 1024)) {
                throw ProviderFailure("This playlist is too large for this device. Try a smaller list from your provider.")
            }
        }
        fun checkBlock(block: Block) {
            check(block.count in 1..BLOCK_ROWS && block.bytes.size in 1..(BLOCK_BYTES + 512 * 1024))
        }
        private fun DataOutputStream.text(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            writeInt(bytes.size); write(bytes)
        }
        private fun DataInputStream.text(): String {
            val n = readInt()
            check(n in 0..(MAX_LINE * 3 + 16))
            if (n == 0) return ""
            return String(ByteArray(n).also { readFully(it) }, Charsets.UTF_8)
        }
        private fun decode(block: Block): List<MediaEntry> = DataInputStream(BufferedInputStream(InflaterInputStream(block.bytes.inputStream()), 8192)).use { i ->
            List(block.count) {
                val id = i.text(); val name = i.text(); val group = i.text()
                val kind = when (i.readUnsignedByte()) { 0 -> "live"; 1 -> "movie"; 2 -> "series"; 3 -> "episode"; else -> error("Invalid M3U media kind.") }
                val icon = i.text(); val url = i.text()
                if (kind == "episode") {
                    val parent = i.text(); val season = i.readInt(); val episode = i.readInt().takeIf { it >= 0 }
                    MediaEntry(id, name, group, kind, icon, directUrl = url, season = season, parentSeriesId = parent, episodeNumber = episode)
                } else MediaEntry(id, name, group, kind, icon, directUrl = url)
            }.also { check(i.read() == -1) }
        }
    }
}

/** A bounded equivalent of readLine; one huge or unterminated line cannot exhaust the heap. */
internal class M3uLines(private val reader: Reader) {
    private val buf = CharArray(32 * 1024)
    private var start = 0
    private var end = 0
    private var pendingLf = false
    fun next(): String? {
        var prefix: StringBuilder? = null
        while (true) {
            if (start == end) {
                end = reader.read(buf); start = 0
                if (end < 0) { end = 0; return prefix?.toString() }
            }
            if (pendingLf) { pendingLf = false; if (buf[start] == '\n') { start++; continue } }
            val from = start
            while (start < end && buf[start] != '\n' && buf[start] != '\r') start++
            val length = start - from
            if ((prefix?.length ?: 0) + length > PackedM3uEntries.MAX_LINE) throw ProviderFailure("The playlist contains a line that's too long to import.")
            if (start < end) {
                pendingLf = buf[start++] == '\r'
                return prefix?.append(buf, from, length)?.toString() ?: String(buf, from, length)
            }
            if (prefix == null) prefix = StringBuilder(length.coerceAtLeast(16))
            prefix.append(buf, from, length)
        }
    }
}

internal open class ProviderFailure(message: String) : IllegalStateException(message)
internal class ProviderHttpFailure(val status: Int, message: String) : ProviderFailure(message)

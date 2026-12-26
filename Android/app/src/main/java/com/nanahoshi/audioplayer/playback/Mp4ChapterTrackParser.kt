package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.japaneseasmr.JaChapter
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

private const val MAX_CHAPTER_SAMPLES = 16384
private const val MAX_CHAPTER_TABLE_ENTRIES = 16384
private const val MAX_CHAPTER_BOXES = 4096
private const val MAX_CHAPTER_TRACKS = 64
private const val MAX_CHAPTER_REFS = 16
private const val MAX_TEXT_SAMPLE_BYTES = 65536
private const val MAX_TOTAL_TEXT_BYTES = 262144
private const val READ_CHUNK_ENTRIES = 1024
private const val MAX_EDIT_LIST_ENTRIES = 1024

private val BIG_THOUSAND = BigInteger.valueOf(1000)

private class MalformedChapterBox : Exception()

private data class ChapterBox(val type: String, val body: Long, val end: Long)

private class ChapterBoxBudget(var remaining: Int = MAX_CHAPTER_BOXES)

private class ChapterParseBudget {
    var samplesRemaining = MAX_CHAPTER_SAMPLES
    var textBytesRemaining = MAX_TOTAL_TEXT_BYTES.toLong()
}

private class ChapterReader(private val channel: FileChannel, val fileSize: Long) {
    fun read(offset: Long, length: Int): ByteBuffer {
        if (offset < 0 || length < 0 || offset > fileSize - length) throw MalformedChapterBox()
        val buffer = ByteBuffer.allocate(length)
        var position = offset
        while (buffer.hasRemaining()) {
            val count = try {
                channel.read(buffer, position)
            } catch (_: IOException) {
                throw MalformedChapterBox()
            }
            if (count <= 0) throw MalformedChapterBox()
            position += count
        }
        buffer.flip()
        return buffer
    }

    fun u32(offset: Long): Long = read(offset, 4).int.toLong() and 0xffffffffL
    fun i64(offset: Long): Long = read(offset, 8).long
}

private fun forEachChapterBox(
    reader: ChapterReader,
    start: Long,
    end: Long,
    budget: ChapterBoxBudget,
    visit: (ChapterBox) -> Unit,
) {
    var pos = start
    while (end - pos >= 8) {
        if (budget.remaining-- <= 0) throw MalformedChapterBox()
        val header = reader.read(pos, 8)
        val shortSize = header.int.toLong() and 0xffffffffL
        val type = String(ByteArray(4) { header.get(4 + it) }, Charsets.ISO_8859_1)
        val headerSize = if (shortSize == 1L) 16 else 8
        if (end - pos < headerSize) throw MalformedChapterBox()
        val size = when (shortSize) {
            0L -> end - pos
            1L -> reader.i64(pos + 8)
            else -> shortSize
        }
        if (size < headerSize || size > end - pos) throw MalformedChapterBox()
        val body = pos + headerSize
        val boxEnd = pos + size
        visit(ChapterBox(type, body, boxEnd))
        if (shortSize == 0L) return
        pos = boxEnd
    }
}

private data class TrackDescriptor(
    val id: Long?,
    val handler: String?,
    val chapterRefs: List<Long>,
    val timescale: Long?,
    val stbl: ChapterBox?,
    val hasEdts: Boolean = false,
    val elst: ChapterBox? = null,
)

private data class ChapterTimeline(
    val mediaTimescale: Long,
    val mediaStartTicks: Long = 0L,
    val leadMovieTicks: Long = 0L,
    val movieTimescale: Long? = null,
    val mediaDurationMovieTicks: Long? = null,
)

internal fun readQuickTimeChapters(
    channel: FileChannel,
    moovStart: Long,
    moovEnd: Long,
    mediaData: List<LongRange>,
    durationLimitMs: Long = 0L,
): List<JaChapter> {
    return try {
        val fileSize = channel.size()
        if (moovStart < 0 || moovStart >= moovEnd || moovEnd > fileSize) return emptyList()
        val reader = ChapterReader(channel, fileSize)
        val budget = ChapterBoxBudget()
        val parseBudget = ChapterParseBudget()
        var movieTimescale: Long? = null
        val tracks = mutableListOf<TrackDescriptor>()
        forEachChapterBox(reader, moovStart, moovEnd, budget) { box ->
            if (box.type == "mvhd" && movieTimescale == null) {
                movieTimescale = runCatching { readTimescale(reader, box) }.getOrNull()
            }
            if (box.type == "trak" && tracks.size < MAX_CHAPTER_TRACKS) {
                val track = try {
                    readTrack(reader, box, budget)
                } catch (_: Exception) {
                    null
                }
                if (track != null) tracks += track
            }
        }
        val referencedIds = tracks.asSequence()
            .filter { it.handler == "soun" }
            .flatMap { it.chapterRefs.asSequence() }
            .distinct()
            .take(MAX_CHAPTER_REFS)
            .toList()
        for (id in referencedIds) {
            val target = tracks.firstOrNull {
                it.id == id && (it.handler == "text" || it.handler == "sbtl")
            } ?: continue
            val timescale = target.timescale ?: continue
            val stbl = target.stbl ?: continue
            val timeline = if (!target.hasEdts) {
                ChapterTimeline(timescale)
            } else {
                val elst = target.elst ?: continue
                val movieScale = movieTimescale ?: continue
                runCatching { parseEditList(reader, elst, movieScale, timescale) }.getOrNull() ?: continue
            }
            val chapters = try {
                readTrackChapters(reader, stbl, timeline, mediaData, budget, parseBudget)
            } catch (_: Exception) {
                emptyList()
            }
            if (normalizeChapters(chapters, durationLimitMs).isNotEmpty()) return chapters
        }
        emptyList()
    } catch (_: Exception) {
        emptyList()
    }
}

private fun readTrack(
    reader: ChapterReader,
    trak: ChapterBox,
    budget: ChapterBoxBudget,
): TrackDescriptor {
    var id: Long? = null
    var handler: String? = null
    var chapterRefs: List<Long> = emptyList()
    var timescale: Long? = null
    var stbl: ChapterBox? = null
    var hasEdts = false
    var elst: ChapterBox? = null
    forEachChapterBox(reader, trak.body, trak.end, budget) { child ->
        when (child.type) {
            "tkhd" -> id = runCatching { readTrackId(reader, child) }.getOrNull()
            "tref" -> chapterRefs = runCatching { readChapterRefs(reader, child, budget) }.getOrDefault(emptyList())
            "edts" -> {
                if (hasEdts) throw MalformedChapterBox()
                hasEdts = true
                forEachChapterBox(reader, child.body, child.end, budget) { edit ->
                    if (edit.type == "elst") {
                        if (elst != null) throw MalformedChapterBox()
                        elst = edit
                    }
                }
            }
            "mdia" -> forEachChapterBox(reader, child.body, child.end, budget) { media ->
                when (media.type) {
                    "mdhd" -> timescale = runCatching { readTimescale(reader, media) }.getOrNull()
                    "hdlr" -> handler = runCatching { readHandler(reader, media) }.getOrNull()
                    "minf" -> forEachChapterBox(reader, media.body, media.end, budget) { minf ->
                        if (minf.type == "stbl") stbl = minf
                    }
                }
            }
        }
    }
    return TrackDescriptor(id, handler, chapterRefs, timescale, stbl, hasEdts, elst)
}

private fun readTrackId(reader: ChapterReader, box: ChapterBox): Long? {
    val size = box.end - box.body
    if (size < 8) return null
    val version = reader.read(box.body, 1).get().toInt() and 0xFF
    val offset = when (version) {
        0 -> 12L
        1 -> 20L
        else -> return null
    }
    if (size < offset + 4) return null
    return reader.u32(box.body + offset)
}

private fun readHandler(reader: ChapterReader, box: ChapterBox): String? {
    if (box.end - box.body < 12) return null
    val bytes = reader.read(box.body + 8, 4)
    val buffer = ByteArray(4)
    bytes.get(buffer)
    return String(buffer, Charsets.ISO_8859_1)
}

private fun readTimescale(reader: ChapterReader, box: ChapterBox): Long? {
    val size = box.end - box.body
    if (size < 8) return null
    val version = reader.read(box.body, 1).get().toInt() and 0xFF
    val offset = when (version) {
        0 -> 12L
        1 -> 20L
        else -> return null
    }
    if (size < offset + 4) return null
    return reader.u32(box.body + offset).takeIf { it > 0 }
}

private fun parseEditList(
    reader: ChapterReader,
    box: ChapterBox,
    movieTimescale: Long,
    mediaTimescale: Long,
): ChapterTimeline? {
    val size = box.end - box.body
    if (size < 8 || movieTimescale <= 0L || mediaTimescale <= 0L) return null
    val version = reader.read(box.body, 1).get().toInt() and 0xFF
    val entrySize = when (version) {
        0 -> 12
        1 -> 20
        else -> return null
    }
    val count = reader.u32(box.body + 4)
    if (count > MAX_EDIT_LIST_ENTRIES || size != 8 + count * entrySize) return null
    var leadMovieTicks = 0L
    var previousEnd = 0L
    var mediaStartTicks = 0L
    var mediaDurationMovieTicks = 0L
    var hasMediaSegment = false
    for (index in 0 until count.toInt()) {
        val entry = reader.read(box.body + 8 + index * entrySize.toLong(), entrySize)
        val duration = if (version == 0) {
            entry.int.toLong() and 0xffffffffL
        } else {
            entry.long
        }
        val mediaTime = if (version == 0) entry.int.toLong() else entry.long
        val rateInteger = entry.short.toInt()
        val rateFraction = entry.short.toInt()
        if (duration < 0L || rateInteger != 1 || rateFraction != 0) return null
        if (mediaTime == -1L) {
            if (hasMediaSegment) return null
            if (duration > Long.MAX_VALUE - leadMovieTicks) return null
            leadMovieTicks += duration
        } else if (mediaTime >= 0L) {
            if (hasMediaSegment || duration <= 0L) return null
            if (leadMovieTicks != previousEnd) return null
            hasMediaSegment = true
            mediaStartTicks = mediaTime
            mediaDurationMovieTicks = duration
        } else {
            return null
        }
        if (duration > Long.MAX_VALUE - previousEnd) return null
        previousEnd += duration
    }
    if (!hasMediaSegment) return null
    return ChapterTimeline(mediaTimescale, mediaStartTicks, leadMovieTicks, movieTimescale, mediaDurationMovieTicks)
}

private fun readChapterRefs(
    reader: ChapterReader,
    tref: ChapterBox,
    budget: ChapterBoxBudget,
): List<Long> {
    val refs = mutableListOf<Long>()
    forEachChapterBox(reader, tref.body, tref.end, budget) { child ->
        if (child.type != "chap" || refs.size >= MAX_CHAPTER_REFS) return@forEachChapterBox
        val bytes = child.end - child.body
        val count = minOf(bytes / 4, (MAX_CHAPTER_REFS - refs.size).toLong()).toInt()
        if (count <= 0) return@forEachChapterBox
        repeat(count) { index ->
            refs += reader.u32(child.body + index * 4L)
        }
    }
    return refs
}

private class SttsTable(val counts: LongArray, val deltas: LongArray)
private class SampleSizes(val count: Int, val fixed: Long?, val sizes: LongArray?)
private class StscEntry(val firstChunk: Long, val samplesPerChunk: Long)

private fun readTrackChapters(
    reader: ChapterReader,
    stbl: ChapterBox,
    timeline: ChapterTimeline,
    mediaData: List<LongRange>,
    budget: ChapterBoxBudget,
    parseBudget: ChapterParseBudget,
): List<JaChapter> {
    var sttsBox: ChapterBox? = null
    var stscBox: ChapterBox? = null
    var stszBox: ChapterBox? = null
    var stcoBox: ChapterBox? = null
    var co64Box: ChapterBox? = null
    forEachChapterBox(reader, stbl.body, stbl.end, budget) { box ->
        when (box.type) {
            "stts" -> if (sttsBox == null) sttsBox = box
            "stsc" -> if (stscBox == null) stscBox = box
            "stsz" -> if (stszBox == null) stszBox = box
            "stco" -> if (stcoBox == null) stcoBox = box
            "co64" -> if (co64Box == null) co64Box = box
        }
    }
    val stts = sttsBox?.let { runCatching { parseStts(reader, it) }.getOrNull() } ?: return emptyList()
    val stsc = stscBox?.let { runCatching { parseStsc(reader, it) }.getOrNull() } ?: return emptyList()
    val sizes = stszBox?.let { runCatching { parseStsz(reader, it) }.getOrNull() } ?: return emptyList()
    val chunkBox = stcoBox ?: co64Box ?: return emptyList()
    val chunkWidth = if (chunkBox == stcoBox) 4 else 8
    val chunks = runCatching { parseChunkOffsets(reader, chunkBox, chunkWidth) }.getOrNull() ?: return emptyList()
    if (sizes.count <= 0 || chunks.isEmpty()) return emptyList()
    val sampleStarts = expandSampleStarts(stts, sizes.count) ?: return emptyList()
    val sampleOffsets = mapSampleOffsets(reader.fileSize, sizes, stsc, chunks) ?: return emptyList()
    val chapters = mutableListOf<JaChapter>()
    for (index in 0 until sizes.count) {
        if (parseBudget.samplesRemaining <= 0) break
        val offset = sampleOffsets[index]
        val ticks = sampleStarts[index]
        if (offset < 0 || ticks < 0) continue
        val sampleSize = sizes.fixed ?: sizes.sizes?.get(index) ?: continue
        if (sampleSize < 2 || sampleSize > MAX_TEXT_SAMPLE_BYTES) continue
        // A sample must fit entirely in one top-level mdat, not just within the file.
        val chunk = mediaData.binarySearch {
            when {
                offset < it.first -> 1
                offset > it.last -> -1
                else -> 0
            }
        }
        if (chunk < 0 || sampleSize > mediaData[chunk].last - offset + 1) continue
        if (sampleSize > parseBudget.textBytesRemaining) break
        parseBudget.samplesRemaining--
        parseBudget.textBytesRemaining -= sampleSize
        val bytes = try {
            reader.read(offset, sampleSize.toInt())
        } catch (_: Exception) {
            continue
        }
        val length = ((bytes.get(0).toInt() and 0xFF) shl 8) or (bytes.get(1).toInt() and 0xFF)
        if (length <= 0 || length > sampleSize - 2) continue
        val textBytes = ByteArray(length)
        bytes.position(2)
        bytes.get(textBytes)
        val text = decodeChapterText(textBytes)
        if (text.isEmpty()) continue
        val startMs = timeline.toMillis(ticks) ?: continue
        chapters += JaChapter(startMs, text)
    }
    return chapters
}

private fun parseStts(reader: ChapterReader, box: ChapterBox): SttsTable? {
    val bodySize = box.end - box.body
    if (bodySize < 8) return null
    val entryCount = reader.u32(box.body + 4)
    if (entryCount > MAX_CHAPTER_TABLE_ENTRIES) return null
    if (bodySize < 8 + entryCount * 8L) return null
    val count = entryCount.toInt()
    val counts = LongArray(count)
    val deltas = LongArray(count)
    var index = 0
    while (index < count) {
        val take = minOf(READ_CHUNK_ENTRIES, count - index)
        val buffer = reader.read(box.body + 8 + index * 8L, take * 8)
        repeat(take) { item ->
            counts[index + item] = buffer.int.toLong() and 0xffffffffL
            deltas[index + item] = buffer.int.toLong() and 0xffffffffL
        }
        index += take
    }
    return SttsTable(counts, deltas)
}

private fun parseStsc(reader: ChapterReader, box: ChapterBox): List<StscEntry>? {
    val bodySize = box.end - box.body
    if (bodySize < 8) return null
    val entryCount = reader.u32(box.body + 4)
    if (entryCount > MAX_CHAPTER_TABLE_ENTRIES) return null
    if (bodySize < 8 + entryCount * 12L) return null
    val count = entryCount.toInt()
    if (count == 0) return null
    val entries = ArrayList<StscEntry>(count)
    var previousFirst = 0L
    var index = 0
    while (index < count) {
        val take = minOf(READ_CHUNK_ENTRIES, count - index)
        val buffer = reader.read(box.body + 8 + index * 12L, take * 12)
        repeat(take) {
            val firstChunk = buffer.int.toLong() and 0xffffffffL
            val samplesPerChunk = buffer.int.toLong() and 0xffffffffL
            buffer.int // sample description index
            if (firstChunk < 1 || firstChunk <= previousFirst) return null
            if (samplesPerChunk < 1) return null
            if (index == 0 && it == 0 && firstChunk != 1L) return null
            previousFirst = firstChunk
            entries += StscEntry(firstChunk, samplesPerChunk)
        }
        index += take
    }
    return entries
}

private fun parseStsz(reader: ChapterReader, box: ChapterBox): SampleSizes? {
    val bodySize = box.end - box.body
    if (bodySize < 12) return null
    val fixedSize = reader.u32(box.body + 4)
    val sampleCount = reader.u32(box.body + 8)
    if (sampleCount > MAX_CHAPTER_SAMPLES) return null
    val count = sampleCount.toInt()
    if (fixedSize != 0L) return SampleSizes(count, fixedSize, null)
    if (bodySize < 12 + count * 4L) return null
    val sizes = LongArray(count)
    var index = 0
    while (index < count) {
        val take = minOf(READ_CHUNK_ENTRIES, count - index)
        val buffer = reader.read(box.body + 12 + index * 4L, take * 4)
        repeat(take) { item ->
            sizes[index + item] = buffer.int.toLong() and 0xffffffffL
        }
        index += take
    }
    return SampleSizes(count, null, sizes)
}

private fun parseChunkOffsets(reader: ChapterReader, box: ChapterBox, width: Int): LongArray? {
    val bodySize = box.end - box.body
    if (bodySize < 8) return null
    val chunkCount = reader.u32(box.body + 4)
    if (chunkCount > MAX_CHAPTER_TABLE_ENTRIES) return null
    if (bodySize < 8 + chunkCount * width.toLong()) return null
    val count = chunkCount.toInt()
    val offsets = LongArray(count)
    var index = 0
    while (index < count) {
        val take = minOf(READ_CHUNK_ENTRIES, count - index)
        val buffer = reader.read(box.body + 8 + index * width.toLong(), take * width)
        repeat(take) { item ->
            offsets[index + item] = if (width == 4) {
                buffer.int.toLong() and 0xffffffffL
            } else {
                buffer.long
            }
        }
        index += take
    }
    return offsets
}

private fun expandSampleStarts(stts: SttsTable, sampleCount: Int): LongArray? {
    val starts = LongArray(sampleCount) { -1L }
    var sample = 0
    var elapsed = 0L
    var overflow = false
    for (entry in stts.counts.indices) {
        val count = stts.counts[entry]
        if (count <= 0L) continue
        val delta = stts.deltas[entry]
        val take = minOf(count, (sampleCount - sample).toLong()).toInt()
        if (take <= 0) break
        var consumed = 0
        while (consumed < take) {
            starts[sample++] = elapsed
            consumed++
            if (elapsed > Long.MAX_VALUE - delta) {
                overflow = true
                break
            }
            elapsed += delta
        }
        if (overflow) break
        if (sample >= sampleCount) break
    }
    return if (sample == 0) null else starts
}

private fun mapSampleOffsets(
    fileSize: Long,
    sizes: SampleSizes,
    stsc: List<StscEntry>,
    chunks: LongArray,
): LongArray? {
    val count = sizes.count
    val offsets = LongArray(count) { -1L }
    var sampleIndex = 0
    var entryIndex = 0
    for (chunkIndex in chunks.indices) {
        if (sampleIndex >= count) break
        val chunkNumber = chunkIndex + 1L
        while (entryIndex + 1 < stsc.size && stsc[entryIndex + 1].firstChunk <= chunkNumber) {
            entryIndex++
        }
        if (stsc[entryIndex].firstChunk > chunkNumber) continue
        val samplesPerChunk = stsc[entryIndex].samplesPerChunk
        if (samplesPerChunk <= 0) continue
        val take = minOf(samplesPerChunk, (count - sampleIndex).toLong()).toInt()
        var offset = chunks[chunkIndex]
        var offsetValid = offset >= 0 && offset <= fileSize
        repeat(take) {
            val sampleSize = sizes.fixed ?: sizes.sizes?.get(sampleIndex) ?: -1L
            if (offsetValid && sampleSize in 1..MAX_TEXT_SAMPLE_BYTES.toLong() && offset <= fileSize - sampleSize) {
                offsets[sampleIndex] = offset
            }
            if (sampleSize < 0 || offset > Long.MAX_VALUE - sampleSize) {
                offsetValid = false
            } else if (offsetValid) {
                offset += sampleSize
                if (offset < 0) offsetValid = false
            }
            sampleIndex++
        }
    }
    return offsets
}

private fun ticksToMillis(ticks: Long, timescale: Long): Long? {
    if (ticks < 0 || timescale <= 0 || ticks > Long.MAX_VALUE / 1000L) return null
    return ticks * 1000L / timescale
}

private fun ChapterTimeline.toMillis(mediaTicks: Long): Long? {
    if (mediaTicks < 0L) return null
    val movieScale = movieTimescale ?: return ticksToMillis(mediaTicks, mediaTimescale)
    if (mediaTicks < mediaStartTicks) return null
    val duration = mediaDurationMovieTicks ?: return null
    val mediaScale = BigInteger.valueOf(mediaTimescale)
    val movie = BigInteger.valueOf(movieScale)
    val relative = BigInteger.valueOf(mediaTicks - mediaStartTicks)
    if (relative.multiply(movie) >= BigInteger.valueOf(duration).multiply(mediaScale)) return null
    val movieTicks = BigInteger.valueOf(leadMovieTicks).multiply(mediaScale).add(relative.multiply(movie))
    val millis = movieTicks.multiply(BIG_THOUSAND).divide(movie.multiply(mediaScale))
    if (millis > BigInteger.valueOf(Long.MAX_VALUE)) return null
    return millis.toLong()
}

private fun decodeChapterText(bytes: ByteArray): String {
    val text = when {
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        else -> String(bytes, Charsets.UTF_8)
    }
    return text.trim('\u0000', '\uFEFF').trim()
}

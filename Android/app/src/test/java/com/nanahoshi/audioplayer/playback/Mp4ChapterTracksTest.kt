package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.japaneseasmr.JaChapter
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Mp4ChapterTracksTest {
    private fun int(n: Int): ByteArray = ByteBuffer.allocate(4).putInt(n).array()
    private fun long(n: Long): ByteArray = ByteBuffer.allocate(8).putLong(n).array()
    private fun short(n: Int): ByteArray = ByteBuffer.allocate(2).putShort(n.toShort()).array()
    private fun bytes(text: String, charset: java.nio.charset.Charset = Charsets.UTF_8) = text.toByteArray(charset)

    private fun box(type: String, vararg bodies: ByteArray): ByteArray {
        val body = bodies.reduceOrNull(ByteArray::plus) ?: ByteArray(0)
        return int(body.size + 8) + bytes(type, Charsets.ISO_8859_1) + body
    }

    private fun fullBox(type: String, version: Int = 0, vararg bodies: ByteArray): ByteArray {
        val payload = byteArrayOf(version.toByte(), 0, 0, 0) +
            (bodies.reduceOrNull(ByteArray::plus) ?: ByteArray(0))
        return box(type, payload)
    }

    private fun tkhd(id: Long, version: Int = 0): ByteArray = if (version == 1) {
        fullBox("tkhd", 1, long(0), long(0), int(id.toInt()))
    } else {
        fullBox("tkhd", 0, int(0), int(0), int(id.toInt()))
    }

    private fun mdhd(timescale: Int, version: Int = 0): ByteArray = if (version == 1) {
        fullBox("mdhd", 1, long(0), long(0), int(timescale), int(0))
    } else {
        fullBox("mdhd", 0, int(0), int(0), int(timescale), int(0))
    }

    private fun hdlr(handler: String): ByteArray =
        fullBox("hdlr", 0, int(0), bytes(handler, Charsets.ISO_8859_1), ByteArray(12))

    private fun trefChap(ids: List<Long>): ByteArray =
        box("tref", box("chap", *ids.map { int(it.toInt()) }.toTypedArray()))

    private fun mvhd(timescale: Int, duration: Long, version: Int = 0): ByteArray = if (version == 1) {
        fullBox("mvhd", 1, long(0), long(0), int(timescale), long(duration))
    } else {
        fullBox("mvhd", 0, int(0), int(0), int(timescale), int(duration.toInt()))
    }

    private fun elst(version: Int, vararg entries: Pair<Long, Long>): ByteArray {
        require(version in 0..1)
        val encoded = entries.flatMap { (duration, mediaTime) ->
            if (version == 1) listOf(long(duration), long(mediaTime), int(0x00010000))
            else listOf(int(duration.toInt()), int(mediaTime.toInt()), int(0x00010000))
        }
        return fullBox("elst", version, int(entries.size), *encoded.toTypedArray())
    }

    private fun track(
        id: Long,
        handler: String,
        timescale: Int? = null,
        chapterRefs: List<Long> = emptyList(),
        stbl: ByteArray? = null,
        version: Int = 0,
        edts: ByteArray? = null,
    ): ByteArray {
        val children = mutableListOf(tkhd(id, version))
        if (edts != null) children += edts
        if (chapterRefs.isNotEmpty()) children += trefChap(chapterRefs)
        val mediaChildren = mutableListOf<ByteArray>()
        if (timescale != null) mediaChildren += mdhd(timescale, version)
        mediaChildren += hdlr(handler)
        if (stbl != null) mediaChildren += box("minf", box("stbl", stbl))
        children += box("mdia", *mediaChildren.toTypedArray())
        return box("trak", *children.toTypedArray())
    }

    private fun audioTrack(chapterRefs: List<Long>): ByteArray =
        track(id = 1, handler = "soun", chapterRefs = chapterRefs)

    private fun textTrack(
        id: Long,
        timescale: Int,
        stbl: ByteArray,
        handler: String = "text",
        version: Int = 0,
        edts: ByteArray? = null,
    ): ByteArray = track(id, handler, timescale, stbl = stbl, version = version, edts = edts)

    private fun stbl(vararg children: ByteArray): ByteArray =
        children.reduceOrNull(ByteArray::plus) ?: ByteArray(0)

    private fun stts(vararg entries: Pair<Int, Int>): ByteArray =
        fullBox("stts", 0, int(entries.size), *entries.flatMap { (count, delta) ->
            listOf(int(count), int(delta))
        }.toTypedArray())

    private fun stsc(vararg entries: Triple<Int, Int, Int>): ByteArray =
        fullBox("stsc", 0, int(entries.size), *entries.flatMap { (first, perChunk, desc) ->
            listOf(int(first), int(perChunk), int(desc))
        }.toTypedArray())

    private fun stsz(fixedSize: Int, sizes: List<Int> = emptyList()): ByteArray =
        if (fixedSize != 0) {
            fullBox("stsz", 0, int(fixedSize), int(sizes.size))
        } else {
            fullBox("stsz", 0, int(0), int(sizes.size), *sizes.map(::int).toTypedArray())
        }

    private fun stco(offsets: List<Long>): ByteArray =
        fullBox("stco", 0, int(offsets.size), *offsets.map { int(it.toInt()) }.toTypedArray())

    private fun co64(offsets: List<Long>): ByteArray =
        fullBox("co64", 0, int(offsets.size), *offsets.map { long(it) }.toTypedArray())

    private fun textSample(text: String): ByteArray {
        val encoded = bytes(text)
        return short(encoded.size) + encoded
    }

    private fun paddedSample(text: String, size: Int): ByteArray {
        val raw = textSample(text)
        require(raw.size <= size)
        return raw + ByteArray(size - raw.size)
    }

    private fun mp4(
        mdatBody: ByteArray,
        moovChildren: List<ByteArray>,
        beforeMdat: Int = 0,
    ): ByteArray {
        val ftyp = box("ftyp", bytes("isom", Charsets.ISO_8859_1), int(0), bytes("isom", Charsets.ISO_8859_1))
        val prefix = ByteArray(beforeMdat) { 0x5A }
        val payload = prefix + mdatBody
        return ftyp + box("mdat", payload) + box("moov", *moovChildren.toTypedArray())
    }

    private fun mdatDataStart(beforeMdat: Int, mdatBodySize: Int): Long {
        val ftypSize = 8 + 4 + 4 + 4
        return ftypSize + 8L + beforeMdat
    }

    private fun <T> withChannel(bytes: ByteArray, block: (FileChannel) -> T): T {
        val file = File.createTempFile("chapter-track", ".m4a")
        try {
            file.writeBytes(bytes)
            return file.inputStream().use { block(it.channel) }
        } finally {
            file.delete()
        }
    }

    @Test fun quickTimeFixedSamplesAcrossChunksAndLargeMdat() {
        val fixed = 12
        val samples = byteArrayOf(
            *paddedSample("One", fixed),
            *paddedSample("Two", fixed),
            *paddedSample("Three", fixed),
        )
        val filler = 200_000
        val dataStart = mdatDataStart(0, filler + samples.size) + filler
        val chunk1 = dataStart
        val chunk2 = dataStart + fixed
        val table = stbl(
            *listOf(
                stts(1 to 600, 2 to 300),
                stsc(Triple(1, 1, 1), Triple(2, 2, 1)),
                stsz(fixed, listOf(3, 3, 3)),
                co64(listOf(chunk1, chunk2)),
            ).toTypedArray(),
        )
        val content = mp4(
            mdatBody = ByteArray(filler) + samples,
            moovChildren = listOf(
                textTrack(id = 2, timescale = 600, stbl = table),
                audioTrack(listOf(2)),
            ),
        )
        withChannel(content) { channel ->
            val tags = readMp4Tags(channel)
            assertEquals(
                listOf(JaChapter(0, "One"), JaChapter(1000, "Two"), JaChapter(1500, "Three")),
                tags.chapters,
            )
        }
    }

    @Test fun quickTimeStcoSubsetChunksVersion1AndUtf16() {
        val prefix = ByteArray(64) { 0x33 }
        val first = textSample("Alpha")
        val corrupt = short(50) + bytes("x")
        val utf16 = bytes("日本", Charsets.UTF_16BE)
        val unicode = short(utf16.size + 2) + byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + utf16
        val dataStart = mdatDataStart(0, prefix.size + first.size + corrupt.size + unicode.size) + prefix.size
        val firstOffset = dataStart
        val corruptOffset = firstOffset + first.size
        val unicodeOffset = corruptOffset + corrupt.size
        val table = stbl(
            *listOf(
                stts(4 to 250),
                stsc(
                    Triple(1, 1, 1),
                    Triple(2, 1, 1),
                    Triple(3, 1, 1),
                    Triple(4, 1, 1),
                ),
                stsz(0, listOf(first.size, unicode.size, corrupt.size, unicode.size)),
                stco(listOf(firstOffset, 0xFFFF_FFF0L, corruptOffset, unicodeOffset)),
            ).toTypedArray(),
        )
        val content = mp4(
            mdatBody = prefix + first + corrupt + unicode,
            moovChildren = listOf(
                audioTrack(listOf(7)),
                textTrack(id = 7, timescale = 1000, stbl = table, version = 1),
            ),
        )
        withChannel(content) { channel ->
            assertEquals(
                listOf(JaChapter(0, "Alpha"), JaChapter(750, "日本")),
                readMp4Tags(channel).chapters,
            )
        }
    }

    @Test fun quickTimeUsesFirstReferencedTextTrackAndRejectsWrongHandlers() {
        val sample = textSample("Chapter")
        val base = mdatDataStart(0, sample.size)
        val table = stbl(
            *listOf(
                stts(1 to 1000),
                stsc(Triple(1, 1, 1)),
                stsz(0, listOf(sample.size)),
                stco(listOf(base)),
            ).toTypedArray(),
        )
        val wrong = textTrack(id = 3, timescale = 1000, stbl = table, handler = "soun")
        val valid = textTrack(id = 4, timescale = 1000, stbl = table)
        val content = mp4(
            mdatBody = sample,
            moovChildren = listOf(wrong, valid, audioTrack(listOf(99, 3, 4))),
        )
        withChannel(content) { channel ->
            assertEquals(listOf(JaChapter(0, "Chapter")), readMp4Tags(channel).chapters)
        }
        val outsideMedia = content.copyOf()
        bytes("free").copyInto(outsideMedia, base.toInt() - 4)
        withChannel(outsideMedia) { channel -> assertTrue(readMp4Tags(channel).chapters.isEmpty()) }
        val unreferenced = mp4(
            mdatBody = sample,
            moovChildren = listOf(valid, audioTrack(listOf(99))),
        )
        withChannel(unreferenced) { channel -> assertTrue(readMp4Tags(channel).chapters.isEmpty()) }
        val noRefs = mp4(
            mdatBody = sample,
            moovChildren = listOf(valid, track(id = 1, handler = "soun")),
        )
        withChannel(noRefs) { channel -> assertTrue(readMp4Tags(channel).chapters.isEmpty()) }
    }

    @Test fun validChplPrecedesQuickTimeAndInvalidChplFallsBack() {
        val sample = textSample("Track")
        val base = mdatDataStart(0, sample.size)
        val table = stbl(
            *listOf(
                stts(1 to 1000),
                stsc(Triple(1, 1, 1)),
                stsz(0, listOf(sample.size)),
                stco(listOf(base)),
            ).toTypedArray(),
        )
        val tracks = listOf(textTrack(id = 2, timescale = 1000, stbl = table), audioTrack(listOf(2)))
        val chplPayload = int(1 shl 24) + int(0) + byteArrayOf(1) + int(0) + int(12_500_000) + byteArrayOf(1, 65)
        val withChpl = mp4(
            mdatBody = sample,
            moovChildren = tracks + box("udta", box("chpl", chplPayload)),
        )
        withChannel(withChpl) { channel ->
            assertEquals(listOf(JaChapter(1250, "A")), readMp4Tags(channel).chapters)
        }
        val blankChplPayload = int(0) + int(0) + byteArrayOf(1) + int(0) + int(1000) + byteArrayOf(1, 32)
        val damaged = mp4(
            mdatBody = sample,
            moovChildren = tracks + box("udta", box("chpl", byteArrayOf(0, 0, 0, 0, 1))),
        )
        withChannel(damaged) { channel ->
            assertEquals(listOf(JaChapter(0, "Track")), readMp4Tags(channel).chapters)
        }
        val blank = mp4(
            mdatBody = sample,
            moovChildren = tracks + box("udta", box("chpl", blankChplPayload)),
        )
        withChannel(blank) { channel ->
            assertEquals(listOf(JaChapter(0, "Track")), readMp4Tags(channel).chapters)
        }
    }

    @Test fun malformedAndOversizedQuickTimeTablesAreIgnored() {
        val sample = textSample("X")
        val base = mdatDataStart(0, sample.size)
        fun file(stbl: ByteArray): ByteArray = mp4(
            mdatBody = sample,
            moovChildren = listOf(textTrack(id = 2, timescale = 1000, stbl = stbl), audioTrack(listOf(2))),
        )
        val oversizedStsz = fullBox("stsz", 0, int(0), int(MAX_SAMPLES + 1))
        val oversizedStts = fullBox("stts", 0, int(MAX_SAMPLES + 1))
        val oversizedStsc = fullBox("stsc", 0, int(MAX_SAMPLES + 1))
        val oversizedStco = fullBox("stco", 0, int(MAX_SAMPLES + 1))
        for (stblBox in listOf(
            stbl(stts(1 to 1), stsc(Triple(2, 1, 1)), stsz(0, listOf(sample.size)), stco(listOf(base))),
            stbl(oversizedStts, stsc(Triple(1, 1, 1)), stsz(0, listOf(sample.size)), stco(listOf(base))),
            stbl(stts(1 to 1), oversizedStsc, stsz(0, listOf(sample.size)), stco(listOf(base))),
            stbl(stts(1 to 1), stsc(Triple(1, 1, 1)), oversizedStsz, stco(listOf(base))),
            stbl(stts(1 to 1), stsc(Triple(1, 1, 1)), stsz(0, listOf(sample.size)), oversizedStco),
            stbl(stts(1 to 1), stsc(Triple(1, 0, 1)), stsz(0, listOf(sample.size)), stco(listOf(base))),
            stbl(stts(1 to 1), stsc(Triple(1, 1, 1)), stsz(0, listOf(sample.size))),
            stbl(fullBox("stts", 0, int(1), int(1)), stsc(Triple(1, 1, 1)), stsz(0, listOf(sample.size)), stco(listOf(base))),
        )) {
            withChannel(file(stblBox)) { channel ->
                assertTrue(readMp4Tags(channel).chapters.isEmpty())
            }
        }
        val malformedBox = mp4(
            mdatBody = sample,
            moovChildren = listOf(
                textTrack(id = 2, timescale = 1000, stbl = stbl(stts(1 to 1), stsc(Triple(1, 1, 1)), stsz(0, listOf(sample.size)), stco(listOf(base)))),
                audioTrack(listOf(2)),
                int(4) + bytes("free", Charsets.ISO_8859_1),
            ),
        )
        withChannel(malformedBox) { channel -> assertTrue(readMp4Tags(channel).chapters.isEmpty()) }
        withChannel(file(stbl(stts(1 to 1), stsc(Triple(1, 1, 1)), stsz(0, listOf(sample.size)), stco(listOf(base))))) { channel ->
            val size = channel.size()
            assertTrue(readQuickTimeChapters(channel, -1, size, emptyList()).isEmpty())
            assertTrue(readQuickTimeChapters(channel, 0, 0, emptyList()).isEmpty())
            assertTrue(readQuickTimeChapters(channel, 0, size + 1, emptyList()).isEmpty())
            assertTrue(readQuickTimeChapters(channel, size, size + 10, emptyList()).isEmpty())
        }
    }

    @Test fun corruptAndTruncatedSamplesAreSkipped() {
        val prefix = ByteArray(16) { 0x22 }
        val valid = textSample("Good")
        val emptyText = short(0)
        val shortHeader = byteArrayOf(0)
        val tooLarge = short(20) + bytes("tiny")
        val blobs = listOf(valid, emptyText, shortHeader, tooLarge)
        val dataStart = mdatDataStart(0, prefix.size + blobs.sumOf { it.size }) + prefix.size
        val offsets = mutableListOf<Long>()
        var cursor = dataStart
        for (blob in blobs) {
            offsets += cursor
            cursor += blob.size
        }
        val table = stbl(
            *listOf(
                stts(4 to 100),
                stsc(Triple(1, 4, 1)),
                stsz(0, blobs.map { it.size }),
                stco(offsets),
            ).toTypedArray(),
        )
        val content = mp4(
            mdatBody = prefix + blobs.reduce(ByteArray::plus),
            moovChildren = listOf(textTrack(id = 2, timescale = 1000, stbl = table), audioTrack(listOf(2))),
        )
        withChannel(content) { channel ->
            assertEquals(listOf(JaChapter(0, "Good")), readMp4Tags(channel).chapters)
        }
    }

    @Test fun outOfRangeChplFallsBackToQuickTimeWithoutBreakingValidChpl() {
        val sample = textSample("Track")
        val base = mdatDataStart(0, sample.size)
        val table = stbl(stts(1 to 1000), stsc(Triple(1, 1, 1)), stsz(0, listOf(sample.size)), stco(listOf(base)))
        val tracks = listOf(textTrack(id = 2, timescale = 1000, stbl = table), audioTrack(listOf(2)))
        fun chpl(vararg chapters: Pair<Long, Int>): ByteArray {
            val encoded = chapters.flatMap { (ticks, title) ->
                listOf(long(ticks), byteArrayOf(1, title.toByte()))
            }.reduce(ByteArray::plus)
            return box("udta", box("chpl", int(1 shl 24) + int(0) + byteArrayOf(chapters.size.toByte()) + encoded))
        }
        withChannel(mp4(sample, tracks + chpl(0L to 0))) { channel ->
            assertEquals(listOf(JaChapter(0, "Track")), readMp4Tags(channel).chapters)
        }
        val late = chpl(25_000_000L to 65)
        val byMovie = mp4(sample, tracks + mvhd(1000, 2000) + late)
        withChannel(byMovie) { channel ->
            assertEquals(listOf(JaChapter(0, "Track")), readMp4Tags(channel).chapters)
            assertEquals(listOf(JaChapter(0, "Track")), readMp4Tags(channel, 2000).chapters)
        }
        val noMovieDuration = mp4(sample, tracks + late)
        withChannel(noMovieDuration) { channel ->
            assertEquals(listOf(JaChapter(0, "Track")), readMp4Tags(channel, 2000).chapters)
        }
        val validChpl = chpl(1_250_000L to 65)
        val withMovie = mp4(sample, tracks + mvhd(1000, 2000) + validChpl)
        withChannel(withMovie) { channel ->
            assertEquals(listOf(JaChapter(125, "A")), readMp4Tags(channel).chapters)
            assertEquals(listOf(JaChapter(125, "A")), readMp4Tags(channel, 2000).chapters)
        }
        val mixedChpl = chpl(1_250_000L to 65, 25_000_000L to 66)
        val mixed = mp4(sample, tracks + mvhd(1000, 2000) + mixedChpl)
        withChannel(mixed) { channel ->
            assertEquals(listOf(JaChapter(125, "A"), JaChapter(2500, "B")), readMp4Tags(channel).chapters)
            assertEquals(listOf(JaChapter(125, "A")), normalizeChapters(readMp4Tags(channel, 2000).chapters, 2000))
        }
        val v1Movie = mp4(sample, tracks + mvhd(1000, 2000, version = 1) + late)
        withChannel(v1Movie) { channel ->
            assertEquals(listOf(JaChapter(0, "Track")), readMp4Tags(channel).chapters)
        }
    }

    @Test fun multipleChapterRefsSkipEmptyCorruptAndUnsupportedEditsWithinBudget() {
        val second = textSample("Second")
        val emptySample = short(0)
        val corruptText = short(20) + bytes("tiny")
        val media = emptySample + corruptText + second
        val secondOffset = mdatDataStart(0, media.size) + emptySample.size + corruptText.size
        val base = mdatDataStart(0, media.size)
        val emptyTable = stbl(stts(1 to 500), stsc(Triple(1, 1, 1)), stsz(0, listOf(emptySample.size)), stco(listOf(base)))
        val corruptTable = stbl(stts(1 to 500), stsc(Triple(1, 1, 1)), stsz(0, listOf(corruptText.size)), stco(listOf(base + emptySample.size)))
        val secondTable = stbl(stts(1 to 500), stsc(Triple(1, 1, 1)), stsz(0, listOf(second.size)), stco(listOf(secondOffset)))
        val lateEdit = box("edts", elst(0, 2500L to -1L, 500L to 0L))
        val lateTrack = mp4(media, listOf(
            mvhd(1000, 2000),
            textTrack(id = 2, timescale = 500, stbl = secondTable, edts = lateEdit),
            textTrack(id = 3, timescale = 500, stbl = secondTable),
            audioTrack(listOf(2, 3)),
        ))
        withChannel(lateTrack) { channel ->
            assertEquals(listOf(JaChapter(0, "Second")), readMp4Tags(channel).chapters)
        }
        val unsupportedEdts = box("edts", elst(0, 500L to -2L))
        val candidates = listOf(
            mp4(media, listOf(textTrack(id = 2, timescale = 500, stbl = emptyTable), textTrack(id = 3, timescale = 500, stbl = secondTable), audioTrack(listOf(2, 3)))),
            mp4(media, listOf(textTrack(id = 2, timescale = 500, stbl = corruptTable), textTrack(id = 3, timescale = 500, stbl = secondTable), audioTrack(listOf(2, 3)))),
            mp4(media, listOf(textTrack(id = 2, timescale = 500, stbl = int(4)), textTrack(id = 3, timescale = 500, stbl = secondTable), audioTrack(listOf(2, 3)))),
            mp4(media, listOf(textTrack(id = 2, timescale = 500, stbl = secondTable, edts = unsupportedEdts), textTrack(id = 3, timescale = 500, stbl = secondTable), audioTrack(listOf(2, 3)))),
            mp4(media, listOf(textTrack(id = 2, timescale = 500, stbl = secondTable, edts = box("edts", elst(0, 500L to -1L, 1000L to 600L, 200L to -1L))), textTrack(id = 3, timescale = 500, stbl = secondTable), audioTrack(listOf(2, 3)))),
        )
        for (file in candidates) {
            withChannel(file) { channel ->
                assertEquals(listOf(JaChapter(0, "Second")), readMp4Tags(channel).chapters)
            }
        }
        val sampleCount = MAX_SAMPLES
        val hugeBody = ByteArray(sampleCount * 4)
        val hugeStart = mdatDataStart(0, hugeBody.size + second.size)
        val hugeTable = stbl(
            stts(sampleCount to 1),
            stsc(Triple(1, sampleCount, 1)),
            fullBox("stsz", 0, int(4), int(sampleCount)),
            stco(listOf(hugeStart)),
        )
        val lateTable = stbl(
            stts(1 to 1),
            stsc(Triple(1, 1, 1)),
            stsz(0, listOf(second.size)),
            stco(listOf(hugeStart + hugeBody.size)),
        )
        val exhausted = mp4(
            mdatBody = hugeBody + second,
            moovChildren = listOf(
                textTrack(id = 2, timescale = 1000, stbl = hugeTable),
                textTrack(id = 3, timescale = 1000, stbl = lateTable),
                audioTrack(listOf(2, 3)),
            ),
        )
        withChannel(exhausted) { channel -> assertTrue(readMp4Tags(channel).chapters.isEmpty()) }
    }

    @Test fun editListLeadAndMediaTimeTrimUseBothTimescales() {
        for (version in 0..1) {
            val texts = listOf("Before", "A", "B", "After")
            val samples = texts.map(::textSample)
            val mdatBody = samples.reduce(ByteArray::plus)
            var cursor = mdatDataStart(0, mdatBody.size)
            val offsets = samples.map { sample -> cursor.also { cursor += sample.size } }
            val table = stbl(
                stts(1 to 600, 1 to 300, 1 to 300, 1 to 300),
                stsc(Triple(1, 4, 1)),
                stsz(0, samples.map { it.size }),
                stco(offsets),
            )
            val edts = box("edts", elst(version, 500L to -1L, 1000L to 600L))
            val file = mp4(
                mdatBody,
                listOf(
                    mvhd(1000, 1500, version),
                    textTrack(id = 2, timescale = 600, stbl = table, version = version, edts = edts),
                    audioTrack(listOf(2)),
                ),
            )
            withChannel(file) { channel ->
                assertEquals(
                    listOf(JaChapter(500, "A"), JaChapter(1000, "B")),
                    readMp4Tags(channel).chapters,
                )
            }
        }
        val sample = textSample("A")
        val base = mdatDataStart(0, sample.size)
        val table = stbl(stts(1 to 600), stsc(Triple(1, 1, 1)), stsz(0, listOf(sample.size)), stco(listOf(base)))
        val unsupportedEdits = listOf(
            box("edts"),
            box("edts", elst(0, 500L to -2L)),
            box("edts", elst(0, 500L to -1L, 1000L to 600L, 200L to -1L)),
            box("edts", elst(0, 500L to -1L, 1000L to 600L, 1000L to 600L)),
            box("edts", fullBox("elst", 0, int(1), int(1000), int(600), int(0x0000_8000))),
            box("edts", fullBox("elst", 0, int(1), int(0), int(0), int(0x0001_0000))),
            box("edts", fullBox("elst", 2, int(0))),
            box("edts", fullBox("elst", 1, int(1025))),
            box("edts", elst(0, 1000L to 600L), elst(0, 1000L to 600L)),
        )
        for (edts in unsupportedEdits) {
            val file = mp4(
                sample,
                listOf(
                    mvhd(1000, 1000),
                    textTrack(id = 2, timescale = 600, stbl = table, edts = edts),
                    audioTrack(listOf(2)),
                ),
            )
            withChannel(file) { channel -> assertTrue(readMp4Tags(channel).chapters.isEmpty()) }
        }
    }

    private companion object {
        const val MAX_SAMPLES = 16384
    }
}

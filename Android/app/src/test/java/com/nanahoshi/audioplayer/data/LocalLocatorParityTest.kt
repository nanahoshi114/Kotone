package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.data.db.TrackEntity
import java.io.File
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalLocatorParityTest {
    private val track = TrackEntity(1, TrackSource.LOCAL, "voice", null, 30000, null, null, null, null, null, 0)

    private fun checkAbsolute(raw: String) {
        val path = File(raw).normalize().path
        assertEquals(raw, path, localLocator(raw))
        val parent = path.substringBeforeLast('/').ifBlank { path }
        val expected = ContentIdentity("local:$path", "local:$parent", TrackSource.LOCAL)
        assertEquals(raw, expected, ContentIdentity.resolve(track.copy(localUri = raw)))
    }

    @Test fun absolutePathsPreserveLegacyIdentity() {
        listOf(
            "/", "//", "///", "/music/", "/../a", "/music/album/.", "/music/album/..",
            "//music//album///02.mp3", "/a/.../b/.hidden/..", "/a/.. /b", "/a/././/b",
            "/music/日本語/😀 #1 [a+b]%20?x=1&y=2.flac", "/a/b\\c/x:y.flac",
            "/" + (1..128).joinToString("/") { "d$it" },
        ).forEach(::checkAbsolute)
        val random = Random(0x5A17C0DE)
        val names = listOf("voice.ogg", "日本語", "😀", "é", "e\u0301", "a b", "a%2Fb", "a\\b", "a#b")
        val edges = names + listOf("", ".", "..", "...", ".hidden", "a/../b", "a//b", "a/")
        repeat(800) { i ->
            val atoms = if (i % 2 == 0) names else edges
            val parts = List(1 + random.nextInt(12)) { atoms[random.nextInt(atoms.size)] }
            checkAbsolute(parts.joinToString("/", prefix = "/"))
        }
    }

    @Test fun colonTerminatedFirstSegmentKeepsFileUriIdentity() {
        val raw = "/qa:/a.lrc"
        assertEquals(
            ContentIdentity.resolve(track.copy(localUri = "file:///qa:/a.lrc")),
            ContentIdentity.resolve(track.copy(localUri = raw)),
        )
        checkAbsolute(raw)
        checkAbsolute("/music/qa:/a.lrc")
    }

    @Test fun colonTerminatedSingleSegmentKeepsLegacyIdentity() {
        checkAbsolute("/qa:")
    }

    @Test fun uriHandlingRemainsSeparateFromRawPaths() {
        assertEquals("/a/b c", localLocator("file:///a/./b%20c"))
        assertEquals("/a/b%20c", localLocator("/a/b%20c"))
        val tree = "content://docs/tree/root/document/primary%3aMusic%2f01.flac"
        val direct = "content://docs/document/primary%3AMusic%2F01.flac"
        assertEquals(direct, localLocator(tree))
        assertEquals(null, localLocator("file:relative"))
    }
}

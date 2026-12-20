package com.nanahoshi.audioplayer.ui.player

import com.nanahoshi.audioplayer.playback.SubtitleDisplayMode
import com.nanahoshi.audioplayer.playback.SubtitleExportFormat
import com.nanahoshi.audioplayer.playback.SubtitleExportSnapshot
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SubtitleSaveRequestTest {
    @Test fun consumesOriginalRequestOnceAndClearsOnCancellation() {
        val holder = SubtitleSaveRequest()
        val request = PendingSubtitleSave(SubtitleExportSnapshot("track", emptyList(), 10, 500),
            SubtitleExportFormat.SRT, SubtitleDisplayMode.ORIGINAL, true)
        holder.value = request
        assertSame(request, holder.consume())
        assertNull(holder.consume())
        holder.value = request
        holder.consume()
        assertNull(holder.value)
        assertNull(SubtitleSaveRequest().consume())
    }
}

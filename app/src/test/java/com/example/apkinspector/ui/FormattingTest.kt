package com.example.apkinspector.ui

import com.example.apkinspector.ui.components.formatBytes
import com.example.apkinspector.ui.components.formatDuration
import org.junit.Assert.assertEquals
import org.junit.Test

class FormattingTest {
    @Test fun bytes() {
        assertEquals("unknown", formatBytes(-1))
        assertEquals("512 B", formatBytes(512))
        assertEquals("1.5 KB", formatBytes(1536))
        assertEquals("180.1 MB", formatBytes(188_850_000))
        assertEquals("2.00 GB", formatBytes(2L * 1024 * 1024 * 1024))
    }

    @Test fun durations() {
        assertEquals("42 s", formatDuration(42_000))
        assertEquals("5 min", formatDuration(5 * 60_000L))
        assertEquals("2 h 3 min", formatDuration((2 * 60 + 3) * 60_000L))
    }
}

package dev.signalengine.feature.widget

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class SignalDigestWidgetTest {

    @Test
    fun `visibleHeadlineCount adapts between 3 and 5 based on height`() {
        assertEquals(3, visibleHeadlineCount(140.dp))
        assertEquals(3, visibleHeadlineCount(189.dp))
        assertEquals(4, visibleHeadlineCount(190.dp))
        assertEquals(4, visibleHeadlineCount(259.dp))
        assertEquals(5, visibleHeadlineCount(260.dp))
        assertEquals(5, visibleHeadlineCount(340.dp))
    }

    @Test
    fun `formatScoreBadge handles standard and fractional scores`() {
        assertEquals("92", formatScoreBadge(92.4))
        assertEquals("87", formatScoreBadge(86.6))
        assertEquals("8.5", formatScoreBadge(8.5))
        assertEquals("0", formatScoreBadge(-3.0))
        assertEquals("0", formatScoreBadge(Double.NaN))
    }

    @Test
    fun `formatRelativeTimestamp formats recent and older durations`() {
        val now = 1_700_000_000_000L
        assertEquals("Just now", formatRelativeTimestamp(now - 30_000L, now))
        assertEquals("5m ago", formatRelativeTimestamp(now - 5 * 60_000L, now))
        assertEquals("3h ago", formatRelativeTimestamp(now - 3 * 3_600_000L, now))
        assertEquals("2d ago", formatRelativeTimestamp(now - 2 * 86_400_000L, now))
        assertEquals("Just now", formatRelativeTimestamp(now + 10_000L, now))
    }

    @Test
    fun `widget sync contract exposes expected action strings`() {
        assertEquals("dev.signalengine.ACTION_TRIGGER_DELTA_SYNC", WidgetSyncContract.ACTION_TRIGGER_DELTA_SYNC)
        assertEquals("dev.signalengine.ACTION_OPEN_DIGEST", WidgetSyncContract.ACTION_OPEN_DIGEST)
    }
}

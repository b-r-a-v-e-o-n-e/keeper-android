package bg.keeper.core

import bg.keeper.core.address.Transport
import bg.keeper.core.media.ContentRange
import bg.keeper.core.media.ExportDownload
import bg.keeper.core.media.RangeChunkPlanner
import bg.keeper.core.media.StreamBudget
import bg.keeper.core.model.Decode
import bg.keeper.core.model.Segment
import bg.keeper.core.playback.ActivitySeries
import bg.keeper.core.playback.Coverage
import bg.keeper.core.playback.DayMapping
import bg.keeper.core.schedule.WeekSchedule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class DayMappingTest {
    private val sofia = ZoneId.of("Europe/Sofia")

    @Test fun localDayInSofiaTouchesTwoUtcDaysPlusPrevious() {
        val b = DayMapping.localDayBounds(LocalDate.of(2026, 12, 3), sofia) // UTC+2 in winter
        assertEquals(Instant.parse("2026-12-02T22:00:00Z").epochSecond, b.first)
        assertEquals(86_400L, b.last + 1 - b.first)
        assertEquals(listOf("2026-12-01", "2026-12-02", "2026-12-03"), DayMapping.utcDaysToQuery(b.first, b.last + 1))
    }

    @Test fun dstDaysAre23And25Hours() {
        val spring = DayMapping.localDayBounds(LocalDate.of(2026, 3, 29), sofia)
        val autumn = DayMapping.localDayBounds(LocalDate.of(2026, 10, 25), sofia)
        assertEquals(23 * 3600L, spring.last + 1 - spring.first)
        assertEquals(25 * 3600L, autumn.last + 1 - autumn.first)
    }

    @Test fun utcDayQueryIncludesDayBeforeForMidnightCrossers() {
        val from = Instant.parse("2026-12-03T00:00:00Z").epochSecond
        assertEquals(listOf("2026-12-02", "2026-12-03"), DayMapping.utcDaysToQuery(from, from + 3600))
    }

    @Test fun mergeDeduplicatesAndKeepsMidnightCrosser() {
        val d = Instant.parse("2026-12-03T00:00:00Z").epochSecond
        val crosser = Segment("a.mp4", "c/2026/12/02/23/a.mp4", d - 30, d + 30, 1, "p")
        val inDay = Segment("b.mp4", "c/2026/12/03/00/b.mp4", d + 30, d + 90, 1, "p")
        val dupFromBackup = inDay.copy(destination = "backup")
        val before = Segment("z.mp4", "c/2026/12/02/22/z.mp4", d - 3600, d - 3000, 1, "p")
        val merged = DayMapping.mergeForWindow(listOf(listOf(before, crosser), listOf(inDay, dupFromBackup)), d, d + 86_400)
        assertEquals(listOf("a.mp4", "b.mp4"), merged.map { it.name })
        assertEquals(crosser to 10L, DayMapping.segmentAtOrAfter(merged, d - 20))
        assertEquals(inDay to 0L, DayMapping.segmentAtOrAfter(merged, d + 30))
        assertNull(DayMapping.segmentAtOrAfter(merged, d + 100))
    }

    @Test fun coverageMergesSmallGaps() {
        val s = listOf(
            Segment("1", "", 0, 10, 0, ""), Segment("2", "", 11, 20, 0, ""), Segment("3", "", 30, 40, 0, ""),
        )
        assertEquals(listOf(0L until 20L, 30L until 35L), Coverage.intervals(s, 0, 35))
    }
}

class ActivityTest {
    @Test fun smoothingIgnoresUnknown() {
        val v = listOf(null, 10, null, 30, null, null, null)
        val s = ActivitySeries.smooth(v, radius = 1)
        assertEquals(10.0, s[0]!!, 0.0)
        assertEquals(20.0, s[2]!!, 0.0)
        assertNull(s[5])
        assertEquals(v.size, s.size)
    }

    @Test fun bucketIndex() {
        assertEquals(0, ActivitySeries.bucketOf(1000, 1000))
        assertEquals(2879, ActivitySeries.bucketOf(1000 + 86_399, 1000))
        assertNull(ActivitySeries.bucketOf(1000 + 86_400, 1000))
        assertNull(ActivitySeries.bucketOf(999, 1000))
    }
}

class WeekScheduleTest {
    @Test fun wireRoundTripAndNvrSemantics() {
        assertEquals(WeekSchedule.filled(WeekSchedule.CONTINUOUS), WeekSchedule.fromWire(emptyList()))
        assertNull(WeekSchedule.fromWire(List(335) { 0 }))
        assertNull(WeekSchedule.fromWire(List(336) { 3 }))
        val s = WeekSchedule.filled(WeekSchedule.OFF).paint(DayOfWeek.FRIDAY, 47, DayOfWeek.MONDAY, 36, WeekSchedule.MOTION)
        val wire = s.toWire()
        assertEquals(336, wire.size)
        assertEquals(0, wire[0])          // Monday 00:00
        assertEquals(2, wire[36])         // Monday 18:00
        assertEquals(2, wire[4 * 48 + 47]) // Friday 23:30
        assertEquals(0, wire[5 * 48 + 40]) // Saturday untouched
        assertEquals(s, WeekSchedule.fromWire(wire))
        assertTrue(s.needsMotion)
    }

    @Test fun modeIsEvaluatedInNvrZoneNotPhoneZone() {
        val s = WeekSchedule.filled(WeekSchedule.OFF).paint(DayOfWeek.MONDAY, 0, DayOfWeek.MONDAY, 0, WeekSchedule.CONTINUOUS)
        // Sunday 22:10 UTC = Monday 00:10 in Sofia (UTC+2 in winter)
        val t = Instant.parse("2026-11-29T22:10:00Z")
        assertEquals(WeekSchedule.CONTINUOUS, s.modeAt(t, ZoneId.of("Europe/Sofia")))
        assertEquals(WeekSchedule.OFF, s.modeAt(t, ZoneId.of("UTC")))
    }
}

class MediaTest {
    @Test fun contentRangeParsing() {
        assertEquals(ContentRange(0, 33_554_431, 41_943_040), ContentRange.parse("bytes 0-33554431/41943040"))
        assertEquals(ContentRange(5, 9, null), ContentRange.parse("bytes 5-9/*"))
        assertNull(ContentRange.parse("bytes */41943040"))
        assertNull(ContentRange.parse("bytes 9-5/10"))
        assertNull(ContentRange.parse("bytes 0-10/10"))
        assertNull(ContentRange.parse("items 0-1/2"))
        assertNull(ContentRange.parse(null))
    }

    @Test fun chunkPlanFollowsTheNvr32MiBCap() {
        // what pinvr 0.6.0 answered for a 40 MiB file (api-contract §6.3)
        val first = ContentRange.parse("bytes 0-33554431/41943040")!!
        assertEquals(33_554_432L, RangeChunkPlanner.next(first, null))
        val second = ContentRange.parse("bytes 33554432-41943039/41943040")!!
        assertNull(RangeChunkPlanner.next(second, null))
        assertEquals("bytes=0-", RangeChunkPlanner.rangeHeader(0, null))
        assertEquals("bytes=100-199", RangeChunkPlanner.rangeHeader(100, 100))
        assertEquals("bytes=0-33554431", RangeChunkPlanner.rangeHeader(0, 50L * 1024 * 1024))
        assertNull(RangeChunkPlanner.next(ContentRange(0, 99, 1000), 100))
    }

    @Test fun streamBudgets() {
        assertEquals(1, StreamBudget.defaultFor(Transport.TOR).limit)
        assertEquals(2, StreamBudget.of(Transport.TOR, 9).limit)
        assertEquals(4, StreamBudget.defaultFor(Transport.YGGDRASIL).limit)
        assertEquals(16, StreamBudget.defaultFor(Transport.DIRECT).limit)
        val b = StreamBudget.of(Transport.TOR, 2)
        assertEquals(setOf("c3", "c1"), b.select(listOf("c1", "c2", "c3"), focused = "c3"))
        assertEquals(setOf("c1", "c2"), b.select(listOf("c1", "c2", "c3"), focused = "hidden"))
        assertTrue(b.select(emptyList(), null).isEmpty())
    }

    @Test fun exportHelpers() {
        assertEquals("keeper_Gate_H264_20261203_184024-184100.mp4",
            ExportDownload.fileName("attachment; filename=\"keeper_Gate_H264_20261203_184024-184100.mp4\"", "x.mp4"))
        assertEquals("_.._etc_passwd.mp4",ExportDownload.fileName("attachment; filename=\"../../etc/passwd\"", "x.mp4"))
        assertEquals("fallback.mp4", ExportDownload.fileName(null, "fallback.mp4"))
        assertEquals(0.5, ExportDownload.estimatedProgress(50, 100)!!, 0.0)
        assertEquals(0.99, ExportDownload.estimatedProgress(200, 100)!!, 0.0)
        assertNull(ExportDownload.estimatedProgress(5, 0))
    }
}

class DecodeTest {
    private fun obj(s: String) = Json.parseToJsonElement(s) as JsonObject

    @Test fun hiddenCameraRevealsNothing() {
        val list = Decode.cameras(obj("""{"cameras":[{"access":false,"camera":{"enabled":true,"id":"aadf8201","name":"Yard H265"}}]}"""))
        val c = list.single()
        assertFalse(c.access)
        assertEquals("Yard H265", c.name)
        assertNull(c.status)
        assertNull(c.kind)
    }

    @Test fun unknownFieldsAndRolesAreTolerated() {
        val me = Decode.me(obj("""{"user":{"id":3,"username":"x","role":"superuser","future":1},"csrf":"c","two_factor":true,"new":[]}"""))
        assertEquals(bg.keeper.core.model.Role.VIEWER, me.user.role)
        assertTrue(me.twoFactor)
    }

    @Test fun aboutVersionIsUnderHost() {
        val a = Decode.about(obj("""{"host":{"arch":"x86_64","version":"0.6.0"},"lan_addresses":["192.0.2.2"],"port":17080}"""))
        assertEquals("0.6.0", a.version)
        assertEquals(listOf("192.0.2.2"), a.lanAddresses)
    }
}

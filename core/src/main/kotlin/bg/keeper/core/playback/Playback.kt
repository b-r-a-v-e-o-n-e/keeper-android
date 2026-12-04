package bg.keeper.core.playback

import bg.keeper.core.model.Segment
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The NVR files recordings under UTC days, and a segment that starts before UTC midnight is listed under the
 * previous day even when it ends after it. The user thinks in their own local day. This maps one to the other.
 */
object DayMapping {
    /** [from, to) of a local calendar day in UNIX seconds (DST aware: 23 h / 25 h days come out right). */
    fun localDayBounds(day: LocalDate, zone: ZoneId): LongRange {
        val start = day.atStartOfDay(zone).toEpochSecond()
        val end = day.plusDays(1).atStartOfDay(zone).toEpochSecond()
        return start until end
    }

    /**
     * Every UTC day whose recordings list can contain a segment that overlaps [from, to): the UTC days touched,
     * plus the day before the first one (a segment that started before UTC midnight is filed there).
     */
    fun utcDaysToQuery(from: Long, to: Long): List<String> {
        require(to > from)
        val first = Instant.ofEpochSecond(from).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
        val last = Instant.ofEpochSecond(to - 1).atZone(ZoneOffset.UTC).toLocalDate()
        val out = ArrayList<String>()
        var d = first
        while (!d.isAfter(last)) {
            out += d.toString() // ISO yyyy-MM-dd, which is what the NVR expects
            d = d.plusDays(1)
        }
        return out
    }

    /** Merge lists of several UTC days: de-duplicate by name (as the NVR does), keep overlaps with [from, to), sort by start. */
    fun mergeForWindow(lists: List<List<Segment>>, from: Long, to: Long): List<Segment> =
        lists.flatten()
            .distinctBy { it.name }
            .filter { it.end > from && it.start < to }
            .sortedBy { it.start }

    /** Segment playing at instant t, or the next one after t (for "tap on the timeline = play from here"). */
    fun segmentAtOrAfter(segments: List<Segment>, t: Long): Pair<Segment, Long>? {
        val sorted = segments.sortedBy { it.start }
        sorted.firstOrNull { t >= it.start && t < it.end }?.let { return it to (t - it.start) }
        return sorted.firstOrNull { it.start > t }?.let { it to 0L }
    }
}

/**
 * Motion activity for an arbitrary window (a local day spans 2-3 UTC days, each with its own 2880-bucket array).
 * Returns (unix second at bucket start, value) for every known bucket inside [from, to).
 */
object ActivityWindow {
    fun points(byUtcDay: Map<String, List<Int?>>, from: Long, to: Long): List<Pair<Long, Int>> {
        val out = ArrayList<Pair<Long, Int>>()
        for ((day, values) in byUtcDay) {
            val dayStart = java.time.LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toEpochSecond()
            values.forEachIndexed { i, v ->
                val t = dayStart + i.toLong() * ActivitySeries.STEP_SECS
                if (v != null && t + ActivitySeries.STEP_SECS > from && t < to) out += t to v
            }
        }
        return out.sortedBy { it.first }
    }
}

/** Recorded coverage of a window, for the "General" lane of the timeline. Overlapping segments are merged. */
object Coverage {
    fun intervals(segments: List<Segment>, from: Long, to: Long): List<LongRange> {
        val clipped = segments
            .map { maxOf(it.start, from) to minOf(it.end, to) }
            .filter { it.second > it.first }
            .sortedBy { it.first }
        val out = ArrayList<LongRange>()
        var curS = -1L
        var curE = -1L
        for ((s, e) in clipped) {
            if (curS < 0) { curS = s; curE = e; continue }
            if (s <= curE + 2) { // the NVR itself treats gaps of <= 2 s as continuous (export plan)
                curE = maxOf(curE, e)
            } else {
                out += curS until curE; curS = s; curE = e
            }
        }
        if (curS >= 0) out += curS until curE
        return out
    }
}

/**
 * Motion activity (`/cameras/{id}/activity`): 2880 buckets of 30 s, each the max motion score 0..254 or null (unknown).
 * The timeline draws the raw values and a smoothed line on top.
 */
object ActivitySeries {
    const val BUCKETS = 2880
    const val STEP_SECS = 30

    /** Centered moving average over known values only; a bucket with no known neighbour stays null. */
    fun smooth(values: List<Int?>, radius: Int = 4): List<Double?> {
        require(radius >= 0)
        return values.indices.map { i ->
            var sum = 0.0
            var n = 0
            for (j in maxOf(0, i - radius)..minOf(values.lastIndex, i + radius)) {
                values[j]?.let { sum += it; n++ }
            }
            if (n == 0) null else sum / n
        }
    }

    /** Bucket index of a UNIX second inside the UTC day starting at [utcDayStart], or null outside. */
    fun bucketOf(t: Long, utcDayStart: Long): Int? {
        val i = ((t - utcDayStart) / STEP_SECS)
        return if (t < utcDayStart || i >= BUCKETS) null else i.toInt()
    }
}

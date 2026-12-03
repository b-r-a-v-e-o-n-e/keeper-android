package bg.keeper.core.schedule

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * Weekly recording schedule exactly as the NVR stores it (`camera.schedule`): 7 × 48 half-hour cells,
 * cell 0 = Monday 00:00–00:30 **in the NVR's local time zone** (not the phone's). 0 off, 1 continuous, 2 motion.
 * An empty list on the NVR means "continuous"; [toWire] sends the full 336 cells.
 */
class WeekSchedule private constructor(private val cells: ByteArray) {
    companion object {
        const val CELLS = 7 * 48
        const val OFF: Byte = 0
        const val CONTINUOUS: Byte = 1
        const val MOTION: Byte = 2

        fun filled(mode: Byte = CONTINUOUS): WeekSchedule {
            require(mode in OFF..MOTION)
            return WeekSchedule(ByteArray(CELLS) { mode })
        }

        /** From the API list. Empty = all continuous (NVR semantics). Wrong size or values → null (do not guess). */
        fun fromWire(list: List<Int>): WeekSchedule? {
            if (list.isEmpty()) return filled(CONTINUOUS)
            if (list.size != CELLS || list.any { it !in 0..2 }) return null
            return WeekSchedule(ByteArray(CELLS) { list[it].toByte() })
        }

        fun index(day: DayOfWeek, halfHour: Int): Int {
            require(halfHour in 0..47)
            return (day.value - 1) * 48 + halfHour // DayOfWeek.MONDAY.value == 1
        }
    }

    operator fun get(day: DayOfWeek, halfHour: Int): Byte = cells[index(day, halfHour)]

    /** Paints a rectangle of the grid (drag gesture): days d0 to d1 and half hours h0 to h1, inclusive, in any order. */
    fun paint(d0: DayOfWeek, h0: Int, d1: DayOfWeek, h1: Int, mode: Byte): WeekSchedule {
        require(mode in OFF..MOTION)
        val out = cells.copyOf()
        for (d in minOf(d0.value, d1.value)..maxOf(d0.value, d1.value)) {
            for (h in minOf(h0, h1)..maxOf(h0, h1)) out[index(DayOfWeek.of(d), h)] = mode
        }
        return WeekSchedule(out)
    }

    fun toWire(): List<Int> = cells.map { it.toInt() }

    /** Mode at an instant, evaluated in the NVR's zone (mirrors `schedule::mode_at`). */
    fun modeAt(instant: Instant, nvrZone: ZoneId): Byte {
        val local = instant.atZone(nvrZone)
        return this[local.dayOfWeek, local.hour * 2 + local.minute / 30]
    }

    /** True when the detector must run on the NVR for this schedule (any motion cell). */
    val needsMotion: Boolean get() = cells.any { it == MOTION }

    override fun equals(other: Any?) = other is WeekSchedule && other.cells.contentEquals(cells)
    override fun hashCode() = cells.contentHashCode()
}

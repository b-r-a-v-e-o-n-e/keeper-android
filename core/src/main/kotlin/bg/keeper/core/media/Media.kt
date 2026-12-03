package bg.keeper.core.media

import bg.keeper.core.address.Transport

/**
 * `Content-Range: bytes a-b/total` of a 206 answer.
 * The NVR caps EVERY recordings/file answer at 32 MiB and answers 206 even without a Range request
 * (verified on pinvr 0.6.0, docs/api-contract.md §6.3), so a player must follow Content-Range, not Content-Length.
 */
data class ContentRange(val first: Long, val last: Long, val total: Long?) {
    val length: Long get() = last - first + 1

    companion object {
        fun parse(header: String?): ContentRange? {
            val h = header?.trim() ?: return null
            if (!h.startsWith("bytes ")) return null
            val spec = h.removePrefix("bytes ").trim()
            val slash = spec.indexOf('/')
            if (slash < 0) return null
            val range = spec.substring(0, slash)
            val totalStr = spec.substring(slash + 1)
            if (range == "*") return null // 416 form
            val dash = range.indexOf('-')
            if (dash <= 0) return null
            val a = range.substring(0, dash).toLongOrNull() ?: return null
            val b = range.substring(dash + 1).toLongOrNull() ?: return null
            val total = if (totalStr == "*") null else totalStr.toLongOrNull() ?: return null
            if (a < 0 || b < a || (total != null && b >= total)) return null
            return ContentRange(a, b, total)
        }
    }
}

/**
 * Plans the byte ranges for reading [position, position+length) of a recording through an NVR that returns at
 * most [MAX_CHUNK] bytes per answer. Used by the Media3 DataSource wrapper in :app.
 */
object RangeChunkPlanner {
    const val MAX_CHUNK: Long = 32L * 1024 * 1024

    /** The Range header to send for the next read. Always explicit, so a 200 answer can only mean "whole small file". */
    fun rangeHeader(position: Long, remaining: Long?): String {
        require(position >= 0)
        return if (remaining == null || remaining <= 0) "bytes=$position-" else "bytes=$position-${position + minOf(remaining, MAX_CHUNK) - 1}"
    }

    /**
     * After an answer: is the requested data complete, and where does the next request start?
     * @param requestedEnd exclusive end the caller wants, or null for "to the end of the file"
     */
    fun next(answer: ContentRange, requestedEnd: Long?): Long? {
        val end = requestedEnd ?: answer.total ?: return null
        val nextPos = answer.last + 1
        return if (nextPos < end) nextPos else null
    }
}

/**
 * How many live HLS streams may run at once on a transport. The NVR has no adaptive bitrate, so the limit protects
 * Tor (high latency, small bandwidth). Defaults follow the master prompt §6.3; the user may change them within [range].
 */
data class StreamBudget(val transport: Transport, val limit: Int) {
    companion object {
        fun defaultFor(t: Transport) = StreamBudget(t, when (t) {
            Transport.TOR -> 1
            Transport.YGGDRASIL -> 4
            Transport.DIRECT -> 16
        })

        fun range(t: Transport): IntRange = when (t) {
            Transport.TOR -> 1..2
            Transport.YGGDRASIL -> 1..9
            Transport.DIRECT -> 1..36
        }

        fun of(t: Transport, requested: Int) = StreamBudget(t, requested.coerceIn(range(t)))
    }

    /**
     * Which of the visible tiles may stream now. Invisible tiles never stream. The focused tile (full screen / tapped)
     * goes first, then the visible tiles in grid order.
     */
    fun select(visibleInOrder: List<String>, focused: String?): Set<String> {
        val ordered = buildList {
            if (focused != null && focused in visibleInOrder) add(focused)
            visibleInOrder.forEach { if (it != focused) add(it) }
        }
        return ordered.take(limit).toSet()
    }
}

/** Export download helpers. The NVR streams fMP4 without Content-Length or Range (no resume, no server progress). */
object ExportDownload {
    /**
     * Fraction 0..1 estimated from the plan's stored bytes (the remuxed fMP4 is about the same size; the 96 s test
     * export was 1.0008× the plan). Clamped below 1 until the stream ends, null when the plan is empty.
     */
    fun estimatedProgress(received: Long, planBytes: Long): Double? =
        if (planBytes <= 0) null else (received.toDouble() / planBytes).coerceIn(0.0, 0.99)

    /** File name from `Content-Disposition`, reduced to a safe set; fallback when missing. */
    fun fileName(contentDisposition: String?, fallback: String): String {
        val raw = contentDisposition
            ?.split(';')
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("filename=", ignoreCase = true) }
            ?.substringAfter('=')
            ?.trim('"', ' ')
        val safe = (raw ?: fallback).map { if (it.isLetterOrDigit() || it in "-_.") it else '_' }.joinToString("")
            .trimStart('.')
            .take(120)
        return when {
            safe.isEmpty() -> fallback
            safe.endsWith(".mp4", ignoreCase = true) -> safe
            else -> "$safe.mp4"
        }
    }
}

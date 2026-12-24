package com.metrix.writer.sync

/**
 * Finds which parts of the account's transcript history changed without reading all of it.
 *
 * A count costs one Firestore read; listing costs one read per record. Transcript records never
 * change except to become a tombstone at revision 2, so a range of IDs holds exactly what this
 * device last saw when both its record count and its count of first revisions still match. Only a
 * range that differs is split, and only its small differing parts are read again.
 *
 * Records are never removed one by one. If that ever happened while another record was added in the
 * same range, both counts would still match; the caller's occasional complete read covers that.
 */
internal object HistoryCheck {
    /** Records per idle count. Below the rules' 500-record limit, so new records always show. */
    const val RANGE = 400
    /** A differing range this small is read rather than counted again. */
    const val LEAF = 25
    private const val SPLIT = 4

    /**
     * [seen] is the last seen revision of every record, ordered by ID. [count] counts records after
     * the first ID up to and including the second, all of them or only first revisions; [read] reads
     * that range. A null ID leaves that end open, so the ranges cover every possible ID.
     */
    suspend fun run(
        seen: List<Pair<String, Long>>,
        count: suspend (after: String?, through: String?, unchanged: Boolean) -> Int,
        read: suspend (after: String?, through: String?) -> Unit,
    ) {
        suspend fun check(from: Int, to: Int) {
            val after = if (from == 0) null else seen[from - 1].first
            val through = if (to == seen.size) null else seen[to - 1].first
            val total = count(after, through, false)
            if (total == to - from && count(after, through, true) == seen.subList(from, to).count { it.second == 1L }) return
            // Mostly new records (another device's import, say) are cheaper to read than to search.
            if (to - from <= LEAF || total >= 2 * (to - from)) return read(after, through)
            val size = (to - from + SPLIT - 1) / SPLIT
            for (start in from until to step size) check(start, minOf(start + size, to))
        }
        if (seen.isEmpty()) return check(0, 0)
        for (start in seen.indices step RANGE) check(start, minOf(start + RANGE, seen.size))
    }
}

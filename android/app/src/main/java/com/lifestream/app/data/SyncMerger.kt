package com.lifestream.app.data

/**
 * Pure 3-way merge for multi-device synchronization against Google Sheets.
 * Mirrors the exact merge semantics in ClojureScript (`lifestream.model/merge-entries` & `merge-ideas`):
 * - Unchanged local items pick up remote edits (e.g. tasks checked off on desktop).
 * - Unchanged remote items preserve local edits.
 * - Creations on either side are preserved; deletions are respected unless the other side modified the item.
 * - Concurrent edits to the same item resolve scalar fields by latest ISO `updatedAt`, while
 *   3-way merging recurring task `completedDates` so completions on different dates are both kept.
 */
object SyncMerger {

    private data class EntrySig(
        val type: EntryType,
        val date: String,
        val time: String,
        val order: Double,
        val text: String,
        val completed: Boolean,
        val tags: List<String>,
        val recurrence: String,
        val completedDates: Set<String>
    )

    private fun entrySig(e: Entry): EntrySig = EntrySig(
        type = e.type,
        date = e.date,
        time = e.time,
        order = e.order,
        text = e.text,
        completed = e.completed,
        tags = e.tags,
        recurrence = e.recurrence,
        completedDates = e.completedDates
    )

    fun sameEntryContent(a: Entry?, b: Entry?): Boolean =
        a != null && b != null && entrySig(a) == entrySig(b)

    fun sameEntryListContent(a: List<Entry>, b: List<Entry>): Boolean {
        val sa = Entry.sortEntries(a)
        val sb = Entry.sortEntries(b)
        if (sa.size != sb.size) return false
        return sa.indices.all { i -> sa[i].id == sb[i].id && sameEntryContent(sa[i], sb[i]) }
    }

    private fun mergeCompletedDates3Way(
        baseDates: Set<String>,
        localDates: Set<String>,
        remoteDates: Set<String>
    ): Set<String> {
        val addedLocal = localDates - baseDates
        val addedRemote = remoteDates - baseDates
        val removedLocal = baseDates - localDates
        val removedRemote = baseDates - remoteDates
        return ((baseDates + addedLocal + addedRemote) - (removedLocal - addedRemote)) - (removedRemote - addedLocal)
    }

    private fun newerTimestamp(a: String?, b: String?): Boolean =
        (a ?: "") >= (b ?: "")

    fun mergeEntries(
        base: List<Entry>?,
        local: List<Entry>,
        remote: List<Entry>
    ): List<Entry> {
        val baseById = base.orEmpty().associateBy { it.id }
        val localById = local.associateBy { it.id }
        val remoteById = remote.associateBy { it.id }
        val allIds = LinkedHashSet<String>().apply {
            addAll(localById.keys)
            addAll(remoteById.keys)
        }

        val merged = ArrayList<Entry>(allIds.size)
        for (id in allIds) {
            val b = baseById[id]
            val l = localById[id]
            val r = remoteById[id]
            val chosen: Entry? = when {
                l != null && r != null -> when {
                    sameEntryContent(l, r) ->
                        if (newerTimestamp(l.updatedAt, r.updatedAt)) l else r
                    b != null && sameEntryContent(l, b) -> r
                    b != null && sameEntryContent(r, b) -> l
                    else -> {
                        val winner = if (newerTimestamp(l.updatedAt, r.updatedAt)) l else r
                        if (winner.isRecurringTask() && l.isRecurringTask() && r.isRecurringTask() && b != null) {
                            winner.copy(
                                completedDates = mergeCompletedDates3Way(
                                    b.completedDates,
                                    l.completedDates,
                                    r.completedDates
                                )
                            )
                        } else {
                            winner
                        }
                    }
                }
                l != null -> if (b != null && sameEntryContent(l, b)) null else l
                r != null -> if (b != null && sameEntryContent(r, b)) null else r
                else -> null
            }
            if (chosen != null) {
                merged.add(chosen)
            }
        }
        return Entry.sortEntries(merged)
    }

    private data class IdeaSig(
        val text: String,
        val size: IdeaSize,
        val tags: List<String>,
        val order: Double,
        val completed: Boolean,
        val iceboxed: Boolean
    )

    private fun ideaSig(idea: Idea): IdeaSig = IdeaSig(
        text = idea.text,
        size = idea.size,
        tags = idea.tags,
        order = idea.order,
        completed = idea.completed,
        iceboxed = idea.iceboxed
    )

    fun sameIdeaContent(a: Idea?, b: Idea?): Boolean =
        a != null && b != null && ideaSig(a) == ideaSig(b)

    fun sameIdeaListContent(a: List<Idea>, b: List<Idea>): Boolean {
        val sa = Idea.sortIdeas(a)
        val sb = Idea.sortIdeas(b)
        if (sa.size != sb.size) return false
        return sa.indices.all { i -> sa[i].id == sb[i].id && sameIdeaContent(sa[i], sb[i]) }
    }

    fun mergeIdeas(
        base: List<Idea>?,
        local: List<Idea>,
        remote: List<Idea>
    ): List<Idea> {
        val baseById = base.orEmpty().associateBy { it.id }
        val localById = local.associateBy { it.id }
        val remoteById = remote.associateBy { it.id }
        val allIds = LinkedHashSet<String>().apply {
            addAll(localById.keys)
            addAll(remoteById.keys)
        }

        val merged = ArrayList<Idea>(allIds.size)
        for (id in allIds) {
            val b = baseById[id]
            val l = localById[id]
            val r = remoteById[id]
            val chosen: Idea? = when {
                l != null && r != null -> when {
                    sameIdeaContent(l, r) ->
                        if (newerTimestamp(l.updatedAt, r.updatedAt)) l else r
                    b != null && sameIdeaContent(l, b) -> r
                    b != null && sameIdeaContent(r, b) -> l
                    else -> if (newerTimestamp(l.updatedAt, r.updatedAt)) l else r
                }
                l != null -> if (b != null && sameIdeaContent(l, b)) null else l
                r != null -> if (b != null && sameIdeaContent(r, b)) null else r
                else -> null
            }
            if (chosen != null) {
                merged.add(chosen)
            }
        }
        return Idea.sortIdeas(merged)
    }

    private data class HabitSig(
        val timing: String,
        val trigger: String,
        val actions: List<String>,
        val order: Double
    )

    private fun habitSig(h: HabitStack): HabitSig = HabitSig(
        timing = HabitStack.normalizeTiming(h.timing),
        trigger = h.trigger,
        actions = h.actions.map { it.trim() }.filter { it.isNotEmpty() },
        order = h.order
    )

    fun sameHabitContent(a: HabitStack?, b: HabitStack?): Boolean =
        a != null && b != null && habitSig(a) == habitSig(b)

    fun sameHabitListContent(a: List<HabitStack>, b: List<HabitStack>): Boolean {
        val sa = HabitStack.sortHabits(a)
        val sb = HabitStack.sortHabits(b)
        if (sa.size != sb.size) return false
        return sa.indices.all { i -> sa[i].id == sb[i].id && sameHabitContent(sa[i], sb[i]) }
    }

    fun mergeHabits(
        base: List<HabitStack>?,
        local: List<HabitStack>,
        remote: List<HabitStack>
    ): List<HabitStack> {
        val baseById = base.orEmpty().associateBy { it.id }
        val localById = local.associateBy { it.id }
        val remoteById = remote.associateBy { it.id }
        val allIds = LinkedHashSet<String>().apply {
            addAll(localById.keys)
            addAll(remoteById.keys)
        }

        val merged = ArrayList<HabitStack>(allIds.size)
        for (id in allIds) {
            val b = baseById[id]
            val l = localById[id]
            val r = remoteById[id]
            val chosen: HabitStack? = when {
                l != null && r != null -> when {
                    sameHabitContent(l, r) ->
                        if (newerTimestamp(l.updatedAt, r.updatedAt)) l else r
                    b != null && sameHabitContent(l, b) -> r
                    b != null && sameHabitContent(r, b) -> l
                    else -> if (newerTimestamp(l.updatedAt, r.updatedAt)) l else r
                }
                l != null -> if (b != null && sameHabitContent(l, b)) null else l
                r != null -> if (b != null && sameHabitContent(r, b)) null else r
                else -> null
            }
            if (chosen != null) {
                merged.add(chosen)
            }
        }
        return HabitStack.sortHabits(merged)
    }
}

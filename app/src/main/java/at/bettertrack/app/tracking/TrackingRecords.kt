package at.bettertrack.app.tracking

import at.bettertrack.app.data.api.BtApiError
import at.bettertrack.app.data.api.BtResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class TrackedRecordsState(
    val records: List<TrackedRecord> = emptyList(),
    val nextBefore: String? = null,
    /** The app filter the list was loaded with; null shows every app. */
    val packageName: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    /** At least one page arrived for this filter. */
    val loaded: Boolean = false,
    val error: BtApiError? = null,
    val moreError: BtApiError? = null,
)

/** Newest first: [fresh] on top of what was already paged in, or alone when the two do not touch. */
internal fun mergeHead(state: TrackedRecordsState, fresh: TrackedRecordPage): TrackedRecordsState {
    val freshIds = fresh.records.mapTo(HashSet()) { it.id }
    val overlaps = state.records.any { it.id in freshIds }
    return if (overlaps) {
        state.copy(records = fresh.records + state.records.filter { it.id !in freshIds })
    } else {
        state.copy(records = fresh.records, nextBefore = fresh.nextBefore)
    }
}

internal fun appendPage(state: TrackedRecordsState, page: TrackedRecordPage): TrackedRecordsState {
    val known = state.records.mapTo(HashSet()) { it.id }
    return state.copy(
        records = state.records + page.records.filter { it.id !in known },
        nextBefore = page.nextBefore,
    )
}

/** The deleted record stays exactly where it was, with nothing left but its times. */
internal fun replaceWithTombstone(state: TrackedRecordsState, tombstone: TrackedRecord): TrackedRecordsState =
    state.copy(records = state.records.map { if (it.id == tombstone.id) tombstone else it })

/**
 * The server's record list, in memory only: it is somebody's bank messages, so it
 * is never written to the phone and goes with the process or the session.
 */
internal class TrackingRecords(private val repo: TrackingRepository) {

    private val _state = MutableStateFlow(TrackedRecordsState())
    val state: StateFlow<TrackedRecordsState> = _state.asStateFlow()
    private val mutex = Mutex()

    /** Bumped by [clear]: an answer that was asked for before it must not repaint after it. */
    @Volatile
    private var epoch = 0

    /**
     * Load the first page. Answers the error, so a pull-to-refresh can report it.
     * [keepPages] merges the fresh page over what is already loaded (new uploads
     * arriving while the user reads); without it the list starts over.
     */
    suspend fun refresh(
        packageName: String? = _state.value.packageName,
        keepPages: Boolean = false,
    ): BtApiError? {
        val asked = epoch
        _state.update {
            if (it.packageName == packageName) {
                it.copy(loading = true, error = null)
            } else {
                TrackedRecordsState(packageName = packageName, loading = true)
            }
        }
        return try {
            load(asked, packageName, keepPages)
        } finally {
            // Also on cancellation (a timed-out pull, a newer request): the flag
            // must never outlive the attempt.
            if (asked == epoch) {
                _state.update { if (it.packageName == packageName) it.copy(loading = false) else it }
            }
        }
    }

    private suspend fun load(asked: Int, packageName: String?, keepPages: Boolean): BtApiError? =
        mutex.withLock {
            val r = repo.records(before = null, packageName = packageName)
            // The filter moved on while this was in flight; its own load decides.
            if (asked != epoch || _state.value.packageName != packageName) return@withLock null
            when (r) {
                is BtResult.Ok -> {
                    _state.update {
                        val next = if (keepPages) {
                            mergeHead(it, r.value)
                        } else {
                            it.copy(records = r.value.records, nextBefore = r.value.nextBefore)
                        }
                        next.copy(loading = false, loaded = true, error = null)
                    }
                    null
                }
                is BtResult.Err -> {
                    _state.update { it.copy(loading = false, error = r.error) }
                    r.error
                }
            }
        }

    suspend fun loadMore() {
        val start = _state.value
        val before = start.nextBefore ?: return
        val asked = epoch
        if (start.loading || start.loadingMore) return
        _state.update { it.copy(loadingMore = true, moreError = null) }
        try {
            loadPage(asked, start, before)
        } finally {
            if (asked == epoch) _state.update { it.copy(loadingMore = false) }
        }
    }

    private suspend fun loadPage(asked: Int, start: TrackedRecordsState, before: String) {
        mutex.withLock {
            val r = repo.records(before = before, packageName = start.packageName)
            _state.update {
                when {
                    asked != epoch || it.packageName != start.packageName -> it
                    // A refresh replaced the list meanwhile; this page no longer follows it.
                    it.nextBefore != before -> it.copy(loadingMore = false)
                    r is BtResult.Ok -> appendPage(it, r.value).copy(loadingMore = false)
                    r is BtResult.Err -> it.copy(loadingMore = false, moreError = r.error)
                    else -> it
                }
            }
        }
    }

    suspend fun delete(id: String): BtApiError? = when (val r = repo.delete(id)) {
        is BtResult.Ok -> {
            _state.update { replaceWithTombstone(it, r.value) }
            null
        }
        is BtResult.Err -> r.error
    }

    fun stored(id: String): TrackedRecord.Stored? =
        _state.value.records.firstOrNull { it.id == id } as? TrackedRecord.Stored

    fun clear() {
        epoch++
        _state.value = TrackedRecordsState()
    }
}

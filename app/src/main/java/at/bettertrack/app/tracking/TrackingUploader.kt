package at.bettertrack.app.tracking

import android.util.Log
import at.bettertrack.app.data.api.BtApiError
import at.bettertrack.app.data.api.BtResult
import at.bettertrack.app.data.api.dto.TrackingDeviceDto
import at.bettertrack.app.data.api.dto.TrackingUploadResponse
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal interface TrackingOutbox {
    suspend fun oldest(accountKey: String, limit: Int): List<OutboxItem>
    suspend fun delete(clientIds: List<String>): Int
}

/** How one drain ended. */
internal sealed interface TrackingDrain {
    /** The queue is empty. [refused] counts items the server would not take at all. */
    data class Done(val uploaded: Int, val refused: Int) : TrackingDrain

    /** Rows are left and stay queued: offline, 5xx, rate limit, a gate on the account. */
    data class Retry(val error: BtApiError) : TrackingDrain

    /** Nobody (or somebody unidentified) is signed in; the rows wait for their owner. */
    data object NoSession : TrackingDrain

    /** The admin switched the beta off for [accountKey]. */
    data class Disabled(val accountKey: String) : TrackingDrain
}

/**
 * Sends the outbox, oldest first, in batches bounded by count and bytes.
 *
 * A row leaves the outbox only on a server answer about it: stored (or already
 * stored), or refused as invalid. A refused BATCH is split into single requests,
 * so one bad notification can never hold back the ones behind it.
 */
internal class TrackingUploader(
    private val outbox: TrackingOutbox,
    private val account: () -> String?,
    private val device: () -> TrackingDeviceDto?,
    private val send: suspend (String) -> BtResult<TrackingUploadResponse>,
    private val onUploaded: () -> Unit = {},
) {
    private val mutex = Mutex()

    suspend fun drain(): TrackingDrain = mutex.withLock {
        val accountKey = account()?.takeIf { it.isNotBlank() } ?: return TrackingDrain.NoSession
        var uploaded = 0
        var refused = 0
        while (true) {
            // Re-read each round: a sign-out mid-drain must not send under the next account.
            if (account() != accountKey) return TrackingDrain.NoSession
            val batch = takeBatch(outbox.oldest(accountKey, MAX_BATCH_ITEMS), device())
            if (batch.isEmpty()) return TrackingDrain.Done(uploaded, refused)
            when (val sent = send(uploadBody(batch, device()))) {
                is BtResult.Ok -> {
                    outbox.delete(batch.map { it.clientId })
                    uploaded += batch.size
                    onUploaded()
                }

                is BtResult.Err -> {
                    val stop = stopFor(sent.error, accountKey)
                    if (stop != null) return stop
                    for (item in batch) {
                        when (val single = sendSingle(item)) {
                            is BtResult.Ok -> {
                                uploaded++
                                onUploaded()
                            }

                            is BtResult.Err -> {
                                stopFor(single.error, accountKey)?.let { return it }
                                refused++
                                // The code only: never what the notification said.
                                Log.w(TAG, "One item refused (HTTP ${single.error.httpStatus} ${single.error.code}); dropped.")
                            }
                        }
                        outbox.delete(listOf(item.clientId))
                    }
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        TrackingDrain.Done(uploaded, refused)
    }

    /**
     * Remove a row the user deleted before it was sent. Waits for a running drain,
     * so the answer is final: true means it never reached the server.
     */
    suspend fun deleteUnsent(clientId: String): Boolean = mutex.withLock { outbox.delete(listOf(clientId)) > 0 }

    /**
     * One item, and once more without the device block if it is refused: a device
     * string the server dislikes would otherwise refuse every item, one by one,
     * and empty the queue into nothing.
     */
    private suspend fun sendSingle(item: OutboxItem): BtResult<TrackingUploadResponse> {
        val dev = device()
        val first = send(uploadBody(listOf(item), dev))
        return if (first is BtResult.Err && isRefusal(first.error) && dev != null) {
            send(uploadBody(listOf(item), null))
        } else {
            first
        }
    }

    /** Non-null when the drain must end here; null when the request itself was refused. */
    private fun stopFor(error: BtApiError, accountKey: String): TrackingDrain? = when {
        error.isTrackingDisabled -> TrackingDrain.Disabled(accountKey)
        isRefusal(error) -> null
        else -> TrackingDrain.Retry(error)
    }

    private fun isRefusal(error: BtApiError) = error.httpStatus in REFUSED

    private companion object {
        const val TAG = "BtTracking"
        val REFUSED = setOf(400, 413, 422)
    }
}

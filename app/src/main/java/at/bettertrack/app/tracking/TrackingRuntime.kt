package at.bettertrack.app.tracking

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the controller may ask of the bound listener. */
internal interface TrackingListenerHandle {
    /** Keys of everything in the shade. Loads no notification content. Null when the call failed. */
    fun activeKeys(): List<String>?

    /**
     * Load exactly these notifications. [accept] sees the package and the posting
     * time before any content is touched; what it refuses is not read.
     */
    fun read(keys: List<String>, accept: (packageName: String, postedAtMs: Long) -> Boolean): List<RawNotification>

    /** Asks the system something only a really bound listener gets an answer to. */
    fun probe(): Boolean

    /** Let go of the binding (Android keeps the user's grant). */
    fun unbind()
}

/** What the controller may ask of the running foreground service. */
internal interface TrackingServiceHandle {
    /** Put the permanent notification back after it was swiped away. */
    fun repost()
    fun shutdown()
}

/**
 * The live system components of THIS process. Android creates and destroys both
 * services; they register here so the health card can say what is really running.
 */
internal object TrackingRuntime {
    private val _listener = MutableStateFlow<TrackingListenerHandle?>(null)
    val listener: StateFlow<TrackingListenerHandle?> = _listener.asStateFlow()

    private val _service = MutableStateFlow<TrackingServiceHandle?>(null)
    val service: StateFlow<TrackingServiceHandle?> = _service.asStateFlow()

    fun attach(handle: TrackingListenerHandle) { _listener.value = handle }
    fun detach(handle: TrackingListenerHandle) { _listener.compareAndSet(handle, null) }
    fun attach(handle: TrackingServiceHandle) { _service.value = handle }
    fun detach(handle: TrackingServiceHandle) { _service.compareAndSet(handle, null) }
}

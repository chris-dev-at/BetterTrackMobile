package at.bettertrack.app.tracking

/** What the phone really allows right now. Re-read on every resume, never remembered. */
internal data class TrackingSystemState(
    val notificationsAllowed: Boolean = false,
    val batteryExempt: Boolean = false,
    /** Our listener is switched on AND the user granted it notification access. */
    val accessGranted: Boolean = false,
)

internal enum class TrackingSetupStep { INTRO, KEEP_RUNNING, ACCESS, APPS, DONE }

/** The manufacturer steps still waiting for the user's "Done". */
internal fun openVendorSteps(
    vendor: TrackingVendor?,
    state: TrackingState,
    system: TrackingSystemState,
): List<VendorStep> = vendor?.steps.orEmpty().filter {
    it.id !in state.vendorDone && !(it.coveredByBatteryExemption && system.batteryExempt)
}

/**
 * The manufacturer steps to show. One that the battery exemption covers appears
 * only when the exemption was tried and did not happen.
 */
internal fun shownVendorSteps(
    vendor: TrackingVendor?,
    system: TrackingSystemState,
    batteryTried: Boolean,
): List<VendorStep> = vendor?.steps.orEmpty().filter {
    !it.coveredByBatteryExemption || (!system.batteryExempt && batteryTried)
}

internal fun keepRunningComplete(
    state: TrackingState,
    system: TrackingSystemState,
    vendor: TrackingVendor?,
): Boolean {
    val readable = system.notificationsAllowed && system.batteryExempt
    return (readable || state.keepRunningSkipped) && openVendorSteps(vendor, state, system).isEmpty()
}

internal fun setupStepComplete(
    step: TrackingSetupStep,
    state: TrackingState,
    system: TrackingSystemState,
    vendor: TrackingVendor?,
): Boolean = when (step) {
    TrackingSetupStep.INTRO -> state.consentAtMs > 0L
    TrackingSetupStep.KEEP_RUNNING -> keepRunningComplete(state, system, vendor)
    TrackingSetupStep.ACCESS -> system.accessGranted
    TrackingSetupStep.APPS -> state.appsConfirmed && state.picks.isNotEmpty()
    TrackingSetupStep.DONE -> state.setupDone
}

/**
 * The step to show: the first one that is not true. There is no stored position,
 * so killing the app, revoking access in system settings or coming back a week
 * later all resume exactly where the phone's real state says.
 */
internal fun currentSetupStep(
    state: TrackingState,
    system: TrackingSystemState,
    vendor: TrackingVendor?,
): TrackingSetupStep = TrackingSetupStep.entries.first {
    it == TrackingSetupStep.DONE || !setupStepComplete(it, state, system, vendor)
}

// ── Health (the status screen's checks) ─────────────────────────────────────

internal enum class TrackingCheck { SERVER, ACCESS, LISTENER, SERVICE, BATTERY, NOTIFICATIONS }

/** [OFFLINE] is no fault and has no fix: the phone has no internet, and the outbox waits for it. */
internal enum class CheckResult { OK, FAILED, CHECKING, OFFLINE }

internal fun trackingHealth(
    system: TrackingSystemState,
    serverReachable: Boolean?,
    serviceRunning: Boolean,
    listenerConnected: Boolean,
    /** False in the first seconds, while Android may still be connecting the two services. */
    settled: Boolean = true,
    /** The phone's own connection. Without it, an earlier answer of the server says nothing. */
    online: Boolean = true,
): List<Pair<TrackingCheck, CheckResult>> {
    fun of(ok: Boolean) = if (ok) CheckResult.OK else CheckResult.FAILED
    fun connecting(ok: Boolean) = if (ok || settled) of(ok) else CheckResult.CHECKING
    return listOf(
        TrackingCheck.SERVER to when {
            !online -> CheckResult.OFFLINE
            serverReachable == null -> CheckResult.CHECKING
            else -> of(serverReachable)
        },
        TrackingCheck.ACCESS to of(system.accessGranted),
        // Without access the listener cannot be connected; one problem, one Fix button.
        TrackingCheck.LISTENER to if (system.accessGranted) connecting(listenerConnected) else CheckResult.CHECKING,
        TrackingCheck.SERVICE to connecting(serviceRunning),
        TrackingCheck.BATTERY to of(system.batteryExempt),
        TrackingCheck.NOTIFICATIONS to of(system.notificationsAllowed),
    )
}

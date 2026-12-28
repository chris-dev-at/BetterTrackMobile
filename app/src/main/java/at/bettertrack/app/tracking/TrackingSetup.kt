package at.bettertrack.app.tracking

/** What the phone really allows right now. Re-read on every resume, never remembered. */
internal data class TrackingSystemState(
    val notificationsAllowed: Boolean = false,
    val batteryExempt: Boolean = false,
    /** Our listener is switched on AND the user granted it notification access. */
    val accessGranted: Boolean = false,
    /** What the user made of the permanent notification's channel; null until it exists. */
    val noticeImportance: Int? = null,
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

// ── The access step ─────────────────────────────────────────────────────────

/** Android 13, where "restricted settings" began. */
private const val SDK_RESTRICTED_SETTINGS = 33

/** The "switch is greyed out" help for this phone; null below Android 13, which has no such lock. */
internal fun restrictedSettingGuide(vendor: TrackingVendor?, sdk: Int): RestrictedSettingGuide? = when {
    sdk < SDK_RESTRICTED_SETTINGS -> null
    else -> vendor?.restrictedSetting ?: RestrictedSettingGuide.MENU
}

internal enum class AccessPart { RESTRICTED_SETTING, NOTIFICATION_ACCESS }

/** The access step's parts in the order the user has to act. */
internal fun accessParts(guide: RestrictedSettingGuide?): List<AccessPart> = when {
    guide == null -> listOf(AccessPart.NOTIFICATION_ACCESS)
    guide.beforeAccess -> listOf(AccessPart.RESTRICTED_SETTING, AccessPart.NOTIFICATION_ACCESS)
    else -> listOf(AccessPart.NOTIFICATION_ACCESS, AccessPart.RESTRICTED_SETTING)
}

/**
 * Which part carries the gold button, i.e. what to do next. [lastVisited] is the
 * part whose system screen the user came back from last, still without access:
 * back from notification access the lock is the likely reason, back from the app
 * info the access is what remains.
 */
internal fun leadingAccessPart(guide: RestrictedSettingGuide?, lastVisited: AccessPart?): AccessPart = when {
    guide == null -> AccessPart.NOTIFICATION_ACCESS
    lastVisited == AccessPart.RESTRICTED_SETTING -> AccessPart.NOTIFICATION_ACCESS
    lastVisited == AccessPart.NOTIFICATION_ACCESS -> AccessPart.RESTRICTED_SETTING
    else -> accessParts(guide).first()
}

// ── Health (the status screen's checks) ─────────────────────────────────────

internal enum class TrackingCheck { SERVER, ACCESS, LISTENER, SERVICE, BATTERY, NOTIFICATIONS }

/**
 * [OFFLINE] is no fault and has no fix: the phone has no internet, and the outbox waits for it.
 * [NOTE] is no fault either: worth knowing and changeable, but capturing does not depend on it.
 */
internal enum class CheckResult { OK, FAILED, CHECKING, OFFLINE, NOTE }

internal fun trackingHealth(
    system: TrackingSystemState,
    serverReachable: Boolean?,
    serviceRunning: Boolean,
    listenerConnected: Boolean,
    /** False in the first seconds, while Android may still be connecting the two services. */
    settled: Boolean = true,
    /** The phone's own connection. Without it, an earlier answer of the server says nothing. */
    online: Boolean = true,
    /** Off by the user's choice: then the service must not run, and the permission has no other use. */
    permanentNotification: Boolean = true,
): List<Pair<TrackingCheck, CheckResult>> {
    fun of(ok: Boolean) = if (ok) CheckResult.OK else CheckResult.FAILED
    fun connecting(ok: Boolean) = if (ok || settled) of(ok) else CheckResult.CHECKING
    return listOfNotNull(
        TrackingCheck.SERVER to when {
            !online -> CheckResult.OFFLINE
            serverReachable == null -> CheckResult.CHECKING
            else -> of(serverReachable)
        },
        TrackingCheck.ACCESS to of(system.accessGranted),
        // Without access the listener cannot be connected; one problem, one Fix button.
        TrackingCheck.LISTENER to if (system.accessGranted) connecting(listenerConnected) else CheckResult.CHECKING,
        (TrackingCheck.SERVICE to connecting(serviceRunning)).takeIf { permanentNotification },
        TrackingCheck.BATTERY to of(system.batteryExempt),
        // Blocked notifications hide the service's notice, they do not stop the service.
        // Hiding only the notice's own channel is the user's choice and no entry at all.
        (TrackingCheck.NOTIFICATIONS to if (system.notificationsAllowed) CheckResult.OK else CheckResult.NOTE)
            .takeIf { permanentNotification },
    )
}

/** What the health card says first. [LIMITED]: no fault, but not everything is as safe as it could be. */
internal enum class HealthHeadline { PROBLEM, OFFLINE, LIMITED, OK }

/** A real fault wins over everything. Offline comes next: nothing arrives at the server meanwhile. */
internal fun healthHeadline(
    checks: List<Pair<TrackingCheck, CheckResult>>,
    permanentNotification: Boolean,
): HealthHeadline = when {
    checks.any { it.second == CheckResult.FAILED } -> HealthHeadline.PROBLEM
    checks.any { it.second == CheckResult.OFFLINE } -> HealthHeadline.OFFLINE
    !permanentNotification -> HealthHeadline.LIMITED
    else -> HealthHeadline.OK
}

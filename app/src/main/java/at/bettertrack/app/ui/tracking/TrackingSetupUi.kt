package at.bettertrack.app.ui.tracking

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import at.bettertrack.app.R
import at.bettertrack.app.di.AppGraph
import at.bettertrack.app.tracking.TrackingSettingsOpener
import at.bettertrack.app.tracking.TrackingSetupStep
import at.bettertrack.app.tracking.TrackingState
import at.bettertrack.app.tracking.TrackingSystemState
import at.bettertrack.app.tracking.TrackingVendor
import at.bettertrack.app.tracking.VendorStep
import at.bettertrack.app.tracking.currentSetupStep
import at.bettertrack.app.tracking.openVendorSteps
import at.bettertrack.app.tracking.setupStepComplete
import at.bettertrack.app.tracking.shownVendorSteps
import at.bettertrack.app.tracking.trackingVendor
import at.bettertrack.app.ui.components.BtCard
import at.bettertrack.app.ui.components.BtGroup
import at.bettertrack.app.ui.components.BtGroupRow
import at.bettertrack.app.ui.components.BtPrimaryButton
import at.bettertrack.app.ui.components.BtSecondaryButton
import at.bettertrack.app.ui.components.BtSectionHeader
import at.bettertrack.app.ui.components.BtSkeleton
import at.bettertrack.app.ui.theme.BtShapes
import at.bettertrack.app.ui.theme.BtTheme

private val ButtonModifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)

/**
 * Step 0: what this does, in plain words, before anything is switched on. The
 * TAN row and the "developer can read it" row are the consent; they are never
 * shortened, moved behind a link or shown after the fact.
 */
@Composable
internal fun TrackingIntro(onStart: () -> Unit) {
    val bt = BtTheme.colors
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.bt_track_intro_headline),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = bt.textPrimary,
        )
        Text(
            stringResource(R.string.bt_track_intro_body),
            style = MaterialTheme.typography.bodyMedium,
            color = bt.textSecondary,
        )
        BtSectionHeader(stringResource(R.string.bt_track_intro_before))
        BtGroup {
            @Composable
            fun point(icon: ImageVector, title: Int, body: Int) = BtGroupRow(
                icon = icon,
                title = stringResource(title),
                subtitle = stringResource(body),
                subtitleMaxLines = Int.MAX_VALUE,
            )
            point(Icons.Outlined.NotificationsActive, R.string.bt_track_intro_what_title, R.string.bt_track_intro_what_body)
            point(Icons.Outlined.Key, R.string.bt_track_intro_codes_title, R.string.bt_track_intro_codes_body)
            point(Icons.Outlined.Visibility, R.string.bt_track_intro_who_title, R.string.bt_track_intro_who_body)
            point(Icons.Outlined.TouchApp, R.string.bt_track_intro_only_title, R.string.bt_track_intro_only_body)
            point(Icons.Outlined.DeleteOutline, R.string.bt_track_intro_delete_title, R.string.bt_track_intro_delete_body)
        }
        BtPrimaryButton(stringResource(R.string.bt_track_intro_start), onStart, ButtonModifier)
        Text(
            stringResource(R.string.bt_track_intro_duration),
            style = MaterialTheme.typography.bodySmall,
            color = bt.textMuted,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 16.dp),
        )
    }
}

/** Which system screens the user opened from here, and which they came back from. */
private class Visits(
    private val openedState: androidx.compose.runtime.MutableState<List<String>>,
    private val returnedState: androidx.compose.runtime.MutableState<List<String>>,
) {
    fun open(id: String) { if (id !in openedState.value) openedState.value = openedState.value + id }
    fun onResume() { returnedState.value = openedState.value }

    /** Tried once and came back: the moment to offer more help, or a way past. */
    fun returnedFrom(id: String) = id in returnedState.value
}

@Composable
private fun rememberVisits(): Visits {
    val opened = rememberSaveable { mutableStateOf(listOf<String>()) }
    val returned = rememberSaveable { mutableStateOf(listOf<String>()) }
    val visits = remember { Visits(opened, returned) }
    LifecycleResumeEffect(visits) {
        visits.onResume()
        onPauseOrDispose { }
    }
    return visits
}

/** The notification permission: Android's own dialog once, the app's settings page after that. */
@Composable
internal fun rememberAllowNotifications(opener: TrackingSettingsOpener): () -> Unit {
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { asked = true }
    return {
        val canAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !asked &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (canAsk) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else opener.appNotifications()
    }
}

/**
 * Steps 1–3 on one page. Finished steps fold to a ticked line, the current one is
 * open, later ones are locked, and which is which comes from the phone's real
 * state (`currentSetupStep`), so there is no position to lose.
 */
@Composable
internal fun TrackingSetup(state: TrackingState, onOpenApps: () -> Unit) {
    val bt = BtTheme.colors
    val context = LocalContext.current
    val opener = remember(context) { TrackingSettingsOpener(context) }
    val system by rememberTrackingSystemState()
    val visits = rememberVisits()
    val vendor = remember { trackingVendor(Build.MANUFACTURER, Build.BRAND) }
    val allowNotifications = rememberAllowNotifications(opener)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val now = system
        if (now == null) {
            repeat(3) { BtSkeleton(Modifier.fillMaxWidth().heightIn(min = 72.dp), BtShapes.card) }
            return@Column
        }
        val current = currentSetupStep(state, now, vendor)
        val steps = listOf(TrackingSetupStep.KEEP_RUNNING, TrackingSetupStep.ACCESS, TrackingSetupStep.APPS)
        Text(
            if (current == TrackingSetupStep.DONE) {
                stringResource(R.string.bt_track_setup_ready)
            } else {
                stringResource(R.string.bt_track_setup_progress, steps.indexOf(current) + 1, steps.size)
            },
            style = MaterialTheme.typography.titleMedium,
            color = bt.textSecondary,
        )
        steps.forEachIndexed { index, step ->
            StepCard(
                number = index + 1,
                title = stringResource(step.titleRes()),
                complete = setupStepComplete(step, state, now, vendor),
                current = step == current,
            ) {
                when (step) {
                    TrackingSetupStep.KEEP_RUNNING ->
                        KeepRunningStep(state, now, vendor, visits, opener, allowNotifications)
                    TrackingSetupStep.ACCESS -> AccessStep(visits, opener)
                    else -> {
                        StepText(stringResource(R.string.bt_track_step_apps_body))
                        BtPrimaryButton(stringResource(R.string.bt_track_step_apps_button), onOpenApps, ButtonModifier)
                    }
                }
            }
        }
        if (current == TrackingSetupStep.DONE) {
            StepText(stringResource(R.string.bt_track_ready_body))
            BtPrimaryButton(
                stringResource(R.string.bt_track_ready_button),
                AppGraph.notificationTracking::finishSetup,
                ButtonModifier,
            )
        }
        Spacer(Modifier.size(16.dp))
    }
}

private fun TrackingSetupStep.titleRes() = when (this) {
    TrackingSetupStep.KEEP_RUNNING -> R.string.bt_track_step_running
    TrackingSetupStep.ACCESS -> R.string.bt_track_step_access
    else -> R.string.bt_track_step_apps
}

@Composable
private fun StepCard(
    number: Int,
    title: String,
    complete: Boolean,
    current: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val bt = BtTheme.colors
    BtCard(Modifier.fillMaxWidth(), quiet = !current) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(32.dp)
                        .background(if (complete) bt.goldWash else bt.surfaceHigh, CircleShape)
                        .border(1.dp, if (complete || current) bt.edge(bt.gold, 0.45f) else bt.border, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (complete) {
                        Icon(
                            Icons.Outlined.Check,
                            contentDescription = stringResource(R.string.bt_track_step_done_cd),
                            tint = bt.goldInk,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        Text(
                            number.toString(),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (current) bt.goldEmphasis else bt.textMuted,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (current || complete) bt.textPrimary else bt.textMuted,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (!current && !complete) {
                        Text(
                            stringResource(R.string.bt_track_step_locked),
                            style = MaterialTheme.typography.bodySmall,
                            color = bt.textMuted,
                        )
                    }
                }
            }
            if (current) content()
        }
    }
}

@Composable
private fun StepText(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = BtTheme.colors.textSecondary)

@Composable
private fun KeepRunningStep(
    state: TrackingState,
    system: TrackingSystemState,
    vendor: TrackingVendor?,
    visits: Visits,
    opener: TrackingSettingsOpener,
    allowNotifications: () -> Unit,
) {
    val tracking = AppGraph.notificationTracking
    StepText(stringResource(R.string.bt_track_step_running_body))
    CheckLine(
        done = system.notificationsAllowed,
        title = stringResource(R.string.bt_track_perm_notifications),
        body = stringResource(R.string.bt_track_perm_notifications_body),
    ) {
        BtSecondaryButton(
            stringResource(R.string.bt_track_allow),
            onClick = { visits.open(VISIT_NOTIFICATIONS); allowNotifications() },
            modifier = ButtonModifier,
        )
    }
    CheckLine(
        done = system.batteryExempt,
        title = stringResource(R.string.bt_track_perm_battery),
        body = stringResource(R.string.bt_track_perm_battery_body),
    ) {
        BtSecondaryButton(
            stringResource(R.string.bt_track_allow),
            onClick = { visits.open(VISIT_BATTERY); opener.batteryExemption() },
            modifier = ButtonModifier,
        )
    }
    val open = openVendorSteps(vendor, state, system)
    val batteryTried = visits.returnedFrom(VISIT_BATTERY) || state.keepRunningSkipped
    shownVendorSteps(vendor, system, batteryTried).forEach { step ->
        VendorLine(
            step = step,
            done = step !in open,
            onOpen = { visits.open(step.id); opener.vendor(step) },
            onDone = { tracking.confirmVendorStep(step.id) },
        )
    }
    // Only after a real attempt: a way past is for phones that refuse, not a shortcut.
    val readable = system.notificationsAllowed && system.batteryExempt
    val tried = (system.notificationsAllowed || visits.returnedFrom(VISIT_NOTIFICATIONS)) &&
        (system.batteryExempt || visits.returnedFrom(VISIT_BATTERY))
    if (!readable && tried && !state.keepRunningSkipped) {
        Column {
            TextButton(onClick = tracking::skipKeepRunning, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.bt_track_skip_running), color = BtTheme.colors.textSecondary)
            }
            Text(
                stringResource(R.string.bt_track_skip_running_note),
                style = MaterialTheme.typography.bodySmall,
                color = BtTheme.colors.textMuted,
            )
        }
    }
}

@Composable
private fun CheckLine(done: Boolean, title: String, body: String, action: @Composable () -> Unit) {
    val bt = BtTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Icon(
                if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = stringResource(
                    if (done) R.string.bt_track_step_done_cd else R.string.bt_track_step_open_cd,
                ),
                tint = if (done) bt.goldInk else bt.textMuted,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = bt.textPrimary)
                if (!done) Text(body, style = MaterialTheme.typography.bodySmall, color = bt.textSecondary)
            }
        }
        if (!done) action()
    }
}

@Composable
private fun VendorLine(step: VendorStep, done: Boolean, onOpen: () -> Unit, onDone: () -> Unit) {
    CheckLine(done = done, title = stringResource(step.title), body = stringResource(step.instructions)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BtSecondaryButton(stringResource(R.string.bt_track_open_settings), onOpen, ButtonModifier)
            Text(
                stringResource(R.string.bt_track_vendor_note),
                style = MaterialTheme.typography.bodySmall,
                color = BtTheme.colors.textMuted,
            )
            BtSecondaryButton(stringResource(R.string.bt_track_vendor_confirm), onDone, ButtonModifier)
        }
    }
}

@Composable
private fun AccessStep(visits: Visits, opener: TrackingSettingsOpener) {
    StepText(stringResource(R.string.bt_track_step_access_body))
    StepText(stringResource(R.string.bt_track_access_how))
    BtPrimaryButton(
        stringResource(R.string.bt_track_access_button),
        onClick = { visits.open(VISIT_ACCESS); opener.notificationAccess() },
        modifier = ButtonModifier,
    )
    AccessHelp(failed = visits.returnedFrom(VISIT_ACCESS), opener = opener)
}

/**
 * Android 13+ greys the switch out for sideloaded apps ("Restricted setting"),
 * which is every install of this build. Always there, and loud once the user came
 * back without the access.
 */
@Composable
internal fun AccessHelp(failed: Boolean, opener: TrackingSettingsOpener) {
    val bt = BtTheme.colors
    val restricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    if (!restricted && !failed) return
    Surface(
        shape = BtShapes.control,
        color = if (failed) bt.goldWash else bt.surfaceHigh,
        border = androidx.compose.foundation.BorderStroke(
            1.dp, if (failed) bt.edge(bt.gold, 0.45f) else bt.border,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (failed) {
                    Icon(
                        Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = bt.goldInk,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    stringResource(
                        if (failed) R.string.bt_track_restricted_failed_title else R.string.bt_track_restricted_title,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    color = bt.textPrimary,
                )
            }
            if (failed) {
                Text(
                    stringResource(R.string.bt_track_access_failed_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = bt.textSecondary,
                )
            }
            if (restricted) {
                Text(
                    stringResource(R.string.bt_track_restricted_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = bt.textSecondary,
                )
                BtSecondaryButton(
                    stringResource(R.string.bt_track_restricted_button),
                    onClick = { opener.appInfo() },
                    modifier = ButtonModifier,
                )
            }
        }
    }
}

private const val VISIT_NOTIFICATIONS = "notifications"
private const val VISIT_BATTERY = "battery"
private const val VISIT_ACCESS = "access"

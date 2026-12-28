package at.bettertrack.app.ui.tracking

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import at.bettertrack.app.R
import at.bettertrack.app.di.AppGraph
import at.bettertrack.app.tracking.AccessPart
import at.bettertrack.app.tracking.TrackingSettingsOpener
import at.bettertrack.app.tracking.TrackingSetupStep
import at.bettertrack.app.tracking.TrackingState
import at.bettertrack.app.tracking.TrackingSystemState
import at.bettertrack.app.tracking.TrackingVendor
import at.bettertrack.app.tracking.VendorStep
import at.bettertrack.app.tracking.accessParts
import at.bettertrack.app.tracking.currentSetupStep
import at.bettertrack.app.tracking.leadingAccessPart
import at.bettertrack.app.tracking.openVendorSteps
import at.bettertrack.app.tracking.restrictedSettingGuide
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
    fun open(id: String) { openedState.value = openedState.value - id + id }
    fun onResume() { returnedState.value = openedState.value }

    /** Tried once and came back: the moment to offer more help, or a way past. */
    fun returnedFrom(id: String) = id in returnedState.value

    fun lastReturnedFrom(): String? = returnedState.value.lastOrNull()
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
                    TrackingSetupStep.ACCESS -> AccessStep(index + 1, vendor, visits, opener)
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
internal fun StepText(text: String) =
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

/**
 * Instructions as a list: one action per line of [text], numbered here, with the
 * text hanging beside its number so a wrapped line never slides under it.
 */
@Composable
internal fun NumberedLines(text: String) {
    val bt = BtTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        text.split('\n').forEachIndexed { index, line ->
            // One spoken item: "1. Open …", not a number and then a sentence.
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                Text(
                    "${index + 1}.",
                    style = GuideText,
                    fontWeight = FontWeight.SemiBold,
                    color = bt.textPrimary,
                    modifier = Modifier.widthIn(min = 24.dp).padding(end = 6.dp),
                )
                Text(line, style = GuideText, color = bt.textSecondary, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Long German compounds break at a syllable instead of mid-letter on a narrow phone with large text. */
private val GuideText: TextStyle
    @Composable get() = MaterialTheme.typography.bodyMedium.copy(
        hyphens = Hyphens.Auto,
        lineBreak = LineBreak.Paragraph,
    )

@Composable
internal fun GuideNote(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall.copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph),
    color = BtTheme.colors.textMuted,
)

@Composable
private fun GuideButton(text: String, leading: Boolean, onClick: () -> Unit) =
    if (leading) BtPrimaryButton(text, onClick, ButtonModifier) else BtSecondaryButton(text, onClick, ButtonModifier)

@Composable
private fun CheckLine(done: Boolean, title: String, body: String?, action: @Composable () -> Unit) {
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
                if (!done && body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = bt.textSecondary)
            }
        }
        if (!done) action()
    }
}

@Composable
private fun VendorLine(step: VendorStep, done: Boolean, onOpen: () -> Unit, onDone: () -> Unit) {
    CheckLine(done = done, title = stringResource(step.title), body = null) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberedLines(stringResource(step.instructions))
            BtSecondaryButton(stringResource(R.string.bt_track_open_settings), onOpen, ButtonModifier)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.bt_track_vendor_by_hand),
                    style = MaterialTheme.typography.labelLarge,
                    color = BtTheme.colors.textSecondary,
                )
                GuideNote(stringResource(step.byHand))
            }
            GuideNote(stringResource(R.string.bt_track_vendor_note))
            BtSecondaryButton(stringResource(R.string.bt_track_vendor_confirm), onDone, ButtonModifier)
        }
    }
}

/**
 * Step 2, in the order this phone needs. Where the lock has to come off first
 * (Xiaomi) that is its own numbered part from the start; everywhere else the
 * access button leads and the help for a greyed-out switch stands right below it.
 */
@Composable
private fun AccessStep(number: Int, vendor: TrackingVendor?, visits: Visits, opener: TrackingSettingsOpener) {
    val guide = remember(vendor) { restrictedSettingGuide(vendor, Build.VERSION.SDK_INT) }
    val failed = visits.returnedFrom(VISIT_ACCESS)
    val leading = leadingAccessPart(
        guide,
        when (visits.lastReturnedFrom()) {
            VISIT_ACCESS -> AccessPart.NOTIFICATION_ACCESS
            VISIT_APP_INFO -> AccessPart.RESTRICTED_SETTING
            else -> null
        },
    )
    val lettered = guide?.beforeAccess == true
    StepText(stringResource(R.string.bt_track_step_access_body))
    accessParts(guide).forEachIndexed { index, part ->
        val label = if (lettered) "$number${'a' + index}" else null
        when (part) {
            AccessPart.RESTRICTED_SETTING -> AccessHelp(
                failed = failed,
                vendor = vendor,
                onOpenAppInfo = { visits.open(VISIT_APP_INFO); opener.appInfo() },
                label = label,
                leading = leading == part,
            )
            AccessPart.NOTIFICATION_ACCESS -> {
                if (label != null) PartTitle(label, stringResource(R.string.bt_track_access_title))
                NumberedLines(stringResource(R.string.bt_track_access_how))
                GuideButton(stringResource(R.string.bt_track_access_button), leading == part) {
                    visits.open(VISIT_ACCESS)
                    opener.notificationAccess()
                }
            }
        }
    }
    // Below Android 13 nothing is locked; a return without access just was not finished.
    if (guide == null && failed) AccessHelp(failed = true, vendor = vendor, onOpenAppInfo = {})
}

@Composable
private fun PartTitle(label: String?, title: String) {
    val bt = BtTheme.colors
    Row(Modifier.semantics(mergeDescendants = true) { heading() }) {
        if (label != null) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                color = bt.goldEmphasis,
                modifier = Modifier.padding(end = 8.dp),
            )
        }
        Text(
            title,
            style = MaterialTheme.typography.titleSmall.copy(hyphens = Hyphens.Auto),
            color = bt.textPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * The lock on the notification-access switch and how it comes off on THIS phone.
 * Always there on Android 13+, and loud once the user came back without the
 * access. As a lettered part of the setup ([label]) it reads as a step, anywhere
 * else as the answer to a greyed-out switch.
 */
@Composable
internal fun AccessHelp(
    failed: Boolean,
    vendor: TrackingVendor?,
    onOpenAppInfo: () -> Unit,
    label: String? = null,
    leading: Boolean = false,
) {
    val guide = remember(vendor) { restrictedSettingGuide(vendor, Build.VERSION.SDK_INT) }
    if (guide == null && !failed) return
    val content: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (failed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = BtTheme.colors.goldInk,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    PartTitle(null, stringResource(R.string.bt_track_restricted_failed_title))
                }
                StepText(
                    stringResource(
                        if (guide == null) R.string.bt_track_access_failed_body else R.string.bt_track_restricted_failed_body,
                    ),
                )
            }
            if (guide != null) {
                if (label != null) {
                    PartTitle(label, stringResource(R.string.bt_track_restricted_part_title))
                } else if (!failed) {
                    PartTitle(null, stringResource(R.string.bt_track_restricted_title))
                }
                StepText(stringResource(R.string.bt_track_restricted_why))
                NumberedLines(stringResource(guide.instructions))
                GuideButton(stringResource(R.string.bt_track_restricted_button), leading, onOpenAppInfo)
                GuideNote(stringResource(guide.fallback))
            }
        }
    }
    if (label != null && !failed) content() else HelpSurface(loud = failed, content)
}

@Composable
internal fun HelpSurface(loud: Boolean, content: @Composable () -> Unit) {
    val bt = BtTheme.colors
    Surface(
        shape = BtShapes.control,
        color = if (loud) bt.goldWash else bt.surfaceHigh,
        border = BorderStroke(1.dp, if (loud) bt.edge(bt.gold, 0.45f) else bt.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(Modifier.padding(14.dp)) { content() }
    }
}

private const val VISIT_NOTIFICATIONS = "notifications"
private const val VISIT_BATTERY = "battery"
private const val VISIT_ACCESS = "access"
private const val VISIT_APP_INFO = "app_info"

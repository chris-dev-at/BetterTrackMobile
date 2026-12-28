package at.bettertrack.app.ui.tracking

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import at.bettertrack.app.R
import at.bettertrack.app.di.AppGraph
import at.bettertrack.app.tracking.NoticeGuide
import at.bettertrack.app.tracking.NoticeVisibility
import at.bettertrack.app.tracking.TrackingSettingsOpener
import at.bettertrack.app.tracking.TrackingState
import at.bettertrack.app.tracking.TrackingSystemState
import at.bettertrack.app.tracking.noticeGuide
import at.bettertrack.app.tracking.noticeVisibility
import at.bettertrack.app.ui.components.BtPickerRow
import at.bettertrack.app.ui.components.BtPickerSheet
import at.bettertrack.app.ui.components.BtPrimaryButton
import at.bettertrack.app.ui.components.BtSecondaryButton
import at.bettertrack.app.ui.theme.BtTheme

@StringRes
internal fun noticeLabel(visibility: NoticeVisibility): Int = when (visibility) {
    NoticeVisibility.NORMAL -> R.string.bt_track_notice_normal
    NoticeVisibility.MINIMISED -> R.string.bt_track_notice_minimised
    NoticeVisibility.HIDDEN -> R.string.bt_track_notice_hidden
    NoticeVisibility.OFF -> R.string.bt_track_notice_off
}

@StringRes
private fun noticeSub(visibility: NoticeVisibility): Int = when (visibility) {
    NoticeVisibility.NORMAL -> R.string.bt_track_notice_normal_sub
    NoticeVisibility.MINIMISED -> R.string.bt_track_notice_minimised_sub
    NoticeVisibility.HIDDEN -> R.string.bt_track_notice_hidden_sub
    NoticeVisibility.OFF -> R.string.bt_track_notice_off_sub
}

/**
 * How visible the permanent notification is. The tick is always the phone's real
 * state. A choice only Android can make first shows what to tap there ([wanted]),
 * and falls back to the list by itself once the phone says it is done.
 */
@Composable
internal fun NoticeSheet(
    state: TrackingState,
    system: TrackingSystemState,
    wanted: NoticeVisibility?,
    onWant: (NoticeVisibility?) -> Unit,
    opener: TrackingSettingsOpener,
    allowNotifications: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tracking = AppGraph.notificationTracking
    val current = noticeVisibility(state, system)
    val guide = wanted?.let { noticeGuide(it, system) }
    LaunchedEffect(wanted, guide) { if (wanted != null && guide == null) onWant(null) }

    BtPickerSheet(
        title = stringResource(if (wanted != null && guide != null) noticeLabel(wanted) else R.string.bt_track_permanent),
        subtitle = if (guide == null) stringResource(R.string.bt_track_notice_hint) else null,
        onDismiss = onDismiss,
        closeLabel = if (guide == null) stringResource(R.string.bt_action_done) else null,
        footer = guide?.let {
            {
                GuideButtons(
                    guide = it,
                    onOpen = {
                        // Everything but "off" needs the running service, so that comes first.
                        tracking.setPermanentNotification(true)
                        if (it == NoticeGuide.ALLOW_APP) allowNotifications() else opener.trackingChannel()
                    },
                    onBack = { onWant(null) },
                )
            }
        },
    ) {
        if (guide != null) {
            GuideSteps(guide)
        } else {
            NoticeVisibility.entries.forEach { option ->
                BtPickerRow(
                    label = stringResource(noticeLabel(option)),
                    supporting = stringResource(noticeSub(option)),
                    selected = option == current,
                    onClick = if (option == current) {
                        null
                    } else {
                        {
                            if (noticeGuide(option, system) != null) {
                                onWant(option)
                            } else {
                                tracking.setPermanentNotification(option != NoticeVisibility.OFF)
                                onDismiss()
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun GuideSteps(guide: NoticeGuide) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (guide == NoticeGuide.ALLOW_APP) {
        StepText(stringResource(R.string.bt_track_notice_allow_app))
        return@Column
    }
    // Before the steps: "allow notifications" off reads like all of the app's messages.
    if (guide == NoticeGuide.HIDE || guide == NoticeGuide.MINIMISE || guide == NoticeGuide.SHOW_AND_MINIMISE) {
        StepText(stringResource(R.string.bt_track_notice_only_this))
    }
    NumberedLines(
        stringResource(
            when (guide) {
                NoticeGuide.SHOW, NoticeGuide.ALLOW_APP -> R.string.bt_track_notice_show_how
                NoticeGuide.SHOW_AND_MINIMISE -> R.string.bt_track_notice_show_minimise_how
                NoticeGuide.HIDE -> R.string.bt_track_notice_hide_how
                NoticeGuide.MINIMISE -> R.string.bt_track_notice_minimise_how
                NoticeGuide.UNMINIMISE -> R.string.bt_track_notice_unminimise_how
            },
        ),
    )
    if (guide == NoticeGuide.MINIMISE || guide == NoticeGuide.SHOW_AND_MINIMISE) {
        GuideNote(stringResource(R.string.bt_track_notice_no_minimise))
    }
    GuideNote(stringResource(R.string.bt_track_notice_other_page))
}

@Composable
private fun GuideButtons(guide: NoticeGuide, onOpen: () -> Unit, onBack: () -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BtPrimaryButton(
            stringResource(
                if (guide == NoticeGuide.ALLOW_APP) R.string.bt_track_allow else R.string.bt_track_open_settings,
            ),
            onClick = onOpen,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        )
        BtSecondaryButton(
            stringResource(R.string.bt_action_back),
            onClick = onBack,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        )
    }

/** Stays for as long as the notification is off, and cannot be dismissed: choosing another option is what ends it. */
@Composable
internal fun PermanentOffWarning(onHideInstead: () -> Unit) = HelpSurface(loud = true) {
    val bt = BtTheme.colors
    Row {
        Icon(
            Icons.Outlined.WarningAmber, contentDescription = null,
            Modifier.size(20.dp), tint = bt.goldEmphasis,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.bt_track_permanent_off_warning),
                style = MaterialTheme.typography.bodyMedium,
                color = bt.textPrimary,
            )
            Text(
                stringResource(R.string.bt_track_permanent_off_better),
                style = MaterialTheme.typography.bodyMedium,
                color = bt.textSecondary,
            )
            TextButton(
                onClick = onHideInstead,
                modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.bt_track_permanent_hide_instead), color = bt.goldEmphasis)
            }
        }
    }
}

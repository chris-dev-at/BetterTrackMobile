package at.bettertrack.app.ui.tracking

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.bettertrack.app.R
import at.bettertrack.app.data.api.asMessage
import at.bettertrack.app.data.api.dto.TrackedContentDto
import at.bettertrack.app.data.api.dto.TrackingDeviceDto
import at.bettertrack.app.di.AppGraph
import at.bettertrack.app.tracking.TrackedRecord
import at.bettertrack.app.tracking.isTrackingDisabled
import at.bettertrack.app.tracking.parseIsoMs
import at.bettertrack.app.ui.components.BtBadge
import at.bettertrack.app.ui.components.BtBadgeKind
import at.bettertrack.app.ui.components.BtCollapsingHeader
import at.bettertrack.app.ui.components.BtEmptyState
import at.bettertrack.app.ui.components.BtGroup
import at.bettertrack.app.ui.components.BtGroupRow
import at.bettertrack.app.ui.components.BtSectionHeader
import at.bettertrack.app.ui.components.BtStateFill
import at.bettertrack.app.ui.components.LocalBtSnackbar
import at.bettertrack.app.ui.components.rememberBtCollapsingHeaderBehavior
import at.bettertrack.app.ui.theme.BtTheme
import at.bettertrack.app.ui.util.rememberBtLocale
import kotlinx.coroutines.launch
import java.util.Locale

/** What the detail shows, wherever it came from: the server or the phone's outbox. */
private data class RecordView(
    val packageName: String,
    val appLabel: String,
    val postedAtMs: Long?,
    val receivedAtMs: Long?,
    val content: TrackedContentDto,
    val device: TrackingDeviceDto?,
    /** Set while it only exists on this phone. */
    val pendingClientId: String?,
)

/** One record with every field that was captured, and the way to delete it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackedRecordScreen(id: String, onBack: () -> Unit) {
    val bt = BtTheme.colors
    val tracking = AppGraph.notificationTracking
    val scope = rememberCoroutineScope()
    val snackbar = LocalBtSnackbar.current
    val locale = rememberBtLocale()
    val list by tracking.records.state.collectAsStateWithLifecycle()
    val pendingId = id.takeIf { it.startsWith(PENDING_ID_PREFIX) }?.removePrefix(PENDING_ID_PREFIX)

    // Read once and kept: a waiting row leaves the outbox when it is sent, and the
    // text must not vanish while it is being read.
    var waiting by remember { mutableStateOf<RecordView?>(null) }
    var looked by remember { mutableStateOf(pendingId == null) }
    LaunchedEffect(pendingId) {
        if (pendingId == null) return@LaunchedEffect
        waiting = tracking.pending(pendingId)?.let {
            RecordView(it.packageName, it.appLabel, it.postedAtMs, null, it.content(), null, pendingId)
        }
        looked = true
    }
    val found = remember(list.records, id) { list.records.firstOrNull { it.id == id } }
    val view = waiting ?: (found as? TrackedRecord.Stored)?.let {
        RecordView(it.packageName, it.appLabel, it.postedAtMs, it.receivedAtMs, it.content, it.device, null)
    }

    var confirm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    fun delete(target: RecordView) {
        confirm = false
        deleting = true
        scope.launch {
            if (target.pendingClientId != null) {
                val unsent = tracking.deletePending(target.pendingClientId)
                snackbar.show(if (unsent) R.string.bt_track_deleted_snack else R.string.bt_track_delete_already_sent)
                deleting = false
                onBack()
            } else {
                val error = tracking.records.delete(id)
                deleting = false
                if (error == null) {
                    snackbar.show(R.string.bt_track_deleted_snack)
                    onBack()
                } else {
                    // No Retry: it would repeat a final delete without asking again.
                    snackbar.showError(error.asMessage())
                    if (error.isTrackingDisabled) tracking.refreshStatus(minAgeMs = 0L)
                }
            }
        }
    }

    val scrollBehavior = rememberBtCollapsingHeaderBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = bt.bg,
        topBar = {
            BtCollapsingHeader(
                title = stringResource(R.string.bt_track_record_title),
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.bt_action_back),
                        )
                    }
                },
            )
        },
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner)) {
            when {
                view != null -> RecordContent(view, locale, deleting, onDelete = { confirm = true })
                found is TrackedRecord.Deleted -> BtStateFill {
                    BtEmptyState(
                        title = stringResource(R.string.bt_track_deleted),
                        message = found.deletedAtMs?.let {
                            stringResource(R.string.bt_track_deleted_at, trackingDateTime(it, locale))
                        },
                        icon = Icons.Outlined.DeleteOutline,
                    )
                }
                looked -> BtStateFill {
                    BtEmptyState(
                        title = stringResource(R.string.bt_track_record_gone_title),
                        message = stringResource(R.string.bt_track_record_gone_body),
                        icon = Icons.Outlined.SearchOff,
                    )
                }
            }
        }
    }

    if (confirm && view != null) {
        TrackingDeleteSheet(
            body = stringResource(
                if (view.pendingClientId != null) R.string.bt_track_delete_pending_body else R.string.bt_track_delete_body,
            ),
            onConfirm = { delete(view) },
            onDismiss = { confirm = false },
        )
    }
}

@Composable
private fun RecordContent(view: RecordView, locale: Locale, deleting: Boolean, onDelete: () -> Unit) {
    val bt = BtTheme.colors
    val c = view.content
    val yes = stringResource(R.string.bt_track_yes)
    val no = stringResource(R.string.bt_track_no)
    fun flag(value: Boolean?) = value?.let { if (it) yes else no }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TrackedAppIcon(view.packageName)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(view.appLabel, style = MaterialTheme.typography.titleMedium, color = bt.textPrimary)
                (view.postedAtMs ?: view.receivedAtMs)?.let {
                    Text(
                        trackingDateTime(it, locale),
                        style = MaterialTheme.typography.bodySmall,
                        color = bt.textMuted,
                    )
                }
            }
        }
        if (view.pendingClientId != null) {
            BtBadge(stringResource(R.string.bt_track_waiting_badge), kind = BtBadgeKind.Gold)
        }
        FieldGroup(
            R.string.bt_track_group_content,
            listOf(
                stringResource(R.string.bt_track_f_title) to c.title,
                stringResource(R.string.bt_track_f_text) to c.text,
                stringResource(R.string.bt_track_f_big_title) to c.bigTitle,
                stringResource(R.string.bt_track_f_big_text) to c.bigText,
                stringResource(R.string.bt_track_f_sub_text) to c.subText,
                stringResource(R.string.bt_track_f_info_text) to c.infoText,
                stringResource(R.string.bt_track_f_summary_text) to c.summaryText,
                stringResource(R.string.bt_track_f_ticker_text) to c.tickerText,
                stringResource(R.string.bt_track_f_lines) to c.lines?.joinToString("\n"),
                stringResource(R.string.bt_track_f_messages) to c.messages?.joinToString("\n") { m ->
                    listOfNotNull(
                        parseIsoMs(m.at)?.let { trackingTime(it, locale) },
                        m.sender?.let { "$it:" },
                        m.text,
                    ).joinToString(" ")
                },
                stringResource(R.string.bt_track_f_actions) to c.actions?.joinToString(", "),
            ),
        )
        FieldGroup(
            R.string.bt_track_group_details,
            listOf(
                stringResource(R.string.bt_track_f_posted) to view.postedAtMs?.let { trackingExactTime(it, locale) },
                stringResource(R.string.bt_track_f_received) to view.receivedAtMs?.let { trackingExactTime(it, locale) },
                stringResource(R.string.bt_track_f_app) to view.appLabel,
                stringResource(R.string.bt_track_f_package) to view.packageName,
                stringResource(R.string.bt_track_f_template) to c.template,
                stringResource(R.string.bt_track_f_category) to c.category,
                stringResource(R.string.bt_track_f_channel) to c.channelId,
                stringResource(R.string.bt_track_f_group_key) to c.groupKey,
                stringResource(R.string.bt_track_f_key) to c.notificationKey,
                stringResource(R.string.bt_track_f_update) to flag(c.isUpdate),
                stringResource(R.string.bt_track_f_ongoing) to flag(c.isOngoing),
                stringResource(R.string.bt_track_f_clearable) to flag(c.isClearable),
                stringResource(R.string.bt_track_f_group_summary) to flag(c.isGroupSummary),
            ),
        )
        FieldGroup(R.string.bt_track_group_extras, c.extras.orEmpty().toList())
        view.device?.let { d ->
            FieldGroup(
                R.string.bt_track_group_device,
                listOf(
                    stringResource(R.string.bt_track_f_model) to listOfNotNull(d.manufacturer, d.model).joinToString(" "),
                    stringResource(R.string.bt_track_f_android) to d.androidVersion,
                    stringResource(R.string.bt_track_f_app_version) to d.appVersion,
                    stringResource(R.string.bt_track_f_locale) to d.locale,
                ),
            )
        }
        BtGroup(Modifier.padding(top = 12.dp, bottom = 16.dp)) {
            BtGroupRow(
                icon = Icons.Outlined.DeleteOutline,
                iconTint = bt.loss,
                title = stringResource(R.string.bt_track_delete),
                titleColor = bt.loss,
                onClick = if (deleting) null else onDelete,
            )
        }
    }
}

/** Only fields that carry something; a section without any is not drawn at all. */
@Composable
private fun FieldGroup(title: Int, fields: List<Pair<String, String?>>) {
    val bt = BtTheme.colors
    val present = fields.filter { !it.second.isNullOrBlank() }
    if (present.isEmpty()) return
    BtSectionHeader(stringResource(title), Modifier.padding(top = 8.dp))
    BtGroup {
        // Copyable: these are references and amounts somebody may need elsewhere.
        SelectionContainer {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                present.forEach { (label, value) ->
                    Column(Modifier.fillMaxWidth()) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = bt.textMuted)
                        Text(value.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = bt.textPrimary)
                    }
                }
            }
        }
    }
}

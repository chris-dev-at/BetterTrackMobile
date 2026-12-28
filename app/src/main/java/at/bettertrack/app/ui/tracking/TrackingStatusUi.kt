package at.bettertrack.app.ui.tracking

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.bettertrack.app.R
import at.bettertrack.app.data.api.asMessage
import at.bettertrack.app.data.api.dto.TrackedContentDto
import at.bettertrack.app.di.AppGraph
import at.bettertrack.app.tracking.CheckResult
import at.bettertrack.app.tracking.HealthHeadline
import at.bettertrack.app.tracking.NoticeVisibility
import at.bettertrack.app.tracking.TrackedRecord
import at.bettertrack.app.tracking.TrackedRecordsState
import at.bettertrack.app.tracking.TrackingCheck
import at.bettertrack.app.tracking.TrackingJson
import at.bettertrack.app.tracking.TrackingOutboxRow
import at.bettertrack.app.tracking.TrackingRuntime
import at.bettertrack.app.tracking.TrackingSettingsOpener
import at.bettertrack.app.tracking.TrackingState
import at.bettertrack.app.tracking.TrackingSystemState
import at.bettertrack.app.tracking.healthHeadline
import at.bettertrack.app.tracking.isTrackingDisabled
import at.bettertrack.app.tracking.noticeVisibility
import at.bettertrack.app.tracking.trackingHealth
import at.bettertrack.app.tracking.trackingVendor
import at.bettertrack.app.ui.components.BtBadge
import at.bettertrack.app.ui.components.BtBadgeKind
import at.bettertrack.app.ui.components.BtChip
import at.bettertrack.app.ui.components.BtChoiceSheet
import at.bettertrack.app.ui.components.BtEmptyState
import at.bettertrack.app.ui.components.BtErrorState
import at.bettertrack.app.ui.components.BtGroup
import at.bettertrack.app.ui.components.BtGroupRow
import at.bettertrack.app.ui.components.BtInlineError
import at.bettertrack.app.ui.components.BtListSurface
import at.bettertrack.app.ui.components.BtOfflineState
import at.bettertrack.app.ui.components.BtPickerOption
import at.bettertrack.app.ui.components.BtSectionHeader
import at.bettertrack.app.ui.components.BtSkeleton
import at.bettertrack.app.ui.components.LocalBtSnackbar
import at.bettertrack.app.ui.components.resolveListSurface
import at.bettertrack.app.ui.settings.SettingsToggleRow
import at.bettertrack.app.ui.shell.BtSheetRefreshBox
import at.bettertrack.app.ui.shell.btRefreshAttempt
import at.bettertrack.app.ui.shell.btRefreshTimedOutMessage
import at.bettertrack.app.ui.theme.BtTheme
import at.bettertrack.app.ui.util.rememberBtLocale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/** Marks a detail id that names an outbox row, which has no server id yet. */
internal const val PENDING_ID_PREFIX = "local:"

/** How many waiting rows the list shows; the count above it is always the full number. */
private const val PENDING_SHOWN = 100

private const val SETTLE_MS = 5_000L

/** The finished setup: is it on, is it healthy, what did it save. */
@Composable
internal fun TrackingStatus(state: TrackingState, onOpenApps: () -> Unit, onOpenRecord: (String) -> Unit) {
    val tracking = AppGraph.notificationTracking
    val scope = rememberCoroutineScope()
    val snackbar = LocalBtSnackbar.current
    val locale = rememberBtLocale()
    val online by AppGraph.connectivityMonitor.isOnline.collectAsStateWithLifecycle()
    val server by tracking.server.collectAsStateWithLifecycle()
    val list by tracking.records.state.collectAsStateWithLifecycle()
    val uploads by tracking.uploads.collectAsStateWithLifecycle()
    val pendingCount by remember { tracking.observePendingCount() }.collectAsStateWithLifecycle(0)
    val pending by remember { tracking.observePending(PENDING_SHOWN) }.collectAsStateWithLifecycle(emptyList())

    // Also after a deletion, so the count in the header follows the list.
    val deletedCount = list.records.count { it is TrackedRecord.Deleted }
    LaunchedEffect(deletedCount) { tracking.refreshStatus(minAgeMs = 2_000L) }
    LaunchedEffect(Unit) { if (!tracking.records.state.value.loaded) tracking.records.refresh() }
    // New rows reached the server: fetch them in, once per burst, without losing the scroll.
    LaunchedEffect(uploads) {
        if (uploads > 0) {
            delay(800)
            tracking.records.refresh(keepPages = true)
            tracking.refreshStatus(minAgeMs = 0L)
        }
    }
    LaunchedEffect(online) {
        if (!online) return@LaunchedEffect
        // What the server said before the gap may be out of date; ask before showing it as true.
        tracking.refreshStatus(minAgeMs = 2_000L)
        if (tracking.records.state.value.error != null) tracking.records.refresh()
    }
    LaunchedEffect(list.error) {
        if (list.error?.isTrackingDisabled == true) tracking.refreshStatus(minAgeMs = 0L)
    }

    val refreshingFlow = remember { MutableStateFlow(false) }
    val refreshing by refreshingFlow.collectAsStateWithLifecycle()
    fun refresh() {
        scope.launch {
            var finished = false
            val error = btRefreshAttempt(refreshingFlow) {
                tracking.retryUploads()
                tracking.refreshStatus(minAgeMs = 0L)
                tracking.records.refresh().also { finished = true }
            }
            when {
                error != null -> snackbar.showError(error.asMessage(), onRetry = { refresh() })
                !finished -> snackbar.showError(btRefreshTimedOutMessage(), onRetry = { refresh() })
            }
        }
    }

    val context = LocalContext.current
    val opener = remember(context) { TrackingSettingsOpener(context) }
    val allowNotifications = rememberAllowNotifications(opener)
    val system by rememberTrackingSystemState()
    // Saved: the way to Android's page and back must end on the same sheet.
    var noticeOpen by rememberSaveable { mutableStateOf(false) }
    var noticeWanted by rememberSaveable { mutableStateOf<NoticeVisibility?>(null) }

    var filterOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            info.totalItemsCount > 0 &&
                (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 8
        }
    }
    // Keyed on the cursor too: a page that does not fill the screen asks for the next at once.
    LaunchedEffect(nearEnd, list.nextBefore, list.loading) {
        if (nearEnd && !list.loading && list.nextBefore != null && list.moreError == null) {
            tracking.records.loadMore()
        }
    }

    BtSheetRefreshBox(refreshing, onRefresh = { refresh() }, Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "switch") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BtGroup {
                        SettingsToggleRow(
                            icon = Icons.Outlined.NotificationsActive,
                            title = stringResource(R.string.bt_track_switch),
                            subtitle = stringResource(
                                if (state.active) R.string.bt_track_switch_on else R.string.bt_track_switch_off,
                            ),
                            checked = state.active,
                            onCheckedChange = { if (it) tracking.turnOn() else tracking.turnOff() },
                        )
                        BtGroupRow(
                            icon = Icons.Outlined.PushPin,
                            title = stringResource(R.string.bt_track_permanent),
                            subtitle = stringResource(
                                system?.let { noticeLabel(noticeVisibility(state, it)) }
                                    ?: R.string.bt_track_health_checking,
                            ),
                            onClick = { noticeWanted = null; noticeOpen = true },
                        )
                    }
                    if (!state.permanentNotification) {
                        PermanentOffWarning(
                            onHideInstead = { noticeWanted = NoticeVisibility.HIDDEN; noticeOpen = true },
                        )
                    }
                }
            }
            // Switched off by hand is not a fault, so there is nothing to diagnose.
            if (state.active) {
                item(key = "health") {
                    HealthCard(server.reachable, online, state.permanentNotification, system, opener, allowNotifications)
                }
            }
            item(key = "more") {
                BtGroup {
                    BtGroupRow(
                        icon = Icons.Outlined.Apps,
                        title = stringResource(R.string.bt_track_apps_title) + " (${state.picks.size})",
                        onClick = onOpenApps,
                    )
                    if (pendingCount > 0) {
                        BtGroupRow(
                            icon = Icons.Outlined.CloudUpload,
                            title = stringResource(R.string.bt_track_waiting_title) + " ($pendingCount)",
                            subtitle = stringResource(R.string.bt_track_waiting_sub),
                            trailing = {
                                TextButton(onClick = tracking::retryUploads) {
                                    Text(stringResource(R.string.bt_track_send_now), color = BtTheme.colors.goldEmphasis)
                                }
                            },
                        )
                    }
                }
            }
            item(key = "records-header") {
                Column {
                    BtSectionHeader(
                        stringResource(R.string.bt_track_records_section),
                        Modifier.padding(top = 8.dp),
                        count = server.status?.stored,
                    )
                    BtChip(
                        text = list.packageName?.let { AppGraph.installedApps.label(it) ?: it }
                            ?: stringResource(R.string.bt_track_filter_all),
                        selected = list.packageName != null,
                        onClick = { filterOpen = true },
                        // The chip's own surface already reserves a 48dp touch target.
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            recordItems(
                list = list,
                pending = pending.filter { list.packageName == null || it.packageName == list.packageName },
                online = online,
                locale = locale,
                onOpenRecord = onOpenRecord,
                onRetry = { scope.launch { tracking.records.refresh() } },
                onRetryMore = { scope.launch { tracking.records.loadMore() } },
            )
        }
    }

    system?.takeIf { noticeOpen }?.let { now ->
        NoticeSheet(
            state = state,
            system = now,
            wanted = noticeWanted,
            onWant = { noticeWanted = it },
            opener = opener,
            allowNotifications = allowNotifications,
            onDismiss = { noticeOpen = false; noticeWanted = null },
        )
    }

    if (filterOpen) {
        val all = stringResource(R.string.bt_track_filter_all)
        val options = remember(state.picks, list.records, all) {
            val seen = list.records.filterIsInstance<TrackedRecord.Stored>().associate { it.packageName to it.appLabel }
            val names = (state.picks + seen.keys).associateWith { AppGraph.installedApps.label(it) ?: seen[it] ?: it }
            listOf(BtPickerOption("", all)) + names.entries
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.value })
                .map { BtPickerOption(it.key, it.value) }
        }
        BtChoiceSheet(
            title = stringResource(R.string.bt_track_filter),
            options = options,
            selected = list.packageName.orEmpty(),
            onPick = { picked ->
                filterOpen = false
                scope.launch { tracking.records.refresh(packageName = picked.ifEmpty { null }) }
            },
            onDismiss = { filterOpen = false },
        )
    }
}

/** One calm line while all is well; every failing check with its own fix when not. */
@Composable
private fun HealthCard(
    serverReachable: Boolean?,
    online: Boolean,
    permanentNotification: Boolean,
    now: TrackingSystemState?,
    opener: TrackingSettingsOpener,
    allowNotifications: () -> Unit,
) {
    val bt = BtTheme.colors
    val tracking = AppGraph.notificationTracking
    val scope = rememberCoroutineScope()
    val vendor = remember { trackingVendor(Build.MANUFACTURER, Build.BRAND) }
    val listener by TrackingRuntime.listener.collectAsStateWithLifecycle()
    val service by TrackingRuntime.service.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    if (now == null) {
        BtSkeleton(Modifier.fillMaxWidth().height(56.dp))
        return
    }
    // Android connects both services a moment after the app starts or the switch
    // is flipped; until then they are being checked, not broken.
    var settled by remember(permanentNotification) { mutableStateOf(false) }
    LaunchedEffect(permanentNotification) {
        delay(SETTLE_MS)
        settled = true
    }
    val checks = trackingHealth(
        now, serverReachable, service != null, listener != null, settled, online, permanentNotification,
    )
    val failing = checks.filter { it.second == CheckResult.FAILED }
    val headline = healthHeadline(checks, permanentNotification)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BtGroup {
            if (headline != HealthHeadline.PROBLEM) {
                // Offline takes the headline: "everything works" would claim an upload
                // that cannot happen, a warning would claim a fault there is none of.
                BtGroupRow(
                    icon = when (headline) {
                        HealthHeadline.OFFLINE -> Icons.Outlined.CloudOff
                        HealthHeadline.LIMITED -> Icons.Outlined.Info
                        else -> Icons.Outlined.CheckCircle
                    },
                    iconTint = when (headline) {
                        HealthHeadline.OFFLINE -> bt.textMuted
                        HealthHeadline.LIMITED -> bt.goldEmphasis
                        else -> bt.gainSoft
                    },
                    title = stringResource(
                        when (headline) {
                            HealthHeadline.OFFLINE -> R.string.bt_track_check_server_offline
                            HealthHeadline.LIMITED -> R.string.bt_track_health_limited
                            else -> R.string.bt_track_health_ok
                        },
                    ),
                    onClick = { expanded = !expanded },
                    trailing = { ExpandGlyph(expanded) },
                )
            }
            val shown = when {
                expanded && failing.isEmpty() -> checks.filter { it.second != CheckResult.OFFLINE }
                expanded -> checks
                failing.isEmpty() -> checks.filter { it.second == CheckResult.NOTE }
                else -> checks.filter {
                    it.second == CheckResult.FAILED || it.second == CheckResult.OFFLINE || it.second == CheckResult.NOTE
                }
            }
            shown.forEach { (check, result) ->
                CheckRow(check, result) {
                    when (check) {
                        TrackingCheck.SERVER -> scope.launch { tracking.refreshStatus(minAgeMs = 0L) }
                        TrackingCheck.ACCESS -> { tracking.turnOn(); opener.notificationAccess() }
                        TrackingCheck.LISTENER, TrackingCheck.SERVICE -> tracking.turnOn()
                        TrackingCheck.BATTERY -> opener.batteryExemption()
                        TrackingCheck.NOTIFICATIONS -> allowNotifications()
                    }
                }
            }
            if (failing.isNotEmpty()) {
                BtGroupRow(
                    title = stringResource(
                        if (expanded) R.string.bt_track_health_collapse else R.string.bt_track_health_expand,
                    ),
                    titleColor = bt.textMuted,
                    onClick = { expanded = !expanded },
                    trailing = { ExpandGlyph(expanded) },
                )
            }
        }
        if (!now.accessGranted) {
            AccessHelp(failed = false, vendor = vendor, onOpenAppInfo = { opener.appInfo() })
        }
    }
}

@Composable
private fun ExpandGlyph(expanded: Boolean) = Icon(
    if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
    contentDescription = stringResource(
        if (expanded) R.string.bt_track_health_collapse else R.string.bt_track_health_expand,
    ),
    tint = BtTheme.colors.textMuted,
)

@Composable
private fun CheckRow(check: TrackingCheck, result: CheckResult, onFix: () -> Unit) {
    val bt = BtTheme.colors
    val (good, bad) = when (check) {
        TrackingCheck.SERVER -> R.string.bt_track_check_server to R.string.bt_track_check_server_bad
        TrackingCheck.ACCESS -> R.string.bt_track_check_access to R.string.bt_track_check_access_bad
        TrackingCheck.LISTENER -> R.string.bt_track_check_listener to R.string.bt_track_check_listener_bad
        TrackingCheck.SERVICE -> R.string.bt_track_check_service to R.string.bt_track_check_service_bad
        TrackingCheck.BATTERY -> R.string.bt_track_check_battery to R.string.bt_track_check_battery_bad
        TrackingCheck.NOTIFICATIONS -> R.string.bt_track_check_notifications to R.string.bt_track_check_notifications_bad
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (result) {
            CheckResult.OK -> Icon(
                Icons.Outlined.CheckCircle, stringResource(R.string.bt_track_step_done_cd),
                Modifier.size(22.dp), tint = bt.gainSoft,
            )
            CheckResult.FAILED -> Icon(
                Icons.Outlined.WarningAmber, stringResource(R.string.bt_track_health_problem_cd),
                Modifier.size(22.dp), tint = bt.lossSoft,
            )
            CheckResult.CHECKING -> BtSkeleton(Modifier.size(22.dp))
            CheckResult.OFFLINE -> Icon(
                Icons.Outlined.CloudOff, contentDescription = null, Modifier.size(22.dp), tint = bt.textMuted,
            )
            CheckResult.NOTE -> Icon(
                Icons.Outlined.Info, contentDescription = null, Modifier.size(22.dp), tint = bt.textMuted,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(
                    when (result) {
                        CheckResult.FAILED, CheckResult.NOTE -> bad
                        CheckResult.OFFLINE -> R.string.bt_track_check_server_offline
                        else -> good
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (result == CheckResult.CHECKING || result == CheckResult.OFFLINE) {
                    bt.textMuted
                } else {
                    bt.textPrimary
                },
            )
            if (result == CheckResult.CHECKING) {
                Text(
                    stringResource(R.string.bt_track_health_checking),
                    style = MaterialTheme.typography.bodySmall,
                    color = bt.textMuted,
                )
            }
        }
        if (result == CheckResult.FAILED || result == CheckResult.NOTE) {
            TextButton(onClick = onFix, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(
                    stringResource(if (result == CheckResult.NOTE) R.string.bt_track_allow else R.string.bt_track_fix),
                    color = bt.goldEmphasis,
                )
            }
        }
    }
}

private fun LazyListScope.recordItems(
    list: TrackedRecordsState,
    pending: List<TrackingOutboxRow>,
    online: Boolean,
    locale: Locale,
    onOpenRecord: (String) -> Unit,
    onRetry: () -> Unit,
    onRetryMore: () -> Unit,
) {
    items(pending, key = { "p-${it.clientId}" }, contentType = { "record" }) { row ->
        val content = remember(row.clientId) { row.content() }
        RecordRow(
            packageName = row.packageName,
            appLabel = row.appLabel,
            time = trackingTime(row.postedAtMs, locale),
            content = content,
            waiting = true,
            onClick = { onOpenRecord(PENDING_ID_PREFIX + row.clientId) },
        )
    }
    val surface = resolveListSurface(
        hasContent = list.records.isNotEmpty(),
        firstLoadPending = !list.loaded,
        failed = list.error != null && !list.loading,
        isOnline = online,
    )
    when (surface) {
        BtListSurface.CONTENT -> {
            var day: java.time.LocalDate? = null
            var first = true
            list.records.forEach { record ->
                val recordDay = record.receivedAtMs?.let { trackingDay(it) }
                if (first || recordDay != day) {
                    first = false
                    day = recordDay
                    // Keyed by its first record: two groups can share a day label only
                    // when the server's order says so, and keys must stay unique.
                    item(key = "d-${record.id}", contentType = "day") {
                        Text(
                            trackingDayLabel(recordDay, locale),
                            style = MaterialTheme.typography.labelLarge,
                            color = BtTheme.colors.textSecondary,
                            modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                        )
                    }
                }
                item(key = record.id, contentType = "record") {
                    when (record) {
                        is TrackedRecord.Deleted -> DeletedRow(record, locale)
                        is TrackedRecord.Stored -> RecordRow(
                            packageName = record.packageName,
                            appLabel = record.appLabel,
                            time = (record.postedAtMs ?: record.receivedAtMs)?.let { trackingTime(it, locale) }.orEmpty(),
                            content = record.content,
                            waiting = false,
                            onClick = { onOpenRecord(record.id) },
                        )
                    }
                }
            }
            if (list.loadingMore) item(key = "loading-more") { RecordSkeleton() }
            list.moreError?.let { error ->
                item(key = "more-error") { BtInlineError(error.asMessage(), onRetryMore) }
            }
        }
        BtListSurface.SKELETON -> items(4, key = { "s-$it" }) { RecordSkeleton() }
        BtListSurface.OFFLINE -> item(key = "offline") {
            BtOfflineState(stringResource(R.string.bt_track_offline_body), onRetry = onRetry)
        }
        BtListSurface.ERROR -> item(key = "error") {
            BtErrorState(message = list.error!!.asMessage(), onRetry = onRetry)
        }
        BtListSurface.EMPTY -> if (pending.isEmpty()) {
            item(key = "empty") {
                BtEmptyState(
                    title = stringResource(R.string.bt_track_empty_title),
                    message = stringResource(
                        if (list.packageName == null) R.string.bt_track_empty_body else R.string.bt_track_empty_filtered,
                    ),
                    icon = Icons.Outlined.Inbox,
                )
            }
        }
    }
}

internal fun TrackingOutboxRow.content(): TrackedContentDto =
    runCatching { TrackingJson.decodeFromString(TrackedContentDto.serializer(), contentJson) }
        .getOrDefault(TrackedContentDto())

@Composable
private fun RecordRow(
    packageName: String,
    appLabel: String,
    time: String,
    content: TrackedContentDto,
    waiting: Boolean,
    onClick: () -> Unit,
) {
    val bt = BtTheme.colors
    val title = content.title ?: content.bigTitle
    val text = content.text ?: content.bigText ?: content.messages?.lastOrNull()?.text ?: content.lines?.lastOrNull()
    BtGroup {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            TrackedAppIcon(packageName)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row {
                    Text(
                        appLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = bt.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(time, style = MaterialTheme.typography.labelMedium, color = bt.textMuted)
                }
                if (title != null) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = bt.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text ?: if (title == null) stringResource(R.string.bt_track_no_text) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = bt.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (waiting) {
                    Spacer(Modifier.height(6.dp))
                    BtBadge(stringResource(R.string.bt_track_waiting_badge), kind = BtBadgeKind.Gold)
                }
            }
        }
    }
}

/** All that is left of a deleted record. No app, no text, nothing to open. */
@Composable
private fun DeletedRow(record: TrackedRecord.Deleted, locale: Locale) {
    val bt = BtTheme.colors
    BtGroup {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(22.dp), tint = bt.textMuted)
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(R.string.bt_track_deleted),
                style = MaterialTheme.typography.bodyMedium,
                color = bt.textMuted,
                modifier = Modifier.weight(1f),
            )
            record.receivedAtMs?.let {
                Text(trackingTime(it, locale), style = MaterialTheme.typography.labelMedium, color = bt.textMuted)
            }
        }
    }
}

@Composable
private fun RecordSkeleton() {
    BtGroup {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            BtSkeleton(Modifier.size(36.dp))
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BtSkeleton(Modifier.fillMaxWidth(0.4f).height(12.dp))
                BtSkeleton(Modifier.fillMaxWidth(0.8f).height(14.dp))
            }
        }
    }
}

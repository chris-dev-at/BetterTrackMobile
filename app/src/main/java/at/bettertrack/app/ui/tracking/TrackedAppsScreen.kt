package at.bettertrack.app.ui.tracking

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.SettingsApplications
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.bettertrack.app.BuildConfig
import at.bettertrack.app.R
import at.bettertrack.app.di.AppGraph
import at.bettertrack.app.tracking.FinanceAppCatalog
import at.bettertrack.app.tracking.InstalledApp
import at.bettertrack.app.tracking.PickerGroup
import at.bettertrack.app.tracking.pickerRows
import at.bettertrack.app.ui.components.BtCollapsingHeader
import at.bettertrack.app.ui.components.BtEmptyState
import at.bettertrack.app.ui.components.BtGroup
import at.bettertrack.app.ui.components.BtPrimaryButton
import at.bettertrack.app.ui.components.BtSectionHeader
import at.bettertrack.app.ui.components.BtSkeleton
import at.bettertrack.app.ui.components.btFieldColors
import at.bettertrack.app.ui.components.rememberBtCollapsingHeaderBehavior
import at.bettertrack.app.ui.components.rememberBtHaptics
import at.bettertrack.app.ui.settings.SettingsToggleRow
import at.bettertrack.app.ui.theme.BtShapes
import at.bettertrack.app.ui.theme.BtTheme

/**
 * Which apps are tracked. Every tick is saved at once; "Done" only says the
 * choice is finished, which is what completes the setup step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackedAppsScreen(onBack: () -> Unit) {
    val bt = BtTheme.colors
    val tracking = AppGraph.notificationTracking
    val source = AppGraph.installedApps
    val state by tracking.state.collectAsStateWithLifecycle()

    var apps by remember { mutableStateOf(source.cached) }
    var picksAtOpen by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(Unit) {
        val loaded = source.load()
        tracking.preselect(loaded)
        if (picksAtOpen == null) picksAtOpen = tracking.state.value.picks
        apps = loaded
    }

    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    val opened = picksAtOpen
    val rows = remember(apps, opened, query, showSystem) {
        val list = apps
        if (list == null || opened == null) {
            null
        } else {
            // A picked app that was uninstalled still has to be visible to be unticked.
            val installed = list.mapTo(HashSet()) { it.packageName }
            val gone = opened.filter { it !in installed }.map { InstalledApp(it, it, launchable = true) }
            pickerRows(list + gone, opened, query, showSystem, BuildConfig.APPLICATION_ID)
        }
    }

    val scrollBehavior = rememberBtCollapsingHeaderBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = bt.bg,
        topBar = {
            BtCollapsingHeader(
                title = stringResource(R.string.bt_track_apps_title),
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
        Column(Modifier.fillMaxSize().padding(inner).consumeWindowInsets(inner).imePadding()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.bt_track_apps_search), color = bt.textMuted) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = bt.textMuted) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.bt_track_apps_clear_search),
                                tint = bt.textMuted,
                            )
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                shape = BtShapes.control,
                colors = btFieldColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Box(Modifier.weight(1f)) {
                if (rows == null) {
                    PickerSkeleton()
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        rows.forEach { (group, groupApps) ->
                            item(key = "h-$group", contentType = "header") {
                                BtSectionHeader(stringResource(group.titleRes()), Modifier.padding(top = 8.dp))
                            }
                            items(groupApps, key = { it.packageName }, contentType = { "app" }) { app ->
                                AppRow(app, app.packageName in state.picks) {
                                    tracking.setPicked(app.packageName, it)
                                }
                            }
                        }
                        if (rows.isEmpty()) {
                            item(key = "none") {
                                BtEmptyState(
                                    title = stringResource(R.string.bt_track_apps_none_title),
                                    message = stringResource(R.string.bt_track_apps_none_body),
                                    icon = Icons.Outlined.SearchOff,
                                )
                            }
                        }
                        item(key = "system") {
                            BtGroup(Modifier.padding(top = 16.dp, bottom = 8.dp)) {
                                SettingsToggleRow(
                                    icon = Icons.Outlined.SettingsApplications,
                                    title = stringResource(R.string.bt_track_apps_system),
                                    subtitle = stringResource(R.string.bt_track_apps_system_sub),
                                    checked = showSystem,
                                    onCheckedChange = { showSystem = it },
                                )
                            }
                        }
                    }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (rows != null && state.picks.isEmpty()) {
                    Text(
                        stringResource(R.string.bt_track_apps_pick_one),
                        style = MaterialTheme.typography.bodySmall,
                        color = bt.textMuted,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                BtPrimaryButton(
                    text = stringResource(R.string.bt_track_apps_done) +
                        if (state.picks.isEmpty()) "" else " (${state.picks.size})",
                    onClick = { tracking.confirmApps(); onBack() },
                    enabled = rows != null && (state.picks.isNotEmpty() || state.setupDone),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                )
            }
        }
    }
}

private fun PickerGroup.titleRes() = when (this) {
    PickerGroup.PICKED -> R.string.bt_track_apps_group_picked
    PickerGroup.SUGGESTED -> R.string.bt_track_apps_group_suggested
    PickerGroup.OTHER -> R.string.bt_track_apps_group_other
}

@Composable
private fun AppRow(app: InstalledApp, picked: Boolean, onPick: (Boolean) -> Unit) {
    val bt = BtTheme.colors
    val haptics = rememberBtHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = picked, role = Role.Checkbox) { haptics.toggle(it); onPick(it) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackedAppIcon(app.packageName)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                app.label,
                style = MaterialTheme.typography.titleSmall,
                color = bt.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (app.packageName == FinanceAppCatalog.GOOGLE_PLAY_SERVICES) {
                Text(
                    stringResource(R.string.bt_track_apps_gms),
                    style = MaterialTheme.typography.bodySmall,
                    color = bt.textMuted,
                )
            }
        }
        // The row is the control; the box only shows its state.
        Checkbox(
            checked = picked,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(
                checkedColor = bt.gold,
                checkmarkColor = bt.onGold,
                uncheckedColor = bt.borderStrong,
            ),
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

@Composable
private fun PickerSkeleton() {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        repeat(8) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BtSkeleton(Modifier.size(36.dp))
                Spacer(Modifier.width(14.dp))
                BtSkeleton(Modifier.fillMaxWidth(0.6f).height(16.dp))
            }
        }
    }
}

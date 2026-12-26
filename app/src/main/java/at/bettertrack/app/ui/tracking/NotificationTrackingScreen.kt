package at.bettertrack.app.ui.tracking

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.bettertrack.app.BuildConfig
import at.bettertrack.app.R
import at.bettertrack.app.data.auth.AuthState
import at.bettertrack.app.di.AppGraph
import at.bettertrack.app.tracking.trackingEntryVisible
import at.bettertrack.app.ui.components.BtBadge
import at.bettertrack.app.ui.components.BtCollapsingHeader
import at.bettertrack.app.ui.components.BtEmptyState
import at.bettertrack.app.ui.components.BtStateFill
import at.bettertrack.app.ui.components.rememberBtCollapsingHeaderBehavior
import at.bettertrack.app.ui.theme.BtTheme

/**
 * Settings → Beta program → Track notifications.
 *
 * One destination with three faces, decided by the stored state and never by how
 * the user got here: the explanation and guide until the setup is finished, the
 * status screen with the record list after, and a plain "not available" when the
 * server switched the account off while the screen was open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationTrackingScreen(
    onBack: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenRecord: (String) -> Unit,
) {
    val bt = BtTheme.colors
    val state by AppGraph.notificationTracking.state.collectAsStateWithLifecycle()
    val auth by AppGraph.authRepository.authState.collectAsStateWithLifecycle()
    val visible = trackingEntryVisible(
        supported = BuildConfig.NOTIFICATION_TRACKING_SUPPORTED,
        hasServerAccount = true,
        signedInAccountId = (auth as? AuthState.LoggedIn)?.user?.id,
        state = state,
    )
    val scrollBehavior = rememberBtCollapsingHeaderBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = bt.bg,
        topBar = {
            BtCollapsingHeader(
                title = stringResource(R.string.bt_track_title),
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.bt_action_back),
                        )
                    }
                },
                action = {
                    BtBadge(stringResource(R.string.bt_track_beta), Modifier.padding(end = 12.dp))
                },
            )
        },
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner)) {
            when {
                !visible -> BtStateFill {
                    BtEmptyState(
                        title = stringResource(R.string.bt_track_unavailable_title),
                        message = stringResource(R.string.bt_track_unavailable_body),
                        icon = Icons.Outlined.NotificationsOff,
                    )
                }
                state.consentAtMs == 0L -> TrackingIntro(onStart = AppGraph.notificationTracking::startSetup)
                !state.setupDone -> TrackingSetup(state = state, onOpenApps = onOpenApps)
                else -> TrackingStatus(state = state, onOpenApps = onOpenApps, onOpenRecord = onOpenRecord)
            }
        }
    }
}

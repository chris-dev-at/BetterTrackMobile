package at.bettertrack.app.ui.tracking

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import at.bettertrack.app.R
import at.bettertrack.app.di.AppGraph
import at.bettertrack.app.tracking.TrackingSystemState
import at.bettertrack.app.tracking.readTrackingSystemState
import at.bettertrack.app.ui.components.BtSecondaryButton
import at.bettertrack.app.ui.format.btFormatNamedDay
import at.bettertrack.app.ui.theme.BtShapes
import at.bettertrack.app.ui.theme.BtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * What the phone allows right now, re-read whenever the screen is in front and
 * every two seconds while it stays there: the user comes back from a system
 * screen to a tick that is already true, and a maker's settings app that writes
 * its change late is caught a moment after.
 *
 * Null until the first read, so no step ever flashes as undone.
 */
@Composable
internal fun rememberTrackingSystemState(): State<TrackingSystemState?> {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState<TrackingSystemState?>(initialValue = null, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = withContext(Dispatchers.Default) {
                    readTrackingSystemState(context, AppGraph.trackingPlatform)
                }
                delay(2_000)
            }
        }
    }
}

/** An installed app's icon, loaded for this row only; a quiet glyph until then or when it is gone. */
@Composable
internal fun TrackedAppIcon(packageName: String, size: Dp = 36.dp) {
    val bt = BtTheme.colors
    var icon by remember(packageName) { mutableStateOf<Bitmap?>(AppGraph.installedApps.cachedIcon(packageName)) }
    LaunchedEffect(packageName) {
        if (icon == null) icon = AppGraph.installedApps.icon(packageName)
    }
    val bitmap = icon
    if (bitmap != null) {
        Image(
            bitmap = remember(bitmap) { bitmap.asImageBitmap() },
            // The app's name always stands next to it.
            contentDescription = null,
            modifier = Modifier.size(size),
        )
    } else {
        Box(
            Modifier.size(size).background(bt.border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Apps, contentDescription = null, tint = bt.textMuted, modifier = Modifier.size(size / 2))
        }
    }
}

internal fun trackingDay(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

@Composable
internal fun trackingDayLabel(day: LocalDate?, locale: Locale): String = when (day) {
    null -> stringResource(R.string.bt_track_unknown_day)
    LocalDate.now() -> stringResource(R.string.bt_track_today)
    LocalDate.now().minusDays(1) -> stringResource(R.string.bt_track_yesterday)
    else -> btFormatNamedDay(day, locale)
}

internal fun trackingTime(epochMs: Long, locale: Locale): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))

internal fun trackingDateTime(epochMs: Long, locale: Locale): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale))

/** To the second: two records of one minute, or posted against received, must be tellable apart. */
internal fun trackingExactTime(epochMs: Long, locale: Locale): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.MEDIUM).withLocale(locale))

/** The one confirmation of this feature: from the bottom, like every other in the app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrackingDeleteSheet(body: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val bt = BtTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = bt.surfaceHigh,
        contentColor = bt.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = bt.textMuted) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .windowInsetsPadding(WindowInsets.navigationBars),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.bt_track_delete_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(body, style = MaterialTheme.typography.bodyMedium, color = bt.textSecondary)
            Button(
                onClick = onConfirm,
                shape = BtShapes.control,
                colors = ButtonDefaults.buttonColors(containerColor = bt.loss, contentColor = bt.bg),
                elevation = null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.bt_track_delete)) }
            BtSecondaryButton(
                text = stringResource(R.string.bt_action_cancel),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            )
        }
    }
}

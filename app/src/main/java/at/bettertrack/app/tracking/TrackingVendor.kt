package at.bettertrack.app.tracking

import androidx.annotation.StringRes
import at.bettertrack.app.R

/**
 * Phone makers that stop background apps on their own, on top of Android's
 * battery optimisation. None of these switches can be read by an app, so each
 * step is opened for the user and confirmed by them.
 *
 * [VendorStep.targets] are the makers' own settings screens. They are
 * undocumented and move between versions, so each is only an attempt: the opener
 * tries them in order and falls back to the app's system info page.
 */
internal data class VendorTarget(
    val packageName: String? = null,
    val className: String? = null,
    val action: String? = null,
    val extras: Map<String, Any> = emptyMap(),
    /** Adds `package_name` / `package_label` for the screens that open on one app. */
    val withAppExtras: Boolean = false,
)

internal data class VendorStep(
    val id: String,
    @StringRes val title: Int,
    @StringRes val instructions: Int,
    val targets: List<VendorTarget>,
    /**
     * The battery exemption already does this job, and the maker then hides the app
     * from its own list (One UI does), so asking for both is asking for the
     * impossible. Such a step is only for a phone that refuses the exemption.
     */
    val coveredByBatteryExemption: Boolean = false,
)

internal enum class TrackingVendor(val steps: List<VendorStep>) {
    XIAOMI(
        listOf(
            VendorStep(
                id = "xiaomi_autostart",
                title = R.string.bt_track_vendor_xiaomi_autostart,
                instructions = R.string.bt_track_vendor_xiaomi_autostart_how,
                targets = listOf(
                    VendorTarget("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    VendorTarget(action = "miui.intent.action.OP_AUTO_START"),
                ),
            ),
            VendorStep(
                id = "xiaomi_battery",
                title = R.string.bt_track_vendor_xiaomi_battery,
                instructions = R.string.bt_track_vendor_xiaomi_battery_how,
                targets = listOf(
                    VendorTarget(
                        "com.miui.powerkeeper",
                        "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                        withAppExtras = true,
                    ),
                ),
            ),
        ),
    ),
    SAMSUNG(
        listOf(
            VendorStep(
                id = "samsung_never_sleeping",
                title = R.string.bt_track_vendor_samsung,
                instructions = R.string.bt_track_vendor_samsung_how,
                targets = listOf(
                    VendorTarget(
                        packageName = "com.samsung.android.lool",
                        action = "com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY",
                        extras = mapOf("activity_type" to 2),
                    ),
                    VendorTarget("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                    VendorTarget("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
                ),
                coveredByBatteryExemption = true,
            ),
        ),
    ),
    HUAWEI(
        listOf(
            VendorStep(
                id = "huawei_launch",
                title = R.string.bt_track_vendor_huawei,
                instructions = R.string.bt_track_vendor_huawei_how,
                targets = listOf("com.huawei.systemmanager", "com.hihonor.systemmanager").flatMap { pkg ->
                    listOf(
                        VendorTarget(pkg, "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                        VendorTarget(pkg, "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
                        VendorTarget(pkg, "com.huawei.systemmanager.optimize.process.ProtectActivity"),
                    )
                },
            ),
        ),
    ),
    OPPO(
        listOf(
            VendorStep(
                id = "oppo_autolaunch",
                title = R.string.bt_track_vendor_oppo,
                instructions = R.string.bt_track_vendor_oppo_how,
                targets = listOf(
                    VendorTarget("com.oplus.safecenter", "com.oplus.safecenter.startupapp.view.StartupAppListActivity"),
                    VendorTarget("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                    VendorTarget("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                    VendorTarget("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                    VendorTarget("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
                ),
            ),
        ),
    ),
    VIVO(
        listOf(
            VendorStep(
                id = "vivo_background",
                title = R.string.bt_track_vendor_vivo,
                instructions = R.string.bt_track_vendor_vivo_how,
                targets = listOf(
                    VendorTarget("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                    VendorTarget("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                    VendorTarget("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                ),
            ),
        ),
    ),
}

/** From `Build.MANUFACTURER` and `Build.BRAND`; null when the phone needs no extra step. */
internal fun trackingVendor(manufacturer: String?, brand: String?): TrackingVendor? {
    val names = listOfNotNull(manufacturer, brand).map { it.trim().lowercase() }
    fun any(vararg known: String) = names.any { name -> known.any { name.startsWith(it) } }
    return when {
        any("xiaomi", "redmi", "poco", "blackshark") -> TrackingVendor.XIAOMI
        any("samsung") -> TrackingVendor.SAMSUNG
        any("huawei", "honor") -> TrackingVendor.HUAWEI
        any("oppo", "realme", "oneplus", "oplus") -> TrackingVendor.OPPO
        any("vivo", "iqoo") -> TrackingVendor.VIVO
        else -> null
    }
}

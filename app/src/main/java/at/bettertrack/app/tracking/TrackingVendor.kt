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
    @param:StringRes val title: Int,
    /** One action per line; the guide numbers the lines itself. */
    @param:StringRes val instructions: Int,
    /** The whole way from the phone's own settings, for when none of [targets] opens. */
    @param:StringRes val byHand: Int,
    val targets: List<VendorTarget>,
    /**
     * The battery exemption already does this job, and the maker then hides the app
     * from its own list (One UI does), so asking for both is asking for the
     * impossible. Such a step is only for a phone that refuses the exemption.
     */
    val coveredByBatteryExemption: Boolean = false,
)

/**
 * Where a phone hides "Allow restricted settings". Android 13+ greys the
 * notification-access switch out for apps that did not come from an app store,
 * which is every install of this build, until the user allows it once.
 *
 * Whether it is allowed cannot be read by a normal app, so the guide only
 * explains it; the access itself is the check.
 */
internal enum class RestrictedSettingGuide(
    /** Do this before opening notification access, instead of only when the switch is greyed out. */
    val beforeAccess: Boolean,
    @param:StringRes val instructions: Int,
    @param:StringRes val fallback: Int,
) {
    /** A switch at the very bottom of the app info page (seen on MIUI, Android 13). */
    BOTTOM_SWITCH(true, R.string.bt_track_restricted_bottom_how, R.string.bt_track_restricted_bottom_fallback),

    /** Stock Android: an entry behind the app info page's menu, there only after the greyed-out switch was tapped. */
    MENU(false, R.string.bt_track_restricted_menu_how, R.string.bt_track_restricted_menu_fallback),
}

internal enum class TrackingVendor(
    val steps: List<VendorStep>,
    val restrictedSetting: RestrictedSettingGuide = RestrictedSettingGuide.MENU,
) {
    XIAOMI(
        restrictedSetting = RestrictedSettingGuide.BOTTOM_SWITCH,
        steps = listOf(
            VendorStep(
                id = "xiaomi_autostart",
                title = R.string.bt_track_vendor_xiaomi_autostart,
                instructions = R.string.bt_track_vendor_xiaomi_autostart_how,
                byHand = R.string.bt_track_vendor_xiaomi_autostart_hand,
                targets = listOf(
                    VendorTarget("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    VendorTarget(action = "miui.intent.action.OP_AUTO_START"),
                ),
            ),
            VendorStep(
                id = "xiaomi_battery",
                title = R.string.bt_track_vendor_xiaomi_battery,
                instructions = R.string.bt_track_vendor_xiaomi_battery_how,
                byHand = R.string.bt_track_vendor_xiaomi_battery_hand,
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
                byHand = R.string.bt_track_vendor_samsung_hand,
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
                byHand = R.string.bt_track_vendor_huawei_hand,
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
                byHand = R.string.bt_track_vendor_oppo_hand,
                targets = OPLUS_AUTO_LAUNCH,
            ),
        ),
    ),
    REALME(
        listOf(
            VendorStep(
                id = "realme_autolaunch",
                title = R.string.bt_track_vendor_realme,
                instructions = R.string.bt_track_vendor_realme_how,
                byHand = R.string.bt_track_vendor_realme_hand,
                targets = OPLUS_AUTO_LAUNCH,
            ),
        ),
    ),
    ONEPLUS(
        listOf(
            VendorStep(
                id = "oneplus_autolaunch",
                title = R.string.bt_track_vendor_oneplus,
                instructions = R.string.bt_track_vendor_oneplus_how,
                byHand = R.string.bt_track_vendor_oneplus_hand,
                targets = OPLUS_AUTO_LAUNCH,
            ),
        ),
    ),
    VIVO(
        listOf(
            VendorStep(
                id = "vivo_background",
                title = R.string.bt_track_vendor_vivo,
                instructions = R.string.bt_track_vendor_vivo_how,
                byHand = R.string.bt_track_vendor_vivo_hand,
                targets = listOf(
                    VendorTarget("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                    VendorTarget("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                    VendorTarget("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                ),
            ),
        ),
    ),
}

/** OPPO, realme and OnePlus share one system app, renamed over the years; their menus are worded differently. */
private val OPLUS_AUTO_LAUNCH = listOf(
    VendorTarget("com.oplus.safecenter", "com.oplus.safecenter.startupapp.view.StartupAppListActivity"),
    VendorTarget("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
    VendorTarget("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
    VendorTarget("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
    VendorTarget("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
)

/** From `Build.MANUFACTURER` and `Build.BRAND`; null when the phone needs no extra step. */
internal fun trackingVendor(manufacturer: String?, brand: String?): TrackingVendor? {
    val names = listOfNotNull(manufacturer, brand).map { it.trim().lowercase() }
    fun any(vararg known: String) = names.any { name -> known.any { name.startsWith(it) } }
    return when {
        any("xiaomi", "redmi", "poco", "blackshark") -> TrackingVendor.XIAOMI
        any("samsung") -> TrackingVendor.SAMSUNG
        any("huawei", "honor") -> TrackingVendor.HUAWEI
        // Before OPPO: some of their phones name OPPO as the manufacturer.
        any("realme") -> TrackingVendor.REALME
        any("oneplus") -> TrackingVendor.ONEPLUS
        any("oppo", "oplus") -> TrackingVendor.OPPO
        any("vivo", "iqoo") -> TrackingVendor.VIVO
        else -> null
    }
}

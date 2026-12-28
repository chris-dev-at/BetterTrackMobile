package at.bettertrack.app.tracking

import at.bettertrack.app.data.api.BtApiError
import at.bettertrack.app.data.api.BtErrorCopy
import at.bettertrack.app.data.api.BtResult
import at.bettertrack.app.data.api.dto.TrackingRecordDto
import at.bettertrack.app.data.api.dto.TrackingRecordsResponse
import at.bettertrack.app.data.api.dto.TrackingStatusResponse
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure rules: gate, setup steps, picker, record list. */
class TrackingRulesTest {

    private val on = TrackingState(
        accountId = "u1", serverEnabled = true, consentAtMs = 1, active = true, picks = setOf("com.bank"),
    )

    // ── Gate ─────────────────────────────────────────────────────────────────

    @Test
    fun `the entry needs the build, a server account, a sign-in and the server's yes for that account`() {
        assertTrue(trackingEntryVisible(true, true, "u1", on))
        assertFalse(trackingEntryVisible(false, true, "u1", on))
        assertFalse(trackingEntryVisible(true, false, "u1", on))
        assertFalse(trackingEntryVisible(true, true, null, on))
        assertFalse(trackingEntryVisible(true, true, "", on.copy(accountId = "")))
        assertFalse(trackingEntryVisible(true, true, "u2", on))
        assertFalse(trackingEntryVisible(true, true, "u1", on.copy(serverEnabled = false)))
    }

    @Test
    fun `only picked packages are captured, never our own, never while off`() {
        fun wants(state: TrackingState, pkg: String?) = trackingShouldCapture(true, state, pkg, "own.app")
        assertTrue(wants(on, "com.bank"))
        assertFalse(wants(on, "com.chat"))
        assertFalse(wants(on, null))
        assertFalse(wants(on.copy(picks = setOf("own.app")), "own.app"))
        assertFalse(wants(on.copy(active = false), "com.bank"))
        assertFalse(wants(on.copy(serverEnabled = false), "com.bank"))
        assertFalse(wants(on.copy(consentAtMs = 0), "com.bank"))
        assertFalse(trackingShouldCapture(false, on, "com.bank", "own.app"))
    }

    @Test
    fun `only Android's own bundle header is skipped`() {
        assertTrue(isSystemGroupSummary("ranker_group", 0))
        assertTrue(isSystemGroupSummary(null, 0x400 or 0x200))
        assertTrue(isSystemGroupSummary("Aggregate_AlertingSection", 0x200))
        assertTrue(isSystemGroupSummary("0|com.bank|g:Aggregate_SilentSection", 0x200))
        assertFalse("a summary the app posted", isSystemGroupSummary("bookings", 0x200))
        assertFalse(isSystemGroupSummary(null, 0x200))
    }

    @Test
    fun `nothing older than the switch or the pick is recent enough`() {
        val s = on.copy(activeSinceMs = 100, pickedAtMs = mapOf("com.late" to 200))
        fun ok(pkg: String, posted: Long, live: Boolean = false, now: Long = 1_000) =
            trackingRecentEnough(s, pkg, posted, now, live)
        assertFalse(ok("com.bank", 99))
        assertTrue(ok("com.bank", 100))
        assertFalse(ok("com.late", 199))
        assertTrue(ok("com.late", 200))
        assertFalse("a live callback about an old one", ok("com.bank", 99, live = true))
        assertTrue("the clock was set back", ok("com.bank", 50, live = true, now = 50))
        assertFalse(ok("com.bank", 50, live = false, now = 50))
    }

    @Test
    fun `a key names its package without loading the notification`() {
        assertEquals("com.bank", packageOfNotificationKey("0|com.bank|1|a|b|10001"))
        assertNull(packageOfNotificationKey("nonsense"))
        assertNull(packageOfNotificationKey(""))
    }

    @Test
    fun `a server verdict comes only from the api itself`() {
        fun status(http: Int, code: String) = trackingServerStatus(BtResult.Err(BtApiError(http, code)))
        assertEquals(
            TrackingServerStatus.Disabled, trackingServerStatus(BtResult.Ok(TrackingStatusResponse(enabled = false))),
        )
        assertTrue(trackingServerStatus(BtResult.Ok(TrackingStatusResponse(true))) is TrackingServerStatus.Enabled)
        assertEquals(TrackingServerStatus.Disabled, status(404, "NOT_FOUND"))
        assertEquals(TrackingServerStatus.Disabled, status(403, CODE_TRACKING_DISABLED))
        assertTrue("a hosting page's 404", status(404, BtErrorCopy.AppCodes.HTTP_FAILED) is TrackingServerStatus.Unknown)
        assertTrue(status(0, "NETWORK") is TrackingServerStatus.Unknown)
        assertTrue(status(403, "FORBIDDEN") is TrackingServerStatus.Unknown)
        assertTrue(status(500, "INTERNAL") is TrackingServerStatus.Unknown)
    }

    // ── Setup ────────────────────────────────────────────────────────────────

    @Test
    fun `the guide always resumes at the first thing that is not true`() {
        val fresh = TrackingState(accountId = "u1", serverEnabled = true)
        val nothing = TrackingSystemState()
        val phoneOk = TrackingSystemState(notificationsAllowed = true, batteryExempt = true)
        val all = phoneOk.copy(accessGranted = true)
        val mi = TrackingVendor.XIAOMI

        assertEquals(TrackingSetupStep.INTRO, currentSetupStep(fresh, all, null))
        var s = fresh.copy(consentAtMs = 1)
        assertEquals(TrackingSetupStep.KEEP_RUNNING, currentSetupStep(s, nothing, null))
        assertEquals(TrackingSetupStep.ACCESS, currentSetupStep(s, phoneOk, null))
        assertEquals("the maker's switches need a yes", TrackingSetupStep.KEEP_RUNNING, currentSetupStep(s, phoneOk, mi))
        s = s.copy(vendorDone = setOf("xiaomi_autostart"))
        assertEquals(TrackingSetupStep.KEEP_RUNNING, currentSetupStep(s, all, mi))
        s = s.copy(vendorDone = s.vendorDone + "xiaomi_battery")
        assertEquals(TrackingSetupStep.APPS, currentSetupStep(s, all, mi))
        s = s.copy(picks = setOf("a"))
        assertEquals("preselected is not confirmed", TrackingSetupStep.APPS, currentSetupStep(s, all, mi))
        s = s.copy(appsConfirmed = true)
        assertEquals(TrackingSetupStep.DONE, currentSetupStep(s, all, mi))
        assertEquals("access taken away meanwhile", TrackingSetupStep.ACCESS, currentSetupStep(s, phoneOk, mi))
    }

    @Test
    fun `skipping covers the readable checks but not the maker's steps`() {
        val s = TrackingState(accountId = "u1", consentAtMs = 1, keepRunningSkipped = true)
        assertTrue(keepRunningComplete(s, TrackingSystemState(), null))
        assertFalse(keepRunningComplete(s, TrackingSystemState(), TrackingVendor.SAMSUNG))
    }

    @Test
    fun `Samsung's list is asked for only when the battery exemption failed`() {
        val samsung = TrackingVendor.SAMSUNG
        val exempt = TrackingSystemState(notificationsAllowed = true, batteryExempt = true)
        val refused = exempt.copy(batteryExempt = false)
        val s = TrackingState(accountId = "u1", consentAtMs = 1)
        assertTrue("One UI hides an exempt app from that list", shownVendorSteps(samsung, exempt, true).isEmpty())
        assertTrue(openVendorSteps(samsung, s, exempt).isEmpty())
        assertEquals(TrackingSetupStep.ACCESS, currentSetupStep(s, exempt, samsung))
        assertTrue("not before the exemption was tried", shownVendorSteps(samsung, refused, false).isEmpty())
        assertEquals(1, shownVendorSteps(samsung, refused, true).size)
        assertFalse(keepRunningComplete(s.copy(keepRunningSkipped = true), refused, samsung))
        assertTrue(
            keepRunningComplete(
                s.copy(keepRunningSkipped = true, vendorDone = setOf("samsung_never_sleeping")), refused, samsung,
            ),
        )
        for (other in TrackingVendor.entries - samsung) {
            assertEquals(other.steps, shownVendorSteps(other, exempt, false))
            assertEquals(other.steps, openVendorSteps(other, s, exempt))
        }
    }

    @Test
    fun `Xiaomi unlocks the restricted setting first, everybody else after a greyed-out switch`() {
        val xiaomi = restrictedSettingGuide(TrackingVendor.XIAOMI, 33)
        assertEquals(RestrictedSettingGuide.BOTTOM_SWITCH, xiaomi)
        assertEquals(listOf(AccessPart.RESTRICTED_SETTING, AccessPart.NOTIFICATION_ACCESS), accessParts(xiaomi))
        for (vendor in TrackingVendor.entries - TrackingVendor.XIAOMI + null) {
            val guide = restrictedSettingGuide(vendor, 36)
            assertEquals("$vendor", RestrictedSettingGuide.MENU, guide)
            assertEquals(listOf(AccessPart.NOTIFICATION_ACCESS, AccessPart.RESTRICTED_SETTING), accessParts(guide))
        }
    }

    @Test
    fun `below Android 13 nothing is locked and nothing is explained`() {
        for (vendor in TrackingVendor.entries + null) {
            assertNull(restrictedSettingGuide(vendor, 32))
        }
        assertEquals(listOf(AccessPart.NOTIFICATION_ACCESS), accessParts(null))
        assertEquals(AccessPart.NOTIFICATION_ACCESS, leadingAccessPart(null, AccessPart.NOTIFICATION_ACCESS))
    }

    @Test
    fun `the leading button is what to do next`() {
        val access = AccessPart.NOTIFICATION_ACCESS
        val unlock = AccessPart.RESTRICTED_SETTING
        assertEquals("never the dead end first", unlock, leadingAccessPart(RestrictedSettingGuide.BOTTOM_SWITCH, null))
        assertEquals(access, leadingAccessPart(RestrictedSettingGuide.MENU, null))
        for (guide in RestrictedSettingGuide.entries) {
            assertEquals("back without access", unlock, leadingAccessPart(guide, access))
            assertEquals("unlocked, now try again", access, leadingAccessPart(guide, unlock))
        }
    }

    @Test
    fun `offline is neither fine nor broken`() {
        val good = TrackingSystemState(true, true, true)
        for (reachable in listOf(true, false, null)) {
            val health = trackingHealth(good, reachable, true, true, online = false).toMap()
            assertEquals(CheckResult.OFFLINE, health[TrackingCheck.SERVER])
        }
        assertEquals(CheckResult.FAILED, trackingHealth(good, false, true, true).toMap()[TrackingCheck.SERVER])
    }

    @Test
    fun `phone makers are recognised by maker or brand`() {
        assertEquals(TrackingVendor.XIAOMI, trackingVendor("Xiaomi", "POCO"))
        assertEquals(TrackingVendor.XIAOMI, trackingVendor("whatever", "Redmi"))
        assertEquals(TrackingVendor.SAMSUNG, trackingVendor("samsung", "samsung"))
        assertEquals(TrackingVendor.HUAWEI, trackingVendor("HONOR", null))
        assertEquals(TrackingVendor.OPPO, trackingVendor("OPPO", "OPPO"))
        assertEquals(TrackingVendor.ONEPLUS, trackingVendor("OnePlus", "OnePlus"))
        assertEquals(TrackingVendor.REALME, trackingVendor("realme", "realme"))
        assertEquals("the brand is the closer answer", TrackingVendor.REALME, trackingVendor("OPPO", "realme"))
        assertEquals(TrackingVendor.VIVO, trackingVendor("vivo", "iQOO"))
        assertNull(trackingVendor("Google", "google"))
        val ids = TrackingVendor.entries.flatMap { it.steps }.map { it.id }
        assertEquals("step ids are persisted and must be unique", ids.size, ids.toSet().size)
    }

    @Test
    fun `a missing grant is one problem, not two`() {
        val health = trackingHealth(TrackingSystemState(true, true, false), true, true, false).toMap()
        assertEquals(CheckResult.FAILED, health[TrackingCheck.ACCESS])
        assertEquals(CheckResult.CHECKING, health[TrackingCheck.LISTENER])
        val starting = trackingHealth(TrackingSystemState(true, true, true), true, false, false, settled = false)
        assertTrue("just started is not broken", starting.none { it.second == CheckResult.FAILED })
        val good = trackingHealth(TrackingSystemState(true, true, true), true, true, true)
        assertTrue(good.all { it.second == CheckResult.OK })
        assertEquals(CheckResult.CHECKING, trackingHealth(TrackingSystemState(), null, false, false).toMap()[TrackingCheck.SERVER])
    }

    @Test
    fun `without the permanent notification its two checks are gone and the headline says so`() {
        val all = TrackingSystemState(notificationsAllowed = true, batteryExempt = true, accessGranted = true)
        fun health(system: TrackingSystemState, listener: Boolean = true, online: Boolean = true) = trackingHealth(
            system, true, serviceRunning = false, listenerConnected = listener, online = online,
            permanentNotification = false,
        )
        // Neither the stopped service nor the missing permission is a fault.
        val off = health(all.copy(notificationsAllowed = false))
        assertTrue(off.none { it.first == TrackingCheck.SERVICE || it.first == TrackingCheck.NOTIFICATIONS })
        assertTrue(off.all { it.second == CheckResult.OK })
        assertEquals(HealthHeadline.LIMITED, healthHeadline(off, permanentNotification = false))
        assertEquals(HealthHeadline.OFFLINE, healthHeadline(health(all, online = false), false))
        // Real faults still win, offline or not.
        assertEquals(HealthHeadline.PROBLEM, healthHeadline(health(all, listener = false), false))
        assertEquals(HealthHeadline.PROBLEM, healthHeadline(health(all.copy(batteryExempt = false), online = false), false))
        assertEquals(HealthHeadline.PROBLEM, healthHeadline(health(all.copy(accessGranted = false)), false))

        assertEquals(HealthHeadline.OK, healthHeadline(trackingHealth(all, true, true, true), true))
        val on = trackingHealth(all.copy(notificationsAllowed = false), true, false, true)
        assertEquals(CheckResult.FAILED, on.toMap()[TrackingCheck.SERVICE])
    }

    // ── The permanent notification's visibility ──────────────────────────────

    private val healthy = TrackingSystemState(notificationsAllowed = true, batteryExempt = true, accessGranted = true)
    private fun importance(value: Int?) = healthy.copy(noticeImportance = value)

    @Test
    fun `the shown visibility is what Android says, and only off is ours`() {
        val on = TrackingState()
        assertEquals("the channel does not exist yet", NoticeVisibility.NORMAL, noticeVisibility(on, importance(null)))
        assertEquals(NoticeVisibility.HIDDEN, noticeVisibility(on, importance(0)))
        assertEquals(NoticeVisibility.MINIMISED, noticeVisibility(on, importance(1)))
        for (i in listOf(-1000, 2, 3, 4, 5)) assertEquals("$i", NoticeVisibility.NORMAL, noticeVisibility(on, importance(i)))
        assertEquals(NoticeVisibility.HIDDEN, noticeVisibility(on, importance(2).copy(notificationsAllowed = false)))
        val off = TrackingState(permanentNotification = false)
        for (i in listOf(null, 0, 1, 2)) assertEquals(NoticeVisibility.OFF, noticeVisibility(off, importance(i)))
    }

    @Test
    fun `each choice names the one thing to change, or nothing when it is already so`() {
        fun guides(system: TrackingSystemState) = NoticeVisibility.entries.map { noticeGuide(it, system) }
        // In the order normal, minimised, hidden, off.
        assertEquals(listOf(null, NoticeGuide.MINIMISE, NoticeGuide.HIDE, null), guides(importance(2)))
        assertEquals(listOf(NoticeGuide.UNMINIMISE, null, NoticeGuide.HIDE, null), guides(importance(1)))
        assertEquals(listOf(NoticeGuide.SHOW, NoticeGuide.SHOW_AND_MINIMISE, null, null), guides(importance(0)))
        // Blocked for the whole app: that first, whatever the channel says.
        for (i in listOf(null, 0, 1, 2)) {
            assertEquals(
                listOf(NoticeGuide.ALLOW_APP, NoticeGuide.ALLOW_APP, null, null),
                guides(importance(i).copy(notificationsAllowed = false)),
            )
        }
    }

    @Test
    fun `a quieter notification is no fault, and blocked ones are a note`() {
        for (i in listOf(0, 1, 2)) {
            val checks = trackingHealth(importance(i), true, true, true)
            assertTrue(checks.all { it.second == CheckResult.OK })
            assertEquals(HealthHeadline.OK, healthHeadline(checks, true))
        }
        val blocked = trackingHealth(healthy.copy(notificationsAllowed = false), true, true, true)
        assertEquals(CheckResult.NOTE, blocked.toMap()[TrackingCheck.NOTIFICATIONS])
        assertEquals(HealthHeadline.OK, healthHeadline(blocked, true))
        val alsoStopped = trackingHealth(healthy.copy(notificationsAllowed = false), true, false, true)
        assertEquals("a real fault still wins", HealthHeadline.PROBLEM, healthHeadline(alsoStopped, true))
    }

    // ── Apps ─────────────────────────────────────────────────────────────────

    private val phone = listOf(
        InstalledApp("at.erstebank.george", "George", true),
        InstalledApp("at.volksbank.smartid", "Volksbank ID", true),
        InstalledApp("com.google.android.gms", "Google Play services", false),
        InstalledApp("com.some.sparkasse", "Meine Sparkasse", true),
        InstalledApp("com.chat", "Chat", true),
        InstalledApp("com.power", "Powerbank Finder", true),
        InstalledApp("android.sys", "Shell", false),
        InstalledApp("own.app", "BetterTrack", true),
    )

    @Test
    fun `only the checked catalog is preselected`() {
        assertEquals(setOf("at.erstebank.george", "com.google.android.gms"), preselectedPicks(phone, "own.app"))
    }

    @Test
    fun `picked first, then suggested, then the rest, system apps only on request`() {
        val rows = pickerRows(phone, setOf("com.chat"), "", showSystem = false, ownPackage = "own.app").toMap()
        assertEquals(listOf("com.chat"), rows[PickerGroup.PICKED]!!.map { it.packageName })
        assertEquals(
            listOf("George", "Google Play services", "Meine Sparkasse", "Powerbank Finder", "Volksbank ID"),
            rows[PickerGroup.SUGGESTED]!!.map { it.label },
        )
        assertNull(rows[PickerGroup.OTHER])
        assertTrue(rows.values.flatten().none { it.packageName == "own.app" })
        val system = pickerRows(phone, emptySet(), "", showSystem = true, ownPackage = "own.app").toMap()
        assertEquals(listOf("Chat", "Shell"), system[PickerGroup.OTHER]!!.map { it.label })
        assertEquals(1, pickerRows(phone, emptySet(), " GEORGE ", false, "own.app").single().second.size)
    }

    @Test
    fun `the keyword fallback matches words, not fragments`() {
        assertTrue(FinanceAppCatalog.looksFinancial("com.x", "Meine Volksbank"))
        assertTrue(FinanceAppCatalog.looksFinancial("com.acme.mbanking", "Acme"))
        assertFalse(FinanceAppCatalog.looksFinancial("com.x", "Bankett Planer"))
        assertFalse(FinanceAppCatalog.looksFinancial("com.embankment.game", "River"))
        assertTrue(FinanceAppCatalog.PRESELECT.none { it in FinanceAppCatalog.SUGGEST_ONLY })
    }

    // ── Records ──────────────────────────────────────────────────────────────

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a page with live and deleted records parses into both cases`() {
        val page = json.decodeFromString(
            TrackingRecordsResponse.serializer(),
            """{"notifications":[
              {"id":"a","deleted":false,"receivedAt":"2026-12-26T10:00:01.5Z","postedAt":"2026-12-26T10:00:00Z",
               "packageName":"com.bank","appLabel":"Bank","device":null,
               "content":{"title":"T","text":null,"messages":[{"sender":"S","text":"x","at":null}],"extras":{"k":"v"}}},
              {"id":"b","deleted":true,"receivedAt":"2026-12-26T09:00:00Z","deletedAt":"2026-12-26T11:00:00+00:00"}
            ],"nextBefore":"b"}""",
        )
        val (live, dead) = page.notifications.map(TrackedRecord::from)
        live as TrackedRecord.Stored
        assertEquals("T", live.content.title)
        assertNull(live.content.text)
        assertEquals("v", live.content.extras!!["k"])
        dead as TrackedRecord.Deleted
        assertEquals(parseIsoMs("2026-12-26T11:00:00Z"), dead.deletedAtMs)
        assertEquals("b", page.nextBefore)
    }

    private fun rec(id: String) = TrackedRecord.from(TrackingRecordDto(id = id, packageName = "p"))

    @Test
    fun `paging, merging and deleting keep order and identity`() {
        var s = TrackedRecordsState(records = listOf(rec("5"), rec("4")), nextBefore = "4")
        s = appendPage(s, TrackedRecordPage(listOf(rec("4"), rec("3")), null))
        assertEquals(listOf("5", "4", "3"), s.records.map { it.id })
        assertNull(s.nextBefore)

        s = replaceWithTombstone(s, TrackedRecord.Deleted("4", 1, 2))
        assertTrue(s.records[1] is TrackedRecord.Deleted)

        s = mergeHead(s, TrackedRecordPage(listOf(rec("6"), rec("5")), "5"))
        assertEquals(listOf("6", "5", "4", "3"), s.records.map { it.id })
        assertNull("older pages stay loaded, so the old cursor stays", s.nextBefore)

        s = mergeHead(s, TrackedRecordPage(listOf(rec("99")), "99"))
        assertEquals("a gap starts the list over", listOf("99"), s.records.map { it.id })
        assertEquals("99", s.nextBefore)
    }
}

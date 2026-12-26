package at.bettertrack.app.tracking

/** An installed app as the picker needs it; its icon is loaded per visible row. */
internal data class InstalledApp(
    val packageName: String,
    val label: String,
    /** Has a launcher icon. Everything else hides behind "Show system apps". */
    val launchable: Boolean,
)

internal enum class PickerGroup { PICKED, SUGGESTED, OTHER }

/** The apps ticked for the user on the very first visit: known finance apps on this phone. */
internal fun preselectedPicks(installed: Collection<InstalledApp>, ownPackage: String): Set<String> =
    installed.asSequence()
        .map { it.packageName }
        .filter { it != ownPackage }
        .filter { it in FinanceAppCatalog.PRESELECT || it == FinanceAppCatalog.GOOGLE_PLAY_SERVICES }
        .toSet()

internal fun isSuggested(app: InstalledApp): Boolean =
    app.packageName in FinanceAppCatalog.PRESELECT ||
        app.packageName in FinanceAppCatalog.SUGGEST_ONLY ||
        app.packageName == FinanceAppCatalog.GOOGLE_PLAY_SERVICES ||
        (app.launchable && FinanceAppCatalog.looksFinancial(app.packageName, app.label))

/**
 * The picker's rows: picked first, then suggestions, then the rest, each by name.
 *
 * [picksAtOpen] and not the live picks decides the grouping, so a row does not
 * jump to another part of the list under the finger that just ticked it.
 * Non-launchable apps appear only with [showSystem], unless picked or suggested:
 * a choice the user cannot see is a choice they cannot undo.
 */
internal fun pickerRows(
    apps: List<InstalledApp>,
    picksAtOpen: Set<String>,
    query: String,
    showSystem: Boolean,
    ownPackage: String,
): List<Pair<PickerGroup, List<InstalledApp>>> {
    val needle = query.trim()
    val rows = apps
        .filter { it.packageName != ownPackage }
        .map { app ->
            val group = when {
                app.packageName in picksAtOpen -> PickerGroup.PICKED
                isSuggested(app) -> PickerGroup.SUGGESTED
                else -> PickerGroup.OTHER
            }
            group to app
        }
        .filter { (group, app) -> app.launchable || showSystem || group != PickerGroup.OTHER }
        .filter { (_, app) ->
            needle.isEmpty() || app.label.contains(needle, ignoreCase = true) ||
                app.packageName.contains(needle, ignoreCase = true)
        }
        .groupBy({ it.first }, { it.second })
    return PickerGroup.entries.mapNotNull { group ->
        rows[group]?.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })?.let { group to it }
    }
}

package at.bettertrack.app.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What no compiler checks: that the Play flavor carries none of this, that nothing
 * is on before the setup, that the backup leaves it out, and that nothing logs it.
 */
class TrackingManifestTest {

    private fun file(path: String) = listOf(File(path), File("app/$path")).first { it.exists() }
    private val github = file("src/github/AndroidManifest.xml").readText()

    private fun component(name: String): String =
        Regex("<(service|receiver)\\b[^>]*android:name=\"\\.tracking\\.$name\"[^>]*>", RegexOption.DOT_MATCHES_ALL)
            .find(github)!!.value

    @Test
    fun `everything is declared in the github flavor only`() {
        val main = file("src/main/AndroidManifest.xml").readText()
        for (forbidden in listOf(
            ".tracking.", "QUERY_ALL_PACKAGES", "BIND_NOTIFICATION_LISTENER_SERVICE",
            "FOREGROUND_SERVICE_SPECIAL_USE", "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
        )) {
            assertFalse("$forbidden must not reach the Play build", forbidden in main)
            assertTrue(forbidden in github)
        }
        assertFalse(File(file("src"), "play/AndroidManifest.xml").let { it.exists() && ".tracking." in it.readText() })
        val gradle = file("build.gradle.kts").readText()
        assertEquals(
            listOf("false", "true", "false"),
            Regex("\"NOTIFICATION_TRACKING_SUPPORTED\",\\s*\"(\\w+)\"").findAll(gradle).map { it.groupValues[1] }.toList(),
        )
    }

    @Test
    fun `the listener and the receiver are off until a setup starts`() {
        assertTrue("android:enabled=\"false\"" in component("TrackingListenerService"))
        assertTrue("android:enabled=\"false\"" in component("TrackingRestartReceiver"))
        assertTrue("android:exported=\"false\"" in component("TrackingRestartReceiver"))
        assertTrue("android:stopWithTask=\"false\"" in component("TrackingKeepAliveService"))
        assertTrue("BIND_NOTIFICATION_LISTENER_SERVICE" in component("TrackingListenerService"))
    }

    @Test
    fun `the outbox and the picks are in no backup`() {
        val db = TrackingDatabase.FILE_NAME
        val paths = listOf(db, "$db-wal", "$db-shm", "$db-journal", "${PrefsTrackingStateStorage.FILE_NAME}.xml")
        for ((rules, sections) in listOf("backup_rules" to 1, "data_extraction_rules" to 2)) {
            val xml = file("src/main/res/xml/$rules.xml").readText()
            for (path in paths) {
                assertEquals("$path in $rules", sections, Regex(Regex.escape("path=\"$path\"")).findAll(xml).count())
            }
        }
    }

    @Test
    fun `log lines carry no exception message and no notification`() {
        val offenders = file("src/main/java/at/bettertrack/app/tracking").walkTopDown()
            .filter { it.extension == "kt" }
            .flatMap { f -> f.readLines().filter { "Log." in it }.map { f.name to it } }
            .filter { (_, line) ->
                listOf(".message", ".text", ".title", "content", "raw", "sbn", "packageName", ", e)").any { it in line }
            }
            .toList()
        assertTrue("$offenders", offenders.isEmpty())
    }
}

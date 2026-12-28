package at.bettertrack.app.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The setup guide's texts. The screen numbers every line of an instruction
 * itself, so the lines are data: the same steps in both languages, one short
 * action each, and always a way that works without the direct jump.
 */
class TrackingGuideTextTest {

    private fun strings(dir: String): Map<String, String> {
        val file = listOf(File("src/main/res/$dir/strings.xml"), File("app/src/main/res/$dir/strings.xml")).first { it.isFile }
        return Regex("<string name=\"(bt_track_[^\"]+)\">(.*?)</string>").findAll(file.readText())
            .associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }
    }

    private val en = strings("values")
    private val de = strings("values-de")
    private fun lines(text: String) = text.split("\\n")

    private val guides = en.keys.filter { it.endsWith("_how") }

    @Test
    fun `instructions are the same short numbered steps in both languages`() {
        assertTrue("$guides", guides.size >= 10)
        for (key in guides) {
            assertEquals(key, lines(en.getValue(key)).size, lines(de.getValue(key)).size)
            for (line in lines(en.getValue(key)) + lines(de.getValue(key))) {
                assertFalse("$key numbers itself: $line", Regex("^\\s*\\d+[.)]").containsMatchIn(line))
                assertTrue("$key, too long for one step: $line", line.isNotBlank() && line.length <= 110)
            }
        }
    }

    @Test
    fun `every maker step also has the way by hand`() {
        val steps = guides.filter { it.startsWith("bt_track_vendor_") }
        assertEquals(TrackingVendor.entries.sumOf { it.steps.size }, steps.size)
        for (key in steps) {
            for (text in listOf(en, de).map { it.getValue(key.removeSuffix("_how") + "_hand") }) {
                assertTrue("$key: a path, not a hint: $text", text.count { it == '→' } >= 3 && "BetterTrack" in text)
            }
        }
    }

    @Test
    fun `Xiaomi is sent to the bottom of the page, the menu is only its fallback`() {
        val how = de.getValue("bt_track_restricted_bottom_how")
        assertTrue("Erweiterte Einstellungen" in how && "ganz nach unten" in how && "Eingeschränkte Einstellungen zulassen" in how)
        assertFalse("⋮" in how)
        assertTrue("⋮" in de.getValue("bt_track_restricted_bottom_fallback"))
        assertTrue("⋮" in de.getValue("bt_track_restricted_menu_how"))
        assertTrue("ganz unten" in de.getValue("bt_track_restricted_menu_fallback"))
    }

    @Test
    fun `the notification guides name the verified switch and leave room for other makers`() {
        for (key in guides.filter { it.startsWith("bt_track_notice_") }.also { assertEquals(5, it.size) }) {
            val changes = lines(de.getValue(key)).drop(1).dropLast(1)
            assertEquals(key, if (key == "bt_track_notice_show_minimise_how") 2 else 1, changes.size)
            assertTrue(key, changes.all { "oder ähnlich" in it })
            assertTrue(key, changes.all { "Benachrichtigungen minimieren" in it || "Benachrichtigungen zulassen" in it })
            assertTrue(key, lines(en.getValue(key)).drop(1).dropLast(1).all { "or similar" in it })
        }
        // The page names the channel, so the way to it has to use the same words.
        assertTrue(de.getValue("bt_track_title") in de.getValue("bt_track_notice_other_page"))
        assertTrue(en.getValue("bt_track_title") in en.getValue("bt_track_notice_other_page"))
        for (l in listOf(en, de)) for (key in listOf("no_minimise", "hint").map { "bt_track_notice_$it" } + "bt_track_permanent_off_better") {
            assertTrue(key, l.getValue("bt_track_notice_hidden") in l.getValue(key))
        }
    }

    @Test
    fun `no em dash anywhere in the feature`() {
        assertEquals(emptyList<String>(), listOf(en, de).flatMap { l -> l.filterValues { '—' in it }.keys })
    }
}

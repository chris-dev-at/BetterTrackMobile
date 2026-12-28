package at.bettertrack.app.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** System pages belong into our own task, or Back ends on an old Settings page instead of in the app. */
class OpenSystemPageTest {

    private val tries = mutableListOf<Boolean>()

    private fun open(ownTask: Boolean, refuses: (newTask: Boolean) -> Boolean) = openSystemPage(ownTask) { newTask ->
        tries += newTask
        if (refuses(newTask)) throw SecurityException("not exported")
    }

    @Test
    fun `from the app a page opens in our task, once`() {
        assertTrue(open(ownTask = true) { false })
        assertEquals(listOf(false), tries)
    }

    @Test
    fun `a page that refuses gets one more try in a new task`() {
        assertTrue(open(ownTask = true) { newTask -> !newTask })
        assertEquals(listOf(false, true), tries)
    }

    @Test
    fun `a page that is not there fails after both, so the next fallback is tried`() {
        assertFalse(open(ownTask = true) { true })
        assertEquals(listOf(false, true), tries)
    }

    @Test
    fun `without an activity only a new task is possible`() {
        assertTrue(open(ownTask = false) { false })
        assertFalse(open(ownTask = false) { true })
        assertEquals(listOf(true, true), tries)
    }
}

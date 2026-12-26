package at.bettertrack.app.tracking

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.sql.DriverManager
import java.sql.SQLException

/**
 * The tracking database's shape, checked the way `BtDatabaseMigrationTest` checks
 * the main one: real SQLite, the schema Room itself exported, no device.
 *
 * It is at version 1, so there is nothing to migrate from yet. What this pins is
 * the starting point of the first migration: version 1 as committed is version 1
 * as compiled. Change an entity without bumping the version and this fails here
 * instead of as a crash loop on the phones that already have the file.
 */
class TrackingDatabaseSchemaTest {

    private val dir = listOf("schemas", "app/schemas")
        .map { File(it, "at.bettertrack.app.tracking.TrackingDatabase") }
        .first { it.isDirectory }

    private fun exported(version: Int) =
        Json.parseToJsonElement(File(dir, "$version.json").readText()).jsonObject.getValue("database").jsonObject

    private fun delegate(): Any {
        val impl = Class.forName("at.bettertrack.app.tracking.TrackingDatabase_Impl")
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val db = unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, impl)
        return impl.getDeclaredMethod("createOpenDelegate").apply { isAccessible = true }.invoke(db)
    }

    @Test
    fun `the committed schema is the compiled one`() {
        val delegate = delegate()
        val version = delegate.javaClass.getMethod("getVersion").invoke(delegate) as Int
        assertEquals(exported(version).getValue("identityHash").jsonPrimitive.content,
            delegate.javaClass.getMethod("getIdentityHash").invoke(delegate))
        // Every bump needs its step: 1→2, 2→3, …
        assertEquals((1 until version).toList(), TrackingDatabase.MIGRATIONS.map { it.startVersion })
        (1..version).forEach { assertTrue("$it.json is missing", File(dir, "$it.json").isFile) }
    }

    @Test
    fun `the exported tables work and an id can be stored only once`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            exported(1).getValue("entities").jsonArray.map { it.jsonObject }.forEach { e ->
                val table = e.getValue("tableName").jsonPrimitive.content
                val sql = listOf(e.getValue("createSql")) + e["indices"]?.jsonArray.orEmpty().map { it.jsonObject.getValue("createSql") }
                sql.forEach { s ->
                    conn.createStatement().use { it.execute(s.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
                }
            }
            fun insert(id: String) = conn.createStatement().use {
                it.execute(
                    "INSERT INTO tracking_outbox (clientId,accountKey,packageName,appLabel,postedAtMs,contentJson,createdAtMs) " +
                        "VALUES ('$id','u','p','l',1,'{}',1)",
                )
            }
            insert("a")
            insert("b")
            try {
                insert("a")
                fail("a second row under one clientId must be refused")
            } catch (expected: SQLException) {
                assertTrue(expected.message!!.contains("UNIQUE"))
            }
            conn.createStatement().use {
                it.execute("DELETE FROM tracking_outbox")
                insert("c")
                val rs = it.executeQuery("SELECT seq FROM tracking_outbox")
                rs.next()
                assertTrue("order numbers are never reused", rs.getLong(1) >= 3)
            }
        }
    }
}

package at.bettertrack.app.tracking

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * A captured notification that has not provably reached the server yet. Written
 * BEFORE any upload is attempted; removed only on a server answer or by the user.
 */
@Entity(
    tableName = "tracking_outbox",
    indices = [Index(value = ["clientId"], unique = true), Index("accountKey")],
)
data class TrackingOutboxRow(
    /** Capture order, which is also the upload order. */
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    /** Random UUID; makes a repeated upload idempotent on the server. */
    val clientId: String,
    /** The account that was signed in at capture time. Never uploaded under another one. */
    val accountKey: String,
    val packageName: String,
    val appLabel: String,
    val postedAtMs: Long,
    /** The server's `content` object, already truncated and size-bounded. */
    val contentJson: String,
    val createdAtMs: Long,
)

/**
 * What the app remembers about a notification it already captured: salted hashes
 * and two timestamps, never text. Purged after [SEEN_RETENTION_MS].
 */
@Entity(tableName = "tracking_seen", indices = [Index("lastSeenAtMs")])
data class TrackingSeenRow(
    @PrimaryKey val keyHash: String,
    val contentHash: String,
    val lastSeenAtMs: Long,
    /** When the notification left the shade; null while it is (as far as we know) still up. */
    val removedAtMs: Long? = null,
)

/**
 * Blocking on purpose (except the observers): captures run on one dedicated
 * background thread and must finish before the next one is looked at.
 */
@Dao
interface TrackingDao {
    @Insert
    fun insertOutbox(row: TrackingOutboxRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun putSeen(row: TrackingSeenRow)

    /** The capture and its dedupe memory land together, so a crash can neither lose nor repeat one. */
    @Transaction
    fun record(row: TrackingOutboxRow, seen: TrackingSeenRow) {
        insertOutbox(row)
        putSeen(seen)
    }

    @Query("SELECT * FROM tracking_seen WHERE keyHash = :keyHash")
    fun seen(keyHash: String): TrackingSeenRow?

    @Query("UPDATE tracking_seen SET lastSeenAtMs = :nowMs, removedAtMs = NULL WHERE keyHash = :keyHash")
    fun touchSeen(keyHash: String, nowMs: Long)

    @Query("UPDATE tracking_seen SET removedAtMs = :nowMs WHERE keyHash = :keyHash AND removedAtMs IS NULL")
    fun markRemoved(keyHash: String, nowMs: Long)

    @Query("SELECT keyHash FROM tracking_seen WHERE removedAtMs IS NULL")
    fun shownKeyHashes(): List<String>

    @Query("DELETE FROM tracking_seen WHERE lastSeenAtMs < :beforeMs")
    fun forgetSeenBefore(beforeMs: Long)

    @Query("SELECT * FROM tracking_outbox WHERE accountKey = :accountKey ORDER BY seq LIMIT :limit")
    fun oldest(accountKey: String, limit: Int): List<TrackingOutboxRow>

    @Query("SELECT * FROM tracking_outbox WHERE clientId = :clientId")
    fun outboxRow(clientId: String): TrackingOutboxRow?

    @Query("DELETE FROM tracking_outbox WHERE clientId IN (:clientIds)")
    fun deleteOutbox(clientIds: List<String>): Int

    @Query("SELECT COUNT(*) FROM tracking_outbox")
    fun outboxCount(): Int

    @Query("SELECT COUNT(*) FROM tracking_outbox")
    fun observeOutboxCount(): Flow<Int>

    @Query("SELECT * FROM tracking_outbox ORDER BY seq DESC LIMIT :limit")
    fun observeNewest(limit: Int): Flow<List<TrackingOutboxRow>>

    @Query("DELETE FROM tracking_outbox")
    fun clearOutbox()

    @Query("DELETE FROM tracking_seen")
    fun clearSeen()

    @Transaction
    fun clearAll() {
        clearOutbox()
        clearSeen()
    }
}

/**
 * The tracking outbox lives in its OWN database file rather than as two more
 * tables in `bettertrack.db`, for two reasons:
 *
 *  - **Backup.** `bettertrack.db` is part of Android's cloud backup today. These
 *    rows are raw bank messages, TAN codes included, and must never be. A backup
 *    rule works per file, so a separate file is what makes the exclusion possible
 *    without changing what the app backs up for everyone (see `backup_rules.xml`
 *    and `data_extraction_rules.xml`).
 *  - **Blast radius.** A migration that fails on `bettertrack.db` is a crash loop
 *    for every user (see `BtDatabase`). A beta for a few accounts, absent from the
 *    Play build altogether, should not run one.
 *
 * Same rules as `BtDatabase` otherwise: the schema is exported and committed, and
 * there is no destructive fallback, because these rows are the user's data until
 * the server has them. The next version bump adds a real migration to [MIGRATIONS].
 */
@Database(
    entities = [TrackingOutboxRow::class, TrackingSeenRow::class],
    version = 1,
    exportSchema = true,
)
abstract class TrackingDatabase : RoomDatabase() {
    abstract fun dao(): TrackingDao

    companion object {
        /** Named in both backup rule files; `TrackingBackupRulesTest` keeps them in step. */
        const val FILE_NAME = "bt_notification_tracking.db"

        internal val MIGRATIONS: Array<androidx.room.migration.Migration> = emptyArray()

        fun create(context: Context): TrackingDatabase =
            Room.databaseBuilder(context, TrackingDatabase::class.java, FILE_NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}

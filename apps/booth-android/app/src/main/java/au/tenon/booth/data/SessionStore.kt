package au.tenon.booth.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import au.tenon.booth.core.flow.Product
import au.tenon.booth.core.flow.Session
import java.io.File

/**
 * One guest session on this booth. Written before capture starts (so a power cut can finish it)
 * and kept after closing as the local sales/usage record until the cloud has it (Stage 4).
 */
@Entity(tableName = "sessions")
data class SessionRecord(
    @PrimaryKey val id: String,
    val product: String,
    val paidCents: Int,
    /** Comma-separated pose numbers. */
    val captured: String,
    val retaken: String,
    val filter: Int,
    val extraCopies: Int,
    val extrasPaidCents: Int,
    val createdAt: Long,
    /** Null while the session is open (paid but not yet printed/finished). */
    val closedAt: Long? = null,
    /** "ok", "print_failed", "camera_failed"... */
    val outcome: String? = null,
    val refundedCents: Int = 0,
    /** Set when the cloud has the record and photos (Stage 4). */
    val uploadedAt: Long? = null,
    // Stage 4: what the cloud needs to report on the session.
    val venueId: String? = null,
    val eventId: String? = null,
    val templateId: String? = null,
    val freeEvent: Boolean = false,
    val sheetsPrinted: Int = 0,
    /** Bumped on every change; the cloud sync sends the record again when it's newer than [syncedAt]. */
    val updatedAt: Long = 0,
    val syncedAt: Long? = null,
) {
    fun toSession() = Session(
        id = id,
        product = Product.valueOf(product),
        paidCents = paidCents,
        captured = captured.toPoses(),
        retaken = retaken.toPoses(),
        filter = filter,
        extraCopies = extraCopies,
        extrasPaidCents = extrasPaidCents,
    )

    companion object {
        private fun String.toPoses() = split(',').filter { it.isNotBlank() }.map { it.toInt() }.toSet()
        private fun Set<Int>.str() = sorted().joinToString(",")

        fun of(s: Session, createdAt: Long) = SessionRecord(
            id = s.id, product = s.product.name, paidCents = s.paidCents,
            captured = s.captured.str(), retaken = s.retaken.str(), filter = s.filter,
            extraCopies = s.extraCopies, extrasPaidCents = s.extrasPaidCents, createdAt = createdAt,
        )
    }
}

@Dao
interface SessionDao {
    @Upsert suspend fun upsert(r: SessionRecord)
    @Query("SELECT * FROM sessions WHERE id = :id") suspend fun get(id: String): SessionRecord?
    @Query("SELECT * FROM sessions WHERE closedAt IS NULL ORDER BY createdAt") suspend fun open(): List<SessionRecord>
    @Query("SELECT * FROM sessions ORDER BY createdAt DESC LIMIT :limit") suspend fun recent(limit: Int): List<SessionRecord>
    @Query("UPDATE sessions SET closedAt = :at, outcome = :outcome, refundedCents = refundedCents + :refund, sheetsPrinted = :sheets, updatedAt = :at WHERE id = :id")
    suspend fun close(id: String, at: Long, outcome: String, refund: Int, sheets: Int)
    @Query("SELECT * FROM sessions WHERE syncedAt IS NULL OR syncedAt < updatedAt ORDER BY createdAt LIMIT :limit")
    suspend fun unsynced(limit: Int): List<SessionRecord>
    @Query("UPDATE sessions SET syncedAt = :at WHERE id = :id") suspend fun synced(id: String, at: Long)
    /** Closed sessions whose photos aren't all in the cloud yet. */
    @Query("SELECT * FROM sessions WHERE closedAt IS NOT NULL AND uploadedAt IS NULL ORDER BY createdAt LIMIT :limit")
    suspend fun notUploaded(limit: Int): List<SessionRecord>
    @Query("UPDATE sessions SET uploadedAt = :at WHERE id = :id") suspend fun uploaded(id: String, at: Long)
    @Query("SELECT COUNT(*) FROM sessions WHERE closedAt IS NOT NULL AND uploadedAt IS NULL") suspend fun pendingUploads(): Int
    @Query("SELECT COUNT(*) FROM sessions WHERE createdAt >= :since") suspend fun countSince(since: Long): Int
    @Query("SELECT COALESCE(SUM(paidCents + extrasPaidCents - refundedCents), 0) FROM sessions WHERE createdAt >= :since")
    suspend fun takingsSince(since: Long): Int
}

/** A usage event waiting to go to the cloud (session steps, staff alerts). Deleted once sent. */
@Entity(tableName = "outbox")
data class OutboxEvent(
    @PrimaryKey val id: String,
    val sessionId: String?,
    val type: String,
    val at: Long,
    /** JSON object. */
    val data: String,
)

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(e: OutboxEvent)
    @Query("SELECT * FROM outbox ORDER BY at LIMIT :limit") suspend fun next(limit: Int): List<OutboxEvent>
    @Query("DELETE FROM outbox WHERE id IN (:ids)") suspend fun remove(ids: List<String>)
    @Query("SELECT COUNT(*) FROM outbox") suspend fun count(): Int
}

@Database(entities = [SessionRecord::class, OutboxEvent::class], version = 2, exportSchema = false)
abstract class BoothDb : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun outbox(): OutboxDao

    companion object {
        /** Stage 4: cloud fields on sessions, and the outbox. Existing sessions count as not yet synced. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (col in listOf("venueId TEXT", "eventId TEXT", "templateId TEXT", "freeEvent INTEGER NOT NULL DEFAULT 0",
                    "sheetsPrinted INTEGER NOT NULL DEFAULT 0", "updatedAt INTEGER NOT NULL DEFAULT 0", "syncedAt INTEGER")) {
                    db.execSQL("ALTER TABLE sessions ADD COLUMN $col")
                }
                db.execSQL("UPDATE sessions SET updatedAt = COALESCE(closedAt, createdAt)")
                db.execSQL("CREATE TABLE IF NOT EXISTS outbox (id TEXT NOT NULL PRIMARY KEY, sessionId TEXT, type TEXT NOT NULL, at INTEGER NOT NULL, data TEXT NOT NULL)")
            }
        }

        fun open(context: Context) = Room.databaseBuilder(context, BoothDb::class.java, "booth.db").addMigrations(MIGRATION_1_2).build()
    }
}

/** Where the booth is when a session starts, from the cloud config (all null when not connected). */
data class SessionContext(val venueId: String? = null, val eventId: String? = null, val templateId: String? = null, val freeEvent: Boolean = false)

/** Session records plus their photo files on disk (`files/sessions/<id>/pose<n>.jpg`). */
class SessionStore(
    private val db: BoothDb,
    private val root: File,
    private val context: () -> SessionContext = { SessionContext() },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao get() = db.sessions()

    suspend fun save(s: Session) {
        val existing = dao.get(s.id)
        val created = existing?.createdAt ?: now()
        // Venue/event/template are stamped once, when the session starts.
        val ctx = if (existing == null) context() else SessionContext(existing.venueId, existing.eventId, existing.templateId, existing.freeEvent)
        dao.upsert(SessionRecord.of(s, created).copy(
            closedAt = existing?.closedAt, outcome = existing?.outcome,
            refundedCents = existing?.refundedCents ?: 0, uploadedAt = existing?.uploadedAt,
            venueId = ctx.venueId, eventId = ctx.eventId, templateId = ctx.templateId, freeEvent = ctx.freeEvent,
            sheetsPrinted = existing?.sheetsPrinted ?: 0, updatedAt = maxOf(now(), (existing?.updatedAt ?: 0) + 1), syncedAt = existing?.syncedAt,
        ))
    }

    suspend fun close(id: String, outcome: String, refundCents: Int = 0, sheetsPrinted: Int = 0) =
        dao.close(id, maxOf(now(), (dao.get(id)?.updatedAt ?: 0) + 1), outcome, refundCents, sheetsPrinted)

    /** Paid sessions that never finished, e.g. after a power cut. Oldest first. */
    suspend fun unfinished(): List<Session> = dao.open().map { it.toSession() }

    suspend fun record(id: String) = dao.get(id)

    fun dir(id: String) = File(root, "sessions/$id").apply { mkdirs() }
    fun photo(id: String, pose: Int) = File(dir(id), "pose$pose.jpg")
    fun sheet(id: String) = File(dir(id), "sheet.png")

    fun discard(id: String, pose: Int) { photo(id, pose).delete() }

    /**
     * Deletes the photo files of sessions the server has had for [KEEP_SENT_MS]. The session record
     * stays. Photos that haven't been sent are never deleted, however old. Also clears what a power
     * cut left behind from a test print. Returns how many sessions' photos were deleted.
     */
    suspend fun tidyPhotos(): Int {
        var deleted = 0
        for (d in File(root, "sessions").listFiles { f -> f.isDirectory }.orEmpty()) {
            val r = dao.get(d.name)
            val old = when {
                r != null -> r.closedAt != null && r.uploadedAt != null && now() - r.uploadedAt >= KEEP_SENT_MS
                else -> d.name.startsWith("test-") && now() - d.lastModified() >= DAY_MS
            }
            if (old && d.deleteRecursively()) deleted++
        }
        return deleted
    }

    companion object {
        private const val DAY_MS = 24 * 3600_000L
        /** A week: long enough for several nightly server backups to have the photos too. */
        const val KEEP_SENT_DAYS = 7
        const val KEEP_SENT_MS = KEEP_SENT_DAYS * DAY_MS
    }
}

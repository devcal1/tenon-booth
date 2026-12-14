package au.tenon.booth.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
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
    @Query("UPDATE sessions SET closedAt = :at, outcome = :outcome, refundedCents = refundedCents + :refund WHERE id = :id")
    suspend fun close(id: String, at: Long, outcome: String, refund: Int)
    @Query("SELECT COUNT(*) FROM sessions WHERE createdAt >= :since") suspend fun countSince(since: Long): Int
    @Query("SELECT COALESCE(SUM(paidCents + extrasPaidCents - refundedCents), 0) FROM sessions WHERE createdAt >= :since")
    suspend fun takingsSince(since: Long): Int
}

@Database(entities = [SessionRecord::class], version = 1, exportSchema = false)
abstract class BoothDb : RoomDatabase() {
    abstract fun sessions(): SessionDao

    companion object {
        fun open(context: Context) = Room.databaseBuilder(context, BoothDb::class.java, "booth.db").build()
    }
}

/** Session records plus their photo files on disk (`files/sessions/<id>/pose<n>.jpg`). */
class SessionStore(private val db: BoothDb, private val root: File, private val now: () -> Long = System::currentTimeMillis) {
    private val dao get() = db.sessions()

    suspend fun save(s: Session) {
        val created = dao.get(s.id)?.createdAt ?: now()
        val existing = dao.get(s.id)
        dao.upsert(SessionRecord.of(s, created).copy(
            closedAt = existing?.closedAt, outcome = existing?.outcome,
            refundedCents = existing?.refundedCents ?: 0, uploadedAt = existing?.uploadedAt,
        ))
    }

    suspend fun close(id: String, outcome: String, refundCents: Int = 0) = dao.close(id, now(), outcome, refundCents)

    /** Paid sessions that never finished, e.g. after a power cut. Oldest first. */
    suspend fun unfinished(): List<Session> = dao.open().map { it.toSession() }

    suspend fun record(id: String) = dao.get(id)

    fun dir(id: String) = File(root, "sessions/$id").apply { mkdirs() }
    fun photo(id: String, pose: Int) = File(dir(id), "pose$pose.jpg")
    fun sheet(id: String) = File(dir(id), "sheet.png")

    fun discard(id: String, pose: Int) { photo(id, pose).delete() }
}

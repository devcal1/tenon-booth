package au.tenon.booth.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The tablet already has a v1 booth.db with real sessions: v2 must open it and keep them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MigrationTest {
    @Test fun `v1 database migrates to v2 and keeps sessions`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val file = context.getDatabasePath("migrate-test.db").apply { parentFile!!.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            // Exactly what Room 2.7 created for v1 (SessionRecord before Stage 4).
            db.execSQL("CREATE TABLE IF NOT EXISTS `sessions` (`id` TEXT NOT NULL, `product` TEXT NOT NULL, `paidCents` INTEGER NOT NULL, `captured` TEXT NOT NULL, `retaken` TEXT NOT NULL, `filter` INTEGER NOT NULL, `extraCopies` INTEGER NOT NULL, `extrasPaidCents` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `closedAt` INTEGER, `outcome` TEXT, `refundedCents` INTEGER NOT NULL, `uploadedAt` INTEGER, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO sessions VALUES ('KQEDQNEHCK','TwinCards',500,'1,2,3','2',2,1,300,1000,2000,'ok',0,NULL)")
            db.version = 1
        }
        val room = Room.databaseBuilder(context, BoothDb::class.java, file.path).addMigrations(BoothDb.MIGRATION_1_2)
            .allowMainThreadQueries().build()
        val r = room.sessions().get("KQEDQNEHCK")!!
        assertEquals("ok", r.outcome)
        assertEquals(2000, r.updatedAt)
        assertNull(r.syncedAt)
        assertEquals(1, room.sessions().unsynced(10).size)
        assertEquals(0, room.outbox().count())
        room.close()
    }
}

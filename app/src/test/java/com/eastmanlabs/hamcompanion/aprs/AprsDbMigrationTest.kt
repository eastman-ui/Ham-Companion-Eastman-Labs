package com.eastmanlabs.hamcompanion.aprs

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AprsDbMigrationTest {
    @Test fun v1HeardAndInboxSurvive() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val f = ctx.getDatabasePath("migr.db").also { it.parentFile!!.mkdirs(); it.delete() }
        // Build the exact version-1 schema from Room's exported JSON.
        val schema = JSONObject(File("schemas/com.eastmanlabs.hamcompanion.aprs.AprsDb/1.json").readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i); val name = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", name))
                e.optJSONArray("indices")?.let { ix -> for (j in 0 until ix.length()) db.execSQL(ix.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", name)) }
            }
            db.execSQL("INSERT INTO heard VALUES ('RF1', NULL, NULL, NULL, NULL, NULL, 1, 0, 0, 5)")
            db.execSQL("INSERT INTO heard VALUES ('NET1', NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 5)")
            db.execSQL("INSERT INTO inbox (`from`, `to`, text, msgId, at, read) VALUES ('W6X', 'N0CALL', 'hello', NULL, 5, 0)")
            db.version = 1
        }
        val room = Room.databaseBuilder(ctx, AprsDb::class.java, f.absolutePath).addMigrations(AprsDb.MIGRATION_1_2, AprsDb.MIGRATION_2_3, AprsDb.MIGRATION_3_4).allowMainThreadQueries().build()
        val dao = room.aprs()
        dao.station("RF1")!!.let { assertTrue(it.rfEver); assertFalse(it.isEver); assertEquals(null, it.lastPacket) }
        dao.station("NET1")!!.let { assertFalse(it.rfEver); assertTrue(it.isEver) }
        assertEquals(1, dao.inboxCount())
        assertTrue(dao.acks().isEmpty()) // v4 ack table created by the migration
        room.close()
    }
}

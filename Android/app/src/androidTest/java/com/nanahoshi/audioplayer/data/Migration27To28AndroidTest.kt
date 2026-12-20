package com.nanahoshi.audioplayer.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanahoshi.audioplayer.assertSchemaMatchesFresh
import com.nanahoshi.audioplayer.data.db.*
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration27To28AndroidTest {
    @Test fun preservesTreeAndSubtitle() = runBlocking {
        withIsolatedApp { app ->
            val name = "upgrade27.db"
            Room.databaseBuilder(app, AppDatabase::class.java, name).build().use {
                assertEquals(28, it.openHelper.writableDatabase.version)
            }
            SQLiteDatabase.openDatabase(app.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.removeV28SchemaChanges()
                it.execSQL("INSERT INTO folders(id,parentId,name,position) VALUES(1,NULL,'Music',0),(2,1,'Disc',0)")
                it.execSQL("INSERT INTO tracks(id,folderId,source,title,durationMs,localUri,addedAt) VALUES(3,2,'LOCAL','Intro',1234,'content://media/3',42)")
                it.execSQL("INSERT INTO track_subtitles(trackId,kind,uri,offsetMs,updatedAt) VALUES(3,'EXTERNAL_URI','content://media/4',500,43)")
                it.version = 27
            }
            Room.databaseBuilder(app, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_27_28).build().use { db ->
                    val sql = db.openHelper.writableDatabase
                    assertEquals(28, sql.version)
                    assertSchemaMatchesFresh(db, app)
                    val child = checkNotNull(db.folders().get(2))
                    assertEquals(1L, child.parentId)
                    assertNull(child.treeUri)
                    assertNull(child.treeDocumentId)
                    assertEquals(2L, db.tracks().getById(3)?.folderId)
                    sql.query("SELECT offsetMs FROM track_subtitles WHERE trackId=3").use {
                        assertTrue(it.moveToFirst())
                        assertEquals(500, it.getInt(0))
                    }
                    sql.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
                }
        }
    }
}

private inline fun AppDatabase.use(block: (AppDatabase) -> Unit) {
    try { block(this) } finally { close() }
}

package com.siba.galleryorganiser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Quick(val modified: Long, val look: Look?, val sharp: Sharpness, val place: String?, val clicked: Long)
class Deep(val modified: Long, val textPieces: Int, val textArea: Float)

/** x, y, w, h are fractions of the photo (0..1). person 0 = "not this person" / ignored. */
class FaceRow(
    val rowId: Long, val media: Long, val x: Float, val y: Float, val w: Float, val h: Float,
    val vector: FloatArray, var person: Long
)

class PersonRow(val id: Long, val name: String?, val hidden: Boolean)

/** Remembers what was already checked, so each photo is checked only once. Photos themselves are never copied here. */
class Db private constructor(c: Context) : SQLiteOpenHelper(c, "gallery.db", null, 1) {
    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE quick(id INTEGER PRIMARY KEY, modified INTEGER, h1 INTEGER, h2 INTEGER, color BLOB, weakest REAL, ratio REAL, contrast REAL, place TEXT, clicked INTEGER)")
        db.execSQL("CREATE TABLE deep(id INTEGER PRIMARY KEY, modified INTEGER, pieces INTEGER, area REAL)")
        db.execSQL("CREATE TABLE digest(id INTEGER PRIMARY KEY, modified INTEGER, md5 TEXT)")
        db.execSQL("CREATE TABLE face(id INTEGER PRIMARY KEY AUTOINCREMENT, media INTEGER, x REAL, y REAL, w REAL, h REAL, vector BLOB, person INTEGER)")
        db.execSQL("CREATE INDEX face_media ON face(media)")
        db.execSQL("CREATE TABLE person(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, hidden INTEGER DEFAULT 0)")
        db.execSQL("CREATE TABLE keep(id INTEGER PRIMARY KEY)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun quick(): HashMap<Long, Quick> {
        val m = HashMap<Long, Quick>()
        readableDatabase.rawQuery("SELECT id,modified,h1,h2,color,weakest,ratio,contrast,place,clicked FROM quick", null).use { c ->
            while (c.moveToNext()) {
                val look = if (c.isNull(4)) null else Look(c.getLong(2), c.getLong(3), c.getBlob(4))
                m[c.getLong(0)] = Quick(c.getLong(1), look, Sharpness(c.getFloat(5), c.getFloat(6), c.getFloat(7)), c.getString(8), c.getLong(9))
            }
        }
        return m
    }

    fun saveQuick(id: Long, q: Quick) = writableDatabase.replace("quick", null, ContentValues().apply {
        put("id", id); put("modified", q.modified)
        q.look?.let { put("h1", it.h1); put("h2", it.h2); put("color", it.color) }
        put("weakest", q.sharp.weakest); put("ratio", q.sharp.ratio); put("contrast", q.sharp.contrast)
        put("place", q.place); put("clicked", q.clicked)
    })

    fun deep(): HashMap<Long, Deep> {
        val m = HashMap<Long, Deep>()
        readableDatabase.rawQuery("SELECT id,modified,pieces,area FROM deep", null).use { c ->
            while (c.moveToNext()) m[c.getLong(0)] = Deep(c.getLong(1), c.getInt(2), c.getFloat(3))
        }
        return m
    }

    /** Saves text + faces of one photo together, so a half-checked photo is never stored. Returns the new face rows. */
    fun saveDeep(id: Long, d: Deep, faces: List<FaceRow>): List<FaceRow> {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("face", "media=?", arrayOf(id.toString()))
            val saved = faces.map { f ->
                val row = db.insert("face", null, ContentValues().apply {
                    put("media", id); put("x", f.x); put("y", f.y); put("w", f.w); put("h", f.h)
                    put("vector", pack(f.vector)); put("person", f.person)
                })
                FaceRow(row, id, f.x, f.y, f.w, f.h, f.vector, f.person)
            }
            db.replace("deep", null, ContentValues().apply {
                put("id", id); put("modified", d.modified); put("pieces", d.textPieces); put("area", d.textArea)
            })
            db.setTransactionSuccessful()
            return saved
        } finally {
            db.endTransaction()
        }
    }

    fun digests(): HashMap<Long, Pair<Long, String>> {
        val m = HashMap<Long, Pair<Long, String>>()
        readableDatabase.rawQuery("SELECT id,modified,md5 FROM digest", null).use { c ->
            while (c.moveToNext()) m[c.getLong(0)] = c.getLong(1) to c.getString(2)
        }
        return m
    }

    fun saveDigest(id: Long, modified: Long, md5: String) = writableDatabase.replace("digest", null, ContentValues().apply {
        put("id", id); put("modified", modified); put("md5", md5)
    })

    fun faces(): List<FaceRow> {
        val l = ArrayList<FaceRow>()
        readableDatabase.rawQuery("SELECT id,media,x,y,w,h,vector,person FROM face", null).use { c ->
            while (c.moveToNext()) l.add(
                FaceRow(c.getLong(0), c.getLong(1), c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5), unpack(c.getBlob(6)), c.getLong(7))
            )
        }
        return l
    }

    fun persons(): List<PersonRow> {
        val l = ArrayList<PersonRow>()
        readableDatabase.rawQuery("SELECT id,name,hidden FROM person", null).use { c ->
            while (c.moveToNext()) l.add(PersonRow(c.getLong(0), c.getString(1), c.getInt(2) != 0))
        }
        return l
    }

    fun newPerson(): Long = writableDatabase.insert("person", "name", ContentValues())
    fun rename(id: Long, name: String?) =
        writableDatabase.update("person", ContentValues().apply { put("name", name) }, "id=?", arrayOf(id.toString()))
    fun hidePerson(id: Long) =
        writableDatabase.update("person", ContentValues().apply { put("hidden", 1) }, "id=?", arrayOf(id.toString()))

    fun movePerson(from: Long, to: Long) {
        writableDatabase.update("face", ContentValues().apply { put("person", to) }, "person=?", arrayOf(from.toString()))
        writableDatabase.delete("person", "id=?", arrayOf(from.toString()))
    }

    fun removeFromPerson(person: Long, media: Collection<Long>) {
        for (m in media) writableDatabase.update(
            "face", ContentValues().apply { put("person", 0) }, "person=? AND media=?", arrayOf(person.toString(), m.toString())
        )
    }

    fun kept(): HashSet<Long> {
        val s = HashSet<Long>()
        readableDatabase.rawQuery("SELECT id FROM keep", null).use { c -> while (c.moveToNext()) s.add(c.getLong(0)) }
        return s
    }

    fun keep(ids: Collection<Long>) {
        for (i in ids) writableDatabase.replace("keep", null, ContentValues().apply { put("id", i) })
    }

    private fun pack(v: FloatArray): ByteArray =
        ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(v) }.array()

    private fun unpack(b: ByteArray): FloatArray =
        FloatArray(b.size / 4).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }

    companion object {
        @Volatile private var one: Db? = null
        fun get(c: Context): Db = one ?: synchronized(this) { one ?: Db(c.applicationContext).also { one = it } }
    }
}

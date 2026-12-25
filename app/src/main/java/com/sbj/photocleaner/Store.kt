package com.sbj.photocleaner

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** 분석 결과와 정리 기록을 폰 안에만 저장한다. 다음 실행 때 새 사진만 분석하면 된다. */
class Store(context: Context) : SQLiteOpenHelper(context, "photos.db", null, 4) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE analysis(id INTEGER PRIMARY KEY, modified INTEGER, size INTEGER, hash INTEGER, " +
                "sharp REAL, loc INTEGER, lat REAL, lon REAL, sha TEXT, done INTEGER, exif INTEGER)",
        )
        db.execSQL("CREATE TABLE decision(id INTEGER PRIMARY KEY, modified INTEGER, size INTEGER, trash INTEGER)")
        db.execSQL("CREATE TABLE place(cell TEXT PRIMARY KEY, name TEXT)")
        createVersion4(db)
    }

    private fun createVersion4(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE oldplace(name TEXT PRIMARY KEY)")
        db.execSQL("CREATE TABLE moved(id INTEGER PRIMARY KEY, source TEXT, target TEXT, batch INTEGER)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE analysis ADD COLUMN exif INTEGER")
            db.execSQL("UPDATE analysis SET done = 0") // 촬영 시각을 다시 읽는다
        }
        if (oldVersion < 3) db.execSQL("DELETE FROM place") // 시·군 이름을 도 이름으로 다시 찾는다
        if (oldVersion < 4) {
            createVersion4(db)
            // 예전에 "일본 Osaka"처럼 만든 폴더를 자동 폴더로 알아보기 위해 이름을 남긴다
            db.execSQL("INSERT OR IGNORE INTO oldplace SELECT DISTINCT name FROM place WHERE name IS NOT NULL")
            db.execSQL("DELETE FROM place")
        }
    }

    // 갤러리 DB가 새로 만들어지면 같은 번호가 다른 사진을 가리킬 수 있어 크기와 수정 시각도 확인한다
    private fun MediaItem?.matches(modified: Long, size: Long) =
        this != null && this.modified == modified && this.size == size

    fun loadAnalysis(items: Map<Long, MediaItem>): Map<Long, Analysis> {
        val out = HashMap<Long, Analysis>()
        readableDatabase.rawQuery(
            "SELECT id, modified, size, hash, sharp, loc, lat, lon, sha, done, exif FROM analysis", null,
        ).use { c ->
            while (c.moveToNext()) {
                if (!items[c.getLong(0)].matches(c.getLong(1), c.getLong(2))) continue
                out[c.getLong(0)] = Analysis(
                    hash = c.getLong(3),
                    sharpness = c.getDouble(4),
                    locationChecked = c.getInt(5) == 1,
                    lat = if (c.isNull(6)) null else c.getDouble(6),
                    lon = if (c.isNull(7)) null else c.getDouble(7),
                    sha = c.getString(8),
                    imageDone = c.getInt(9) == 1,
                    exifTime = if (c.isNull(10)) null else c.getLong(10),
                )
            }
        }
        return out
    }

    fun saveAnalysis(item: MediaItem, a: Analysis) {
        writableDatabase.replace("analysis", null, ContentValues().apply {
            put("id", item.id)
            put("modified", item.modified)
            put("size", item.size)
            put("hash", a.hash)
            put("sharp", a.sharpness)
            put("loc", if (a.locationChecked) 1 else 0)
            put("lat", a.lat)
            put("lon", a.lon)
            put("sha", a.sha)
            put("exif", a.exifTime)
            put("done", if (a.imageDone) 1 else 0)
        })
    }

    /** 사진 번호 → 버리기(true) 또는 보관(false) */
    fun loadDecisions(items: Map<Long, MediaItem>): Map<Long, Boolean> {
        val out = HashMap<Long, Boolean>()
        readableDatabase.rawQuery("SELECT id, modified, size, trash FROM decision", null).use { c ->
            while (c.moveToNext()) {
                if (items[c.getLong(0)].matches(c.getLong(1), c.getLong(2))) out[c.getLong(0)] = c.getInt(3) == 1
            }
        }
        return out
    }

    fun saveDecision(item: MediaItem, trash: Boolean?) {
        if (trash == null) {
            writableDatabase.delete("decision", "id=?", arrayOf(item.id.toString()))
            return
        }
        writableDatabase.replace("decision", null, ContentValues().apply {
            put("id", item.id)
            put("modified", item.modified)
            put("size", item.size)
            put("trash", if (trash) 1 else 0)
        })
    }

    fun loadPlaces(): Map<String, String> {
        val out = HashMap<String, String>()
        readableDatabase.rawQuery("SELECT cell, name FROM place", null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
        }
        return out
    }

    fun loadOldPlaces(): Set<String> {
        val out = HashSet<String>()
        readableDatabase.rawQuery("SELECT name FROM oldplace", null).use { c ->
            while (c.moveToNext()) out += c.getString(0)
        }
        return out
    }

    /** 마지막 폴더 정리만 되돌릴 수 있으므로 새 정리가 시작되면 이전 기록은 지운다. */
    fun saveMove(id: Long, source: String, target: String, batch: Long) {
        writableDatabase.delete("moved", "batch<>?", arrayOf(batch.toString()))
        writableDatabase.replace("moved", null, ContentValues().apply {
            put("id", id)
            put("source", source)
            put("target", target)
            put("batch", batch)
        })
    }

    fun clearMove(id: Long) {
        writableDatabase.delete("moved", "id=?", arrayOf(id.toString()))
    }

    /** 사진 번호 → (원래 폴더, 옮긴 폴더) */
    fun loadMoves(): Map<Long, Pair<String, String>> {
        val out = HashMap<Long, Pair<String, String>>()
        readableDatabase.rawQuery("SELECT id, source, target FROM moved", null).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = c.getString(1) to c.getString(2)
        }
        return out
    }

    fun savePlace(cell: String, name: String) {
        writableDatabase.replace("place", null, ContentValues().apply {
            put("cell", cell)
            put("name", name)
        })
    }
}

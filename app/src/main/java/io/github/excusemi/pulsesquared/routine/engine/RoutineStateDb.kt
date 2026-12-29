package io.github.excusemi.pulsesquared.routine.engine

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.routine.model.Part

/**
 * The routines' runtime state in one SQLite file, `routine_state.db`: occurrences, runs, watch messages, feeds. A
 * different schema version drops it all (it holds no setting). [claim] is one UPDATE with the old state in its WHERE.
 */
class RoutineStateDb(context: Context, name: String? = NAME) : SQLiteOpenHelper(context.applicationContext, name, null, VERSION), RoutineState {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE occurrence (id TEXT PRIMARY KEY, routine TEXT NOT NULL, watch TEXT NOT NULL, trig TEXT NOT NULL, source TEXT NOT NULL, " +
            "instant INTEGER NOT NULL, lead INTEGER NOT NULL, fire_at INTEGER NOT NULL, deadline INTEGER, state TEXT NOT NULL, vals TEXT, end_at INTEGER, " +
            "run TEXT, caused_by TEXT, changed_at INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX occurrence_state ON occurrence(state, fire_at)")
        db.execSQL("CREATE INDEX occurrence_routine ON occurrence(routine)")
        db.execSQL("CREATE TABLE run (id TEXT PRIMARY KEY, routine TEXT NOT NULL, watch TEXT NOT NULL, at INTEGER NOT NULL, occurrence TEXT NOT NULL, " +
            "end_code TEXT NOT NULL, part TEXT, why TEXT NOT NULL, steps TEXT, vals TEXT)")
        db.execSQL("CREATE INDEX run_routine ON run(routine, at)")
        db.execSQL("CREATE TABLE watch_message (rowid INTEGER PRIMARY KEY AUTOINCREMENT, id INTEGER NOT NULL, mkey TEXT NOT NULL, routine TEXT, run TEXT, " +
            "step TEXT, watch TEXT NOT NULL, sent_at INTEGER NOT NULL, outcome TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, until INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX watch_message_at ON watch_message(watch, sent_at)")
        db.execSQL("CREATE TABLE feed (trig TEXT PRIMARY KEY, json TEXT NOT NULL)")
        db.execSQL("CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = reset(db)
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = reset(db)

    private fun reset(db: SQLiteDatabase) {
        listOf("occurrence", "run", "watch_message", "feed", "kv").forEach { db.execSQL("DROP TABLE IF EXISTS $it") }
        onCreate(db)
    }

    override fun occurrence(id: String): Occurrence? =
        readableDatabase.query("occurrence", null, "id = ?", arrayOf(id), null, null, null).use { c -> if (c.moveToFirst()) occ(c) else null }

    override fun occurrences(routine: String?, states: Set<OccState>?): List<Occurrence> {
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()
        routine?.let { where += "routine = ?"; args += it }
        states?.let { s -> where += "state IN (${s.joinToString { "?" }})"; args += s.map { it.name } }
        return readableDatabase.query("occurrence", null, where.joinToString(" AND ").ifEmpty { null }, args.toTypedArray().takeIf { it.isNotEmpty() },
            null, null, "fire_at").use { c -> buildList { while (c.moveToNext()) add(occ(c)) } }
    }

    override fun put(o: Occurrence) {
        writableDatabase.insertWithOnConflict("occurrence", null, values(o), SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    override fun claim(id: String, from: Set<OccState>, o: Occurrence): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val n = db.update("occurrence", values(o), "id = ? AND state IN (${from.joinToString { "?" }})", arrayOf(id) + from.map { it.name })
            if (n == 1 && o.id != id) db.delete("occurrence", "id = ?", arrayOf(id))
            db.setTransactionSuccessful()
            return n == 1
        } finally {
            db.endTransaction()
        }
    }

    override fun delete(ids: Collection<String>) {
        val db = writableDatabase
        ids.forEach { db.delete("occurrence", "id = ?", arrayOf(it)) }
    }

    override fun addRun(r: Run) {
        writableDatabase.insertWithOnConflict("run", null, ContentValues().apply {
            put("id", r.id); put("routine", r.routine); put("watch", r.watch); put("at", r.at); put("occurrence", r.occurrence)
            put("end_code", r.end.code); put("part", r.part?.code); put("why", r.why)
            put("steps", JsonArray().apply {
                r.steps.forEach { s -> add(JsonObject().apply { addProperty("step", s.step); s.ok?.let { addProperty("ok", it) }; addProperty("code", s.code); s.message?.let { addProperty("message", it) } }) }
            }.toString())
            put("vals", map(r.values))
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun runs(routine: String?, limit: Int): List<Run> =
        readableDatabase.query("run", null, routine?.let { "routine = ?" }, routine?.let { arrayOf(it) }, null, null, "at DESC, rowid DESC", limit.toString())
            .use { c -> buildList { while (c.moveToNext()) add(run(c)) } }

    override fun run(id: String): Run? = readableDatabase.query("run", null, "id = ?", arrayOf(id), null, null, null).use { c -> if (c.moveToFirst()) run(c) else null }

    override fun addMessage(m: WatchMessageRecord) {
        writableDatabase.insert("watch_message", null, ContentValues().apply {
            put("id", m.id); put("mkey", m.key); put("routine", m.routine); put("run", m.run); put("step", m.step); put("watch", m.watch)
            put("sent_at", m.sentAt); put("outcome", m.outcome); put("title", m.title); put("body", m.text); put("until", m.until)
        })
    }

    override fun messages(watch: String?, limit: Int): List<WatchMessageRecord> =
        readableDatabase.query("watch_message", null, watch?.let { "watch = ?" }, watch?.let { arrayOf(it) }, null, null, "sent_at DESC, rowid DESC", limit.toString())
            .use { c ->
                buildList {
                    while (c.moveToNext()) add(WatchMessageRecord(c.int("id"), c.str("mkey")!!, c.str("routine"), c.str("run"), c.str("step"), c.str("watch")!!,
                        c.long("sent_at")!!, c.str("outcome")!!, c.str("title")!!, c.str("body")!!, c.long("until")!!))
                }
            }

    override fun setOutcome(key: String, watch: String, outcome: String, id: Int, from: String) {
        writableDatabase.update("watch_message", ContentValues().apply { put("outcome", outcome); put("id", id) }, "mkey = ? AND watch = ? AND outcome = ?",
            arrayOf(key, watch, from))
    }

    override fun putFeed(trigger: String, json: String) {
        writableDatabase.insertWithOnConflict("feed", null, ContentValues().apply { put("trig", trigger); put("json", json) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun removeFeed(trigger: String) { writableDatabase.delete("feed", "trig = ?", arrayOf(trigger)) }

    override fun feed(trigger: String): String? =
        readableDatabase.query("feed", arrayOf("json"), "trig = ?", arrayOf(trigger), null, null, null).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    override fun feeds(): Map<String, String> =
        readableDatabase.query("feed", null, null, null, null, null, null).use { c -> buildMap { while (c.moveToNext()) put(c.str("trig")!!, c.str("json")!!) } }

    override fun putValue(key: String, json: String?) {
        if (json == null) writableDatabase.delete("kv", "k = ?", arrayOf(key))
        else writableDatabase.insertWithOnConflict("kv", null, ContentValues().apply { put("k", key); put("v", json) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun values(prefix: String): Map<String, String> =
        readableDatabase.query("kv", null, "substr(k, 1, ?) = ?", arrayOf(prefix.length.toString(), prefix), null, null, null)
            .use { c -> buildMap { while (c.moveToNext()) put(c.str("k")!!, c.str("v")!!) } }

    override fun prune(now: Long) {
        val db = writableDatabase
        val open = "'${OccState.PENDING.name}', '${OccState.WAITING.name}'"
        // Bound as a number: MAX(...) has no column affinity, and SQLite orders any number before any text, so a text
        // argument made every finished occurrence "old" and a replan then planned (and fired) it again.
        db.execSQL("DELETE FROM occurrence WHERE state NOT IN ($open) AND MAX(COALESCE(deadline, 0), instant) < ?", arrayOf<Any>(now - RoutineState.OCC_KEEP_MS))
        db.delete("run", "at < ?", arrayOf((now - RoutineState.RUN_KEEP_MS).toString()))
        val many = db.rawQuery("SELECT routine FROM run GROUP BY routine HAVING COUNT(*) > ${RoutineState.RUNS_PER_ROUTINE}", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        for (r in many) db.execSQL("DELETE FROM run WHERE routine = ? AND rowid NOT IN (SELECT rowid FROM run WHERE routine = ? ORDER BY at DESC, rowid DESC LIMIT ${RoutineState.RUNS_PER_ROUTINE})", arrayOf(r, r))
        db.delete("watch_message", "sent_at < ?", arrayOf((now - RoutineState.MESSAGE_KEEP_MS).toString()))
    }

    private fun values(o: Occurrence) = ContentValues().apply {
        put("id", o.id); put("routine", o.routine); put("watch", o.watch); put("trig", o.trigger); put("source", o.source)
        put("instant", o.instant); put("lead", o.lead); put("fire_at", o.fireAt); put("deadline", o.deadline); put("state", o.state.name)
        put("vals", map(o.firedBy?.let { o.values + (FIRED_BY to it) } ?: o.values)); put("end_at", o.end); put("run", o.run); put("caused_by", o.causedBy); put("changed_at", o.changedAt)
    }

    private fun occ(c: Cursor) = Occurrence(
        routine = c.str("routine")!!, watch = c.str("watch")!!, trigger = c.str("trig")!!, source = c.str("source")!!,
        instant = c.long("instant")!!, lead = c.int("lead"), fireAt = c.long("fire_at")!!, deadline = c.long("deadline"),
        state = runCatching { OccState.valueOf(c.str("state")!!) }.getOrDefault(OccState.CANCELLED), values = map(c.str("vals")) - FIRED_BY,
        end = c.long("end_at"), run = c.str("run"), causedBy = c.str("caused_by"), changedAt = c.long("changed_at") ?: 0,
        firedBy = map(c.str("vals"))[FIRED_BY],
    )

    private fun run(c: Cursor) = Run(
        id = c.str("id")!!, routine = c.str("routine")!!, watch = c.str("watch")!!, at = c.long("at")!!, occurrence = c.str("occurrence")!!,
        end = RunEnd.of(c.str("end_code")) ?: RunEnd.BROKEN, part = Part.of(c.str("part")), why = c.str("why").orEmpty(),
        steps = runCatching {
            JsonParser.parseString(c.str("steps") ?: "[]").asJsonArray.map { e ->
                val o = e.asJsonObject
                StepRecord(o.get("step").asString, o.get("ok")?.asBoolean, o.get("code")?.asString.orEmpty(), o.get("message")?.asInt)
            }
        }.getOrDefault(emptyList()),
        values = map(c.str("vals")),
    )

    private fun map(m: Map<String, String>): String? = if (m.isEmpty()) null else JsonObject().apply { m.forEach { (k, v) -> addProperty(k, v) } }.toString()
    private fun map(s: String?): Map<String, String> = runCatching {
        JsonParser.parseString(s ?: return emptyMap()).asJsonObject.entrySet().associate { (k, v) -> k to v.asString }
    }.getOrDefault(emptyMap())

    private fun Cursor.str(col: String): String? = getColumnIndex(col).takeIf { it >= 0 && !isNull(it) }?.let(::getString)
    private fun Cursor.long(col: String): Long? = getColumnIndex(col).takeIf { it >= 0 && !isNull(it) }?.let(::getLong)
    private fun Cursor.int(col: String): Int = getColumnIndex(col).takeIf { it >= 0 && !isNull(it) }?.let(::getInt) ?: 0

    companion object {
        const val NAME = "routine_state.db"
        /** [Occurrence.firedBy], kept with its values (no column of its own); taken out again when read. */
        const val FIRED_BY = "_fired_by"
        const val VERSION = 2
    }
}

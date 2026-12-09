package io.github.excusemi.pulsesquared.routines

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.di.appEntry

/**
 * Remote help per While routine of a watch: on, what it sets, its cases, the case
 * that holds now (at the facts its runner reads: the face's own for a routine that sets the face) and why the ones above
 * do not, what it last set, the guards that hold now (worn, location, a setting a rule keeps), the routine that keeps a
 * setting first, and the writes that wait (the face for the watch, the pin).
 */
object WhileRemote {
    fun json(c: Context, watch: String): JsonObject {
        val st = WhileRunner.store(c)
        val all = st.all(watch)
        val owners = WhileRules.owners(all)
        val snap = WhileRunner.snapshot(c, watch)
        val faceSnap = runCatching { io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.snapshot(c, watch) }.getOrNull()
        val caps = runCatching { io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(c.appEntry().features()) }.getOrDefault(emptySet())
        val worn = runCatching { io.github.excusemi.pulsesquared.autolight.AutoLightRunner.worn(c, caps) }.getOrNull()
        val place = runCatching { io.github.excusemi.pulsesquared.autolight.AutoLightRunner.place(c) }.getOrNull()
        val ruled = runCatching { io.github.excusemi.pulsesquared.conditions.WhenRunner.ownedKeys(c, watch) }.getOrDefault(emptySet())
        val pinned = io.github.excusemi.pulsesquared.watchface.FacePin.holds(io.github.excusemi.pulsesquared.watchface.FacePin.until.value, System.currentTimeMillis())
        return JsonObject().apply {
            addProperty("watch", watch)
            addProperty("worn", worn?.toString() ?: "not told")
            addProperty("place", place?.javaClass?.simpleName ?: "unknown")
            addProperty("facePinned", pinned)
            add("list", JsonArray().apply {
                all.forEach { r ->
                    val s = st.state(watch, r.id)
                    val face = FaceRoutine.isFace(r)
                    add(JsonObject().apply {
                        addProperty("id", r.id)
                        addProperty("name", r.name)
                        addProperty("on", r.on)
                        add("sets", JsonArray().apply { r.sets.forEach(::add) })
                        addProperty("cases", WhileResolver.describe(r))
                        if (r.waiting.isNotEmpty()) addProperty("noConditionYet", r.waiting.joinToString { "case ${it + 1}" })
                        addProperty("now", WhileResolver.logText(r, WhileResolver.pick(r, (if (face) faceSnap else null) ?: snap)))
                        addProperty("onlyWorn", r.onlyWorn)
                        addProperty("needsPlace", r.needsPlace)
                        r.sets.firstOrNull { owners[it] != null && owners[it]?.id != r.id }?.let { addProperty("clash", "$it is set by ${owners[it]?.id}") }
                        // What holds it back now, before any case.
                        add("guards", JsonArray().apply {
                            if (r.onlyWorn && worn == false) add("not worn lately")
                            if (r.needsPlace && place !is io.github.excusemi.pulsesquared.autolight.Place.At) add("no location")
                            r.sets.filter { it in ruled }.forEach { add("$it is set by its rule") }
                            if (r.sets.any { it in io.github.excusemi.pulsesquared.watchface.FacePin.KEYS } && pinned) add("the face is pinned")
                        })
                        if (face) runCatching {
                            io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.store(c, watch).pending?.let { addProperty("faceWaits", "${it.face} ${it.item.orEmpty()}".trim()) }
                        }
                        add("last", JsonObject().apply {
                            s.case?.let { addProperty("case", it) }
                            s.rule?.let { addProperty("caseKey", it) }
                            addProperty("written", SettingValue.group(s.written))
                            addProperty("at", s.at)
                            addProperty("line", s.line)
                        })
                    })
                }
            })
        }
    }
}

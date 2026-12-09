package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.catalog.VariantColors
import io.github.excusemi.pulsesquared.catalog.WatchVariants

enum class CaseOutline { SQUARE, OCTAGON, ROUND, CUSHION, TRACED }
enum class DialType { DIGITAL, ANALOG, COMBI }

/** One side button or crown: centre [at] and height [size] as parts of the case height; [name] A to D, or null. */
@Immutable
data class FormButton(val left: Boolean, val at: Float, val size: Float, val name: WatchButton?, val crown: Boolean)

/**
 * One case family as numbers (a file in resources/.../watchforms, format in its README.md): the outline, the case
 * proportions, the dial window, the buttons, the band and the default colours. [WatchDrawing] draws any of them.
 */
@Immutable
data class WatchForm(
    val id: String,
    val models: List<String>,
    val outline: CaseOutline,
    val ratio: Float,
    val corner: Float,
    val bezel: Float,
    val metal: Boolean,
    val screws: Int,
    val dialType: DialType,
    val dialRound: Boolean,
    /** x, y, w, h as parts of the case box. */
    val dial: FloatArray,
    val buttons: List<FormButton>,
    val bandWidth: Float,
    val bandLinks: Boolean,
    val colors: WatchColors,
)

/** The forms of the resources and the form of a model name. */
object WatchForms {
    /** Every file of the folder, by id; [H5600] first. */
    val FILES = listOf(
        "h5600", "square-resin", "square-metal", "square-sport", "octagon", "octagon-analog", "round-digital", "round-display",
        "round-combi", "round-sensor", "analog-round", "analog-slim", "analog-oceanus", "edifice-combi", "small-retro", "generic",
    )

    const val GENERIC = "generic"

    val all: List<WatchForm> by lazy { FILES.map { load(it) } }

    private val byModel: Map<String, WatchForm> by lazy {
        buildMap { all.forEach { f -> f.models.forEach { put(it.uppercase(), f) } } }
    }

    val H5600: WatchForm by lazy { all.first() }

    fun byId(id: String): WatchForm = all.first { it.id == id }

    /** The form of [name] ("CASIO GMW-B5000" or "GMW-B5000"): the file that lists it exactly, else [GENERIC]. */
    fun forName(name: String?): WatchForm =
        name?.removePrefix("CASIO")?.trim()?.uppercase()?.let { byModel[it] } ?: byId(GENERIC)

    private fun load(id: String): WatchForm {
        val text = WatchForms::class.java.getResourceAsStream("/io/github/excusemi/pulsesquared/watchforms/$id.json")
            ?.bufferedReader()?.use { it.readText() } ?: error("watch form $id: no file")
        return parse(JsonParser.parseString(text).asJsonObject)
    }

    fun parse(o: JsonObject): WatchForm {
        val id = o.get("id").asString
        fun JsonObject.f(k: String, d: Float = 0f) = get(k)?.asFloat ?: d
        fun JsonObject.s(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asString
        val case = o.getAsJsonObject("case")
        val dial = o.getAsJsonObject("dial")
        val band = o.getAsJsonObject("band")
        val c = o.getAsJsonObject("colors")
        val base = WatchColors.of(VariantColors(c.s("case").orEmpty(), c.s("bezel").orEmpty(), c.s("band").orEmpty(), c.s("dial").orEmpty(), c.s("accent").orEmpty()))
        fun col(k: String) = c.s(k)?.let { WatchVariants.rgb(it) }?.let { Color(0xFF000000 or it.toLong()) }
        return WatchForm(
            id = id,
            models = o.getAsJsonArray("models").map { it.asString },
            outline = CaseOutline.valueOf(case.s("outline")!!.uppercase()),
            ratio = case.f("ratio", 1f),
            corner = case.f("corner"),
            bezel = case.f("bezel"),
            metal = case.s("finish") == "metal",
            screws = case.f("screws").toInt(),
            dialType = DialType.valueOf(dial.s("type")!!.uppercase()),
            dialRound = dial.s("shape") == "round",
            dial = floatArrayOf(dial.f("x"), dial.f("y"), dial.f("w"), dial.f("h")),
            buttons = o.getAsJsonArray("buttons").map { it.asJsonObject }.map { b ->
                FormButton(b.s("side") == "left", b.f("at"), b.f("size"), b.s("name")?.let { WatchButton.valueOf(it) }, b.s("kind") == "crown")
            },
            bandWidth = band.f("width", 0.5f),
            bandLinks = band.get("links")?.asBoolean == true,
            colors = base.copy(button = col("button") ?: base.button, digits = col("digits") ?: base.digits, outline = col("outline") ?: base.outline),
        )
    }
}

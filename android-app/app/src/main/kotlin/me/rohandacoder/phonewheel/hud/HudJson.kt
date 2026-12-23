package me.rohandacoder.phonewheel.hud

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Result of parsing a HUD config JSON: config on success, error text on failure,
 *  plus how many elements were skipped (unknown types / bad entries). */
data class HudParseResult(val config: HudConfig?, val error: String? = null, val skipped: Int = 0) {
    val ok: Boolean get() = config != null
}

private const val HUD_JSON_VERSION = 1

/** Serialize a layout per the schema in the design doc (hudVersion 1). */
fun HudConfig.toJson(): JSONObject {
    val arr = JSONArray()
    for (e in elements) {
        arr.put(
            JSONObject()
                .put("id", e.id)
                .put("type", e.type.name)
                .put("x", round3(e.x))
                .put("y", round3(e.y))
                .put("scale", round3(e.scale))
                .put("visible", e.visible)
                .put("opacity", round3(e.opacity))
                .put("textColor", colorToHex(e.textColor))
                .put("accentColor", colorToHex(e.accentColor))
                .put("showLabel", e.showLabel),
        )
    }
    return JSONObject()
        .put("hudVersion", HUD_JSON_VERSION)
        .put("name", name)
        .put("elements", arr)
}

fun parseHudConfig(json: String): HudParseResult = try {
    parseHudConfig(JSONObject(json))
} catch (e: Exception) {
    HudParseResult(null, "not valid JSON: ${e.message}")
}

/** Tolerant parser: unknown types and malformed entries are skipped and counted,
 *  out-of-range values are clamped, duplicate/blank ids are regenerated. */
fun parseHudConfig(o: JSONObject): HudParseResult {
    val version = o.optInt("hudVersion", -1)
    if (version != HUD_JSON_VERSION) {
        return HudParseResult(null, "unsupported hudVersion $version (expected $HUD_JSON_VERSION)")
    }
    val name = o.optString("name", "").trim().ifBlank { "Imported" }
    val arr: JSONArray = o.optJSONArray("elements") ?: return HudParseResult(null, "missing elements array")
    val out = ArrayList<HudElement>(arr.length())
    val seenIds = HashSet<String>()
    var skipped = 0
    for (i in 0 until arr.length()) {
        val eo = arr.optJSONObject(i)
        if (eo == null) {
            skipped++
            continue
        }
        val type = HudElementType.entries.firstOrNull { it.name == eo.optString("type") }
        if (type == null) {
            skipped++
            continue
        }
        val rawId = eo.optString("id").trim()
        var id = if (rawId.isNotEmpty() && rawId !in seenIds) rawId else newElementId(type, out)
        while (id in seenIds) id += "."
        seenIds.add(id)
        out.add(
            HudElement(
                id = id,
                type = type,
                x = clamp(eo.optDouble("x", 0.5), 0.02, 0.98).toFloat(),
                y = clamp(eo.optDouble("y", 0.5), 0.02, 0.98).toFloat(),
                scale = clamp(eo.optDouble("scale", 1.0), 0.4, 3.0).toFloat(),
                visible = eo.optBoolean("visible", true),
                opacity = clamp(eo.optDouble("opacity", 1.0), 0.15, 1.0).toFloat(),
                textColor = hexToColor(eo.optString("textColor"), HUD_DEFAULT_TEXT),
                accentColor = hexToColor(eo.optString("accentColor"), HUD_DEFAULT_ACCENT),
                showLabel = eo.optBoolean("showLabel", true),
            ),
        )
    }
    return HudParseResult(HudConfig(name, out), skipped = skipped)
}

private fun clamp(v: Double, lo: Double, hi: Double): Double = if (v < lo) lo else minOf(v, hi)

private fun round3(v: Float): Double = Math.round(v * 1000.0) / 1000.0

/** ARGB Long -> "#RRGGBB" (alpha FF implied) or "#AARRGGBB" when translucent. */
internal fun colorToHex(argb: Long): String {
    val a = (argb ushr 24) and 0xFF
    return if (a == 0xFFL) {
        String.format(Locale.US, "#%06X", argb and 0xFFFFFF)
    } else {
        String.format(Locale.US, "#%08X", argb)
    }
}

/** "#RRGGBB" / "#AARRGGBB" -> ARGB Long; invalid input falls back to [fallback]. */
internal fun hexToColor(hex: String, fallback: Long): Long {
    val h = hex.trim().removePrefix("#")
    if (h.length != 6 && h.length != 8) return fallback
    val v = h.toLongOrNull(16) ?: return fallback
    return if (h.length == 6) (0xFF000000L or v) else v
}

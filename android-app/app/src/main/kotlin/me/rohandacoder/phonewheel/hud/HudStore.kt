package me.rohandacoder.phonewheel.hud

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * HUD layout persistence: the active layout in SharedPreferences (same
 * "phonewheel" prefs file so Settings RESET clears it), named presets as
 * files under filesDir/hud/, and SAF import/export through ContentResolver
 * streams. No Compose types.
 */
class HudStore(context: Context) {
    private val appCtx: Context = context.applicationContext
    private val prefs = appCtx.getSharedPreferences("phonewheel", Context.MODE_PRIVATE)

    private fun presetDir(): File = File(appCtx.filesDir, "hud").apply { mkdirs() }

    // ---- Active layout ----

    fun loadActive(): HudConfig {
        val raw = prefs.getString(KEY_ACTIVE, null) ?: return defaultHudConfig()
        return parseHudConfig(raw).config ?: defaultHudConfig()
    }

    fun saveActive(config: HudConfig) {
        prefs.edit().putString(KEY_ACTIVE, config.toJson().toString()).apply()
    }

    fun loadEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)

    fun saveEnabled(v: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, v).apply()
    }

    // ---- Named presets (filesDir/hud/<name>.json) ----

    fun listPresets(): List<String> =
        presetDir().listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.map { f -> f.name.removeSuffix(".json") }
            ?.sorted()
            ?: emptyList()

    /** Returns an error text or null on success. */
    fun savePreset(name: String, config: HudConfig): String? {
        val clean = sanitize(name)
        if (clean.isEmpty()) return "preset name is empty"
        return try {
            File(presetDir(), "$clean.json").writeText(config.copy(name = clean).toJson().toString(2))
            null
        } catch (e: Exception) {
            "save failed: ${e.message}"
        }
    }

    fun loadPreset(name: String): HudParseResult {
        val f = File(presetDir(), "${sanitize(name)}.json")
        if (!f.isFile) return HudParseResult(null, "preset not found: $name")
        return parseHudConfig(f.readText())
    }

    fun deletePreset(name: String): Boolean = File(presetDir(), "${sanitize(name)}.json").delete()

    // ---- SAF import/export ----

    /** Writes [config] to [uri] ("wt" truncates). Returns an error text or null. */
    fun exportTo(uri: Uri, config: HudConfig): String? = try {
        val os = appCtx.contentResolver.openOutputStream(uri, "wt")
        if (os == null) {
            "could not open file for writing"
        } else {
            os.use { it.write(config.toJson().toString(2).toByteArray(Charsets.UTF_8)) }
            null
        }
    } catch (e: Exception) {
        "export failed: ${e.message}"
    }

    fun importFrom(uri: Uri): HudParseResult = try {
        val text = appCtx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        if (text == null) HudParseResult(null, "could not open file") else parseHudConfig(text)
    } catch (e: Exception) {
        HudParseResult(null, "import failed: ${e.message}")
    }

    private fun sanitize(name: String): String =
        name.trim()
            .replace(Regex("[^A-Za-z0-9 _.-]"), "")
            .take(40)
            .replace(Regex("\\s+"), " ")
            .trim()

    companion object {
        private const val KEY_ACTIVE = "hud_config"
        private const val KEY_ENABLED = "hud_enabled"
    }
}

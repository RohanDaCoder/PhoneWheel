# Android Advanced HUD Editor Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fully customizable telemetry HUD for the Android app: 16 element types, drag-and-drop editor with per-element properties, JSON presets (in-app + file import/export via SAF), live overlay while driving.

**Architecture:** `hud/` package holds the model, JSON codec, and persistence (SharedPreferences active config, `filesDir/hud/` presets, SAF streams). `ui/` holds the shared element renderer, the non-interactive drive overlay, and the editor dialog with property/palette/preset sheets. `MainActivity` hoists HUD state, builds `HudData` in the existing 16 ms ticker, owns the SAF contracts. No new dependencies (`org.json` ships with Android).

**Tech Stack:** Kotlin (AGP 9.0.1 built-in), Jetpack Compose (BOM 2025.12.00), `org.json`, `registerForActivityResult`.

## Global Constraints

- Spec: `docs/superpowers/specs/2026-12-24-android-hud-editor-design.md`.
- No new dependencies; JSON with `org.json` only.
- JSON schema exactly as in spec (`hudVersion`, `name`, `elements[]` with `id`, `type`, `x`, `y`, `scale`, `visible`, `opacity`, `textColor`, `accentColor`, `showLabel`).
- Classic center-panel strip stays as fallback (`hudEnabled=false`); its rendering code path unchanged.
- Drive overlay consumes no touch input (editor canvas is the only interactive HUD surface).
- No `!!` (repo style); pure composables in `ui/` take plain values + callbacks; no network/thread code in composables.
- Editing `MainActivity.kt` may corrupt Kotlin incremental state: use `gradlew clean` if phantom unresolved references appear.
- Build must be warning-free; verify locally with `./gradlew --no-daemon :app:assembleRelease` (ephemeral signing) and watch CI after push.
- Land as Conventional Commits; push after each commit.

## File Map

- Create: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/hud/HudModel.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/hud/HudJson.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/hud/HudStore.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/ui/HudElementView.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/ui/HudOverlay.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/ui/HudEditorDialog.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/ui/HudPropertySheet.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/ui/HudPaletteSheet.kt`
- Modify: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/ui/CenterPanel.kt`
- Modify: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/ui/SettingsDialog.kt`
- Modify: `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/MainActivity.kt`
- Modify: `README.md`, `AGENTS.md`

**Shared interfaces (exact names for all tasks):**

- `enum class HudElementType(val label: String, val hasLabel: Boolean, val hasAccent: Boolean)`
- `data class HudElement(val id: String, val type: HudElementType, val x: Float, val y: Float, val scale: Float, val visible: Boolean, val opacity: Float, val textColor: Long, val accentColor: Long, val showLabel: Boolean)`
- `data class HudConfig(val name: String, val elements: List<HudElement>)` + `fun HudConfig.withElements(...): HudConfig`, `fun defaultHudConfig(): HudConfig`, `fun newElementId(type: HudElementType, existing: List<HudElement>): String`
- `data class HudData(...)` + `HudData.DEMO`
- `data class HudParseResult(val config: HudConfig?, val error: String? = null, val skipped: Int = 0)`
- `HudConfig.toJson(): JSONObject`, `parseHudConfig(o: JSONObject): HudParseResult`, `parseHudConfig(s: String): HudParseResult`
- `class HudStore(context: Context)`: `loadActive()/saveActive()/loadEnabled()/saveEnabled()`, `listPresets()/savePreset(name, cfg)/loadPreset(name)/deletePreset(name)`, `exportTo(uri, cfg): String?` (error or null), `importFrom(uri): HudParseResult`
- `@Composable HudElementView(element, data, onBounds: ((id: String, rect: Rect?) -> Unit)?)`
- `@Composable HudOverlay(config, data, modifier)`
- `@Composable HudEditorDialog(config, message, onChange: (HudConfig) -> Unit, onExport: () -> Unit, onImport: () -> Unit, onReset: () -> Unit, onDismiss: () -> Unit)`

---

### Task 1: HUD model + JSON codec + store (`hud/` package)

- [x] `HudModel.kt`: 16 `HudElementType` values (ANGLE, SPEED, FUEL_BAR, FUEL_TEXT, FUEL_CONS, ROUTE, THROTTLE_BAR, BRAKE_BAR, PARK, INDICATOR_LEFT, INDICATOR_RIGHT, HAZARD, ENGINE, LIGHTS, HIGH_BEAM, WIPER) with `label`/`hasLabel`/`hasAccent`; `HudElement` with defaults (text `#E6EDF3`, accent `#34D399`); `HudConfig` with list helpers (update/remove/move indices); `defaultHudConfig()` replicating the classic strip positions; `newElementId()`; `HudData` + `DEMO`.
- [x] `HudJson.kt`: round-trip codec per the schema; clamping; unknown type skip + count; duplicate id regeneration; color codec `#RRGGBB`/`#AARRGGBB` with invalid→default fallback.
- [x] `HudStore.kt`: active config in SharedPreferences key `hud_config` (JSON string, fallback default on parse failure), `hud_enabled` (default true); presets in `filesDir/hud/<safe-name>.json`; SAF export/import via `ContentResolver` streams.
- [x] Local compile check.

### Task 2: Element renderer + drive overlay

- [x] `HudElementView.kt`: per-type rendering (text readouts monospace, horizontal/vertical rounded bars, chips with app icons + blink phase for indicators), all sizes × `scale`, colors/opacity from the element, bounds callback via `onGloballyPositioned`.
- [x] `HudOverlay.kt`: `centerAtFraction` layout modifier (full-size slot, centered placement), z-order = list order, skips invisible elements, no pointer input.
- [x] `CenterPanel.kt`: `hudEnabled` param hides the classic strip; `HUD` header chip (`onHudEditorPress`).
- [x] `MainActivity.kt`: hoisted HUD state + store, per-frame `HudData` build in the existing ticker, overlay host, `resetAll` reset.
- [x] Local compile check.

### Task 3: Editor dialog + sheets + SAF wiring

- [x] `HudEditorDialog.kt`: full-screen dialog, aspect-correct preview canvas, tap-select + drag-move via bounds-map hit-testing (topmost last), top bar (ADD/PRESETS/IMPORT/EXPORT/RESET/DONE), status line, sheet switching.
- [x] `HudPropertySheet.kt`: visible/size/opacity/label controls, color swatches + hex input (text + accent), FRONT/BACK, DELETE.
- [x] `HudPaletteSheet.kt`: add-element palette grid; presets sheet (save-as + load/delete).
- [x] `MainActivity.kt`: `registerForActivityResult` CreateDocument/OpenDocument contracts as properties; export writes current config, import parses and replaces with status message; `SettingsDialog` gets the `hud_enabled` switch.
- [x] Local compile + full clean build (zero warnings).

### Task 4: Docs + release chores

- [x] README: HUD editor section (open, edit, presets, import/export).
- [x] AGENTS.md: `hud/` in the Android bullet; editor entry points; JSON schema pointer.
- [x] Push, watch CI (`android.yml`) to green.

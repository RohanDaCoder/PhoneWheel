# Android Advanced HUD Editor (JSON Configs)

Date: 2026-12-24
Status: Approved design

## Goal

Replace the fixed telemetry readouts in the center panel with a fully
user-customizable HUD overlay: every readout/chip becomes a movable,
resizable, recolorable, hideable element, edited in a dedicated drag-and-drop
editor, with save/load of layouts as JSON (named in-app presets plus
import/export of `.json` files via the system file picker).

## Scope

In scope:

- `HUD` chip in the center-panel header opens a full-screen editor.
- HUD elements (16 types) driven by data the app already receives:
  steering angle, speed, fuel bar/level/consumption, route distance,
  throttle/brake bars, parking brake, left/right indicators, hazard,
  engine, lights, high beam, wipers.
- Per-element properties: position (drag on canvas), size (slider,
  0.4x-3.0x), opacity, visibility, text color, accent/on color, label
  visibility, z-order (front/back), delete, duplicate-safe ids.
- Element palette to add any number of elements (duplicates allowed).
- Editor canvas preview mirrors the real screen aspect ratio with demo
  data; live overlay renders with real link/telemetry data while driving.
- Master `HUD overlay` switch in Settings falls back to the classic
  built-in strip (unchanged code path).
- JSON via `org.json` (no new dependencies), versioned (`hudVersion: 1`):
  - active layout persisted in SharedPreferences, applied on launch;
  - named presets as files in `filesDir/hud/` (save/load/delete/rename
    by delete+save);
  - export/import through SAF (`CreateDocument`/`OpenDocument`,
    `application/json`), tolerant validation (unknown types skipped and
    reported, out-of-range values clamped, duplicate ids regenerated).
- Classic-strip default layout replicates the current readout positions,
  so upgrading users see (roughly) the same HUD until they edit it.

Out of scope:

- Fonts other than the app monospace, images as elements, element
  rotation, element groups/anchoring to panels, per-element scripts or
  value transformations, import of non-JSON formats, landscape-only
  layouts (the app is landscape-locked), cloud sync.

## Non-goals / risk notes

- The overlay draws over the three panels but consumes no touch input in
  drive mode (only the editor canvas is interactive), so button hit areas
  are unchanged.
- Frame-loop cost: the HUD reads a single hoisted `HudData` state updated
  by the existing 16 ms ticker; recomposition is scoped to the overlay.
- `resetAll()` in Settings clears SharedPreferences and therefore also
  resets the HUD to the default layout and enabled state.

## Architecture

### Files

- Create `hud/HudModel.kt` — `HudElementType` (16 enum values with
  labels), `HudElement` (id, type, x, y, scale, visible, opacity,
  `textColor`/`accentColor` as ARGB `Long`, `showLabel`), `HudConfig`
  (name + ordered element list = z-order), `HudData` (per-frame values
  fed to the renderer) with a `DEMO` instance for the editor, default
  config factory. Pure Kotlin + Compose `Color` conversion helpers only.
- Create `hud/HudJson.kt` — `HudConfig.toJson()`, `parseHudConfig(`
  `JSONObject): HudParseResult` (config + skipped-element count + error),
  `parseHudConfig(String)` wrapper, `#RRGGBB`/`#AARRGGBB` color codec.
- Create `hud/HudStore.kt` — SharedPreferences (`hud_config`,
  `hud_enabled`) for the active layout; `filesDir/hud/` preset CRUD
  (list/save/load/delete, filename-safe names); SAF export/import via
  `ContentResolver` streams. Context-only, no Compose types.
- Create `ui/HudElementView.kt` — renders one element for a given
  `HudData`: monospace text readouts, rounded bars (fuel horizontal,
  pedals vertical), status chips with app icons, blink phase for
  indicators. All dimensions multiplied by `element.scale`; colors and
  opacity applied from the element. Reports its on-screen bounds (for
  editor hit-testing) through a callback.
- Create `ui/HudOverlay.kt` — drive-mode overlay: full-size Box, each
  visible element centered at its fractional (x, y) via a
  `centerAtFraction` layout modifier (full-size layout slot + centered
  placement, z-order = list order), no pointer input.
- Create `ui/HudEditorDialog.kt` — full-screen dialog: top bar chips
  (ADD, PRESETS, IMPORT, EXPORT, RESET, DONE), aspect-correct preview
  canvas with tap-select / drag-move (bounds map hit-testing, topmost =
  last in list), status line for import/save results.
- Create `ui/HudPropertySheet.kt` — selected-element editor: visible
  switch, size + opacity sliders, label switch (where applicable),
  text/accent color swatch rows + hex input, front/back layer buttons,
  delete.
- Create `ui/HudPaletteSheet.kt` — add-element palette grid and the
  presets sheet (save-as row + load/delete per preset).
- Modify `ui/CenterPanel.kt` — `hudEnabled` parameter hides the classic
  readout/speed/telemetry strip; `HUD` editor chip in the header row.
- Modify `ui/SettingsDialog.kt` — `hudEnabled` switch.
- Modify `MainActivity.kt` — hoisted HUD state (`hudConfigState`,
  `hudEnabledState`, `showHudEditorState`, editor status message),
  `HudStore` ownership, per-frame `HudData` build in the existing ticker,
  SAF activity-result contracts (registered as properties), overlay
  host, `resetAll` HUD reset.

### Data flow

- Ticker (16 ms, existing) → `hudDataState` (single data class read
  only inside the overlay/element composables → recomposition scope).
- Editor mutates `hudConfigState` live (no apply/discard split); every
  change persists immediately through `HudStore.saveActive` (async
  `apply`). Import replaces the config; export writes the current one.
- Drive overlay and editor canvas share `HudElementView`, so preview and
  live rendering cannot drift.

### JSON schema (`hudVersion: 1`)

```json
{
  "hudVersion": 1,
  "name": "Default",
  "elements": [
    {
      "id": "speed-1",
      "type": "SPEED",
      "x": 0.5, "y": 0.46,
      "scale": 1.0,
      "visible": true,
      "opacity": 1.0,
      "textColor": "#E6EDF3",
      "accentColor": "#34D399",
      "showLabel": true
    }
  ]
}
```

- `type` must match a `HudElementType` name; unknown types are skipped
  and counted in the import result message.
- Colors accept 6 or 8 hex digits (alpha first when 8); invalid values
  fall back to the element-type default.
- `x`/`y` outside `[0,1]`, `scale` outside `[0.4,3]`, `opacity` outside
  `[0.15,1]` are clamped on load.
- Import regenerates duplicate/blank ids.

### Verification

- Local `./gradlew --no-daemon :app:assembleRelease` (ephemeral signing,
  gitignored `local.properties`/`keystore.properties`), zero Kotlin
  warnings; CI `android.yml` green on push.
- On-device (deferred to maintainer): open editor, drag/resize/delete
  elements, save preset, export+delete+import JSON, drive with live HUD.

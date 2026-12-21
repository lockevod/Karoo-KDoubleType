# AGENTS.md — KDouble (karoo-dual)

## Project Overview

KDouble is a **Karoo cycling computer extension** (`com.enderthor.kCustomField`) built on the Hammerhead `karoo-ext` SDK. It registers custom data fields (double, triple, sextuple, rolling, smart climb, climb profile, carousel, bell) that appear on the Karoo ride screen. The app has two surfaces:
- **Extension service** (`KarooCustomFieldExtension`): runs on the Karoo, renders fields as `RemoteViews` via Glance.
- **Config activity** (`MainActivity` → `TabLayout`): Compose UI for the user to configure each field slot.

## Architecture

```
KarooCustomFieldExtension (KarooExtension)
  └─ karooSystem: KarooSystemService        ← connects to Karoo sensor bus
  └─ types: List<DataTypeImpl>
       ├─ CustomDoubleType (×6)             ← horizontal/vertical dual metrics
       ├─ CustomTripleType (×3)             ← three metrics, row (1x3) or column (3x1)
       ├─ CustomRollingType (×3)            ← cycles between up to 3 metrics
       ├─ CustomClimbType (×1)              ← smart climb composite field
       ├─ CustomClimbProfileType (×1)       ← climb / remaining-route elevation profile, graphical (bitmap)
       ├─ CustomPowerHrType (power + hr)    ← graphical power / HR fields (power-one, hr-one), carousel-capable
       ├─ CustomCarouselType (×2)           ← hosts one existing field at a time (tap/auto switch)
       └─ BellActionDataType (×1)           ← tap-to-beep action field
```

Every `DataTypeImpl` implements `startView(context, config, emitter)`:
1. Opens a `CoroutineScope(Dispatchers.IO + Job())`.
2. Combines `context.streamXxxSettings()` + `karooSystem.streamDataFlow(typeId)` into a config state.
3. Calls `GlanceRemoteViews.compose()` to produce `RemoteViews`, then `emitter.updateView(remoteViews)`.
4. Registers cleanup via `emitter.setCancellable { scope.cancel() }` — **preview mode skips cancellation** (see comments in `CustomDoubleTypeBase`).

## Data Flow

```
DataStore ("settings")           KarooSystemService
   streamXxxSettings()              streamDataFlow(typeId)   streamUserProfile()
          │                                │                         │
          └────────────── combine() ───────┘─────────────────────────┘
                                   │
                             GlobalConfigState
                                   │
                        GlanceRemoteViews.compose()
                                   │
                          emitter.updateView(remoteViews)
```

`KarooSystemService.streamDataFlow()` wraps `addConsumer(OnStreamState.StartStreaming)` as a `callbackFlow` — see `Extensions.kt`.

## Settings / Persistence

All config lives in `DataStore<Preferences>` named `"settings"` (defined as `Context.dataStore`):

| Key | Type | Default source |
|-----|------|---------------|
| `generalsettings` | `GeneralSettings` | `defaultGeneralSettings` |
| `doublefieldsettings` | `List<DoubleFieldSettings>` (6 entries, indices 0–5) | `defaultDoubleFieldSettings` |
| `onefieldsettings` | `List<OneFieldSettings>` (3 entries) | `defaultOneFieldSettings` |
| `triplefieldsettings` | `List<TripleFieldSettings>` (3 entries) | `defaultTripleFieldSettings` |
| `climbfieldsettings` | `List<ClimbFieldSettings>` | `defaultClimbFieldSettings` |
| `climbprofilesettings` | `List<ClimbProfileSettings>` (2 entries, strip stored as `KarooAction` enum names) | `defaultClimbProfileSettings` |
| `carouselsettings` | `List<CarouselSettings>` (2 entries) | `defaultCarouselSettings` |
| `powerhrsettings` | `PowerHrSettings` (power + hr) | `PowerHrSettings()` (sanitized on read) |
| `wprimebalancesettings` | `WPrimeBalanceSettings` | `defaultWPrimeBalanceSettings` |

**Always use `jsonWithUnknownKeys`** (defined in `Extensions.kt`) for deserialization to survive schema evolution across versions.

Defaults are pre-encoded JSON strings in `Configdata.kt` (e.g. `val defaultGeneralSettings = Json.encodeToString(GeneralSettings())`).

## Key Patterns

- **Sticky stream state**: `StickyStreamState.process()` in `DataTypeFunctions.kt` caches the last valid `StreamState.Streaming` for 7 seconds to survive brief sensor dropout. `getFieldFlow` dedups AFTER the sticky (per subscription), not on the raw stream, so a repeated `NotAvailable`/`Idle`/`Searching` re-evaluates expiry and an old value cannot freeze; a repeated `Streaming` refreshes the timestamp. Internal stream errors (the `catch` inside the loop) emit `Searching` (unknown), not `NotAvailable` (no data).
- **Cancellation guard**: `@Volatile private var isCancelled` + global `ViewState.setCancelled()` — check before every `emitter.updateView()` call.
- **View update spacing**: karoo-ext 1.1.9 `ViewEmitter.updateView` silently drops (in our process, logging `ViewEmitter: ignoring updateView, too soon`) any update less than 900 ms after the last accepted one — an intended 1 Hz limit — and never resends it, so a dropped final change leaves the field stale. Every base routes `updateView` (seed included) through a per-view `ViewPacer`: it waits, just before the call, only what is missing to reach `Delay.VIEW_UPDATE` (950 ms) since the last accepted update. Steady 1 Hz input never waits (no latency drift); bursts are absorbed by `conflate()` upstream, so the next render shows the latest state. `refreshTime` (`RefreshTime.HALF`/`MID`) now only paces the headwind flow. The SDK compares wall-clock time: a backwards clock jump drops every update until the clock catches up (not fixable from our side).
- **ViewSink seam**: karoo-ext's `ViewEmitter` is final, so it can't be wrapped. Field bases implement `SinkView.startInto(context, config, sink: ViewSink)` (`ViewSink.kt`); `startView` just wraps the emitter in `EmitterSink` and delegates. Any new field base must do the same to be carousel-capable.
- **Climb profile** (`CustomClimbProfileType`, ×1, graphical): views read one service-scoped `OnNavigationState` consumer owned by `KarooCustomFieldExtension` (started in `onCreate`, re-subscribed with backoff on terminal states, cancelled in `onDestroy`) through a `StateFlow` (a state snapshot fed by a live consumer, not a cached data stream), and fall back to "no route" only if that state is still empty after 5 s. The route's elevation polyline is decoded once per route into 100/200 m blocks (`ClimbProfileMath.kt`); reversed routes are reversed into riding order and climbs are re-oriented when their gain is not positive. Position = `routeDistance − DISTANCE_TO_DESTINATION`, trusted only when > 0 and not rejoining (otherwise the last good position is kept and the marker is dimmed). The bitmap (`ClimbProfileRenderer.kt`) is double-buffered and re-rendered only when `ProfileFrameKey` changes; it is never recycled because a pending `RemoteViews` may still parcel it. The slot is split into a data header (grade pill + 3 labelled cells), the bitmap and the metric strip (hidden below 140 px of height); nothing is drawn over the graph. Long windows merge blocks narrower than ~4 px (`mergeBlocks`). On a climb the graph is a moving window (`climbWindow`: up to 2 km, a quarter behind the rider), the ridden part in faded zone colours, and the next sections' grades as coloured boxes over the bottom of the graph (`sectionsAhead`); the shown grade falls back to the route grade (`gradeAt`) when the live one is missing or 0. On a climb = the Karoo streams DISTANCE_TO_TOP > 0 (same rule as KClimb; `currentClimb` finds its span), else a listed climb holding the position. Climbs = the Karoo's plus `detectClimbs` (>= 500 m, >= 30 m gain, >= 3 % avg; the Karoo only lists climbs above its own threshold); for a detected climb "to the top" values come from the profile (`gainBetween`). Graphical fields use the official zone colours with the pastel ones saturated (`graphicZoneColor`), or the Zwift palette when chosen; text uses `BOLD_FONT` ("sans-serif-black" = IBM Plex Bold on the Karoo: FontWeight.Bold maps to SemiBold there, and "sans-serif-condensed" is only an alias of the normal face). Carousel-capable (via `startInto`). Config UI: `screens/ConfClimbProfile.kt` (a card inside the Especiales tab). Known limitation: overlapping routes can lock onto the wrong pass (no GPS projection yet).
- **Coupling engine** (`datatype/coupling/`): `COUPLING` (signed % of HR vs the HR expected for the power; band colour only when personalised and zone colouring is on) is a metric in every field. The core is pure and JVM-tested (`CouplingConfig`, `CouplingFilter`, `PowerClassifier`, `CouplingModel`, `CouplingBands`, `FtpWarnings`, `CouplingEngine`, `CouplingStore`). `CouplingRunner` is service-scoped (started in `onCreate`), runs everything on one serialized dispatcher, and honours reset marker files. **Gating**: the engine runs only while the active ride profile shows Coupling — `couplingNeeded()` (`CouplingNeed.kt`, JVM-tested) checks the profile's `TYPE_EXT::kcustomfield::*` elements against every field setting (double/vertical, sextuple, triple, rolling (2nd/3rd only if active and rotating), climb, climb-profile strip, Power/HR secondaries, carousel views); the settings are read through the DataStore `stream*Settings()` functions. Raw power/HR subscriptions (15 s liveness timeout; resubscribes after 1 s for 3 timeouts, then backs off to 60 s until real data), the 1 s ticker and checkpoints happen only while (RECORDING or PAUSED) and needed; RideState/UserProfile/ActiveRideProfile consumers always stay. `CouplingEngine.onNeeded`: false mid-ride closes the session normally (summary saved at n ≥ 300) and shows no value; true mid-ride opens one as a mid-ride start (filter reset + warm-up). A new field type that can show Coupling must be added to `fieldShowsCoupling`. It publishes through `CouplingHub.snapshot`; fields only read the snapshot. State lives in its own atomic files in `filesDir/coupling` (`models.json`, `models.bak.json`, one `checkpoint-<sessionId>.json` per session), separate from DataStore. Models are kept per indoor/outdoor profile. A ride split by an app restart is two rides for learning. The engine's `ftpWarning` shows as " FTP?" on the Coupling cell label of the Power/HR fields (`couplingLabel`); the value is compact (`couplingText`: "+3%", "~+3%" while calibrating). The status card (`CouplingCard`, shown in the Config tab) reads the store read-only; a reset from it takes effect at the next ride (marker files). A both-files-corrupt start persists `corruptionNoticeAtMs` in `models.json` so the settings card still shows the notice (cleared by a reset or after 7 days). Spec: `docs/superpowers/specs/2026-12-21-coupling-engine-spec.md`.
- **Power / HR fields** (`CustomPowerHrType`, power-one + hr-one, `PowerHrView.kt`): graphical, carousel-capable via `startInto`, configured through `PowerHrSettings` (`powerhrsettings`). Secondary metric choices are `POWER_SECONDARY_OPTIONS` / `HR_SECONDARY_OPTIONS` in `Configdata.kt`.
- **Carousel** (`CustomCarouselType`, ×2): starts one child field at a time through `startInto` with a per-child proxy `ViewSink` (`ChildSlot`); a generation counter drops frames, `onNext` and late `setCancellable` from a stale child. The latest child frame (or, right after a start or switch, that view's last cached frame or its name) is rendered through the carousel's own `ViewPacer`, always nested with plain `RemoteViews.addView` into `res/layout/carousel_frame.xml` under a full-field tap layer (tap anywhere = next view, forward only; none in preview) → `CarouselTapReceiver` (explicit, non-exported broadcast; one cached `PendingIntent` per carousel) → `CarouselState.step()`. **Never nest a Glance-built RemoteViews inside a Glance tree (`AndroidRemoteViews`)**: the host's `RemoteViews.apply` hits the wrong view (`FrameLayout doesn't have method setImageResource`), logs `Extensions: Error in view` and stops the field for good (it stays frozen on its last frame), an in-memory index (lost on process restart, clamped when the list shrinks). Optional auto-advance via `autoTime`. Allowed views are `CAROUSEL_ALLOWED_VIEWS` in `CarouselIndex.kt` (max 4, order kept); Bell and carousels are excluded. Config UI: `screens/ConfCarousel.kt` (a card inside the Especiales tab).
- **Retry pattern**: `.retryWhen { cause, attempt -> delay(…); true }` — max 4 retries with `RETRY_SHORT`/`RETRY_LONG` delays from `Configdata.kt`.
- **Synthetic streams**: `WPRIME_BALANCE`, `VO2MAX`, `FTPG` are computed locally inside `getFieldFlow()`, not streamed from Karoo sensors. State for W′ is held in `WPrimeBalanceState` singleton.
- **External headwind**: Guarded by `generalSettings.isheadwindenabled`; reads from extension id `karoo-headwind`. If disabled, replaced by `flowOf(StreamHeadWindData(0.0, 0.0))`.
- **Extension-field pickers**: the `Dropdown*Field` composables in `TabFunctions.kt` build options from `KarooAction.entries`, `.sortedBy { it.name }` (alphabetical), then filter by `generalSettings` toggles — `isheadwindenabled` (HEADWIND), `iskpowerenabled` (`::kpower::`), `iskghostenabled` (`::kghost::`). KPower/KGhost default ON and filtering is **non-destructive** (the currently-selected action is re-added so it stays visible; no reset). HEADWIND is the exception: it resets to `SPEED` when disabled (a headwind field is broken without the extension).
- **Field size**: `getEffectiveFieldSize(gridSize.second, textSize)` takes the smaller of the grid and text estimates. A full-width slot a third of the screen high reports `grid=(60, 20)`, which is `EXTRA_LARGE` — every layout must accept it (weight-based layouts, no size guard). Triple row cells reuse the horizontal Double's `SingleHorizontalField` (icon above number); L/R pairs pass `fit = false` so `fitNumberToChars` can't cut `47/53` to `47/5`. `trimNumberTo3Chars` drops the fraction when the integer part already fills the space (`1234.5` → `1234`, never `123`).
- **Hide-empty switch**: `hideEmpty` on `DoubleFieldSettings`/`TripleFieldSettings` (default `false`). When set, `isEmptyMetric()` (`EmptyMetric.kt`) hides a metric the Karoo reports as no data, via `visibleIndices()` (Distance Remain / Time to Dest. also count as empty at `0`: without a route the Karoo streams 0, not a missing key — issue #54); never while `Searching`, never in preview, and large slots keep at least 2 metrics. Route metrics have no special sticky path: after a route is cleared they expire through the normal 7 s sticky (see "Sticky stream state"). Run tests with `./gradlew :app:testDebugUnitTest`.
- **L/R dual fields** (`powerField = true`): rendered as a single `left/right` pair. `multipleStreamValues()` in `DataTypeFunctions.kt` reads the pair via `MultiFields` (in `Configdata.kt`): two field keys from one `DataPoint`, or `onlyfirst = true` to derive `right = 100 − left` from a single value (native pedal balance). The view shows `--/--` when the stream is not `Streaming`. (KPower no longer publishes balance/dynamics streams — the Karoo shows those natively for a paired meter — so the only KPower fields consumed here are single-value power streams.)

## Adding a New Metric

1. Add an entry to `KarooAction` enum in `Configdata.kt` — provide `action` (DataType ID), `label`, `icon`, `colorday/night`, `zone`, `convert`, and optionally `powerField = true` for left/right dual values. For a `powerField` metric also add a `MultiFields` entry (the two field keys, or `onlyfirst = true` to derive `right = 100 − left`). KPower/KGhost fields (`::kpower::` / `::kghost::` action IDs) are auto-grouped and gated by the `iskpowerenabled` / `iskghostenabled` toggles — no extra wiring needed.
2. Register in `app/src/main/res/xml/extension_info.xml` with a new `typeId`.
3. Add instance to `KarooCustomFieldExtension.types` list.
4. If the metric is computed (not a native Karoo stream), add a branch in `KarooSystemService.getFieldFlow()` in `DataTypeFunctions.kt`.

## Build & Deploy

```bash
# Build release APK
./gradlew assembleRelease
# Output: app/release/kdouble.apk

# Sideload to Karoo 2
adb install app/release/kdouble.apk

# Karoo 3: share APK link via companion app (no ADB needed)
```

**Mandatory**: reboot the Karoo after install/update.

## Key Files

| File | Purpose |
|------|---------|
| `datatype/Configdata.kt` | All enums, data classes, default settings, timing constants |
| `datatype/DataTypeFunctions.kt` | `getFieldFlow()`, zone coloring, value conversion, W′ model |
| `datatype/CustomDoubleTypeBase.kt` | Base `startView()` for dual-metric fields |
| `datatype/CustomTripleTypeBase.kt` | Base `startView()` for triple-metric fields |
| `datatype/EmptyMetric.kt` | Pure hide-empty rule: `isEmptyMetric`, `visibleIndices` (JVM tests in `app/src/test`) |
| `datatype/CustomRollingTypeBase.kt` | Base `startView()` for cyclic rolling fields |
| `datatype/CustomClimbProfileType.kt` | Climb profile field: navigation consumer, route decode, position/trust logic, frame pipeline |
| `datatype/ClimbProfileMath.kt` | Pure profile math: polyline decode, blocks, window, grade/VAM overlay (JVM tests) |
| `datatype/ClimbProfileRenderer.kt` | Bitmap renderer for the profile (double-buffered) |
| `screens/ConfClimbProfile.kt` | Climb profile config card (in the Especiales tab) |
| `datatype/CustomCarouselType.kt` | Carousel field: child proxy, generation gate, tap overlay, auto-advance |
| `datatype/ViewSink.kt` | `ViewSink` / `EmitterSink` / `SinkView` seam over the final `ViewEmitter` |
| `datatype/CarouselIndex.kt`, `CarouselState.kt` | Pure index/allowed-views logic (JVM tests) and in-memory index state |
| `datatype/CarouselTapReceiver.kt` | Tap entry point: broadcast receiver that steps `CarouselState` |
| `datatype/coupling/*` | Coupling engine: pure core, `CouplingRunner`, `CouplingHub`, `CouplingStore` (JVM tests) |
| `datatype/CouplingMetric.kt` | COUPLING value/colour for generic fields |
| `datatype/CustomPowerHrType.kt`, `PowerHrView.kt` | Graphical power / HR fields |
| `screens/ConfSpecial.kt` | Especiales tab: 2x2 field picker (carousel 1/2, climb, power, HR); also `CouplingCard` (status + reset), placed in the Config tab |
| `screens/ConfCarousel.kt` | Carousel config card (in the Especiales tab) |
| `datatype/CustomDoubleTypeView.kt` | Glance composables for field rendering |
| `Diag.kt` / `FileLogTree.kt` | Opt-in diagnostic file log (see "Logging") |
| `extensions/Extensions.kt` | DataStore stream helpers, `streamDataFlow`, `streamUserProfile` |
| `extensions/Zones.kt` | Zone color lookup (`getZone`), slope/W′ zone definitions |
| `extensions/KarooCustomFieldExtension.kt` | Extension entry point, `types` registry |

## Logging

Timber is used throughout. Debug builds log everything; release builds log `ERROR` only (R8 strips `Timber.v/d/i/w` via `proguard-rules.pro`).

**Diagnostic file log** (opt-in, works in release): General settings → "Log de diagnóstico" (`GeneralSettings.isfilelogging`). `Diag.kt` writes prefixed lines (`BOOT`, `SETTINGS`, `FIELD`, `RAWSTATE`, `STATE`, `HIDE`, `RENDER`, `VALUE`, `SUBEND`, `CRASH`, `COUPLING`, `CAROUSEL` (taps and view switches), `CLIMBPROFILE` (climb/no-climb decision, on change)) straight to `FileLogTree.write` — never through Timber, which R8 strips. Files: `Android/data/com.enderthor.kCustomField/files/logs/` (5 MB per file, last 6, 20 MB total). Off cost is a volatile read per call: never build strings before the `on` check. As a Timber tree it also captures Timber INFO+ that survives R8, including karoo-ext's own instance-tree warnings (e.g. `ViewEmitter: ignoring updateView, too soon`). Stall detection (`RENDER`) uses `RenderTracker`, tested in `app/src/test`.

Timber log prefixes:
- `"DOUBLE ..."` — dual-metric field events
- `"TRIPLE ..."` — triple field events
- `"ROLLING ..."` — rolling field events
- `"CAROUSEL ..."` — carousel field events
- `"CLIMB ..."` — climb field events
- `"CLIMBPROFILE ..."` — climb profile field events
- `"COUPLING ..."` — coupling engine events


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
       ├─ CustomGraphicType (×6)            ← graphic fields (power, hr, powerhr, speed, speeddistance, gears, all "-one"), carousel-capable
       ├─ CustomCarouselType (×2)           ← hosts one existing field at a time (tap/auto switch)
       └─ BellActionDataType (×1)           ← tap-to-beep action field
```

Every `DataTypeImpl` implements `startView(context, config, emitter)`:
1. Opens a `CoroutineScope(fieldDispatcher + Job())` (see "Field dispatcher").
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
| `carouselsettings` | `List<CarouselSettings>` (2 entries; carousel 1 comes with three views) | `defaultCarouselSettings` |
| `powerhrsettings` | `PowerHrSettings` (the six graphic fields) | `PowerHrSettings()` (sanitized on read) |
| `installid` / `updatenoticeday` | plain `String` / `Long`: random tag of the uploaded logs / day of the last update notice; not exported | none |
| `wprimebalancesettings` | `WPrimeBalanceSettings` | `defaultWPrimeBalanceSettings` |

**Always use `jsonWithUnknownKeys`** (defined in `Extensions.kt`) for deserialization to survive schema evolution across versions.

Defaults are pre-encoded JSON strings in `Configdata.kt` (e.g. `val defaultGeneralSettings = Json.encodeToString(GeneralSettings())`).

## Key Patterns

- **Sticky stream state**: `StickyStreamState.process()` in `DataTypeFunctions.kt` caches the last valid `StreamState.Streaming` for 7 seconds to survive brief sensor dropout. `getFieldFlow` dedups AFTER the sticky (per subscription), not on the raw stream, so a repeated `NotAvailable`/`Idle`/`Searching` re-evaluates expiry and an old value cannot freeze; a repeated `Streaming` refreshes the timestamp. Internal stream errors (the `catch` inside the loop) emit `Searching` (unknown), not `NotAvailable` (no data).
- **Cancellation guard**: `@Volatile private var isCancelled` + global `ViewState.setCancelled()` — check before every `emitter.updateView()` call.
- **View update spacing**: karoo-ext 1.1.10 `ViewEmitter.updateView` silently drops (in our process, logging `ViewEmitter: ignoring updateView, too soon`) any update less than 900 ms after the last accepted one — an intended 1 Hz limit — and never resends it, so a dropped final change leaves the field stale. Every base routes `updateView` (seed included) through a per-view `ViewPacer`: it waits, just before the call, only what is missing to reach `Delay.VIEW_UPDATE` (950 ms) since the last accepted update. Steady 1 Hz input never waits (no latency drift); bursts are absorbed by `conflate()` upstream, so the next render shows the latest state; for that, collectors also call `awaitSlot()` AFTER sending: waiting with a frame already taken drew data up to ~1 s old. `refreshTime` (`RefreshTime.HALF`/`MID`) now only paces the headwind flow. The SDK compares wall-clock time: a backwards clock jump drops every update until the clock catches up (not fixable from our side).
- **Hidden pages** (`VisiblePage.kt`): the Karoo keeps the views of every page of the profile started, and drawing them costs its ride app more CPU than us. Every base puts `.whileShown(sink.shown)` before `conflate()`: a field that is not on the page on screen (`ActiveRidePage`) draws once every 10 s (after a 3 s warm-up, so that it does not stay at "--"), and its newest frame at once when the page is shown. Only drawing stops: streams stay collected. Page unknown = everything is drawn; a field repeated on several pages counts as shown when the visible one has it; a carousel's child uses the carousel's `shown`. A new field base must do the same.
- **Field dispatcher** (`fieldDispatcher`, `ViewSink.kt`): every field runs on one shared lane, `Dispatchers.IO.limitedParallelism(1)`, not on plain `Dispatchers.IO`. A sensor value crosses about ten operators and each hop could wake another thread (~19 wake-ups per value measured on a Karoo 3, 60 % of KDouble's CPU). Never block in a field's scope (file, network, `runBlocking`): all fields would wait. `onNext` and `updateView` are synchronous binder calls: use `sink.send(view)`, or Main as the bases do. (The bell, which draws once, stays on `Dispatchers.IO`.) A new field base must use it, without `flowOn(Dispatchers.IO)` in its live path.
- **ViewSink seam**: karoo-ext's `ViewEmitter` is final, so it can't be wrapped. Field bases implement `SinkView.startInto(context, config, sink: ViewSink)` (`ViewSink.kt`); `startView` just wraps the emitter in `EmitterSink` and delegates. Any new field base must do the same to be carousel-capable.
- **Climb profile** (`CustomClimbProfileType`, ×1, graphical): views read one service-scoped `OnNavigationState` consumer owned by `KarooCustomFieldExtension` (started in `onCreate`, re-subscribed with backoff on terminal states, cancelled in `onDestroy`) through a `StateFlow` (a state snapshot fed by a live consumer, not a cached data stream), and fall back to "no route" only if that state is still empty after 5 s. The route's elevation polyline is decoded once per route into 100/200 m blocks (`ClimbProfileMath.kt`); reversed routes are reversed into riding order and climbs are re-oriented when their gain is not positive. Position = our own from GPS (`RouteTracker`, below); without it, `routeDistance − DISTANCE_TO_DESTINATION`, trusted only when > 0 and not rejoining (otherwise the last good position is kept and the marker is dimmed). Off the route, once the Karoo has had a way back for 30 s (rejoin: from then on its numbers run along that way; a short detour ends before), the header's distance and climbing left are the Karoo's, with "~" in front (fainter ink could not be read on a white background; both from the Karoo or both ours; DISTANCE_TO_DESTINATION and ELEVATION_REMAINING go on counting by the road it proposes, seen on the ride of 2026-12-27; the 30 s are kept by the field, `offRouteSince`, because a carousel restarts its views), while the graph stays at the last position on the route. The bitmap (`ClimbProfileRenderer.kt`) is double-buffered and redrawn for each new `ProfileDrawing` (what is displayed, as displayed; equal ones are skipped); it is never recycled because a pending `RemoteViews` may still parcel it. The renderer (a `FieldPainter`, see "Painted fields") draws the whole field, text included. Rows (`climbLayout`): a one-line data header (grade pill + distance and climbing left, no labels; sized to be read while riding), the bitmap and the metric strip (hidden below 140 px of height; cells on their zone colour, `metricZoneColor`, unless `stripZones` is off); nothing is drawn over the graph. Long windows merge blocks narrower than ~4 px (`mergeBlocks`). On a climb the graph is a moving window (`climbWindow`: `climbSectionCount` sections of `blockMeters`, moving by whole sections so only the foot and the top of the climb can cut one), the ridden part in faded zone colours, cut into sections of fixed length anchored to the road (`climbSections`; the Karoo's climb panel also uses 100 m; longer, with their length written, only in `wholeClimbWindow`) with each grade (whole number, large) written by the renderer inside its own section, or over the road where the profile is still too low (no band is reserved for them: it flattened the relief), and a contour line; the shown grade falls back to the route grade (`gradeAt`) when the live one is missing or 0. On a climb = the Karoo streams DISTANCE_TO_TOP > 0 (same rule as KClimb; `currentClimb` finds its span), else a listed climb holding the position; never while the position is unknown (no GPS yet), which shows the route. While rejoining, every Karoo distance (climb starts included) runs along the way back: `rejoinClimb` finds the climb by its top, `routeDistance - (DISTANCE_TO_DESTINATION - DISTANCE_TO_TOP)`, it is drawn whole and without marker unless GPS has the rider on it, and the listed climbs are not updated. If the Karoo reports a climb (distance or elevation to top > 0, KClimb goes by the elevation) that cannot be placed, the header still shows the data to the top. Climbs = the Karoo's plus `detectClimbs` (>= 500 m, >= 30 m gain, >= 4.5 % avg over blocks of >= 4 %, gaps up to 200 m, or 400 m if they still climb >= 2 %; the Karoo only lists climbs above its own threshold); for a detected climb "to the top" values come from the profile (`gainBetween`). Graphical fields use the official zone colours with the pastel ones saturated (`graphicZoneColor`; grades do not, see `slopeColor`), or the Zwift palette when chosen; text uses `BOLD_FONT` ("sans-serif-black" = IBM Plex Bold on the Karoo: FontWeight.Bold maps to SemiBold there, and "sans-serif-condensed" is only an alias of the normal face). Carousel-capable (via `startInto`). Config UI: `screens/ConfClimbProfile.kt` (a card inside the Especiales tab).
- **Route position** (`RouteProgress.kt` pure and JVM-tested, `RouteTracker.kt` streams; the approach of KGhost, copied because KGhost does not publish its position): projects the GPS fix on the route line in a window around the last good position, forward first, foot clipped to the window, only stretches in the rider's direction (<= 45 deg) and <= 40 m away. After 5 moving fixes off the line it searches the whole route and accepts only an unambiguous place, else the Karoo's position if the rider is on the line there, and only after it has advanced with the rider for 200 m (a crossing road does not). A gap without fixes counts as ridden if the metres match. `ridden` keeps the stretches really ridden (route advance compared with the ride distance): a skipped part keeps its colours in the profile until the rider is 1 km of route past it, then it is drawn as ridden (`leftBehind`, drawing only: `routeFraction` uses the real `ridden`). One tracker per service, started by the first climb profile or Speed + distance view, or by a carousel that holds one of them (`ROUTE_VIEWS`: shown late in the ride it had nothing ridden to draw); streams only while a route is loaded; saved every 30 s to `filesDir/route-progress.json` so a restart mid-ride keeps it; cleared when the ride state is Idle. `joinM` (end of the Karoo's `rejoinPolyline`, `WayBack`) tells climbs of the way back from those of the route; where the route passes there twice, the pass that fits DISTANCE_TO_DESTINATION minus what is left of the way back (`rejoinDistance` contradicted its KDoc on a real ride: not used). Joining a loop in its last quarter without having ridden half of what comes before is the way to its start (`approach`): nothing counts until it is placed elsewhere. The route percentage of Speed + distance (`routeFraction`) is ridden / (ridden + unridden road ahead), so skipped parts do not count nor is road already ridden "left"; without fresh GPS only the position comes from the Karoo.
- **Coupling engine** (`datatype/coupling/`): `COUPLING` (signed % of HR vs the HR expected for the power; band colour only when personalised and zone colouring is on) is a metric in every field. The core is pure and JVM-tested (`CouplingConfig`, `CouplingFilter`, `PowerClassifier`, `CouplingModel`, `CouplingBands`, `FtpWarnings`, `CouplingEngine`, `CouplingStore`). `CouplingRunner` is service-scoped (started in `onCreate`), runs everything on one serialized dispatcher, and honours reset marker files. **Gating**: the engine runs only while the active ride profile shows Coupling — `couplingNeeded()` (`CouplingNeed.kt`, JVM-tested) checks the profile's `TYPE_EXT::kcustomfield::*` elements against every field setting (double/vertical, sextuple, triple, rolling (2nd/3rd only if active and rotating), climb, climb-profile strip, Power/HR secondaries, carousel views); the settings are read through the DataStore `stream*Settings()` functions. Raw power/HR subscriptions (15 s liveness timeout; resubscribes after 1 s for 3 timeouts, then backs off to 60 s until real data; Idle, which is how the Karoo reports a power meter while coasting on the road, counts as alive). Coasting (Idle, or under 1 W as the simulator gives it) and pauses up to 120 s make the filter wait and add up as time without pedalling: over 120 s it resets, as after a long pause; samples come back `COAST_BLOCK_S` (60 s) after coasting more than 30 s, `HARD_BLOCK_S` (20 s) after a hard effort, and a value needs 30 valid samples: measured on 5 real rides (spec A.3), where letting the filter fall with 0 W read +13..17 % after each descent. `needed` going false waits 10 s (the ride app lists another profile while it rebuilds its fields), the 1 s ticker and checkpoints happen only while (RECORDING or PAUSED) and needed; RideState/UserProfile/ActiveRideProfile consumers always stay. `CouplingEngine.onNeeded`: false mid-ride closes the session normally (summary saved at n ≥ 300) and shows no value; true mid-ride opens one as a mid-ride start (filter reset + warm-up). A new field type that can show Coupling must be added to `fieldShows` (also used to keep W′ balance integrating during the ride while its view is hidden: `CouplingRunner.keepWPrime`). It publishes through `CouplingHub.snapshot`; fields only read the snapshot, and all of them keep showing a RETAINED value for `RETAIN_S` (3 min), with "~" in front (`estimateMarker`, `couplingText`) and no band colour. State lives in its own atomic files in `filesDir/coupling` (`models.json`, `models.bak.json`, one `checkpoint-<sessionId>.json` per session), separate from DataStore. Models are kept per indoor/outdoor profile. A ride split by an app restart is two rides for learning. The engine's FTP warning shows only in the Conf tab's Coupling card, not in the fields; in the graphic fields the value is compact (`couplingText`: "3%", "~3%" while calibrating). The status card (`CouplingCard`, shown in the Conf tab) reads the store read-only; a reset from it takes effect at the next ride (marker files). A both-files-corrupt start persists `corruptionNoticeAtMs` in `models.json` so the settings card still shows the notice (cleared by a reset or after 7 days). What it is and how it is calculated, for riders: `docs/coupling.md` (keep it in step with `CouplingConfig`). Spec: `docs/superpowers/specs/2026-12-21-coupling-engine-spec.md` (not in git).
- **Glance node count** (`CustomDoubleTypeView.kt`): the ride app inflates the whole RemoteViews again on every update, and each Glance node (Row, Column, Box, Spacer, Text, Image) costs it about 2 ms on a Karoo 3: the side-by-side double took 57 ms with 27 nodes and takes 24 ms with 11. Use a padding instead of a Spacer (`gap()` gives the same pixels: Glance rounds sizes and truncates paddings), no container that only holds one child, and one container per alignment. A container that is "wrap" becomes "fill" when a child fills that dimension. Never emit several sibling roots: Glance stacks them in a Box. Check a layout change by rendering old and new at the real slot sizes (237x167, 474x191...) and comparing screenshots.
- **Unchanged frames** (`SentFrame`, `ViewSink.kt`): the Glance bases send their live frames with `sink.updateChanged(view)`: a frame equal byte for byte (the marshalled RemoteViews, 5-13 KB, 0.3 ms) to the last one sent is not sent, since the ride app would build the same view again. It is still sent every 10 s (`KEEP_MS`): the Karoo picks the day/night colours when it builds the view, and karoo-ext may have dropped the last update. A view with a bitmap (wind arrow) cannot be marshalled and is always sent. Any plain `updateView` (the "--" seed of a restart) forgets the last frame. Inside a carousel nothing is skipped (`ChildSlot` keeps the default). The `number fits its cell` rule: `fittingSp` measures the text against the cell's pixels (`config.viewSize`) and lowers the font, never below 18 sp.
- **Painted fields** (`FieldPainter.kt`): base of the graphical fields' renderers (`ClimbProfileRenderer`, `GraphicRenderer`). Text is drawn, not TextViews (a TextView line wastes ~30 % of its height; drawn digits fill their row and always fit), into two double-buffered layers: `color`, equal in both themes, and `ink` (ALPHA_8: numbers, icons, contour), tinted by the host with the day/night text colour (`PaintedField`) so our process never has to guess the theme. Text on a colour uses `onColor` (white on the dark zones). Full-width fields keep numbers clear of the left edge, which the Karoo's radar lane covers (`radarPx`). Size everything to be read while riding: key digits ~2.5-3 mm or more (300 dpi).
- **Graphic fields** (`CustomGraphicType`, one `Kind` per field; `GraphicView.kt` paints, `GraphicData.kt` has the pure rules): a `GraphicFrame` is one or two `GraphicMain` values with `Gauge`s (zone bar, W′, route progress, gears; speed uses the zone bar with 7 bands around the average, `SPEED_BANDS`/`speedBandMarker`, computed from the tenths shown so that equal-looking frames stay equal) over three secondary metrics. All are configured in `PowerHrSettings` (`powerhrsettings`; the name is historical), options and defaults per field in `Configdata.kt`; cards save through `updatePowerHrSettings`, which merges. Power, Heart rate and Power + HR share one list of secondaries (`POWER_HR_SECONDARY_OPTIONS`: every power and heart rate metric, Coupling, speed, cadence). In every graphic field a secondary with zones (power, heart rate, grade, W′) is drawn on its zone colour (`metricZoneColor`, as the climb profile's strip), unless the field's name is in `plainCells` (a switch per card, on by default); `cellTinted` leaves 0 W / 0 bpm without colour. Grades take one colour everywhere, Glance fields and climb profile included (`slopeColor`, `Zones.kt`): one colour per band of `slopeZones` (`climberColorRes`: green `zone1` below 2 % and down to -3 %, pale green `zone2` to 4.9, then as the Karoo Climber `zone3`, `zone5`, `zone6`, `zone7`, `zone8` from 20 %; no amber `zone4`; read off a Karoo 3 on 2026-12-28, the 20 % limit not seen), then blue, darker from -8 % (`descentBlue`; only two blues, both >= 3:1 against the white and the black background, JVM-tested). Route progress is measured on the route (`routeFraction`: GPS tracker, else the Karoo's remaining distance), never from the ride distance. Without a route (remaining = 0) Speed + distance swaps the route cells (`withoutRoute`). Gears reads the raw `SHIFTING_GEARS` stream (`GEAR_RATIO`): position 1 = small ring / largest sprocket; teeth and count are optional (positions are shown without teeth, and no ratio). `SHIFTING_BATTERY` is a `BatteryStatus` level, not a percentage. `GEAR_RATIO`/`GEAR_BATTERY` are in `GRAPHIC_ONLY_ACTIONS`: hidden from the generic pickers. Gears was never tested with real electronic shifting.
- **Carousel** (`CustomCarouselType`, ×2): starts one child field at a time through `startInto` with a per-child proxy `ViewSink` (`ChildSlot`, `standalone = false`: the child skips its "Searching" frame and start jitter, and its `ViewPacer` is free for the first 1.5 s; get pacers from `sink.newPacer()`); a generation counter drops frames, `onNext` and late `setCancellable` from a stale child. The latest child frame (right after a switch, that view's last cached frame; if it has none, the previous view stays until the child's first frame, held 300 ms so its start-up "--" is not shown: data arrives in 70-190 ms; "Searching ..." only after 2 s without any frame, never the view's name) is rendered through the carousel's own `ViewPacer`, always nested with plain `RemoteViews.addView` into `res/layout/carousel_frame.xml` under a full-field tap layer (tap anywhere = next view, forward only; none in preview) → `CarouselTapReceiver` (explicit broadcast; one cached `PendingIntent` per carousel; exported, so other apps can send the public actions `com.enderthor.kCustomField.CAROUSEL_ONE_NEXT` / `CAROUSEL_TWO_NEXT`, and the same step is offered as the BonusActions `carousel-one-next` / `carousel-two-next`: never rename any of them) → `CarouselState.tap()` (ignored within `TAP_GUARD_MS`, 1.4 s, of the last switch, tap or auto-advance: the new view is not on screen yet). **Never nest a Glance-built RemoteViews inside a Glance tree (`AndroidRemoteViews`)**: the host's `RemoteViews.apply` hits the wrong view (`FrameLayout doesn't have method setImageResource`), logs `Extensions: Error in view` and stops the field for good (it stays frozen on its last frame), an in-memory index (lost on process restart, clamped when the list shrinks). Optional auto-advance via `autoTime` (`isextratime`: the first view stays x3, as in Rolling). Allowed views are `CAROUSEL_ALLOWED_VIEWS` in `CarouselIndex.kt` (max 4, order kept); Bell and carousels are excluded. Config UI: `screens/ConfCarousel.kt` (a card inside the Especiales tab).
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

## Measuring consumption

`tools/karoo_battery.py` (needs `adb`; data in `~/karoo-battery`). `cpu`: live CPU of every app, precise to under one point of a core in 2-3 min, also on the cable; compares with the previous run, so use it before and after a change, on the same page of the same simulated ride. `ab X`: the whole Karoo with and without extension X, which also shows what it makes the ride app and the `appstore` work. CPU, not mA: battery current is too noisy for costs below ~50 mA, and on the cable it is the charger's. Compare only apps in the same compiled state: just after an install Android interprets the code (`cpu` warns).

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
| `datatype/RouteProgress.kt`, `RouteTracker.kt` | Rider's position on the route from GPS and ridden stretches (JVM tests) |
| `datatype/ClimbProfileMath.kt` | Pure profile math: polyline decode, blocks, window, grade/VAM overlay (JVM tests) |
| `datatype/FieldPainter.kt` | Base of the painted fields: bitmaps, text, zone bar, `PaintedField` |
| `datatype/ClimbProfileRenderer.kt` | Painter of the climb profile field |
| `screens/ConfClimbProfile.kt` | Climb profile config card (in the Especiales tab) |
| `datatype/CustomCarouselType.kt` | Carousel field: child proxy, generation gate, tap overlay, auto-advance |
| `datatype/ViewSink.kt` | `ViewSink` / `EmitterSink` / `SinkView` seam over the final `ViewEmitter` |
| `datatype/CarouselIndex.kt`, `CarouselState.kt` | Pure index/allowed-views logic (JVM tests) and in-memory index state |
| `datatype/CarouselTapReceiver.kt` | Tap entry point: broadcast receiver that steps `CarouselState` |
| `datatype/coupling/*` | Coupling engine: pure core, `CouplingRunner`, `CouplingHub`, `CouplingStore` (JVM tests) |
| `datatype/CouplingMetric.kt` | COUPLING value/colour for generic fields |
| `datatype/CustomGraphicType.kt`, `GraphicView.kt`, `GraphicData.kt` | Graphic fields: streams, painter, pure rules (JVM tests) |
| `screens/ConfSpecial.kt` | Especiales tab: field picker (carousel 1/2, climb and the six graphic fields); also `CouplingCard` (status + reset), placed in the Conf tab |
| `screens/ConfCarousel.kt` | Carousel config card (in the Especiales tab) |
| `datatype/CustomDoubleTypeView.kt` | Glance composables for field rendering |
| `Diag.kt` / `FileLogTree.kt` | Opt-in diagnostic file log (see "Logging") |
| `manager/LogReporter.kt`, `LogUploader.kt`, `UpdateChecker.kt` | Log upload (redaction, pieces, manual send) and new-version notice (JVM tests) |
| `extensions/Extensions.kt` | DataStore stream helpers, `streamDataFlow`, `streamUserProfile` |
| `extensions/Zones.kt` | Zone color lookup (`getZone`), slope/W′ zone definitions |
| `extensions/KarooCustomFieldExtension.kt` | Extension entry point, `types` registry |

## Logging

Timber is used throughout. Debug builds log everything; release builds log `ERROR` only (R8 strips `Timber.v/d/i/w` via `proguard-rules.pro`).

**Diagnostic file log** (opt-in, works in release): Conf tab → "Log de diagnóstico" (`GeneralSettings.isfilelogging`). `Diag.kt` writes prefixed lines (`BOOT`, `SETTINGS`, `FIELD`, `RAWSTATE`, `STATE`, `HIDE`, `RENDER`, `VALUE`, `SUBEND`, `CRASH`, `COUPLING`, `CAROUSEL` (taps and view switches), `CLIMBPROFILE` (climb/no-climb decision, on change), `PAGE` (KDouble fields of the page on screen)) straight to `FileLogTree.write` — never through Timber, which R8 strips. Files: `Android/data/com.enderthor.kCustomField/files/logs/` (5 MB per file, last 6, 20 MB total). Off cost is a volatile read per call: never build strings before the `on` check. As a Timber tree it also captures Timber INFO+ that survives R8, including karoo-ext's own instance-tree warnings (e.g. `ViewEmitter: ignoring updateView, too soon`). Stall detection (`RENDER`) uses `RenderTracker`, tested in `app/src/test`.

**Log upload** (`manager/LogReporter.kt`, `LogUploader.kt`; same pattern as KGhost/KPower): whenever `isfilelogging` is on (the Conf tab says so next to the switch; no separate consent flag since 5.1.1), gzipped pieces of <= 60 KB raw every 5 min of ride and at its end, plus `ManualLogSend` (button; all files of the last day with a log). POSTs go to the shared write-only relay (Cloudflare Worker, source in KPower `tools/log-relay`; `ALLOWED_APPS` must include `kdouble`), URL from `calib.relay_url` in `local.properties` -> `BuildConfig.LOG_RELAY_URL`; without it the feature disappears. Never put a bot token in the app. Everything passes `LogReporter.redact`.

**Update notice** (`manager/UpdateChecker.kt`): 45 s after the service starts, reads `app/manifest.json` from `main` through raw.githubusercontent.com (the release URL answers 302, which the Karoo treats as a failure) and dispatches a `SystemNotification` when `latestVersionCode` is higher; waits for Idle, once every 3 days (debug builds: every start). So publish the release BEFORE merging the version bump to `main`.

Timber log prefixes:
- `"DOUBLE ..."` — dual-metric field events
- `"TRIPLE ..."` — triple field events
- `"ROLLING ..."` — rolling field events
- `"CAROUSEL ..."` — carousel field events
- `"CLIMB ..."` — climb field events
- `"CLIMBPROFILE ..."` — climb profile field events
- `"COUPLING ..."` — coupling engine events


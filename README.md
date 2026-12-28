# KDouble Field Extension

KDoubleType allows you to use custom fields with double types (HR, Power, etc.), plus a carousel that shows your fields one at a time, a graphical climb profile, graphical power, heart-rate, speed and gears fields, and a Coupling metric.

<table>
  <tr>
    <td><img src="docs/images/climb-profile.png" width="160" alt="Climb profile field on a climb, with the grade of each section"></td>
    <td><img src="docs/images/route-profile.png" width="160" alt="Climb profile field showing the whole route"></td>
    <td><img src="docs/images/power.png" width="160" alt="Graphic power field with zone and W prime"></td>
    <td><img src="docs/images/heart-rate.png" width="160" alt="Graphic heart rate field with zone and Coupling"></td>
    <td><img src="docs/images/data-page.png" width="160" alt="Data page with Double fields"></td>
  </tr>
  <tr>
    <td align="center">Climb profile</td>
    <td align="center">Whole route</td>
    <td align="center">Power</td>
    <td align="center">Heart rate</td>
    <td align="center">Double fields</td>
  </tr>
</table>

<sub>Recorded on a Karoo 3 with a replayed ride. The left/right balance values are examples.</sub>

## Requirements
- Karoo (tested on latest firmware) with version 1.527 or later
- Tested with Karoo 2 and Karoo 3 in both metric and imperial configurations

## Installation

### Karoo 2 (ADB sideload)
1. Download the APK from the [releases page](https://github.com/lockevod/Karoo-KDoubleType/releases/latest/download/kdouble.apk).
2. Prepare your Karoo for sideloading by following the [step-by-step guide](https://www.dcrainmaker.com/2021/02/how-to-sideload-android-apps-on-your-hammerhead-karoo-1-karoo-2.html) by DC Rainmaker.
3. Install the app using the command `adb install app-release.apk`.

### Karoo 3 (v1.527+)
1. Copy the APK link: `https://github.com/lockevod/Karoo-KDoubleType/releases/latest/download/kdouble.apk`
2. Share it with the Hammerhead companion app.
3. Install the app using the Hammerhead companion app.

**It's mandatory to reboot the Karoo after installation (shutdown and start again).**

## Field Types

| Field | Slots | Description |
|-------|-------|-------------|
| **KDouble** (×3) | 1 slot | Two metrics side by side — horizontal or vertical split |
| **KTriple** (×3) | 1 slot | Three metrics in a row (1×3) or a column (3×1) |
| **KRolling** (×3) | 1 slot | Cycles automatically between up to 3 metrics |
| **KSextuple** (×3) | 1 slot (large) | Six metrics in a 2×3 grid — ideal for a single full-width slot |
| **Smart Climb** (×1) | 1 slot | Adaptive climb field: 4 standard metrics + 1 smart center that switches between start-of-climb / on-climb metrics |
| **Climb profile** | 1 slot | Graphical elevation profile: the climb you are on, or the whole route when off a climb (ridden part in grey), with a configurable metric strip underneath |
| **Graphic fields** (×6) | 1 slot | Power, Heart rate, Power + HR, Speed, Speed + distance and Gears, drawn large, with up to three secondary metrics you choose |
| **Carousel** (×2) | 1 slot | Shows one of your configured fields (Double, Triple, Rolling, Sextuple, Smart Climb, Climb profile or graphic) at a time; tap to switch views |
| **Bell** (×1) | action | Tap-to-buzz action field |

## Instructions

- Add custom fields to your profiles (HR, Power, Speed, etc.).
- **Double fields**: show two metrics horizontally (left/right) or vertically (top/bottom).
- **Triple fields**: show three metrics at once, in a row or in a column. Configure them in the Triple tab; the first one starts with Ascent / Descent / Grade. In a row each metric looks like half of a horizontal Double (icon above the number, both following your alignment setting); in a column the icon sits beside the number, like a vertical Double. Triple fields work in any slot size, including a full-width slot a third of the screen high.
- **Rolling fields**: show one metric at a time and cycle between up to three — configurable interval (5 / 10 / 20 / 30 s). If you pick only one metric it behaves as a static field.
- **Sextuple fields**: show six metrics simultaneously in a compact 2×3 grid. Best used in a full-width or large slot. Up to 3 independent sextuple fields available. ⚠️ Avoid using more than one sextuple field simultaneously in the same profile on low-resource devices.
- **Smart Climb field**: designed for the Karoo map page (1×2 large space). Displays 4 configurable metrics plus a smart center panel that shows a *start-of-climb* metric by default and automatically switches to an *on-climb* metric (e.g. distance-to-top) when a climb is detected. The field respects the reduced slot size inside the Karoo climber screen.
- **Climb profile field**: a graphic of the elevation ahead, coloured by grade like the Grade field. Grades are green below 2 % and on gentle descents, pale green to 5 %, and from there the colours of the Karoo's Climber (yellow to 8 %, salmon to 11 %, orange to 14 %, red to 20 %, purple above), and blue on descents steeper than 3 % (darker from 8 %). On a climb it shows that climb (the Karoo's climbs, plus any stretch of at least 500 m averaging about 5 % or more that the Karoo does not flag); off a climb it shows the whole route with the part you have ridden in grey (optional). If you take a shortcut or join the route further on, the part you skipped keeps its colours until you are 1 km past it, and then turns grey too. If you leave the route, the graph stays where you left it; once the Karoo has been proposing a way back for 30 s, the distance and climbing left in the header are the Karoo's, along that way, and have a "~" in front. On a climb the graph moves with you and is cut into sections of a fixed length, each with its average grade: 8 of them in a full-width slot, about 700 m ahead with 100 m sections or 1.4 km with 200 m. Only when you have left the route and a long climb ahead is drawn whole are they longer, and then their length is written in the corner. Below the graphic is a strip of 3 metrics you choose. It needs a route loaded on the Karoo (it shows "No route" otherwise), and the strip is hidden when the slot is too small. It also works inside a Carousel.

  <img src="docs/images/climb-profile-steep.png" width="240" alt="Climb profile on a 10 % ramp: the part already ridden is faded">

- **Carousel field**: one slot that swaps between up to 4 of the fields you have already configured (Double, Triple, Rolling, Sextuple, Smart Climb, Climb profile, graphic fields), so you can fit more data on the map page. Tap anywhere on the field to show the next view. Optionally it advances by itself every 5–30 s, and the first view can stay 3× longer than the others. Bell and other carousels can't be added.
- **Graphic fields**: large fields made to be read while riding, each with three secondary metrics you pick in the Special tab. Smaller slots show fewer so everything stays readable: two in half-width and low slots, none in a low slot for the two fields with a pair of values. They also work inside a Carousel.
  - **Power** and **Heart rate**: the value and its zone bar (Power also shows W′). **Power + HR** puts both side by side.
  - **Speed**: your speed and how far it is above (green) or below (orange) your average.
  - **Speed + distance**: the same plus the distance and the percentage of the route done (parts you skip do not count). Without a route it shows the lap distance instead.
  - **Gears**: the current gear in teeth with a drawing of the chainrings and cassette, the ratio and the battery level. It needs electronic shifting paired with the Karoo. If your groupset does not report its teeth, it shows the gear positions (F2 R7: front 2, rear 7) and no ratio.
- **Bell field**: emulates a bell sound using the Karoo buzzer. Sound must be enabled on the device.
- **W′ Balance field**: tracks your anaerobic energy reserve in real-time based on power output above Critical Power (CP). During a ride it keeps counting while its field is hidden (another carousel view or page), as long as a KDouble field in your ride profile shows it.

## Configuration

- For **Double** fields, configure left/top and right/bottom metric in the custom configuration tab.
- Horizontal fields round to integers (e.g. speed 12.6 → 13), except the IF field.
- Vertical fields show up to 5 characters (including decimal point for speed and slope).
- Colour zones are based on your Karoo zones. Slope zones use Hammerhead climber zones, or you can switch to Zwift colours.
- Alignment can be set to left, centre, or right, or you can follow the default Karoo profile alignment.
- **Hide metric without data?** (Double and Triple fields, off by default): when the Karoo has no data for a metric (e.g. Distance Remaining with no route loaded) it is hidden and the others use its space. It never hides a sensor that is still searching, and it doesn't apply in the profile editor preview. In large slots at least two metrics always stay visible. If every metric in the field has no data, all are shown as usual.
- **Route cleared:** route metrics (distance remaining, time to destination, ascent remaining) stop showing the old value within about 15 seconds at most after the route is cleared (it no longer stays frozen), whatever the switch above is set to.
- **Rolling fields** — *Extra Time* option: when enabled the first metric gets 3× the display time of the others.
- **Headwind field**: reads data from the [timklge Headwind extension](https://github.com/timklge?tab=repositories). You must install and configure that app separately, and also add its headwind field to the same profile.
- **Show KPower / Show KGhost fields** (Conf tab): toggles whether the KPower (`KPW…`) and KGhost (`Ghost…`) metrics appear in the field pickers. Both default ON; turn one OFF to declutter the pickers if you don't use that extension. Existing configured fields are left untouched.
- **Climb profile**: configure it in the Special tab (climb section). Choose the length of each section (100 m, as the Karoo's own climb view, or 200 m to see twice as far), the 3 strip metrics, whether those with zones (power, heart rate, grade, W′, Coupling) are coloured by zone (on by default), and whether to show the whole route when you are not on a climb.
- **Carousel**: configure it in the Special tab. Pick the views (they are your existing fields, so set those up first; each card lists the metrics in that field). All views of one carousel have the same size, set by the first one: small (Double, Vertical, Triple, Rolling) or large (Sextuple, Smart Climb, Climb profile and the graphic fields) and, if you want, an automatic advance time. Two carousels are available; the first one comes with three views (Climb profile, Speed, Power + HR) so you can see how it works: change them as you like.
- **Sextuple fields** have 6 independently configurable metric slots. Each of the 3 sextuple field instances (One / Two / Three) stores its own configuration.

### W′ Balance Configuration

Configure your W′ Balance parameters in the **W′BAL** tab:

- **Critical Power (CP)**: use your Karoo FTP as CP or set a custom value. CP represents the highest power output you can sustain indefinitely.
- **W′ (W Prime)**: your anaerobic capacity in joules (typically 15,000–25,000 J for trained cyclists).
- **Visual Zones**: enable colour-coded zones (green = high reserve, yellow = moderate, red = low/depleted).
- **Temporal constants**: optimised defaults (τ+ = 546 s recovery, τ− = 316 s depletion) based on scientific research.

### Calculating Your W′ and Critical Power

**Online calculators:**
- [High North Critical Power Calculator](https://www.highnorth.co.uk/articles/critical-power-calculator)
- [Intervals.icu](https://intervals.icu/)
- [PowerLab.icu](https://powerlab.icu/)

**Manual testing:**
- Perform 3-minute and 12-minute all-out efforts on separate days and use the calculators above.
- A 20-minute FTP test result can be used as an approximation for CP.

## Coupling

Coupling tells you how your heart rate compares with what is normal for you at the power you are riding. It is a metric you can pick in any field (and as a secondary metric in the Power, HR and Power + HR graphic fields). It needs a power meter and a heart-rate strap: without either one it shows "--" and learns nothing. It only learns during rides whose ride profile has a field showing Coupling (directly, as a secondary in a graphic field, in the climb-profile strip or inside a Carousel).

- **6 %** (no plus sign, to save room): your heart rate is 6 % above what is normal for you at this power. It is costing you more than usual.
- **−4 %**: 4 % below normal. You are going better than usual.
- **--**: no value yet (the first 3 minutes, no power or heart rate). After a hard effort (10 s above 120 % of FTP) it waits 20 s, and after coasting for more than 30 s it waits 1 minute of pedalling, because heart rate cannot follow that fast; meanwhile the last value stays.
- Heart rate readings more than 5 bpm above the maximum heart rate of your Karoo profile are ignored (a strap misreading), so keep that maximum up to date.
- It learns separately for indoor and outdoor ride profiles, so a trainer session does not distort your road numbers.

In the Power and HR fields the cell shows the full state:

- **3%** on a band-coloured tag (yellow, orange or blue) once it is personalised to you; plain while it is normal.
- **~3%**: still calibrating (the **~** marks an estimate). Until it has learned enough from your rides, it compares you against a starting profile built from your FTP and heart-rate settings. No colour while calibrating.
- In every field, when there is no current value (a hard effort, a descent, a pause) the last one stays for up to 3 minutes with a **~** in front (**~3**): it is not of now.
- If your FTP looks too high or too low compared with your rides, the Coupling section of the Conf tab says so.

In other fields (Double, Triple, Rolling, Sextuple) it shows just the signed number (**3**, **-4**), and **--** when there is no value. The band colour appears only once it is personalised and zone colouring is on for that slot.

How it is calculated, step by step: [docs/coupling.md](docs/coupling.md).

Limitations: heat and deep fatigue also raise heart rate, so a high value is not always a fitness problem. A ride split by an app restart counts as two rides for learning.

## Special tab

The **Special** tab (**Especiales** in Spanish) holds the settings for the Carousel, Climb profile, and all the graphic fields (Power, Heart rate, Power + HR, Speed, Speed + distance, Gears). Tap a button at the top to pick the field; only its settings are shown. The two carousels are picked with a 1 | 2 switch.

The Coupling status (calibrating or personalised, per indoor/outdoor) and its reset for each type (a reset takes effect at the next ride) are in the **Conf** tab, under "Coupling (learning)".

## Changing the carousel view from a button or another app

Besides tapping the field, each carousel can move to its next view:

- **From a controller button**: KDouble publishes the actions *Carousel 1: next view* and *Carousel 2: next view*, for controllers whose buttons the Karoo lets you assign to extension actions (e.g. SRAM AXS).
- **From another app**: send a broadcast to the package `com.enderthor.kCustomField` with the action `com.enderthor.kCustomField.CAROUSEL_ONE_NEXT` or `com.enderthor.kCustomField.CAROUSEL_TWO_NEXT`. No extras or permissions are needed. The sender must set the package (Android does not deliver it otherwise) and list it under `<queries>` in its manifest.

It works once the carousel has been on screen in the ride. As with taps, an order that arrives less than 1.4 s after the last change is ignored.

```kotlin
context.sendBroadcast(Intent("com.enderthor.kCustomField.CAROUSEL_ONE_NEXT").setPackage("com.enderthor.kCustomField"))
```

## Fields from other extensions (KSafe, KGhost & KPower)

If you also have **KSafe**, **KGhost** or **KPower** installed, their live data shows up as extra
metrics you can pick in any KDouble field (Double, Triple, Rolling, Sextuple, Smart Climb). Nothing
to configure here — just select them like any other metric. If the source extension isn't
installed (or its data isn't available yet) the metric simply stays blank (`---`).

All metrics in the pickers are listed in **alphabetical order**, so the extension fields group
together by their prefix (`KPW…` for KPower, `Ghost…` for KGhost). To keep the picker tidy if
you don't use these extensions, the **General** settings tab has **Show KPower Fields** and
**Show KGhost Fields** toggles (both ON by default). Turning one OFF just hides those entries
from the pickers — it does **not** change or remove fields you have already configured.

### KSafe — fueling (carbs, hydration, calories)

Requires the [KSafe](https://github.com/lockevod/Karoo-KSafe) extension with fueling enabled. These
update **only while you are recording a ride**:

| Metric | Shows |
|--------|-------|
| **Carb g/h** | Current carbohydrate burn rate (g/h) |
| **Carb Avg g/h** | Session-average carb burn rate (g/h) |
| **Carbs Burned** | Total carbohydrates burned so far (g) |
| **Carb Deficit** | Carb balance — **positive = you need to eat**, negative = surplus |
| **Hydration** | Fluid deficit — **positive = you need to drink**. Shown in millilitres, switching to **litres** from 1 L (e.g. `3.5L`) |
| **Kcal Rate** | Energy expenditure (kcal/h) |
| **Kcal Total** | Total calories burned so far (kcal) |

### KGhost — gap to your ghost

Requires the [KGhost](https://github.com/lockevod/KGhost) extension with a ghost/target set.

| Metric | Shows |
|--------|-------|
| **Ghost Gap Time** | Time gap to the ghost, formatted **M:SS** (e.g. `1:30`) |
| **Ghost Gap Dist** | Distance gap to the ghost — **metres** under 1 km (`850m`), **km** above (`1.2k`) |

The gap is **signed: positive = you are ahead of the ghost, negative = behind** (e.g. `-1:30`,
`-850m`). The `M:SS` / `m`·`k` formatting also makes it obvious at a glance whether a field is
the time or the distance gap.

When your position is briefly uncertain (a GPS dropout, or while you are off-route) KGhost
reports the gap as an **estimate**. Because the field can't recolour just the number, an
estimated value is prefixed with a tilde — e.g. `~-1:30` means *about 1:30 behind, estimated*.

### KPower — power

Requires the [KPower](https://github.com/lockevod/Karoo-Power_Extension) extension. The
**estimated** fields work without any meter (KPower's physical model). The **real meter** fields
only update while a power meter is enabled in KPower **and** you are recording a ride. Power
fields are coloured by your Karoo power zones.

All KPower metrics are prefixed **`KPW`**. Fields marked **`Est`** come from KPower's estimated
model (no meter needed); everything else (`KPW Pwr`, `KPW NP`, …) comes from the **real ANT+
meter**.

| Metric | Shows |
|--------|-------|
| **KPW Est Pwr** | Estimated power, instant (W) |
| **KPW Est Pwr 3s** | Estimated power, 3 s smoothed (W) |
| **KPW Est NP** | Estimated normalized power (W) |
| **KPW Pwr** | Real meter power, instant (W) |
| **KPW Pwr 3s** | Real meter power, 3 s smoothed (W) |
| **KPW NP** | Real meter normalized power (W) |

> **Torque, balance, torque effectiveness and pedal smoothness are no longer listed.** KPower no
> longer publishes streams for these — the Karoo shows them natively for a paired meter (torque,
> average/max torque, L/R pedal balance, torque effectiveness, pedal smoothness), and KPower still
> writes them to the FIT. Use the Karoo's own native fields for those metrics.

## Diagnostic log

If something looks wrong (a field that freezes or goes blank, a metric that hides when it shouldn't, a value that doesn't match the Karoo's own field), you can record a diagnostic log and send it to the developer.

- Turn on **Diagnostic log** at the bottom of the **Conf** tab and press **Save**. It is off by default.
- Ride as usual. The log is written to `Android/data/com.enderthor.kCustomField/files/logs/` on the Karoo. You can also copy it with `adb pull` or a file manager.
- While the switch is on, the log is also sent to the developer every few minutes during the ride and when it ends (it needs Wi-Fi or the Hammerhead Companion app connected). **Send the last log now** sends it by hand, for example if you rode without the phone. It goes through a write-only relay to the developer's private chat, tagged only with a random code shown on that screen: quote it when you report a problem.
- It records which fields are on screen and how they are configured, the state of each metric (streaming / searching / no data), what the hide-empty switch decided, fields that stopped updating, and a sample of raw and converted values every few minutes. Location (latitude/longitude) is never written, and coordinates, route or profile names and file paths that an error message might quote are removed before sending.
- Files are capped (5 MB each, the last 6 kept, 20 MB in total). With the switch off it costs essentially nothing. Turn it off again when you are done.
- Importing a backup does not change this switch.

## Update notice

After the Karoo starts, KDouble checks whether a newer version has been published and, if so, shows a Karoo notification: never during a ride and at most once every 3 days. You can turn it off under **Updates** in the **Conf** tab.

## Known Bugs / Limitations

- The maximum number of digits in a horizontal field is 3 — avoid combining two metrics that both need 3 digits.
- Not all field combinations have been tested. Please report any display or rounding issues.
- Using many fields simultaneously (especially Rolling + Headwind on a Karoo 2) can cause performance issues. Use with care.
- The Hammerhead extension API occasionally causes fields to disappear randomly. If a field goes blank: switch your ride profile, force-stop the ride app, or reboot the Karoo. This is a known SDK issue being discussed with Hammerhead.
- Climb profile and route percentage: your place on the route comes from the GPS. Where a route passes twice along the same road it follows the pass you are riding, but with poor GPS or repeated laps it can still pick the wrong one. If you start a loop near its end, the percentage stays at 0 until you reach the start.
- Karoo 2 has limited resources. Be careful when combining multiple custom fields, rolling fields, and other extensions in the same profile.

## Credits

- Made possible by the generous usage terms of [timklge](https://github.com/timklge?tab=repositories) (Apache 2.0). Parts of his code are used in this extension.
- Thanks to [valterc](https://github.com/valterc) for the great ki2 app — colour definitions are based on his work.
- Thanks to [kleinkm](https://github.com/kleinkm) for the inspiration and contributions around the Sextuple field.
- Thanks to vinapp for sharing code and collaboration.
- Thanks to Hammerhead for the Karoo platform and SDK.
- Thanks to DC Rainmaker for the sideloading guide.
- Thanks to Boxicons and iconduck.com for icons.
- KDouble does **not** share any personal data. Only if you turn on the diagnostic log is that log sent to the developer (see [Diagnostic log](#diagnostic-log)).

## Links

- [Latest APK](https://github.com/lockevod/Karoo-KDoubleType/releases/latest/download/kdouble.apk)
- [karoo-ext SDK source](https://github.com/hammerheadnav/karoo-ext)

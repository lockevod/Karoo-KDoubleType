# Coupling: what it is and how it is calculated

Coupling tells you how your heart rate compares with the heart rate that is normal **for you** at the power you
are riding. `4` means your heart rate is 4 % above your normal for this power (it is costing you more than
usual); `-3` means 3 % below (you are going better than usual).

It needs a power meter and a heart rate strap. The code is in
`app/src/main/kotlin/com/enderthor/kCustomField/datatype/coupling/`; every number below is a constant in
`CouplingConfig.kt`.

## The idea

Heart rate follows power, but late: it takes a minute or two to settle after the effort changes. So Coupling
does not compare heart rate with the power of this second. It compares it with an **effective power**: the
power smoothed and delayed the way heart rate is. Then it looks up the heart rate you normally have at that
effective power and shows the difference in percent.

```
coupling = heart rate / expected heart rate(effective power) − 1
```

## Step by step

Everything runs once per second while the ride is recording.

### 1. Effective power

The power of 3 seconds ago goes through a smoothing filter that rises faster than it falls, as heart rate does:

```
x   = power 3 s ago
tau = 60 s if x is above the effective power, 120 s if below
effective power += (x − effective power) / tau
```

At the start of a ride it begins at 0 W.

### 2. Expected heart rate

A straight line: `expected heart rate = a + b × effective power`.

**Until it knows you (calibrating)** the line comes from your Karoo profile:

- threshold heart rate = top of your zone 4 if you have 5 heart rate zones (kept between 80 % and 95 % of your
  maximum), else 92 % of your maximum heart rate;
- the line passes through (25 % of FTP, 55 % of threshold heart rate) with slope
  `b = (max heart rate − 55 % of threshold) / (1.35 × 75 % of FTP)`.

**Once it knows you (personal)** the line is learned from your last 10 rides of the same kind (indoor and
outdoor are kept apart):

- each ride keeps a summary of its (effective power, heart rate) pairs, taken while the effective power was at
  least 30 % of FTP;
- a recent ride weighs more: each older ride counts 0.8 times the one after it, and a ride loses weight with age
  (to about a third after 90 days). One ride never counts for more than an hour of samples;
- the slope comes from the rides with enough variety of power (at least 2 of them); if the result is not
  plausible, the slope of the profile line is used;
- the height of the line is the weighted average of the rides.

It turns personal with at least 2 rides and 30 minutes of samples. If the learned line is not believable
(heart rate at half FTP barely above resting, or at FTP above your maximum + 5), it is rejected and the profile
line is used until better rides arrive.

A ride is saved for learning when it ends, if it has at least 5 minutes of samples.

### 3. Which seconds count

The comparison only holds while the effort is reasonably steady. A second gives a sample only when all of this
is true:

| Condition | Why |
|---|---|
| The ride is recording | |
| At least 3 minutes since Coupling started on this ride | heart rate is still settling |
| You are pedalling (1 W or more) and the power is fresh (3 s) | there is nothing to compare when coasting |
| Heart rate is fresh and between 40 and your maximum + 5 | above that the strap is misreading |
| Effective power is at least 40 % of FTP | below that heart rate depends on other things |
| At least 60 s of pedalling after more than 30 s without it | heart rate has not come back up yet |
| At least 20 s after the last hard effort (10 s averaging above 120 % of FTP) | heart rate has not caught up yet |
| At least 90 s after a restart of the filter (see below) | |

Outdoors, a power value repeated exactly for 10 seconds is taken as a frozen meter, not as data.

**While you do not pedal** (coasting, or a pause of up to 2 minutes) the effective power waits where it was.
Coasting can arrive as "0 W" or as an idle sensor; both are treated the same.

**The filter restarts** (effective power = the average of the next 30 s of pedalling) when it no longer means
anything: after more than 2 minutes without pedalling (coasting and pauses add up), after the power meter was
lost for more than 30 s, or when Coupling starts with the ride already in progress.

### 4. The number on screen

The average of the samples of the last 2 minutes, as a whole percent. It is shown when there are at least 30
samples in those 2 minutes and the last one is at most 5 s old.

When that stops being true (a hard effort, a descent, a pause), the last value stays for 3 minutes with a `~`
in front, because it is not of now. After that the field shows `--`.

### 5. Colours

Only when the line is personal. `S` is how much your ride-average Coupling normally varies from ride to ride
(5 % until there are 5 rides to measure it; never less than 3 %):

| Value | Colour |
|---|---|
| above `2 × S` | orange: clearly harder than usual |
| above `S` | yellow: a bit harder than usual |
| below `−S` | blue: better than usual |
| otherwise | none |

### 6. FTP hints

Because everything is relative to FTP, the Conf tab warns when your rides contradict it:

- **FTP looks too low**: 95 % of your best 20 minutes of a ride is more than 5 % above your FTP.
- **FTP looks too high**: in 3 rides in a row (of more than 20 minutes), over 70 % of the pedalling time was
  spent with the effective power below 40 % of FTP.

## Where the numbers come from

The times above were measured on real rides, each compared with its own steady stretches (the reading has a
noise of about ±3 points):

- Letting the effective power fall while coasting read 13 to 17 % too high for 2 minutes after every descent;
  with the power waiting, the reading is back within its noise 60 s after pedalling again (at once after less
  than 30 s of coasting).
- Right after a hard effort the reading is about 5 % too low. Over the 2-minute average, waiting 20 s gives
  the same error as waiting 45 or 75 s, and a value much more of the time.
- With these rules a value is live for 57 to 86 % of the pedalling time on 8 rides of 2026 (about 30 to 50 %
  with the first version).

## Limits

- Heat, fatigue, altitude, caffeine or illness also raise heart rate: a high value is not always a fitness
  problem.
- It depends on the FTP and the maximum heart rate of your Karoo profile. Keep them up to date.
- Indoor and outdoor rides learn separately. A ride cut in two by a restart of the app counts as two.
- It only runs, and only learns, on rides whose ride profile shows Coupling somewhere.

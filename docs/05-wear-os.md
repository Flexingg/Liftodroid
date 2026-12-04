# 5 · LiftoDroid for Wear OS

Run a Liftosaur workout from the watch alone. Built for a Pixel Watch with LTE: no phone in the gym, nothing to
pull out of a pocket between sets. Heart rate and calories are recorded the whole time and the session lands in
Health Connect with one segment per set.

> Same rule as the phone app: **report what the lifter did; the server decides what it means.** The watch runs the
> exact same engine (`:core`) as the phone: the Liftosaur REST client, the Room outbox, the merge rules and the
> set-flow state machine. It never runs Liftoscript or progression.

## Modules

```
:core   shared engine, no UI     data/remote (API + DTOs) · data/WorkoutRepository + WorkoutMerge (outbox)
                                 data/local (Room, KeyCipher) · domain (Weight, plates, rest, program days)
                                 ui/workout/SetFlow (state machine) · health (HealthWorkout, HealthConnectWriter)
                                 wearsync/WearPaths (Data Layer contract)
:app    phone app                + wear/WatchBridge, WatchListenerService, HealthPermissionActivity
:wear   watch app                ui (Compose for Wear OS, Material 3 Expressive) · session · health · data
```

The packages in `:core` are the ones they had in `:app`, so moving them changed no imports.

## How it works on the watch

| Concern | How |
|---|---|
| Network | Straight to `liftosaur.com` over LTE / Wi-Fi (`standalone = true`). The phone is never required. |
| API key | Published by the phone app as a Data Layer item (encrypted, scoped to the app's signing key), so the watch is set up with no typing. Fallback: type it on the watch (Settings → API in Liftosaur). Stored AES-GCM encrypted with a Keystore key, as on the phone. |
| Dead zones | Every tap is a Room transaction (snapshot + outbox row). The drain runs in-process right away, and a WorkManager job with a `CONNECTED` constraint is the safety net. Starting with no signal works from the cached `GET /workout/next`. |
| Heart rate & calories | A Health Services `ExerciseClient` session (`STRENGTH_TRAINING`) for the whole workout. Samples are saved to Room as they arrive, so a process restart loses nothing. |
| Screen off | `WorkoutService` (foreground, type `health`) keeps the session attached, buzzes 3-2-1 and "rest over" with a partial wake lock for just the countdown, then lights the screen for the next set. |
| Getting back | An Ongoing Activity: the workout chip on the watch face and in Recents, with a live rest countdown. |
| Always-on | The app stays up in ambient mode; rest shows "until 10:42" instead of animating. |
| Health Connect | On finish the watch builds a `HealthWorkout` (session, set timeline, HR samples, kcal). If the watch has Health Connect it writes it directly; otherwise (most watches) it goes to the phone as a Data Layer item (HR as an Asset, so long sessions don't hit the 100 KB limit), delivered whenever the phone is reachable, even through the cloud. The phone writes it and deletes the item. |

### What lands in Health Connect

* `ExerciseSessionRecord`: `EXERCISE_TYPE_STRENGTH_TRAINING`, titled with the day and program. One
  `ExerciseSegment` per set, mapped to Health Connect's lift (squat, bench press, deadlift, curls, pull-ups, rows,
  lunges and so on; anything else is `WEIGHTLIFTING`) with its **repetitions**, and a `REST` segment between sets. Notes
  list every set ("Squat: 100 kg × 5, 100 kg × 5 (warm-up 60 kg × 5)").
* `HeartRateRecord`s with every sample (10-minute chunks).
* `TotalCaloriesBurnedRecord` for the session.
* `StepsRecord`: steps taken during the session (Health Services `STEPS_TOTAL`, when the watch supports it).
* `PowerRecord`s: each rep's mean concentric power, load × g × bar speed, at the moment the rep ended (from the watch's
  or the phone's rep counter; loaded sets only).
* `PlannedExerciseSessionRecord`, linked from the session (`plannedExerciseSessionId`): one block per lift, one step
  per set with its reps (or hold time), **weight**, RPE and AMRAP: the only place Health Connect keeps the weight you
  lifted. Written when Health Connect supports planned exercise.

Steps, power and planned exercise are optional permissions: whatever isn't granted is skipped, the rest is written.
If Health Connect refuses one of those extras, the session, heart rate and calories are saved on their own.

**Every set, however it was logged.** The finished workout itself says which sets go in (`WorkoutMeta.sets`, the
watch's completed targets): sets logged by an NFC tag, a headphone gesture, "+ Set", or on the other device all count.
Each keeps the times and rep speeds of whichever device timed it; untimed ones are spread between their timed
neighbours (`HealthMerge.fillTimes`). Quick (ad-hoc) workouts are written too. A workout started on the phone starts
heart-rate tracking on the watch as soon as the watch picks it up, so its record has heart rate even if the watch app
is never opened.

**Seeing it work.** Settings → Display & integrations → Health Connect lists the last workouts written: saved (with how
many sets, heart-rate readings, calories, steps and reps with power went in), waiting for permission or for Health
Connect (with Allow / Try again), or the error Health Connect gave. Waiting workouts are retried whenever the app
starts. The write path is tested against Google's fake Health Connect (`connect-testing`): everything lands, a rewrite
replaces instead of duplicating, optional permissions can be left out.

**Every workout, from either device, merged.** The phone writes workouts done on the phone alone too. The phone is
the merge point (`PhoneHealth`, `HealthMerge`): its own sets (with rep speeds and times), the watch's copy (sets, heart
rate, calories, steps, which the watch now always hands over, even after saving it itself) and the watch's session
digest, combined set by set by Liftosaur set id. Pieces arrive at different times, so it rewrites the workout as each
one lands; every record's `clientRecordVersion` is when that copy was built, so Health Connect keeps the newest,
fullest one. Without permission (or before Health Connect is installed) workouts wait and are written once it's
allowed; turning the setting on asks right away.

Every record's `clientRecordId` is `liftodroid-<startTime>-<kind>`, so a retried delivery replaces instead of
duplicating. Set times: the end is when the set was logged; the start is estimated (about 4 s a rep plus unracking,
never before the previous set ended).

Phone side: the first watch workout that arrives without permission posts a notification; tapping it asks for the
three write permissions and saves everything that was waiting.

## Interaction design

The watch screen is small and your hands are busy, so every screen has **one obvious main action** at the bottom
edge (Material 3's `EdgeButton`), and that action also answers the **double pinch** (Wear OS 7's one-handed primary
gesture, Pixel Watch 3 and newer, `Modifier.oneHandedGesture`):

| Screen | Main action (tap or double pinch) |
|---|---|
| Up next | Start workout |
| Set card | Done: log the set as shown |
| Timed set | Start hold → Stop |
| Rest | Skip rest |
| All sets done / Finish? | Finish |
| Summary | Done |

Discard is the one action deliberately **not** on the gesture.

During a workout the double pinch always means "the set card's action" (log the set, skip rest, stop the hold, or
finish), wherever you are. The card's button holds the gesture while it's on screen; a catch-all on the whole pager
covers every other moment (mid-swipe, while the card morphs, on the side pages) and swipes back to the set card.
Without it Wear OS falls back to scrolling the pager. While the card morphs, only the incoming card may answer, so
a pinch can never log the next set by accident.

### Staying fast

* Nothing ticks at the top of the tree. The workout state is recomputed off the main thread, only when the workout,
  the card's inputs, settings or the rest deadline change. Countdowns tick inside the few composables that draw
  them (the rest ring redraws at 5 Hz without recomposing; numerals recompose once a second).
* Heart rate is read inside the chips that show it, so a new reading redraws a chip, not the screen.
* The foreground service builds its notification off the main thread and re-posts it only when what it shows
  changes.
* Releases ship the watch as an optimized (R8, non-debuggable) build: a debuggable Compose app is several times
  slower, which a watch feels.

### Two double-pinch modes (Settings → Double pinch)

* **Next set / skip rest** (default): the pinch does the set card's action. The wrist counts reps automatically
  while a set is on the card.
* **Start / stop set**: a whole set without touching the watch. Pinch 1 arms counting; after the **start delay**
  (0–15 s, time to get to the bar; the screen counts down "Get set… 3") a double buzz says go. Pinch 2 stops
  counting with a long buzz and drops the last **trim** seconds (0–15 s: re-racking, the pinch itself) before the
  reps are counted. Pinch 3 logs the set. During rest a pinch still skips it. The sensors only run between start
  and stop. Tapping Done logs at any point, as always.

### Pages during a workout

```
 ← swipe                         opens here                            swipe →
┌──────────────────┐  ┌────────────────────────────────┐  ┌──────────────────┐
│     32:10        │  │      ( Set 2 of 5 )            │  │   Exercises      │
│  14 of 22 sets   │  │        Squat                   │  │ ◔ Squat   2/5    │
│ ┌──────┐┌──────┐ │  │   ┌─────┐                      │  │ ○ Bench   0/5    │
│ │♥ 128 ││🔥 212│ │  │   │ 225 │ ×   5                │  │ ○ Row     0/3    │
│ └──────┘└──────┘ │  │   │ lb  │    reps              │  │                  │
│ [Finish workout] │  │   └─────┘                      │  │                  │
│ [Synced       ]  │  │   45 · 45 /side   ♥ 128        │  │                  │
│ [Settings     ]  │  │        ╭────────╮              │  │                  │
│ [Discard      ]  │  │        │ ✓ Done │              │  │                  │
└──────────────────┘  └────────┴────────┴──────────────┘  └──────────────────┘
```

**The set card: tap a value, turn the crown.** Weight and reps are prefilled from the program, so logging a set as
prescribed is one press (or one double pinch). To change something, tap the value (it gets a filled, outlined
container: that's what the crown changes now) and turn the crown; each detent is a haptic tick (reps ±1, weight ±
2.5 kg / 5 lb, RPE ±0.5). Unilateral sets, RPE and prompted variables appear as extra values on the same card,
selected the same way. Reps are selected by default because they're what changes most.

**Rest** is a ring around the bezel counting down in a calm teal (so the state reads from across the rack), the time,
−15s / +15s, and what's next ("Next · Bench Press, 185 lb × 5"). The crown adds or removes 15 s.

**Exercise list** (right page): each exercise with a progress ring; tap one for its sets. Tap a set to do it next,
tap a logged set to fix it (no rest starts), long-press a logged set to undo it. "+ Set" and "+ Warm" add one shaped
like the last.

**Colours** follow the watch's dynamic theme (Wear OS 6+) like the system apps; states keep fixed hues: rest teal,
warm-ups amber, records gold, heart rate red, done green.

## Build

```bash
./gradlew :wear:assembleDebug          # → wear/build/outputs/apk/debug/wear-debug.apk
./gradlew :wear:testDebugUnitTest      # state, timeline, round-screen renders (Robolectric)
./gradlew :core:testDebugUnitTest      # Health Connect records & segment mapping
```

Install on the watch with `adb -s <watch> install wear-debug.apk` (Wi-Fi debugging: Settings → Developer options →
Wireless debugging on the watch). The watch app shares the phone app's applicationId and signing key, which is what
lets them talk over the Data Layer.

To try the double pinch without a hand: `adb shell cmd IWearGestureService gesture DoublePinch` (the screen must be on).

## Companion mode (phone + watch together)

Off by default; turn it on in the phone app (Settings → Watch companion). Each app still works entirely on its own;
together they share one live workout:

* **One owner per workout.** The device that started it keeps its outbox and syncs it to Liftosaur. It publishes
  the live state (`/liftodroid/live/<phone|watch>` DataItem); the other device mirrors it into its own repository.
* **Taps travel to the owner.** On the mirroring device every action (log, undo, add a set, rest −/+/skip, finish,
  discard, extra warm-ups) is shown at once and sent as a `CompanionCommand` (MessageClient `/liftodroid/cmd`). The
  owner carries it out through its normal outbox, so nothing is logged twice. If the owner can't be reached the
  mirroring device takes the workout over (its taps go to its own outbox from then on).
* **Who buzzes:** a phone setting (watch only, the default; phone only; both). Apart, each device buzzes as usual.
* **Settings:** units and auto-start rest follow the phone.
* **History:** the phone hands the watch its Liftosaur history (an Asset), so "last time" and bests work without LTE.
* **Notifications:** a workout started on the other device offers "follow it here". If the phone finishes a workout
  the watch mirrored, the watch still saves its heart-rate session to Health Connect and shows its summary.

### Live view on the phone

With the watch connected, the heart-monitor button in the workout header opens **Live**: the phone as a second
screen while the watch is on your wrist (portrait, or split in two in landscape for a phone propped on the rack).

* The set you're on (or the rest ring with the next set, +30 s and Skip), and the reps the watch is counting.
* Heart rate for the whole workout, coloured by zone (from Settings → Watch companion → Max heart rate) with rest
  periods shaded, and how far it has come down since the rest started.
* The current set's bar-speed trace, a bar per rep (amber once it has slowed 20 % off the best) and the loss.

* **Up next**: a slim bar under the set card with the set after it (during rest, the ring shows it instead).

**Show on another screen** (the cast button on Live):

* *Any screen on this Wi-Fi*: the phone runs a tiny read-only web server (`LiveCastServer`, port 8765) and shows a
  link and a QR code. Open it in a smart TV's, tablet's or laptop's browser: the same Live view (`assets/live.html`),
  laid out for landscape or portrait, refreshing every second from `/state` (a `Board` as JSON). The link carries a
  random key that `/state` requires, so others on a shared gym network can't look in. It keeps running with the
  phone in your pocket (and keeps the watch streaming) until you stop it or the workout ends.
* *Chromecast or smart TV*: opens Android's Cast to mirror the phone screen (turn it sideways for the TV layout).
  A native Chromecast receiver would need a Cast app id registered with Google, so mirroring is the way for now.

**Following the watch live.** If the phone already had the watch's workout (picked up from Liftosaur when the app
opened), it used to ignore the watch's live updates and only catch up at the next sync, so it fell behind until you
reopened the app. Now the same workout (same start time, nothing of the phone's own waiting to upload) turns into a
live mirror, and taps on the phone go to the watch.

The watch streams only while Live is open: the phone sends `/liftodroid/telemetry-sub` every 20 s and the watch
answers with one small `LiveFrame` a second (`/liftodroid/telemetry`: heart rate, calories, the set's reps and the
new trace points), stopping 45 s after the last request. The screen stays on while Live is showing.

### The watch as the phone counter's wrist sensor

The phone's rep counter (Settings → Sensors) has a head lane (AirPods) and a wrist lane (until now a Garmin over
BLE). With companion mode on, the LiftoDroid watch fills the wrist lane: while the counter is running the phone asks
for motion (`/liftodroid/wrist-sub`, every 5 s) and the watch answers with a `WristBatch` five times a second
(`/liftodroid/wrist`): world-frame vertical acceleration plus forearm pitch and roll at 50 Hz, worked out on the
watch from its rotation vector, and its heart rate. It stops 12 s after the last request.

* AirPods and watch count together, as with a Garmin: the counter picks (and learns) the better signal per lift,
  and the wrist's flick/twist gestures start and stop sets when Gesture sensor is Watch or Either.
* If a Garmin is connected too, the LiftoDroid watch wins the wrist lane while it's streaming.
* **Shared learning:** what either counter learns about a lift's wrist signals (`ble:*` channels of
  `ExerciseMotionModel`) is sent to the other (`/liftodroid/model`); each keeps the better-trained version of every
  channel (`MotionModelSync`), and its own choice of channel and history.

### Session report

After a workout the phone's summary offers a **Session report** (when anything was measured):

* **Highlights**: each lift's fastest rep, the max its load–speed line points to, slowdown across sets at the same
  weight, heart rate, and recovery. "Copy highlights" puts them on the clipboard for your notes.
* **Heart rate** over the workout with every set shaded, and time in each zone (Settings → Watch companion → Max heart rate).
* **Per lift**: every set with a bar per rep (amber once 20 % slower than the set's best), the best speed, velocity
  loss, peak heart rate during the set and how far it fell in the first minute of the rest after it.
* **Load and speed**: a line through each set's first-rep speed against its load, and where it reaches the lift's
  minimum velocity (squat 0.30, bench 0.17, deadlift 0.15 m/s…): an estimated one-rep max, rounded to 2.5 kg / 5 lb.

Where it comes from: each device keeps the sets logged on it (`SetTrace`: when, and each rep's speed from its
counter). When the workout ends the watch puts a `SessionDigest` (its heart rate every 5 s and its sets) in the Data
Layer (`/liftodroid/digest/<start>`), so it reaches the phone even if they were apart; the report fills in when it
lands. A workout finished on the watch now also shows its summary on the phone, with a notification.

The protocol lives in `:core` (`wearsync/Companion.kt`, `CompanionLink.kt`), shared by both apps; the mirror and
forwarding rules are in `WorkoutRepository` and tested two-repositories-back-to-back in `CompanionMirrorTest`.

## Rep counting and bar speed from the wrist

While a set is on the card the watch runs the phone app's rep engine (moved to `:core`) on its own sensors:

* The accelerometer is rotated into the world frame (rotation vector) for **vertical acceleration** → a band-limited
  speed signal (`CountingFilter`) and its concentric pushes (`ConcentricLobes`); the rotation vector also gives
  **forearm pitch and roll** (`AngleFilter`). Each signal is reduced to turning points (`SwingTracker`) and counted
  by `RepMath`.
* The count fills the reps box (until you change it yourself), a bar per rep shows its speed going green → amber →
  red as the set slows, with the last rep's m/s and the loss from your fastest rep. A tick per rep.
* Whatever you log is the lesson: `RepLearner` learns per lift which signal counts best and how big your reps are,
  so curls settle on the wrist's pitch and presses on vertical speed. Models are stored per exercise on the watch.
* Health Connect gets **measured** set times (first rep to last rep) instead of the estimate.
* Sensors run only while a set is on the card, never during rest; a partial wake lock (max 4 minutes) keeps them
  running when your wrist drops and the screen goes off. Settings → Rep counting turns it off.

It's an estimate from the wrist: compare reps with each other (velocity loss) rather than trusting the absolute m/s.

## Also on the watch

* **Notes**: "Add a note" on the finish screen opens the system input (dictate, type or pick); it's sent with the
  finish and lands in Liftosaur and Health Connect.
* **History at a glance**: tap the exercise name on the set card (or "History & bests" in the exercise list): best
  estimated 1RM, rep bests and the last sessions. The rest screen shows "Last time 220 lb × 5, 5, 5" under what's
  next. History is pulled over LTE (two pages of `GET /history`), parsed with the phone's parser and cached.
* **Tile**: today's day with a Start button; during a workout, the set you're on or when rest ends.
* **Complication**: a live rest countdown (the watch face counts it down itself), the current set, or the next day.
* **Battery saver** (Settings): heart rate in 5 s batches, motion sensors at 25 Hz batched, no per-rep tick, a 1 Hz
  rest ring, and the screen isn't turned on when rest ends (you still feel the buzz).

# LiftoDroid

An Android companion for [Liftosaur](https://www.liftosaur.com) built for the gym floor: a fast,
distraction-free **workout execution and tracking engine**. You build and edit programs and
Liftoscript in Liftosaur. LiftoDroid runs the workout: one-tap start, giant-target set logging,
plate math, a lock-screen rest timer, offline queueing, and progress charts.

> **Report what the lifter did; the server decides what it means.** LiftoDroid never runs
> progression. It sends completed sets to the Liftosaur REST API, and `POST /workout/finish` does the rest.

The UI is **Material 3 Expressive**, matched to the watch app: your wallpaper's dynamic colors (Liftosaur purple
on older phones), state as color (the set card is your theme's color while lifting, teal while resting, gold on a
record), big rounded tonal containers, buttons that squish and morph shape when pressed, bouncy springs, and a
floating nav bar whose selected tab springs open. Tuned for harsh lighting and sweaty thumbs (72–88dp targets).

<p>
  <img src="docs/screens/1-ready-dark.png" width="24%" alt="Ready to lift">
  <img src="docs/screens/2-logging-light.png" width="24%" alt="Logging set and RPE">
  <img src="docs/screens/3-rest-dark.png" width="24%" alt="Rest timer">
  <img src="docs/screens/4-rest-pr-dark.png" width="24%" alt="Rest after a PR">
</p>
<p>
  <img src="docs/screens/5-quest-dark.png" width="24%" alt="Calisthenics Quest: Push tree">
  <img src="docs/screens/6-quest-pull-dark.png" width="24%" alt="Calisthenics Quest: Pull tree">
  <img src="docs/screens/7-sensors-dark.png" width="24%" alt="Sensors: checklist, roles, earbuds and watch">
</p>

*The Active Set & Rest Flow Card in Ready, Logging, Rest, and PR states, rendered from the real
composable by `SetFlowCardScreenshotTest` (Robolectric + Roborazzi), with Robolectric's default dynamic palette.*

## Design specification

| | |
|---|---|
| [1 · Architecture](docs/01-architecture.md) | Stack, data flow, workout state machine, offline-first sync and failure taxonomy, background execution |
| [2 · UI blueprint](docs/02-ui-blueprint.md) | Living Flow applied screen by screen, thumb-zone map, ASCII layouts, card states, motion and haptics table, accessibility checklist |
| [3 · API integration](docs/03-api-integration.md) | Endpoint contract, headers, sequences (online and fully offline), models, repository surface |
| [4 · Barbell camera](docs/04-barbell-camera.md) | Home Assistant audit, HA app + phone architecture, MQTT/state contract, edge cases |
| [5 · Wear OS](docs/05-wear-os.md) | The standalone watch app: LTE-only workouts, crown + double-pinch interaction, Health Services, Health Connect |

## Where the code is

| Deliverable | Path |
|---|---|
| Active Set & Rest Flow Card (Compose) | `app/src/main/java/app/liftodroid/ui/workout/ActiveSetFlowCard.kt` |
| Card state model (pure, unit-tested) | `app/src/main/java/app/liftodroid/ui/workout/SetFlow.kt` |
| Theme (Material 3 Expressive) and Flow tokens | `app/src/main/java/app/liftodroid/ui/theme/` |
| Tonal surfaces, morphing buttons, button groups, nav, charts | `app/src/main/java/app/liftodroid/ui/components/`, `ui/shell/` |
| API models and client | `app/src/main/java/app/liftodroid/data/remote/` |
| Workout repository (start · set · sets drain · finish) | `app/src/main/java/app/liftodroid/data/WorkoutRepository.kt` |
| Room offline store | `app/src/main/java/app/liftodroid/data/local/` |
| Rest-timer foreground service and haptics | `app/src/main/java/app/liftodroid/session/` |

## Dashboards

Your Liftosaur dashboards (Progress → Dashboards) are drawn like the Liftosaur app draws them: Markdown headings and
captions, value tiles with their change and trend line, real charts (bars, lines and dots, a right axis, legend,
1M–All ranges, the latest values) and the training calendar. Liftosaur's API only returns summaries, so LiftoDroid
parses the Liftograph text and evaluates every series on the phone from your history and measurements, in your time
zone (`core/.../domain/liftograph`). Anything it can't evaluate falls back to the server's numbers.

<p><img src="docs/screens/dashboard-recovery.png" width="30%" alt="A Liftosaur dashboard in LiftoDroid"></p>

## On your watch

**LiftoDroid for Wear OS** (`:wear`) runs a whole Liftosaur workout from the watch, with no phone needed (LTE or
Wi-Fi straight to Liftosaur). Up next and one-press start; a set card where you tap a value and turn the crown;
a rest ring with 3-2-1 buzzes that work with the screen off; heart rate and calories from Health Services; and the
session saved to Health Connect with a segment per set, every set's weight, reps and RPE, heart rate, calories, steps
and each rep's bar power (phone workouts too, merged across both devices). The main action on every screen (Done, Skip rest, Start,
Finish) also answers the Pixel Watch's **double pinch**. The phone app hands the watch your API key automatically.
See [docs/05-wear-os.md](docs/05-wear-os.md).

<p>
  <img src="docs/screens/wear-1-set.png" width="19%" alt="Watch: set card">
  <img src="docs/screens/wear-2-set-weight.png" width="19%" alt="Watch: weight selected for the crown">
  <img src="docs/screens/wear-4-rest.png" width="19%" alt="Watch: rest ring">
  <img src="docs/screens/wear-10-up-next.png" width="19%" alt="Watch: up next">
  <img src="docs/screens/wear-14-summary.png" width="19%" alt="Watch: summary">
</p>

**Companion mode** (phone Settings → Watch companion): with both around, one live workout shows on both, and a tap
on either is carried out once by the device that started it. The phone's **Live** view turns it into a second
screen: heart rate with zones and rests, the set's bar speed rep by rep, what's up next, and a link + QR code to put
it on any TV, tablet or laptop on the same Wi-Fi; and the watch becomes the phone rep
counter's wrist sensor next to the AirPods, sharing what each learns per lift; and after the workout a **session
report** shows every rep's speed, velocity loss, heart rate and recovery per set, and a load–speed estimate of your
max. Apart, each works on its own. See
[docs/05-wear-os.md](docs/05-wear-os.md#companion-mode-phone--watch-together).

The workout engine (API client, offline outbox, merge rules, set-flow state machine, Health Connect writer) lives in
`:core` and is shared by both apps.

## Build & test

Requires JDK 17 and an Android SDK with platform 37 (set `sdk.dir` in `local.properties`).

```bash
./gradlew :app:testDebugUnitTest   # 29 JVM tests: sync, offline replay, merge, plates, history parsing, card states, screenshots
./gradlew :app:testDebugUnitTest --tests '*Screenshot*' -Proborazzi.test.record=true   # re-render docs/screens
./gradlew :app:assembleDebug       # → app/build/outputs/apk/debug/app-debug.apk
./gradlew :wear:assembleDebug      # → wear/build/outputs/apk/debug/wear-debug.apk (install on the watch)
./gradlew :core:testDebugUnitTest :wear:testDebugUnitTest -Pwear.screenshots=/tmp/wear-shots   # watch tests + round-screen PNGs
```

On first launch, paste a Liftosaur API key (`lftsk_…`, Premium) from Liftosaur → Settings.

## Using it

* **Up next**: start the day's workout in one tap; switch gym from the chip in the corner. "Change day" lists every day
  of your program (read from its `# Week` / `## Day` headings) so you can do a different one; "Use scheduled" goes back.
* **During a workout**: the exercise you're on is expanded and the rest are compact rows (tap one to open it). Tap an
  exercise picture to see it full screen. The set card sits in your thumb zone: tap a weight or rep count to type it, or
  use the up/down buttons. The History button on an exercise shows its past sessions, estimated 1RM and volume trends,
  and rep records. The nav bar stays available, so you can look at History, Progress or Settings mid-workout and come
  back to the "Workout" tab.
* **Records within reach**: Up next and each exercise card show what would set a record on the day's top set: one more
  loadable weight step at the planned reps, or more reps at the planned weight (or "as planned is a record"). A trophy
  marks collapsed exercises with one in reach, and the set card says "Record if you hit this" as you adjust the numbers.
* **Adding sets**: each open exercise has "+ Set" (Liftosaur appends a copy of the last set) and "+ Warm-up". Liftosaur's
  API can't add a warm-up set, so extra warm-ups live on the phone, show as orange "W" chips, and are written into the
  workout notes when you finish ("Extra warm-ups: Squat 60 kg × 5, …").
* **Supersets**: exercises in the same superset open together with a "Superset A" badge, and the set card alternates
  between them (warm-ups first, then work sets round-robin). Rest times still come from your program.
* **The set card** folds down to one line (drag its handle down, or tap it) so you can see more of the list; it shows
  the set or the rest countdown with a Done or Skip button. It opens again by itself when you edit a set.
* **Fixing a logged set**: tap any completed set chip to reopen it with what you logged, change it, and "Update set".
  No rest starts. Long-press still undoes it. Quick workouts work the same way (long-press deletes there).
* **Finishing**: "Finish" (top of the list, or the flag on the set card) works any time. Sets you didn't log are
  skipped, and you can add notes. Liftosaur runs your progression on what you did. A summary follows: time, sets, reps,
  volume, new records, what you did, and your next day once Liftosaur has saved it.
* **Quick workout** (on Up next): log anything outside your program. Pick lifts as you go (your own lifts first, then
  Liftosaur's catalog), log weight × reps or warm-ups, with plates for barbell lifts, a rest countdown, the record
  hint and per-lift history. Finish saves it to Liftosaur as a one-off history record (`POST /history`), so your program
  doesn't move. It's kept on the phone until then, and if you finish offline it uploads when you're back online.
  Liftosaur's API can't add exercises to a live workout, so nothing is sent until you finish.
* **Calisthenics Quest** (the Quest tab): a bodyweight-skills RPG. One character, one level, six skill trees.
  * **Trees** (pick one along the top; each shows the ranks you've earned): **Push** (wall push-up → push-up, then
    wide → archer → one-arm, decline → diamond, pseudo planche, pike → elevated pike → wall handstand push-up, clap),
    **Pull** (dead hang → scapular pull-up → negatives → pull-up / chin-up → wide, archer, muscle-up; inverted row →
    tuck front lever row → front lever row), **Legs** (air squat → reverse lunge → Bulgarian split squat → shrimp /
    pistol; glute bridge → single-leg bridge → Nordic curl; jump squat → sissy squat), **Core** (plank → hollow hold →
    V-up → ab wheel → dragon flag; hanging knee → leg raise → knees to elbows; side plank → Copenhagen plank), **Dips**
    (bench → negative → parallel bar → upright triceps dip / ring dip) and **Balance** (wall handstand → crow →
    freestanding handstand).
  * Every skill has Bronze / Silver / Gold for reps, or seconds for holds, in **one set**, and the next skills unlock
    at a given rank. Tap a skill for its cue, its ranks, what it leads to, and **Watch how on YouTube** (a search for a
    form tutorial; the same ▶ button sits on the log card).
  * **Trials**: already strong? Take a trial on a locked skill. Hit its Bronze in one set and it unlocks, with every
    skill before it counted as passed. On first open, your best sets from Liftosaur history do the same in every tree.
  * **Daily quests** (three a day, e.g. beat your best on your frontier skill, train in two trees, chain a Gauntlet),
    a **streak**, XP and levels with titles (Recruit → Mythic), and a celebration when a set earns something.
  * **The Gauntlet** (per tree): one unbroken set across that tree's variations, hardest first. Tap each variation as
    you switch, fix the counts after. Score = reps × difficulty, +25% for each extra variation.
  * **Liftosaur in the background**: each day is ONE "Calisthenics Quest" history record (`POST /history` on the
    first set, then `PUT /history/:id` as the day goes on), so Liftosaur's history, charts and records see every rep
    without a pile of tiny workouts, and your program doesn't move. Holds are saved as timed sets ("1x1 0kg 60s").
    Skills without a Liftosaur exercise of their own (wide / decline / archer / one-arm / clap push-ups, for
    example) are saved as the closest one and named in the record's notes, along with Gauntlet runs and trials. It
    all works offline and syncs through the same outbox worker as quick workouts. The save file is the log of sets:
    XP, ranks and quests are replayed from it, so Undo on a set takes back exactly what it earned.
* **Rep tracking with motion sensors** (Settings → Motion sensors & rep counting): while a workout is live, the
  workout service keeps one motion link open to your AirPods (head) and, if you have one, a Garmin watch (wrist). It
  asks for Bluetooth permission the first time. On the set card a panel says exactly where you stand:
  * **"NOD TWICE TO START"** (or whichever gesture you chose): the sensors are on the line and the set hasn't begun.
  * **"COUNTING"** with a big live rep number and a rolling **signal graph**: one lane per sensor, each in its own
    scale. The sensor doing the counting gets the big lane and a marker per counted rep; each stretch takes the speed
    colour of its rep, green fading toward red as you slow down. Under it, a **chip per sensor** shows how much it is
    moving, which one is counting, and what each would count on its own. Tap the other chip to count there instead
    (remembered for that lift). Then a bar per rep, the latest rep's speed against your fastest, and the set's rhythm.
  * **"4 REPS COUNTED"** once you stop. The count goes onto the Done button ("Log 4 reps") and into the logging
    steppers. Correct it if it's wrong: the reps you log are what the counter learns from.
  * A last line says how well the counter knows this lift: "New lift", "Learning · 2 sets", or "Tuned · 12 sets · 92%
    exact", and which signal it counts on.
  Connection problems are spelled out on the card (no AirPods found, allow Bluetooth, disconnected) with a button to
  fix them; a pill under the workout title and a chip on the folded set card show the same at a glance. A short tick
  marks each rep, two quick ticks a start, one long buzz a stop. **Start** / **Stop** buttons always work too.
  * **How it counts.** Each sensor gives three signals: up/down speed, tilt and rotation. During a set every one of
    them is reduced to its turning points, and a rep is a swing away and a swing back that is a fair share of your
    usual rep on that lift. So a walkout, a re-grip or a rep that goes down and doesn't come up isn't counted, and a
    slow grinder is.
  * **How it learns.** When you log a set, the counter checks which signals would have counted exactly what you
    logged, retunes the ones that were off (which way a rep starts, how big it must be), remembers your typical rep
    size and rhythm, and counts on the most reliable signal next time. Curls end up on the wrist and hinges on the
    head's tilt without being told. It all stays on the phone.
  * **Settings**: rep sensitivity (Strict / Normal / Lenient), whether to learn from logged sets, and whether counted
    reps are filled in when logging. **Training data** shows every lift the counter has learned: the sensor and
    signal it counts on, your typical rep, the last sets as exact / −1 / +2, and each signal's reliability. Pin a lift
    to Head or Wrist, forget one lift, or forget everything. **Sensors & live signal** connects the watch, shows each
    signal live and runs the rep counter on all three so you can see which one picks a movement up.
  * **Gestures** are chosen in Settings: start and stop independently (Nod / Shake / Off, the same one for both just
    toggles), once or twice (twice, the default, is far harder to trigger by accident) and sensitivity. Defaults: nod
    twice to start, shake twice to stop. Shake is the safer stop, because a nod can look like your head tilting through
    a rep. Try them live under **Sensors & live signal → Gesture test**.
  * **Custom gestures** (head or wrist) can be recorded more than once: a movement is recognised when it matches any
    recording, and the sensitivity is set from how much your own recordings differ. Each confident recognition in a
    workout nudges the template towards how you really do it. A gesture is judged once the movement has finished, and
    must stay quiet on the axes its recording never used, so lifting doesn't set one off.
  * **Sensors** (Settings → Motion sensors → Sensors, or **Fix** on the set card when a sensor is missing) is one
    screen for getting sensors working:
    * A **checklist** with a one-tap fix per line: Bluetooth on, the "Nearby devices" permission (connect *and*
      scan, which a watch search needs), motion tracking switched on, the earbuds connected, the watch connected.
    * **AirPods & earbuds**: pick which paired pair is your head sensor (or leave it on Automatic: connected AirPods
      first), **Test** them (streams a few seconds and says whether motion came through), or **Pair new** in
      Bluetooth settings.
    * **Garmin watch**: Reconnect, Disconnect, Forget, or **Find nearby** (a 30-second scan listing watches with
      their signal strength; Connect saves it).
    * **Who does what**: take the **start/stop gestures** from the AirPods, the watch or either, and **count reps** on
      the AirPods, the watch, or Auto (per lift, learned). On the watch a nod is a quick flick of the hand and a
      shake is a twist of the forearm. A lift you pinned to a sensor on the set card keeps it. So AirPods for
      gestures and the watch for reps works, and so does the other way round.
  * Speed is estimated from acceleration, so judge reps against each other (the % slower than your best) rather than
    trusting the absolute m/s.
* **Barbell camera** (Settings → Home Assistant → Barbell camera): an overhead gym camera reads the plates on the
  bar so the set logs what you really lifted. A Home Assistant app ([`homeassistant/liftodroid_barbell`](homeassistant/liftodroid_barbell))
  does the vision: fisheye correction, a settle timer after the sleeve stops moving, plate slabs measured along the
  sleeve, the white lettering read on black plates, and every loading your plates can make scored against both.
  On barbell sets (and during the rest before them) the phone arms it with the set, the planned weight and your bar
  and plates from Liftosaur, and reads the result. The set card says "Camera agrees", or "Camera sees 245 lb · will
  log it" with a Keep button when it's sure, or asks Use / Keep when it isn't, when the sides don't match or your
  plates can't make it. The Done button reads "Log 245 lb". Tap the line to see the marked-up frame. How it's built:
  [docs/04-barbell-camera.md](docs/04-barbell-camera.md). Install it from GitHub as an app repository in Home
  Assistant: [homeassistant/README.md](homeassistant/README.md).
* **Plates per side**: all plate readouts show one side of the bar (Liftosaur's own counts cover both sides and are
  halved). The open exercise lists what to load on each side for every weight still to lift.
* **Editing past workouts**: on History, open a workout and tap "Edit or add sets". It opens in the Workout tab, where
  you can fix any set, delete sets, or keep going and add exercises and sets. "Save" replaces the record in Liftosaur
  (`PUT /history/:id`). Only the exercises you changed are rewritten; the header, notes, targets and untouched
  exercises stay word for word. Progression that already ran isn't re-run. Saving waits for a connection if you're
  offline, like quick workouts.
* **History / Progress**: every past workout with its sets. Progress shows weekly tonnage and workouts per week (12
  weeks), tonnage by lift (last 4 weeks vs the 4 before), and per-exercise charts with the rep table.
* **Records**: every PR you've set (best estimated 1RM, or the heaviest weight for a rep count you'd done before), your
  current bests per lift, a rep table (best weight for 1–12 reps; gold rows lag your estimated 1RM, so they're the
  easiest records to take, with a weight to aim for), and a calendar of training days with your week streak. Tap a day to see its workout.
* **Icon & splash**: the iron-plate icon. On launch a drop ripples out, the plate spins into place and its hub opens
  onto the app. Skipped if animations are off on the phone; a tap skips it.
* **Plates & equipment** (Settings → Gym): your current gym's kit from Liftosaur. Edit a barbell's bar weight, sides
  and plates (total you own, both sides; "standard kg/lb set" fills them in), or a dumbbell rack / cable stack's
  weights, in the unit they're stamped in. Saving writes the equipment's `setup` to Liftosaur, so its app rounds the
  same way. Plate math uses `setup` (what Liftosaur rounds with) and runs in the plates' own unit: a kg workout in an
  lb gym loads real 45s and shows "… lb" on the plate readout.
* **Settings**: weight units (Auto follows your program; or force kg or lb), exercise pictures on/off, rest timer
  (program's rest or always your own length, auto-start or a manual "Start rest" button, sound / vibrate / silent,
  countdown ticks), reduce transparency, disconnect your API key.

## Download & releases

Grab the latest APK from the [Releases page](../../releases/latest) and sideload it (allow "install
unknown apps" for your browser or file manager). Each release also has a `.sha256` file to verify the download.

CI (`.github/workflows/ci.yml`) runs the tests and builds a debug APK on every push and pull request.
To publish a release, push a version tag:

```bash
git tag v1.1.0 && git push origin v1.1.0
```

or run **Actions → Release → Run workflow** and enter a version (it creates the tag for you).
`release.yml` then runs the tests, builds the APK with the version taken from the tag, and creates the
GitHub release with the APK attached.

**Updating.** Every release is signed with the same key (`keystore/liftodroid.jks`), so a newer APK installs
over the old one and keeps your data. Android refuses an update signed with a *different* key, which is why installs
from before this was set up (v1.1.0 and earlier) had to be uninstalled once.

**About that key.** It is committed to the repo with a known password, which is fine for a private repo you sideload
from, and wrong for a public one: anyone with the key could publish an APK that installs as an "update" to yours. If
the repo ever goes public, generate a new keystore, store it as the secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
`KEY_ALIAS`, `KEY_PASSWORD` (the workflow then builds a minified, release-signed APK), and tell people to reinstall once.
The minified build hasn't been tested on a device yet.

## Status

Verified: the project compiles and the debug APK assembles. All unit tests pass, including the
full offline-start → queued sets → reconnect → remap → batch drain → finish scenario against a
mocked API.

Not yet verified (needs a device or emulator):

* visual polish of blur levels and glow intensities
* 200 % font scale
* frame rate on mid-range hardware
* notification behaviour across OEM skins

## Roadmap

* "Needs attention" sheet listing parked writes, with fix and resend
* Pause / resume with `intervals` on finish (the repository already accepts them)
* Wear OS tile mirroring the rest ring

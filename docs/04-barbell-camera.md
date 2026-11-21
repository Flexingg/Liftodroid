# 4 · Barbell camera: hands-free weight from Home Assistant

LiftoDroid logs the weight that is actually on the bar, read by an overhead gym camera through Home Assistant.
This document is the audit behind the design, the architecture, and the contract between the two halves.
Calibration and tuning live in the HA app's [DOCS.md](../homeassistant/liftodroid_barbell/DOCS.md).

## 1 · Audit

### Home Assistant (inspected through MCP, 2026-11-21)

| Finding | Consequence |
|---|---|
| HA **2026.11.0** on HA OS (Supervisor) | Apps (add-ons) are available; Supervisor gives an app MQTT credentials and an API token with no user setup. |
| **Mosquitto broker** app running | MQTT discovery is the natural way to publish entities. |
| **VisionState 0.15.0** app (oleost/VisionState) already watches the gym: device "In Squat Rack" with `binary_sensor.in_squat_rack_person` (attributes: `confidence`, `boxes`), `image.in_squat_rack_last_frame`, `button.in_squat_rack_detect_now`, `switch.in_squat_rack_enabled` | Proven pattern on this box: a CPU vision worker in an app, publishing over MQTT discovery. Its person sensor is a ready-made "lifter in the rack" gate (`person_entity`). Per its docs it does **not** undo fisheye distortion, has **no REST API**, reads digits but has no plate/inventory logic, so it can't do the weight itself. |
| Garage cameras are **Generic** cameras on RTSPS (2 fps, TCP): `camera.garage_gym_side_profile` and `camera.living_room_living_room_cam` ("Garage Pan"), plus a third generic camera entry | Both have no still-image URL; HA's `camera_proxy` snapshot returned **HTTP 500** for both during the audit. The worker therefore reads the **RTSP stream directly** (with a camera-entity snapshot fallback). Which camera is the overhead fisheye is a config choice (`camera_url`). |
| **Docker Wyze Bridge** app (RTSP :8554, snapshots :5000, on-demand streams) | Wyze cams can be pulled the same way if one of them is the overhead camera. |
| Existing Liftosaur sensors and automations (`sensor.garage_liftosaur_*`, PR celebration, streak at risk) | The gym already lives in HA; the new entities sit alongside. |

Nothing in Home Assistant was changed during the audit.

### Android app

| Concern | Where |
|---|---|
| Set lifecycle: Ready → Logging → Holding → Resting(next) → Complete | `ui/workout/SetFlow.kt` (`SetFlowState`, `LocalPhase`) |
| Events: log as prescribed, open logging, weight steps, save, rest, finish | `ui/workout/ActiveSetFlowCard.kt` (`SetFlowEvent`), handled in `WorkoutViewModel.onEvent` |
| The planned weight and plates per set | `SetTarget.weight`, `SetTarget.plates`, `SetTarget.equipment` |
| The gym's bar and plate inventory, from Liftosaur | `LoadingProfile` per equipment key, `ui.profiles`, `PlateCalculator.breakdown` |
| Logging to Liftosaur (and its progression) | `WorkoutViewModel.save` → `WorkoutRepository.logSet` (`SetDraft.toCompleted`) |
| Precedent for "a sensor fills in the set at log time" | AirPods reps: `SetDraft.withDetectedReps(app.tracker.takeReps())` |
| UI hooks | `ReadyContent` (tracker panel slot), Done button label, haptics (`Haptics`) |

## 2 · Architecture

```
 overhead camera ──RTSP──▶ ┌─────────────── HA app: liftodroid_barbell (Docker, CPU) ───────────────┐
                           │ arm/disarm (TTL) → RTSP open only while armed                          │
                           │ undistort (fisheye K,D) → sleeve ROI → motion gate → settle 1.5 s      │
                           │ (wait while person_entity is on)                                        │
                           │ slabs: rectified sleeve strip vs empty reference → height profile       │
                           │ OCR: CLAHE + top-hat + glare inpaint, 4 orientations → denominations    │
                           │ fusion: every inventory loading scored → P(total), per side, symmetry   │
                           └───────┬──────────────────────────────────────────────▲──────────────┘
                                   │ MQTT discovery (Mosquitto)                    │ liftodroid/barbell/cmd/*
                                   ▼                                               │ (via HA mqtt.publish)
                 sensor.barbell_camera_weight (+attributes), image.barbell_camera_last_reading,
                 binary_sensor …_sleeve_motion, …_watching, button …_read_now, switch …_enabled
                                   │ REST GET /api/states (every 2 s, barbell sets only)
                                   ▼
 ┌──────────────────────── LiftoDroid ─────────────────────────────────────────────────────────────┐
 │ WorkoutViewModel: Ready / Resting(next) target on a straight bar → BarbellCamera.setContext       │
 │ BarbellCamera: arms HA with set_id, planned weight, bar + plates (Liftosaur), polls, holds choice │
 │ BarbellPolicy (pure): fresh? (TTL, after last logged set, no motion since) → Agrees / AutoApply / │
 │   Ask (low confidence, needs_confirmation, uneven sides, not loadable with your plates) / ...     │
 │ Set card: badge + Use/Keep; Done reads "Log 245 lb"; save() uses weightFor(setId) → Liftosaur    │
 └───────────────────────────────────────────────────────────────────────────────────────────────────┘
```

**Why the vision runs in an HA app, not in HA Core or on the phone.** OpenCV and an OCR model are heavy native
dependencies that don't belong in HA Core's Python environment or event loop, and continuous video inference on
the phone would drain it and need the stream on the phone's network. An app is isolated, CPU-only, gets MQTT and
API credentials from the Supervisor, and matches VisionState, which already runs this way here.

**Why the phone polls instead of subscribing.** Reads only matter at set boundaries, the state is retained, and a
2-second REST poll during barbell sets only is simpler and sturdier on mobile networks than holding a WebSocket.
The worker is idle with the camera closed unless armed; arming expires on its own (20 min, renewed every set).

**Why weight is applied at log time.** It mirrors counted reps: nothing about the set changes until it's logged,
the lifter sees exactly what will be logged ("Log 245 lb"), and "Keep 225 lb" is one tap. A reading is used only
when it is fresh for *this* set: taken after the previous set was logged, within the TTL, and with no movement in
the sleeve since the frame.

## 3 · Contract

Published by the worker (retained JSON on `liftodroid/barbell/state`, also the sensor's attributes):
`detected_weight`, `unit`, `confidence`, `per_side_breakdown`, `per_side_b`, `symmetric`, `raw_ocr_matches`,
`needs_confirmation`, `status` (`ok` / `low_confidence` / `asymmetric` / `no_evidence`), `reasons`,
`alternatives`, `frame_timestamp`, `last_motion_ts`, `context` (`set_id`, `exercise`, `expected`).

Sent by the phone through HA's `mqtt.publish`: `cmd/arm` `{set_id, exercise, expected, unit, bar, plates:[{weight,
count}], ttl_s}`, `cmd/disarm`, `cmd/detect`.

The Android parser is tested against a state the worker itself produced
(`app/src/test/resources/barbell_state.json`), so the two halves can't drift apart silently.

## 4 · Edge cases

| Case | Handling |
|---|---|
| Fisheye distortion near edges | Full fisheye model (`cv2.fisheye`, K + 4 coefficients) from checkerboard calibration; all ROIs live in the undistorted frame. |
| Glare on glossy plates / lettering | Blown-out blobs are masked out of the slab profile (columns ignored, not trusted) and inpainted before OCR; a glare reason lowers trust. |
| Partial occlusion (outer plates hide inner, a hand in frame) | The profile is compared column by column only where readable; stack length and the outermost plate's lettering carry the rest; `person_entity` defers reading while someone is in the rack. |
| Same-size plates (bumpers) | Shape alone is ambiguous, so confidence drops and the phone asks; lettering resolves it when visible. |
| Asymmetric loading | Optional second sleeve; mismatch sets `symmetric=false`, `status=asymmetric`, and the phone always asks. |
| Stale readings | TTL, "after the last logged set", and "no motion since the frame" checks on the phone; the worker re-arms per set. |
| Weight the plates can't make | The phone checks the reading against Liftosaur's inventory (`PlateCalculator`) and asks. |
| Plan vs camera | The plan only nudges ties; a clear frame always wins (and says it differs). |

# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build & Run

```bash
./gradlew assembleDebug    # Build debug APK
./gradlew assembleRelease  # Build release APK
./gradlew build            # Full build
```

Requires physical Android device (API 24+) with developer mode. Emulators lack camera support needed for real-time pose detection.

MediaPipe model files (`.task`) are auto-downloaded to `app/src/main/assets/` via `app/download_tasks.gradle` — no manual download needed.

## Architecture

**BailonGo** is a dance/exercise pose evaluation app. It captures live pose sequences via MediaPipe, compares them against reference movements using Dynamic Time Warping, and scores user performance 0–100%.

### Navigation Flow

```
HomeFragment
├── PermissionsFragment → CameraFragment          (free-form real-time detection)
└── CatalogFragment → StepDetailFragment          (select a movement)
                        └── EvaluationActivity    (5-sec recording + DTW comparison)
                              └── ResultActivity  (score + segment breakdown)
```

### Key Classes

| Class | Role |
|-------|------|
| `PoseLandmarkerHelper` | Wraps MediaPipe API; handles model loading and inference |
| `EvaluationActivity` | Records 5-second user video, triggers DTW comparison |
| `DTWComparator` | Sakoe-Chiba band DTW (25% bandwidth) over 11 body features |
| `FeatureExtractor` | Converts 33 MediaPipe landmarks → 11-element feature vector per frame |
| `ReferenceManager` | Loads/stores reference pose sequences |
| `VideoProcessor` | Extracts pose landmarks from reference videos |g
| `OverlayView` | Draws pose skeleton overlay on camera preview |
| `MainViewModel` | Stores detector settings (model, delegate, confidence thresholds) |
| `CameraFragment` | Real-time camera feed with live landmark overlay (454 lines) |

### 11-Element Feature Vector (per frame)

1. Left/right knee angles
2. Left/right leg inclination (cosine vs vertical)
3. Feet distance ratio (normalized by hip distance)
4. Left/right ankle height ratio
5. Left/right ankle X position (relative to hip center)
6. Left/right knee X position (relative to hip center)

### 9 Predefined Movements

```
both_legs, right_leg, left_leg, crossed_feet, knees_flexed,
touch_shoulder, posture_test (x3 — editable with custom reference images)
```

Custom reference images stored locally as `pruebita.jpg`, `pruebita2.jpg`, `pruebita3.jpg` in app's internal files directory.

## Tech Stack

- **Language:** Kotlin (100%)
- **ML:** MediaPipe Pose Landmarker `tasks-vision:0.10.29`
- **Camera:** CameraX `1.4.2`
- **Navigation:** Jetpack Navigation `2.5.3`
- **UI:** Material Design 3, ConstraintLayout, View Binding
- **Serialization:** GSON `2.10.1`
- **Min SDK:** 24 (Android 7.0), Target SDK: 34

## Models

Three model variants available (selected in settings):
- `pose_landmarker_lite.task` — fastest
- `pose_landmarker_full.task` — default, balanced
- `pose_landmarker_heavy.task` — most accurate

Inference can run on CPU or GPU delegate (configurable via `MainViewModel`).

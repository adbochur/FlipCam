# FlipCam: build specification for Claude Code

Working name: FlipCam. Read this whole file before writing code. Work in the phase order in section 9.

## 1. Goal

An Android video camera app where the user can flip between back and front cameras while recording, and the result looks like a clean edited cut:

- One continuous MP4 file. No stitching of separate clips.
- Audio never stops, clicks or drifts.
- No black frame, no frozen frame, no preview restart at the flip.
- Output resolution and frame rate stay the same for the whole video.

## 2. Target device

- Unihertz Titan Slim: Android 11 (API 30), MediaTek Helio P70, 6 GB RAM, 4.2" 768x1280 screen, physical keyboard.
- Rear camera 48 MP autofocus. Front camera 8 MP fixed focus.
- minSdk 30. targetSdk: latest stable.

## 3. Hard constraint: check this first

The no-freeze flip needs BOTH cameras streaming at the same time. Not every phone can. It is NOT yet known whether the Titan Slim can.

Phase 0 is a probe app that reports:

1. `PackageManager.FEATURE_CAMERA_CONCURRENT`
2. `CameraManager.getConcurrentCameraIds()`
3. For front and back: hardware level, supported sizes and FPS ranges, sensor orientation, timestamp source.
4. A real test: open both cameras, stream both for 60 seconds at 1920x1080 (then 1280x720), and count delivered frames. Run it even if 1 and 2 say unsupported, and report the exact error.

Show the results on screen with a "Share report" button. **Stop after Phase 0 and tell the user the result in plain words.**

- **Mode A (both cameras work):** build the true seamless flip (section 5).
- **Mode B (they don't):** a no-freeze flip is not possible on this phone, because the second camera can only start after the first closes. Do not claim otherwise. Ask the user before building the fallback in section 6.

Never silently lower the output resolution. If 1080p with both cameras fails but 720p works, ask the user which they want: 1080p with the fallback, or 720p seamless.

## 4. Video format

- 1080x1920 portrait, 30 fps constant, H.264 High, about 12 Mbps.
- AAC-LC audio, 48 kHz, 128 kbps.
- MP4, saved through MediaStore to `Movies/FlipCam`.
- Both cameras are center-cropped to the same 9:16 frame. Accept that the field of view differs between them.
- Front preview is mirrored. The saved video is not mirrored (add a setting).

## 5. Architecture (Mode A)

Kotlin. **Camera2** directly, not the CameraX Recorder, so that the encoder never depends on which camera is showing.

```
Back camera  -> SurfaceTexture A --\
                                    GL compositor -> preview surface
Front camera -> SurfaceTexture B --/              -> MediaCodec input surface --\
                                                                                 MediaMuxer -> MP4
Microphone   -> AudioRecord -> MediaCodec (AAC) --------------------------------/
```

Rules:

- Open both cameras and start both sessions when the camera screen opens. Keep both running while recording.
- A flip only changes which texture the compositor draws. It does not open, close or reconfigure anything.
- Switch on the first fresh frame of the target camera (under 100 ms old). The cut takes effect within 2 frames of the tap.
- Video and audio timestamps come from one monotonic timebase and only move forward. Handle the two cameras having different timestamp sources.
- One encoder and one muxer for the whole recording. Never restart them on a flip.
- Let auto exposure and white balance run on the hidden camera, so it looks right the moment it appears.
- Camera, GL, video encoding and audio each on their own thread.

## 6. Fallback (Mode B, only if the user agrees)

- Keep the encoder and audio running.
- On flip, keep writing the last good frame at 30 fps while closing one camera and opening the other.
- Cut to the new camera on its first frame with settled exposure, with a 1.5 second timeout.
- Offer a setting: plain hold, or short blur transition.
- Measure and log the gap in milliseconds. Report the typical value to the user.

This keeps sound and file intact, but the picture pauses briefly.

## 7. App behaviour

- Full-screen preview, record button, flip button, timer, settings.
- Flip also by double-tapping the preview and by a keyboard key (default: space). Space or Enter must not also trigger the focused button.
- Lay out for the small 768x1280 screen. Lock to portrait.
- After recording: play, share (system share sheet), delete with confirmation.
- Ask for camera and microphone permission with a clear explanation.
- Interruptions (call, app in background, low storage, overheating): finalize the file so it stays playable.
- No ads, analytics or accounts.

## 8. Auto updater

Distribution is by APK, using GitHub Releases on a **public** repo. Never put a GitHub token in the app.

- Each release has the APK and `version.json`: `versionCode`, `versionName`, `apkUrl`, `sha256`, `notes`, `minSdk`.
- Check on launch (at most every 6 hours) and from a "Check for updates" button.
- If newer: show notes, download over HTTPS, verify SHA-256, package name and signing certificate, then install with `PackageInstaller`.
- On Android 11 the user must allow "install unknown apps" once and confirm each update. Silent install is not possible. Do not try to work around this.
- Never check, download or install during a recording.
- Two channels: `stable` and `debug`. Debug uses `applicationIdSuffix ".debug"` so both can be installed together. Each updates only from its own channel.
- Sign every build of a channel with the same key. Keystore goes in GitHub Actions secrets, never in the repo. Tell the user to back it up: losing it means reinstalling the app.
- GitHub Actions: on a version tag, build, test, sign and publish the release. `versionCode` always increases.
- Note for later: Google's Android developer verification starts in some countries in September 2026 and is planned to go global in 2027. Check the current rules before sharing the APK widely.

Debug builds also have: on-screen overlay (FPS per camera, dropped frames, flip latency, A/V offset), log file, and a "Share logs" button.

## 9. Phases

| Phase | Deliverable | Done when |
|---|---|---|
| 0 | Probe app + CI + updater | User installs it, sends the report, and receives one update through the app |
| 1 | Single-camera recording through the GL pipeline | 5 minute video plays with sound in sync |
| 2 | Flip (Mode A, or Mode B if agreed) | Acceptance tests pass |
| 3 | UI, settings, sharing, interruption handling | Tested by the user on the phone |

The updater is in Phase 0 so every later build arrives on the phone by itself.

## 10. Acceptance tests

- Flip 20 times in one recording: one file, no crash.
- Audio has no gaps (check packet timestamps with `ffprobe`).
- Mode A: no frame interval over 50 ms at any flip, and no black or duplicated run of frames.
- Resolution is 1080x1920 from start to finish.
- A/V drift under 40 ms after 10 minutes.
- Phone temperature and dropped frames acceptable over a 10 minute recording. Report the numbers.

## 11. Working rules

- Verify library versions and APIs against current Android documentation.
- Camera behaviour must be tested on the real phone. An emulator result does not count.
- Say plainly what was and was not tested.
- Ask before changing any requirement in section 1.

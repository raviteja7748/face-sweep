# Face Sweep

Face Sweep is a personal Android app designed for the Galaxy S25 Ultra. Install it once, then scan and review results offline, even with your computer off.

## Install and scan

When a signed APK is available, download **Face-Sweep.apk** from [GitHub Releases](https://github.com/raviteja7748/face-sweep/releases). Open the APK from **My Files → Downloads** and tap **Install**. The public repository currently contains the source. If Android asks, allow installation from My Files. Review Samsung’s [installation steps](https://www.samsung.com/us/support/troubleshoot/TSG10001914/) if Auto Blocker stops the install.

Open the app and grant camera permission before the first scan. You can delete the downloaded APK after installing it. For a manual update, download the new APK before temporarily pausing Auto Blocker. Tap **Update** over the existing app, then turn Auto Blocker back on. To keep Auto Blocker on during updates, the build must be distributed through an approved store such as Galaxy Store or Google Play.

1. Open **Practice the sweep** to try the guide with the turning 3D head and the dial dots.
2. Tap **Start scan** and grant camera access. Hold the phone in front of you and center your face using the mirrored preview.
3. Keep the phone steady and show your left cheek, face the camera, then show your right cheek. Hold briefly at each angle. The phone ticks when you are close to the next angle and gives a double pulse when it accepts a view.
4. In **History**, open a scan and drag the image split to compare it with an earlier scan. **Week earlier** compares the last seven calendar days ending on the selected scan date with the seven days before them. The photos show the selected scan and the most recent scan in the earlier week.

## Capture and retention

The bundled MediaPipe model estimates face position, size, and angle. The app checks clipping, uneven light, strong color casts, and blur. On compatible cameras it locks exposure and white balance after framing and stores the exposure time, ISO, and color gains reported for each selected frame. A short quality window picks a frame using sharpness in both directions and closeness to the target pose. Instructions tell you which edge to bring back into frame. Each saved frame has an elapsed time from the start of tracking.

The app requests up to 1920 × 1440 analysis frames. The camera chooses the available resolution for its concurrent preview, video, and analysis streams. The app saves three PNGs independently of the MP4. Each PNG preserves the selected analysis frame after camera color conversion.

The app records the guided sweep as a silent, compressed video on devices that support the combined camera streams. It starts recording after framing and lighting pass. It requests a 2.5 Mbps recording bitrate and caps clips at 45 seconds and 20 MiB. Reaching either cap keeps any playable clip. A sweep times out after 75 seconds of waiting for good frames. The video is hidden after seven days and removed on the next app open or Android cleanup job. Comparison frames stay in History. Clearing app data or uninstalling removes all local history.

The app requests no internet permission. It has no account, server, or continuous background camera. Android’s only scheduled job removes expired videos. Optional voice instructions use an installed offline voice.

## Validation

The appearance trends are experimental. The S25 Ultra still needs an on-device check of framing distance, side labels, color thresholds, and resolution. Individual pore, blackhead, breakout, and scar-depth ratings need labeled validation data.

Run `./gradlew testDebugUnitTest` for the sweep, pose, lighting, and retention tests.

The face alignment model comes from [MediaPipe Face Landmarker](https://developers.google.com/edge/mediapipe/solutions/vision/face_landmarker). Patrick Hand is included under the SIL Open Font License in the app assets; the current design does not use it.

## Framing and appearance comparisons

The live outline is drawn from the detected face landmarks: the real face oval, the midline from forehead to chin, and a depth-shaded mesh. A dial at the top shows how far the head is turned and where the next angle is; a bar at the bottom shows whether the distance fits. The scan and preview use the same camera crop. Stay at a comfortable distance once the app says the distance fits. Use **Settings** to save three repeat sweeps in the same light within 20 minutes. Front-camera scans and calibration use their own baseline. Older rear-camera photos remain available in History.

New scans use the side views for the cheeks and the front view for the forehead and nose sidewall. They store the area and contrast of visible dark marks, fine texture, local redness, and, when detail is adequate, a rate of small dark dots. The report summarizes dark marks and texture. It compares scans with similar pose, scale, and light and uses at least five matching repeats across calibration sessions to set a noise threshold. Weekly trends use the median from at least two matching scan days per week. A version 4 appearance reading needs other version 4 scans for comparison. Older photos and history stay available.

Use Settings to log product start and stop dates. To export, enter your password and tap **Save backup**, then enter the same password in the existing field and tap **Save backup** again. Face Sweep verifies the encrypted archive before writing it to the selected location. Restore in Face Sweep accepts both the new backup format and older Face Sweep backups. Exports include scan frames, readings, and product history. Temporary videos expire on the phone. Restore adds missing scans and routine entries.

## Design

The interface uses one dark spruce ground so the camera view sits in a dark frame, an apricot glow for guidance and the main action, mint for accepted angles, and coral for anything to fix. Motion follows the phone's "Remove animations" setting. The design tokens are in `Theme.kt`, shared controls in `Components.kt`, and the 3D head, live mesh, dial, distance bar and step track in `FaceVisuals.kt`.

## Build and release

Use JDK 17 and Android SDK 35. Run `./gradlew assembleDebug testDebugUnitTest lintDebug` for a development build. Run `./gradlew assembleRelease` to build the unsigned production APK. Sign it with the dedicated release key using [Android apksigner](https://developer.android.com/tools/apksigner), then upload it to GitHub as `Face-Sweep.apk`. Keep the release key and its credentials outside Git. Increase `versionCode` for updates. On the original development Mac, `./gradlew assembleRelease -PfaceSweepPersonalUpdate=true` produces a personal update using the standard local Android development signature. This build is for the existing personal APK.

GitHub hosts the source and releases. The installed app reads and stores scans on the phone. The bundled [MediaPipe model and Patrick Hand font notices](app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt) apply to those assets.

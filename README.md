<p align="center"><img src="docs/img/logo.png" width="128" alt="LBNotes logo"></p>

# LBNotes

A handwriting notes app made specifically for the **Xiaomi Pad 8** and the **Xiaomi Focus Pen Pro**, tuned for **portrait** use.

**Just notes.** No ads, no AI, no accounts, no cloud, no tracking, no network permission at all. Only the features a note-taker actually needs: write, erase, annotate PDFs, organise, export. Everything stays on your tablet.

Native Android (Kotlin, Jetpack Compose, [Jetpack Ink](https://developer.android.com/jetpack/androidx/releases/ink) 1.1.0-alpha12). It will install on other Android 8+ devices, but nothing is tested or tuned for them.

## Download

Get the signed APK from the [latest release](../../releases/latest) (`LBNotes-1.0.3.apk`) and open it on the tablet (allow "install unknown apps" for your browser or file manager when asked).

## Features

- **Notebooks as one continuous page stack**, with a pull-to-add page, page scrubber, pages grid, trash for deleted pages and notebooks (30 days), and paper types (blank, ruled, grid, dots) with a density slider and cream, white or black page colour.
- **Pens**: Pen, Ball and Fountain with 5 pressure curves, Highlighter, Marker; three thickness presets (tap the chosen one to edit it) and three highlighter opacity presets; Normal, Dashed and Dash-dot line styles; stroke smoothing; shape snap (hold the pen still at the end of a stroke: it turns into a line, circle or box while the pen is down, and dragging on adjusts it).
- **Shape tool**: line, arrow, rectangle, ellipse and triangle, with 15° angle snapping and equal sides. Tap a shape later to resize, rotate, move, restyle or delete it.
- **Eraser**: whole-stroke or partial, limited to ink, highlighter or both; scribble over writing to erase it.
- **Lasso**: select, move, rotate, copy and paste strokes across pages.
- **PDF import and annotation** (tested at 1000 pages), export of notebooks to PDF, share, and single pages to PNG.
- **Tabs and a notebook switcher** to jump between notebooks and PDFs quickly, with folders, tags and search.
- **Focus Pen Pro support**: pressure, the pen's double press and slide gestures are mapped to actions (undo, eraser toggle, next colour, pen size) through the Xiaomi touch service.
- Docked, boxy top toolbar that can be hidden; dark and light themes; backup and restore of all notebooks to a zip file.
- Finger gestures: drag to scroll, pinch to zoom, double-tap to fit the page width, two-finger tap to undo, three-finger tap to redo. The pen only writes, and a pen-down off the page is ignored (palm rejection).

All notes stay on the device (app-private storage).

## Build

```
mise exec -- ./gradlew testDebugUnitTest assembleDebug     # JDK 21 + Gradle via mise, or any JDK 17+ with the Android SDK
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release build: create `keystore.properties` (git-ignored) next to `settings.gradle.kts` with `storeFile`, `storePassword`, `keyAlias`, `keyPassword`, then run `./gradlew assembleRelease`. Without it the release APK is unsigned.

Source lives in `app/src/main/kotlin/dev/lakhberg/inkpad/`: `DrawingViewModel.kt` (state), `MainActivity.kt` (canvas and input layers), `EditorChrome.kt` / `Tabs.kt` (toolbar and tabs), `HomeScreen.kt`, `SettingsScreen.kt`, `NotebookStore.kt` / `PageFile.kt` (storage), `Pens.kt` / `PenCurves.kt` (brushes).

## Notes

- Page files use the Ink library's own stroke encoding inside a small versioned container, so notebooks keep loading across updates.
- A release APK signed with a new key cannot be installed over a build signed with a different key: use **Settings, Backup** first, uninstall, install, then **Restore**.

## License

MIT, see [LICENSE](LICENSE).

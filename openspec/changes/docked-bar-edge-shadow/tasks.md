# Tasks

## 1. Docked top-edge fade

- [x] 1.1 Add the fade's state helper (top edge or none) and cached gradient paint to `DockView`, and draw it in the docked surface branch of `onDraw` just inside the surface top; verify `./gradlew :app:compileDebugKotlin` succeeds
- [x] 1.2 Add Robolectric native-graphics pixel tests in `DockViewTest` for the idle docked bar in light theme, dark theme and with a light app color matched (top row darker within the 10%/20% bound, exact surface color from 1.5 dp down); verify they pass
- [x] 1.3 Add a pixel test with a first-run tip's room held above the surface (fade at the surface edge, transparent row just above it); verify it passes

## 2. Unchanged modes and layout

- [x] 2.1 Add tests that the open ABC keyboard's top rows are the plain surface color (superseded by 4.1) and that floating, collapsed and the open cursor pad report no fade, and that the idle and dictating docked heights stay bar plus handle; verify they pass
- [x] 2.2 Run the full `DockViewTest` and `PopKeysTest` classes (handle gestures, insets and keyboard behavior); verify all pass
- [x] 2.3 Render the dock previews with `./gradlew -Prender :app:testDebugUnitTest --tests '*RenderDockTest'` and verify the light and dark idle renders show the fade at the surface top and none before the change (the run's later keyboard scene fails on a missing `?123` key at the base commit too; tracked as voicebar-jna)

## 3. Integration

- [x] 3.1 Build the debug APK with `./gradlew :app:assembleDebug` and run `openspec validate docked-bar-edge-shadow --strict`; verify both succeed

## 4. Tap keyboard follow-up (voicebar-rha)

- [x] 4.1 Draw the same fade at the docked surface's top edge while the ABC keyboard is open (docked, opened from the floating pill, and while its room closes back into the bar), leaving the cursor pad, floating and collapsed bars unchanged; replace the plain-ABC assertion with pixel tests at the keyboard surface's top edge (docked, from floating, below its menu's see-through room) and verify the soft-edge `DockViewTest` methods pass
- [x] 4.2 Build the signed release with `./gradlew assembleRelease`, verify its version, signer and manifest, and run `openspec validate docked-bar-edge-shadow --strict`

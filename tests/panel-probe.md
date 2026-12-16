# Physical display regression test

Use a disposable Android 15+ emulator with a single physical display, Shizuku running and no personal data. The test build has an exported test activity. Install it only on the emulator.

1. Build with `./gradlew -PpanelProbe :app:assembleDebug` and install the debug APK. Its package must end in `.probe`. Enable the probe's DroidPort accessibility service.
2. Launch the test target and approve whole-screen capture in the emulator.

   ```sh
   target=org.dogcentral.droidport.probe/org.dogcentral.droidport.PanelProbe
   adb -e shell am start -n "$target"
   ```

3. Run the blank command. Grant Shizuku access in the emulator and repeat the command after the prompt closes.

   ```sh
   adb -e shell am start --activity-single-top -n "$target" -a probe.blank
   ```

4. Within the two-minute test capture, verify that the physical display stays off while the virtual display remains on. The capture log should change from RED to GREEN after the accessibility gesture, before restoration.

   ```sh
   adb -e shell dumpsys SurfaceFlinger | grep powerMode
   adb -e shell am start --activity-single-top -n "$target" -a probe.tap
   sleep 2
   adb -e shell dumpsys SurfaceFlinger | grep powerMode
   adb -e logcat -d -s PanelProbe:I | tail
   adb -e shell am start --activity-single-top -n "$target" -a probe.restore
   sleep 2
   adb -e shell dumpsys SurfaceFlinger | grep powerMode
   ```

5. Repeat blank, then run `adb -e shell am force-stop org.dogcentral.droidport.probe`. Verify the physical display returns to On. Discard the emulator.

The probe exercises the Shizuku controller, MediaProjection and RemoteInput. Test WebRTC separately with ConnectionTest on an ARM64 device using `-PisolatedTest` for a separate debug package. Build without either property for normal use.

## Power button wake test

On a disposable emulator with a lock screen and the probe accessibility service enabled,
start the probe in a fresh process with action **probe.wake** instead of **probe.blank**.
Press power within 10 seconds. The test supplies a wrong password at 12 seconds and a
valid password at 16 seconds to the standby handler without starting screen capture.
Check the WakeProbe log for HTTP 403 with interactive=false and then HTTP 200 with
interactive=true. Both samples should show locked=true. This tests the Android handler
independently of the Tailnet transport.

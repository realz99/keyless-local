# Keyless Local · Android 1.0.1

This independent build uses the Keyless accessibility service, floating mic, recorder, insertion logic, settings, local history and Rust speech engine. The setup and settings screens are native Kotlin views with the Keyless Instrument Sans font. This build uses its own package ID, app.keyless.local, and its own signing identity. It does not replace Keyless or import its history. Leave only one of the two accessibility services enabled to avoid duplicate controls.

[Download the signed APK](https://github.com/realz99/keyless-local/releases/download/v1.0.1/Keyless-Local-1.0.1.apk) · [Release and checksum](https://github.com/realz99/keyless-local/releases/tag/v1.0.1)

## Using the app

1. Install on Android 11 or newer, 64-bit ARM or x86-64. Launch Keyless Local and grant microphone access.
2. Read the accessibility disclosure and open Android settings. Pick Keyless Local under downloaded or installed services, then switch it on. Accessibility can inspect and interact with other apps. Only grant this to a build you trust. If Android restricts the switch, use the help link on the home screen to find App info. See [Android restricted settings](https://support.google.com/android/answer/12623953).
3. Return to the app. Tap Try it to open your usual keyboard. Tap the floating mic, speak and tap the tick. Alternatively hold the mic for at least 350 ms and release to finish. The cross cancels. Drag the resting mic to move it. The last side and height are remembered.
4. Try another app. Speech is sent to the current text field for review. Keyless Local does not press Send. Closing the keyboard or moving to another field during a take may discard that take. A take is limited to ten minutes. On a failed insert, the Copy action lets you place the text on the Android clipboard.

Use the sliders icon for language packs, custom words, English filler cleanup, mic size, preview, vibration and history. English is selected initially. English, Spanish, Italian and Portuguese work without a download. For other languages, tap Get, wait for the pack, tap Select and choose languages. If several are enabled, a local detector picks one per recording. For short utterances, selecting a single language avoids the detection delay.

## Keeping the mic available

- **Always ready** starts a foreground service from the visible app. Allow the microphone and notifications when asked. Tap the ongoing notification to reopen Keyless Local or use **Stop Always ready** to end that service. The microphone opens only for a dictation. This setting can increase battery use. Android or the phone manufacturer can still stop the app. Start it again after a reboot or force stop.
- **Settings → Battery & auto-start** opens instructions and a shortcut to App info. Check the phone's background power controls. On Vivo, look for Auto-start as well. The exact names vary by firmware.
- **Compatibility mode** starts enabled on Vivo. It uses the focused editable field for insertion and avoids requesting Android 13's extra editor connection. If you change this setting, reconnect Accessibility. Some editors do not support this method.
- **Connection check** distinguishes the Android selection from a connected service. The volume shortcut is separate. If the main switch turns off, check the last connection, last issue and process exit time. The report stays local unless you copy it. A previous exit may be unrelated.
- **Check with Shizuku** is optional. The Shizuku grant is powerful. This build uses it for a read-only check of three app-operation modes for app.keyless.local. It never changes Accessibility or other apps. The results are diagnostic and may be unavailable on some devices. Revoke the grant in Shizuku after checking.
- **Keyless Voice** lets you dictate even if the floating mic cannot connect. In Settings → Keyless Voice, enable it in Android keyboard settings, then return and choose it as your keyboard. In a text field tap Dictate, then Stop & type. Tap Keyboard to switch back. This keyboard can access the current editor. It skips detected password and non-prose inputs. Only use keyboards you trust.

## Optional ADB setup

Settings → ADB setup shows commands for your Android version and a separate reversible battery option. Run only the commands you want from a trusted computer with [Android platform tools](https://developer.android.com/tools/adb) connected to your own phone. Confirm the device with `adb devices` first. Use the normal Android prompts if preferred. Turn off debugging afterwards.

```sh
adb shell pm grant --user current app.keyless.local android.permission.RECORD_AUDIO
# Android 13 and later only
adb shell pm grant --user current app.keyless.local android.permission.POST_NOTIFICATIONS
```

Optionally relax Doze limits for this app only. Some devices restrict these commands. This can increase battery use and does not override Vivo controls.

```sh
adb shell cmd deviceidle whitelist +app.keyless.local
```

To remove that exemption run `adb shell cmd deviceidle whitelist -app.keyless.local`. Revoke runtime permissions in App info. Check the result under Connection check. Accessibility still requires a user choice in Android settings. There is no device administrator, device owner, root or secure settings write requirement.

## Data and compatibility

- Recording starts with the mic gesture. Speech recognition and preview run locally. The release recorder does not read from or write to audio files.
- The service checks for the keyboard window, input type and focused field. Android 13+ offers the accessibility input connection. The service can use nearby text for spacing and capitals. The older fallback can read and replace the whole editable field to insert at the selection. It skips detected password, numeric, phone and date inputs and the lock screen. A third-party editor can mislabel a field. Avoid dictating sensitive information.
- Recent history starts off. When enabled, up to 300 transcripts plus time, duration, destination app name and language are kept in private app storage. Long-press a transcript to delete it, or use Clear to erase history. Disabling history stops new saves. Clear previously saved entries separately. No cloud backup is requested. Explicit copying exposes text to the system clipboard.
- The internet permission supports optional language downloads from Hugging Face. Pack sizes and SHA-256 checksums are pinned in app/assets/packs.json. Audio, dictations and custom vocabulary are not sent to that service. There are no analytics or Play update libraries.
- Some apps use nonstandard editors or hide accessibility data. Some device vendors suspend accessibility services or silence background microphones. If no bubble appears, check the floating mic switch, Android Accessibility, on-screen keyboard and input type. If it hears nothing, check microphone permission, system microphone privacy and competing audio apps. A hardware keyboard alone does not trigger the overlay.

## Rebuilding on Linux x86-64

Use JDK 21, Kotlin command-line compiler 2.2.21 (bin on PATH), Android SDK platform 36 and build-tools 36.0.0, Android NDK r29, Rust stable (tested with 1.101.0), zip, gzip, openssl, Python 3 and curl. No Flutter SDK is needed. First use of Cargo downloads locked Rust dependencies. The speech pack and native TinyASR sources are included.

The GitHub copy stores the compressed speech model in ten parts to fit the connector’s upload limit. Each build and test command runs `./prepare-model.sh` automatically. It joins those parts offline and checks the resulting SHA-256 against the original before use. The installed Android app contains the original single pack. To use `python3 test/assets.py` directly, run `./prepare-model.sh` first.

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/29.0.14206865" # or the path to your r29
rustup target add aarch64-linux-android x86_64-linux-android
./build.sh
./test.sh
./smoke.sh
```

The build produces build/Keyless-Local-1.0.1.apk and verifies its signature and 16 KB zip alignment. Keep build/local.jks and build/signing.pass private and backed up if you want to issue updates to your own builds. The delivered APK's private key is excluded. A new signing key cannot update the delivered APK in place. Uninstalling removes app data. The source includes the release microphone implementation only.

After building and running the unit tests, optionally run `./test/android.sh` with unzip installed. It downloads and verifies the pinned Robolectric dependencies (roughly 530 MB). The Android 14 and 15 simulations exercise the home switch, connection states, notification updates, Stop, missing permissions, ADB command selection and voice keyboard view. Physical device validation, including Vivo power management and Shizuku, remains necessary.

The JVM tests cover the input type filter, spacing, punctuation and filler cleanup. The asset test checks the language catalogue and hashes of the bundled speech and VAD models. The smoke test exercises all four bundled languages with silence. Pass an absolute path to a 16 kHz mono signed 16-bit little-endian raw English speech recording to exercise live and final recognition. The test prints the transcript locally.

## Sources and changes

- [Shizuku API 13.1.5](https://github.com/RikkaApps/Shizuku-API) by RikkaW, MIT. See app/assets/Shizuku.txt and vendor/shizuku for provenance and verification.

- [Keyless](https://github.com/inclinedadarsh/keyless) by Adarsh Dubey, snapshot 993e2c5377c3a8d291ae8ca895f01c59c632395efd0fe0a5f1da1e878ff0c967, MIT. See LICENSE. Changes include the native UI and build, package and JNI names, bundled language choice, history default, focus checks, cancellation and explicit clipboard fallback. The original Flutter host and Google Play update code are omitted.
- [tinyasr.blood](https://github.com/mahimairaja/tinyasr.blood) model from [the pinned model repository](https://huggingface.co/mahimairaja/tinyasr.blood/tree/bcdcf77de15bdc888741d90eda0e949b81a732c6). The Android build uses the en-es-it-pt TZF model and Silero VAD with the [TinyASR](https://github.com/dkaraush/tinyasr) Rust CPU engine that ships in Keyless. The Metal runtime is specific to Apple hardware. See app/assets/NOTICE, app/assets/LICENSE and native/vendor/tinyasr/VENDORED.md. TinyASR and its models use Apache-2.0, Silero VAD uses MIT. The language detector and paragraph model come from Keyless.
- Instrument Sans is distributed under the SIL Open Font License in app/assets/fonts/OFL.txt.

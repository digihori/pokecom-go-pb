# Pokecom GO PB

English · [日本語](README.ja.md)

**A workshop for PB BASIC programs**

**Pokecom GO PB** is a project to recreate the CASIO PB-100 series BASIC environment.

- **Pokecon PB Atelier** is the desktop app for writing, editing, running, and debugging BASIC programs. Open the debugger from the Window menu to inspect the source, execution position, and variables.
- **Pokecon PB Player** brings the PB-100-style keys and LCD to Android and iOS. You can run and edit BASIC programs on the device, save or load all ten program banks, and read the in-app help in English or Japanese.

The apps share a BASIC engine and use the same UTF-8 `.bas` format. You can exchange files in either direction or send a program from Atelier to Player using a single QR code.

The planned technical preview covers Player on Android and iOS and Atelier on macOS, with Windows and Linux builds of Atelier also planned. WAV import and export for PB-100 cassette transfer are still in development.

![Project concept illustration](docs/images/pokecom-go-pb-concept-v2.png)

## Getting started

### Atelier on macOS

Double-click `run.command` or run it from the repository root:

```sh
./run.command
```

The script finds JBR or JDK 21, builds the current source, and launches Atelier. The first build requires an internet connection. If `JAVA_HOME` points to JDK 21, the script uses it. You can also invoke the script from another working directory.

### Player on Android

Open the repository in Android Studio and configure Android SDK 36 and JDK 21 for Gradle. After syncing, select the `player-android` run configuration, choose an emulator or device, and click Run. To build an APK from a terminal, run:

```sh
./gradlew -PincludePlayer=true :player-android:assembleDebug
```

### Player on iOS

Open `player-ios/PokecomPBPlayer.xcodeproj` in Xcode, select the **Pokecom PB Player** scheme and an iPhone or iPad simulator, then click Run. Xcode builds the Kotlin/Native framework. If Xcode cannot find a JDK for Gradle, set `JAVA_HOME` in a terminal and start the build with `xcodebuild`.

To build for the iOS simulator on an Apple Silicon Mac, run this from the repository root:

```sh
xcodebuild -project player-ios/PokecomPBPlayer.xcodeproj \
  -scheme 'Pokecom PB Player' -configuration Debug \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath player-ios/build/xcode CODE_SIGNING_ALLOWED=NO build
```

To run on a device, select a team under **Signing & Capabilities** in Xcode.

In either mobile app, use **Programs** in the upper-right menu to save or load a UTF-8 `.bas` file. Loading a file replaces all program banks. Programs and the selected PB-100 or FX-700P skin are saved locally.

## Development

Set `JAVA_HOME` to JBR or JDK 21 and run:

```sh
./gradlew verify
./gradlew :desktop-app:run
```

Build the earlier technical prototype separately in `prototypes/foundation`.

## Documentation

- [Atelier and Player user guide and feature coverage (Japanese)](docs/first-edition.md)
- [Player privacy policy (English)](docs/player-content/en/privacy.md) · [日本語](docs/player-content/ja/privacy.md)
- [Initial distribution candidate and verification scope (Japanese)](docs/implementation-i6a.md)
- [Project status and development handoff (Japanese)](docs/handoff-2026-12-02.md)
- [Project requirements (Japanese)](docs/requirements.md)
- [BASIC specification based on pokecom2 (Japanese)](docs/basic-specification.md)
- [System design and implementation plan (Japanese)](docs/design-and-implementation-plan.md)
- [PB special characters and escape codes (Japanese)](docs/references/escape-codes.md)
- [Notes on the existing WAV conversion script (Japanese)](docs/references/pbsavea-review.md)
- [Full development document index (Japanese)](README.ja.md)

## License

Pokecom GO PB is distributed under the [MIT License](LICENSE). Third-party components retain their own licenses. See the [Player third-party license notices](docs/player-content/en/licenses.md).

To update the in-app Help, About, and Privacy Policy text, edit the English and Japanese Markdown files in [docs/player-content](docs/player-content). The Android and iOS builds bundle those documents along with the root MIT license.

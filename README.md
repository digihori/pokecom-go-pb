# Pokecom GO PB

English · [日本語](README.ja.md)

Pokecom GO PB recreates the BASIC environment of the CASIO PB-100 series.

## Pokecom PB Atelier — Technical Preview 0.1.6

Atelier is a desktop app for writing, running, and debugging PB BASIC programs.

- **Compact Mode** shows the pocket computer panel. **Development Mode** adds a file tree and an embedded debugger with resizable panes.
- Open UTF-8 `.bas` files from the tree, edit them in your system editor, and see saved changes in Atelier. The tree can also display a QR code, export a WAV, or prepare a serial transfer.
- Export PB cassette WAV files and decode incoming WAV recordings. The analyzer shows the waveform, raw bytes, BASIC source, and diagnostics.
- Send and receive BASIC through a compatible serial adapter. The send preview identifies whether to put the device in `LOAD` or `LOAD A` standby.

**[Download from GitHub Releases](https://github.com/digihori/pokecom-go-pb/releases)**

The desktop packaging workflow builds a macOS DMG for Apple Silicon (macOS 13 or later), a Windows x64 MSI, and a Linux amd64 DEB. Release assets depend on the release. Some BASIC behavior may differ from the original hardware.

In Atelier, choose **Help → Atelier Help** for the offline guide or **Help → Open GitHub Repository** to open the project in your browser.

- [User guide (Japanese)](docs/first-edition.md)
- [Build and packaging instructions](docs/develop/build.md)
- [Sample BASIC programs](examples/)

## Pokecom PB Player

Player brings the PB-style keys and LCD to Android and iPhone. Exchange `.bas` files with Atelier or send programs from Atelier using a QR code. See the [Player help](docs/player-content/en/player.md) and [privacy policy](docs/player-content/en/privacy.md).

[Development documentation](docs/develop/README.md) · [MIT License](LICENSE) · [Player third-party licenses](docs/player-content/en/licenses.md)

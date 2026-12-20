# Pokecom GO PB

English · [日本語](README.ja.md)

Pokecom GO PB recreates the BASIC environment of the CASIO PB-100 series.

## Getting Started

When pocket computers caught on in the 1980s, Casio and Sharp each had their fans. Casio's PB-100 was programmed in BASIC, with no facility for entering machine-language programs. Its BASIC interpreter was fast enough for action games.

The original Pokecom GO series offered separate Sharp and Casio apps for Android. **Pokecom PB Atelier** brings PB BASIC development to the desktop, where you can write, run, and debug programs. The mobile companion, **Pokecom PB Player**, adds iPhone support alongside Android. Transfer your work from Atelier to Player, and you can take your own games with you and enjoy playing them anywhere.

You can SAVE and LOAD programs on a physical pocket computer using WAV audio over its cassette interface. A compatible USB serial interface provides faster transfers. That makes it easier to try programs written in Atelier on the original hardware and bring programs from the pocket computer back into Atelier for editing.

Support for the original Pokecom GO series has ended. Future support will focus on Pokecom PB Atelier and Pokecom PB Player.

## Pokecom PB Atelier — 1.1.0

Atelier is a desktop app for writing, running, and debugging PB BASIC programs.

- Choose from three BASIC modes — V1 with V2 extensions (default), strict V1 (PB-100), or strict V2 (PB-110).
- Opening a `.bas` file with bank headers replaces all banks. Files without headers load into the selected bank. The **Tools** menu groups cassette WAV and serial transfer commands.
- **Compact Mode** shows the pocket computer panel. **Development Mode** adds a file tree and an embedded debugger with resizable panes.
- Open UTF-8 `.bas` files from the tree, edit them in your system editor, and see saved changes in Atelier. The tree can also display a QR code, export a WAV, or prepare a serial transfer.
- Export PB cassette WAV files and decode incoming WAV recordings. The analyzer shows the waveform, raw bytes, BASIC source, and diagnostics.
- Send and receive BASIC through a compatible serial adapter. The send preview identifies whether to put the device in `LOAD` or `LOAD A` standby.
- Use **Send Raw File** to preview the file name, size, and leading bytes. Select **Send** to transmit the entire file byte for byte.

**[Download from GitHub Releases](https://github.com/digihori/pokecom-go-pb/releases)**

The desktop packaging workflow builds a macOS DMG for Apple Silicon (macOS 13 or later), a Windows x64 MSI, and a Linux amd64 DEB. Release assets depend on the release. Some BASIC behavior may differ from the original hardware.

In Atelier, choose **Help → Getting Started** to open this introduction or **Help → Atelier Help** for the offline guide.

- [User guide (Japanese)](docs/first-edition.md)
- [Build and packaging instructions](docs/develop/build.md)
- [Sample BASIC programs](examples/)

## Pokecom GO Converter

[Open Converter in your browser](https://pokecom-go-converter.pages.dev/)

Check PB-100 or PB-110 BASIC and generate a `SAVE` or `SAVE A` WAV on your computer or phone. Play it directly into a pocket computer’s cassette interface or download the file. Your source stays in the browser. Once the offline indicator reads “オフライン利用可”, you can use Converter without an internet connection.

## Pokecom PB Player

Player brings the PB-style keys and LCD to Android and iPhone. Exchange `.bas` files with Atelier or send programs from Atelier using a QR code. See the [Player help](docs/player-content/en/player.md) and [privacy policy](docs/player-content/en/privacy.md).

[Development documentation](docs/develop/README.md) · [MIT License](LICENSE) · [Player third-party licenses](docs/player-content/en/licenses.md)

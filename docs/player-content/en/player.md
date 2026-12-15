# What is Player?

Pokecom PB Player lets you write and run PB-100 series BASIC programs on Android and iPhone. The LCD and on-screen keys reproduce the pocket computer's way of working.

## Getting started

Press MODE → 0 for RUN mode or MODE → 1 for WRT mode. In WRT mode, enter a line number and a statement, then press EXE to store the line. Use SHIFT → 0–9 to select a program bank. In RUN mode, SHIFT → 0–9 runs the corresponding bank.

## Saving and transferring programs

In Source Files, Open (.bas) replaces all banks when the file has bank headers, or just the selected bank when it has none. Save writes back to the opened file. For a file without headers, it writes the bank selected when you save. Save As (.bas) lets you choose all banks or the selected bank. Scanning a QR code replaces all banks.

Programs created in Atelier can be sent to Player as a `.bas` file or a QR code. You can also save programs edited in Player to a `.bas` file and open them in Atelier.


## Cassette Transfer

Enter BASIC commands on the Player keypad to transfer cassette WAV files.

| Commands | What they transfer |
| --- | --- |
| `SAVE` / `LOAD` | The selected program bank. `LOAD` replaces that bank. |
| `SAVE A` / `LOAD A` | All ten program banks. `LOAD A` replaces all banks. |
| `PUT` / `GET` | Variable data. |

Use `LOAD` for a single-bank WAV and `LOAD A` for an all-bank WAV.

Choose Play WAV in the same menu to select a WAV file, then tap Play in the dialog. The progress bar shows elapsed time, duration, and percentage. Tap Stop to end playback. Weak cassette signals are adjusted automatically when the WAV decodes successfully. Playback may be loud.

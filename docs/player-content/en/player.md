# What is Player?

Pokecom PB Player lets you write and run PB-100 series BASIC programs on Android, iPhone, and iPad. The LCD and on-screen keys reproduce the pocket computer's way of working.

## Getting started

Press MODE → 0 for RUN mode or MODE → 1 for WRT mode. In WRT mode, enter a line number and a statement, then press EXE to store the line. Use SHIFT → 0–9 to select a program bank. In RUN mode, SHIFT → 0–9 runs the corresponding bank.

## Saving and transferring programs

The Source Files menu lets you open or save a BASIC source file and scan a QR code. Saving exports all ten banks to one `.bas` file. **Opening a source file or scanning a QR code replaces the existing banks.** A BASIC file without bank headers is loaded into P0. Save a copy first if you want to keep the programs already stored on your device.

Programs created in Atelier can be sent to Player as a `.bas` file or a QR code. You can also save programs edited in Player to a `.bas` file and open them in Atelier.


## Cassette Transfer

`SAVE` and `LOAD` transfer BASIC programs through WAV files. `PUT` and `GET` use WAV files for variable data. All four commands use WAV files exclusively. Use Open (.bas) or Save (.bas) in Source Files for BASIC source. Choose Play WAV in the same menu to select a WAV file, then tap Play in the dialog. The progress bar shows elapsed time, duration, and percentage. Tap Stop to end playback. Weak cassette signals are adjusted automatically when the WAV decodes successfully. Playback may be loud.

"""Local, private fixture. Never include generated WAVs in the engine."""
import hashlib
import math
import struct
import pathlib
import sys
import wave

source = pathlib.Path(sys.argv[1])
assert hashlib.sha256(source.read_bytes()).hexdigest() == '611c4701f201888103d04ec92145eab6765dd828fe7a1c9974aabdf2dda94b4e'
dest = pathlib.Path(sys.argv[2])
dest.mkdir(mode=0o700, parents=True, exist_ok=True)
pilot = "--pilot" in sys.argv
tone = b"".join(struct.pack("<hh",round(9000*math.sin(2*math.pi*i/20)),0) for i in range(20)) * 3200
for minutes in ((120,) if pilot else (3, 120)):
    name = "pilot" if pilot else str(minutes)
    with wave.open(str(source)) as recording, wave.open(str(dest / f'{name}.wav'), 'wb') as out:
        out.setparams((2, 2, 48000, minutes * 60 * 48000, 'NONE', ''))
        # 16-bit silence, left-channel real SAVE ending exactly at EOF.
        frames = minutes * 60 * 48000 - recording.getnframes()
        silence = bytes(65536 * 4)
        # Exercise edge detection continuously with 2400 Hz, then one second of silence.
        while pilot and frames > 48000:
            n = min(64000, frames-48000)
            out.writeframesraw(tone[:n*4])
            frames -= n
        while frames:
            n = min(65536, frames)
            out.writeframesraw(silence[:n * 4])
            frames -= n
        while mono := recording.readframes(65536):
            stereo = bytearray(len(mono) * 2)
            stereo[0::4], stereo[1::4] = mono[0::2], mono[1::2]
            out.writeframesraw(stereo)

#!/usr/bin/env python3
"""Regenerate the SeeEye earcon clips (res/raw/seeeye_go.wav, seeeye_no_go.wav).

Usage: python3 seeeye/tools/generate_earcons.py
Writes 44.1kHz 16-bit mono WAVs into seeeye/src/main/res/raw/.
"""
import math, struct, wave, os

RATE = 44100

def tone(freq, ms, vol=0.6, fade_ms=15):
    n = int(RATE * ms / 1000)
    fade = int(RATE * fade_ms / 1000)
    out = []
    for i in range(n):
        env = 1.0
        if i < fade:
            env = i / fade
        elif i > n - fade:
            env = (n - i) / fade
        v = math.sin(2 * math.pi * freq * i / RATE) + 0.25 * math.sin(4 * math.pi * freq * i / RATE)
        out.append(vol * env * v / 1.25)
    return out

def silence(ms):
    return [0.0] * int(RATE * ms / 1000)

def write(path, samples):
    with wave.open(path, 'w') as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE)
        w.writeframes(b''.join(struct.pack('<h', int(max(-1, min(1, s)) * 32767)) for s in samples))
    print(f"wrote {path}")

base = os.path.join(os.path.dirname(__file__), '..', 'src', 'main', 'res', 'raw')
os.makedirs(base, exist_ok=True)
# GO: bright ascending two-note chime
write(os.path.join(base, 'seeeye_go.wav'), tone(660, 120) + tone(880, 160))
# NO-GO: low double buzz
write(os.path.join(base, 'seeeye_no_go.wav'), tone(220, 180, vol=0.7) + silence(70) + tone(196, 220, vol=0.7))

# Génère la sonnerie Roulibre (app/src/main/res/raw/roulibre_ring.wav) avant la compilation.
import math, os, struct, wave

sr = 22050

def tone(freqs, dur, vol=0.55):
    n = int(sr * dur)
    out = []
    for i in range(n):
        t = i / sr
        env = min(1, i / (sr * 0.01), (n - i) / (sr * 0.02))
        v = sum(math.sin(2 * math.pi * f * t) for f in freqs) / len(freqs)
        out.append(v * env * vol)
    return out

def silence(d):
    return [0.0] * int(sr * d)

s = []
for _ in range(2):
    s += tone([880, 1100], 0.35) + silence(0.08) + tone([880, 1100], 0.35) + silence(0.35)
s += silence(0.4)
os.makedirs("app/src/main/res/raw", exist_ok=True)
w = wave.open("app/src/main/res/raw/roulibre_ring.wav", "wb")
w.setnchannels(1)
w.setsampwidth(2)
w.setframerate(sr)
w.writeframes(b"".join(struct.pack("<h", int(max(-1, min(1, x)) * 32767)) for x in s))
w.close()

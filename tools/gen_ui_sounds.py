#!/usr/bin/env python3
"""
Synthesises DeskVR Glass UI sounds (no recorded or third-party audio) into app/src/main/res/raw/.
Soft sine tones with fast attack and exponential decay, 44.1 kHz mono 16-bit WAV.
Frequencies come from design/tokens.json ("sound"). Re-run after changing tokens:
    python3 tools/gen_ui_sounds.py
"""
import json, math, os, struct, wave
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = json.load(open(os.path.join(ROOT, "design", "tokens.json")))["sound"]
OUT = os.path.join(ROOT, "app", "src", "main", "res", "raw")
RATE = 44100

def tone(parts, gain):
    """parts: list of (freq_start, freq_end, seconds, decay_per_s)."""
    out = []
    for f0, f1, dur, decay in parts:
        n = int(RATE * dur); phase = 0.0
        for i in range(n):
            t = i / RATE
            f = f0 + (f1 - f0) * (i / max(1, n - 1))
            phase += 2 * math.pi * f / RATE
            env = min(1.0, t * 600) * math.exp(-t * decay)
            # a touch of the octave for a rounder, glassy timbre
            out.append(gain * env * (0.82 * math.sin(phase) + 0.18 * math.sin(2 * phase)))
    tail = int(RATE * 0.01)
    out += [0.0] * tail
    return out

def write(name, samples):
    os.makedirs(OUT, exist_ok=True)
    with wave.open(os.path.join(OUT, name + ".wav"), "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE)
        w.writeframes(b"".join(struct.pack("<h", int(max(-1, min(1, s)) * 32767)) for s in samples))

write("ui_hover", tone([(S["hoverHz"], S["hoverHz"], 0.025, 160)], 0.10))
write("ui_click", tone([(S["clickHz"], S["clickHz"] * 0.9, 0.05, 70)], 0.30))
write("ui_open", tone([(S["openHz"], S["openHz"], 0.09, 30), (S["openHz"] * 1.5, S["openHz"] * 1.5, 0.14, 22)], 0.22))
write("ui_close", tone([(S["closeHz"] * 1.5, S["closeHz"] * 1.5, 0.08, 34), (S["closeHz"], S["closeHz"], 0.13, 26)], 0.20))
write("ui_recenter", tone([(S["openHz"], S["openHz"], 0.08, 28), (S["openHz"] * 1.25, S["openHz"] * 1.25, 0.08, 28), (S["openHz"] * 1.5, S["openHz"] * 1.5, 0.18, 18)], 0.22))
write("ui_toast", tone([(S["clickHz"] * 0.75, S["clickHz"] * 0.75, 0.12, 30)], 0.14))
# Grab: a low soft "thock" rising slightly; release: the mirror image, falling.
write("ui_grab", tone([(S["clickHz"] * 0.55, S["clickHz"] * 0.7, 0.06, 45)], 0.30))
write("ui_release", tone([(S["clickHz"] * 0.7, S["clickHz"] * 0.5, 0.07, 40)], 0.24))
# Touch: a very short tick for pinch-down on content.
write("ui_touch", tone([(S["clickHz"] * 1.2, S["clickHz"] * 1.2, 0.02, 200)], 0.16))
print("wrote UI sounds to", OUT)

# Places (virtual environments): a soft "whoosh" while the wave of light carries you in or out.
# Filtered noise whose brightness swells as the wave passes you, under a gentle chord that rings on.
def whoosh(dur, peak_at, f_lo, f_hi, chord, gain, seed):
    import random
    rnd = random.Random(seed)
    n = int(RATE * dur); out = []; lp = 0.0; lp2 = 0.0; phases = [0.0] * len(chord)
    for i in range(n):
        t = i / RATE; x = t / dur
        # swell: rises to the peak, then decays (the wave passing you)
        sw = (t / peak_at) ** 2 if t < peak_at else math.exp(-(t - peak_at) * 3.2)
        cutoff = f_lo + (f_hi - f_lo) * (sw ** 0.7)
        a = 1.0 - math.exp(-2 * math.pi * cutoff / RATE)
        lp += a * (rnd.uniform(-1, 1) - lp); lp2 += a * (lp - lp2)
        s = 0.9 * lp2 * sw
        # the chord fades in under the swell and rings to the end
        ch = min(1.0, t / (peak_at * 0.9)) * math.exp(-max(0.0, t - peak_at) * 1.6)
        for k, f in enumerate(chord):
            phases[k] += 2 * math.pi * f * (1.0 + 0.004 * math.sin(2 * math.pi * 5.0 * t + k)) / RATE
            s += 0.07 * ch * math.sin(phases[k]) / len(chord) * 3
        fade = min(1.0, (dur - t) / 0.08)
        out.append(gain * s * fade)
    return out + [0.0] * int(RATE * 0.01)

base = S["openHz"]
write("env_enter", whoosh(2.4, 1.15, 180.0, 2600.0, [base * 0.5, base * 0.63, base * 0.75, base], 0.5, 7))
write("env_leave", whoosh(1.4, 0.6, 160.0, 1800.0, [base * 0.5, base * 0.6, base * 0.75], 0.4, 11))

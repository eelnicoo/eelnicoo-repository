#!/usr/bin/env python3
"""Genera el tono de llamada original de la app («Marimba Teléfono»).

Melodía propia en re mayor pentatónico, sintetizada como una marimba
(fundamental + parciales ~3,9x y ~9,2x con caída exponencial) con un poco
de reverb. También imprime los instantes de cada nota para la vibración
«Sincronizada», que sigue el ritmo del tono.

Uso: python3 marimba.py salida.wav
"""
import sys
import numpy as np

SR = 44100
STEP = 0.135          # semicorchea
CYCLE = 4.05          # duración total de un ciclo (notas + silencio), en s

NOTES = {
    "A2": 110.00, "D3": 146.83, "B2": 123.47, "G2": 98.00,
    "D5": 587.33, "E5": 659.26, "F#5": 739.99, "G5": 783.99, "A5": 880.00,
    "B5": 987.77, "D6": 1174.66, "E6": 1318.51, "F#6": 1479.98, "A4": 440.0,
}

# (nota | None para silencio, acento)
MELODY = [
    ("D5", 1), ("F#5", 0), ("A5", 0), ("F#5", 0), ("B5", 1), ("A5", 0), ("F#5", 0), ("A5", 0),
    ("E5", 1), ("A5", 0), ("B5", 0), ("A5", 0), ("D6", 1), ("B5", 0), ("A5", 0), ("F#5", 0),
    ("D5", 1), ("F#5", 0), ("A5", 0), ("D6", 1), ("E6", 1), (None, 0), ("D6", 2), (None, 0),
]
BASS = [(0, "D3"), (8, "A2"), (16, "G2"), (22, "D3")]


def marimba(freq, dur, vel=1.0):
    t = np.arange(int(dur * SR)) / SR
    tau1 = 0.55 * (440.0 / freq) ** 0.45
    tau2 = tau1 / 3.2
    tau3 = tau1 / 9.0
    y = (np.sin(2 * np.pi * freq * t) * np.exp(-t / tau1)
         + 0.32 * np.sin(2 * np.pi * freq * 3.93 * t) * np.exp(-t / tau2)
         + 0.07 * np.sin(2 * np.pi * freq * 9.24 * t) * np.exp(-t / tau3))
    attack = np.minimum(1.0, t / 0.0025)
    y *= attack
    # golpe de la baqueta: ruido muy corto y suave
    n = int(0.006 * SR)
    click = np.random.default_rng(int(freq)).standard_normal(n) * np.linspace(1, 0, n) * 0.05
    click = np.convolve(click, np.ones(6) / 6, mode="same")
    y[:n] += click
    return y * vel


def main(out):
    total = int(CYCLE * SR)
    mix = np.zeros(total + SR)
    onsets = []
    for i, (note, accent) in enumerate(MELODY):
        if note is None:
            continue
        start = int(i * STEP * SR)
        vel = 0.85 if accent == 0 else 1.0
        dur = 1.6 if accent == 2 else 0.9
        s = marimba(NOTES[note], dur, vel)
        mix[start:start + len(s)] += s
        onsets.append((round(i * STEP * 1000), accent))
    for i, note in BASS:
        start = int(i * STEP * SR)
        s = marimba(NOTES[note], 1.4, 0.55)
        mix[start:start + len(s)] += s

    # reverb sencilla por convolución con ruido que decae
    rng = np.random.default_rng(7)
    ir_t = np.arange(int(0.9 * SR)) / SR
    ir = rng.standard_normal(len(ir_t)) * np.exp(-ir_t / 0.18)
    ir[0] = 0
    ir /= np.sqrt(np.sum(ir ** 2))
    nfft = 1 << int(np.ceil(np.log2(len(mix) + len(ir))))
    wet = np.fft.irfft(np.fft.rfft(mix, nfft) * np.fft.rfft(ir, nfft), nfft)[:len(mix)]
    y = mix + 0.12 * wet

    # el ciclo tiene que cerrar limpio para que el bucle no haga «clic»
    y = y[:total]
    fade = int(0.25 * SR)
    y[-fade:] *= np.linspace(1, 0, fade) ** 2
    y /= np.max(np.abs(y)) / 0.89

    pcm = (y * 32767).astype("<i2")
    import wave
    with wave.open(out, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())
    print("ciclo_ms", int(CYCLE * 1000))
    print("onsets", onsets)


if __name__ == "__main__":
    main(sys.argv[1])

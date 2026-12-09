#!/usr/bin/env python3
"""Analyzes a mono/stereo 16-bit PCM WAV field recording for onset spread between phones."""
import math
import struct
import sys
import wave


def analyze_wav(path: str) -> None:
    with wave.open(path, "rb") as wf:
        sr = wf.getframerate()
        ch = wf.getnchannels()
        sw = wf.getsampwidth()
        nframes = wf.getnframes()
        raw = wf.readframes(nframes)

    if sw != 2:
        raise ValueError(f"Expected 16-bit PCM WAV, got {sw * 8}-bit")

    samples = struct.unpack(f"<{nframes * ch}h", raw)
    mono = [samples[i] / 32768.0 for i in range(0, len(samples), ch)]

    win = max(1, int(sr * 0.002))  # 2 ms RMS windows
    energies = []
    for i in range(0, len(mono), win):
        chunk = mono[i : i + win]
        rms = math.sqrt(sum(x * x for x in chunk) / len(chunk))
        energies.append(rms)

    peak = max(energies) if energies else 0.0
    if peak <= 0.0:
        print("Silence detected in recording.")
        return

    threshold = peak * 0.35
    onsets_ms = []
    cooldown = int(0.150 / 0.002)
    i = 0
    while i < len(energies):
        if energies[i] >= threshold:
            onsets_ms.append(i * 2.0)
            i += cooldown
        else:
            i += 1

    print(f"Sample rate: {sr} Hz | Detected {len(onsets_ms)} onset peaks (ms): {onsets_ms[:20]}")
    if len(onsets_ms) >= 2:
        spread = max(onsets_ms) - min(onsets_ms)
        print(f"Measured onset spread across burst: {spread:.2f} ms")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        print("Usage: analyze_recording.py <recording.wav>")
        sys.exit(1)
    analyze_wav(sys.argv[1])

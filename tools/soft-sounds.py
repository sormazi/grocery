"""Makes the five in-app sounds (G-304). Computed, no recordings. Needs numpy. Usage: tools/soft-sounds.py <out dir>
Send, receive and land are the first typewriter sounds, muffled. Check and claim are felt-covered keys."""
import io, subprocess, sys, wave
import numpy as np
SR = 44100
FIRST = 'ca93928:Android/app/src/main/res/raw/feel_typewriter_%s.wav'  # the louder sounds these replace
# Loudness in dB against the first "send", which happens most and was the loudest. Now it stays in the background.
LEVEL = {'send': -19, 'receive': -18, 'land': -20, 'check': -15, 'claim': -15}
ms = lambda x: int(SR * x / 1000)
def read(data):
    with wave.open(io.BytesIO(data)) as w: return np.frombuffer(w.readframes(w.getnframes()), '<i2') / 32768
def band(x, lo, hi, k=8):
    n = len(x); x = np.pad(x, (0, n)); f = np.fft.rfftfreq(len(x), 1 / SR); X = np.fft.rfft(x)
    return np.fft.irfft(X / np.sqrt(1 + (lo / np.maximum(f, 1)) ** k) / np.sqrt(1 + (f / hi) ** k), len(x))[:n]
def heard(x):
    """Estimated loudness of the loudest 40 ms: A-weighted, with little below 500 Hz, as from a phone speaker."""
    f = np.fft.rfftfreq(len(x), 1 / SR); f2 = np.maximum(f, 1) ** 2
    a = 12194**2 * f2**2 / ((f2 + 20.6**2) * np.sqrt((f2 + 107.7**2) * (f2 + 737.9**2)) * (f2 + 12194**2)) * 1.26
    y = np.fft.irfft(np.fft.rfft(x) * a / np.sqrt(1 + (500 / np.maximum(f, 1)) ** 4), len(x))
    return 10 * np.log10(np.convolve(y ** 2, np.ones(ms(40)) / ms(40)).max() + 1e-12)
def muffled(x, hi):
    y = band(x, 320, hi); return y * np.clip(np.arange(len(y)) / ms(4), 0, 1)
def felt(f, dur=110, warm=.5, rise=5):
    """A round note that dies fast, with hardly any click."""
    t = np.arange(ms(dur)) / SR
    x = sum(a * np.exp(-t / d) * np.sin(2 * np.pi * f * r * t) for r, a, d in ((1, 1, .030), (2, .30 * warm, .018), (2.76, .12 * warm, .010)))
    return x * np.clip(t / (rise / 1000), 0, 1) ** 1.5
def mix(dur, *parts):
    out = np.zeros(ms(dur))
    for at, gain, x in parts:
        i = ms(at); x = (x / np.abs(x).max() * gain)[:len(out) - i]; out[i:i + len(x)] += x
    return out
def main(out):
    first = {m: read(subprocess.check_output(['git', 'show', FIRST % m])) for m in LEVEL}; ref = heard(first['send'])
    sounds = {
        'send': muffled(first['send'], 900), 'receive': muffled(first['receive'], 1300), 'land': muffled(first['land'], 1300),
        'check': mix(190, (0, .7, felt(587)), (70, 1, felt(880))),
        'claim': mix(240, (0, .7, felt(523)), (55, .8, felt(659)), (110, 1, felt(784)))}
    for m, x in sounds.items():
        x[-ms(12):] *= np.linspace(1, 0, ms(12)) ** 2
        x = np.concatenate([x, np.zeros(ms(5))]); x *= 10 ** ((ref + LEVEL[m] - heard(x)) / 20)
        assert np.abs(x).max() < .9, m
        with wave.open(f'{out}/feel_typewriter_{m}.wav', 'wb') as w:
            w.setparams((1, 2, SR, 0, 'NONE', '')); w.writeframes((x * 32767).round().astype('<i2').tobytes())
        print(f'{m:8}{len(x) / SR * 1000:4.0f} ms  {heard(first[m]) - ref:6.1f} -> {heard(x) - ref:6.1f} dB')
if __name__ == '__main__': main(*sys.argv[1:])

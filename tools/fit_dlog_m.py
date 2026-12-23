"""Measures how D-Log M stores brightness, for the exposure slider: tools/fit_dlog_m.py "DJI Avata 2 D-Log M to Rec.709.cube"

DJI doesn't publish the D-Log M curve, but its LUT (free on https://www.dji.com/lut, not included here) shows which
level becomes which grey on a normal screen. This turns those greys back into light and finds the simplest curve,
code = log2(light * b + 1) / log2(b + 1), for which brightening by a stop moves the levels like DJI's own numbers do.
It's an estimate, because the LUT also contains DJI's taste for how a picture should look. Needs numpy.
"""
import sys
import numpy as np

table = np.array([l.split() for l in open(sys.argv[1], errors="replace") if l[:1] in tuple("0123456789")], float)
n = round(len(table) ** (1 / 3))
grey, code = table[[i * (1 + n + n * n) for i in range(n)]].mean(1), np.arange(n) / (n - 1)
screen = np.where(grey < .081, grey / 4.5, ((grey + .099) / 1.099) ** (1 / .45))
light = screen / (1 - .9 * screen)  # undoes the gentle squeeze of highlights that every normal picture has

at = np.linspace(.1, .85, 40)
stops = (-2, -1, 1)
wanted = [np.interp(np.interp(at, code, light) * 2. ** s, light, code) for s in stops]


def error(b):
    k = np.log2(b + 1)
    moved = [np.log2((2 ** (at * k) - 1) * 2. ** s + 1) / k for s in stops]
    return np.sqrt(np.mean([np.where(w < .995, m - w, 0) ** 2 for m, w in zip(moved, wanted)]))


b = min(range(50, 2000), key=error)
print(f"b = {b}, log2(b + 1) = {np.log2(b + 1):.5f}, off by {error(b):.4f} on average, {error(1e-9 + 2000):.4f} at b = 2000")

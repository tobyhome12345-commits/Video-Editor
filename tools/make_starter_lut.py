"""Makes luts/SkyGrade-Starter.cube: DJI D-Log and D-Gamut to normal Rec.709 colour, with a gentle film-like curve.

Follows DJI's published D-Log formula. Drones that record "D-Log M" use a slightly different,
unpublished curve, so DJI's own LUT for that drone will be more exact.
"""
import numpy as np

N = 33

def rgb_to_xyz(primaries, white=(0.3127, 0.3290)):
    m = np.array([[x / y, 1, (1 - x - y) / y] for x, y in primaries]).T
    w = np.array([white[0] / white[1], 1, (1 - sum(white)) / white[1]])
    return m * np.linalg.solve(m, w)

D_GAMUT = [(0.71, 0.31), (0.21, 0.88), (0.09, -0.08)]
REC709 = [(0.64, 0.33), (0.30, 0.60), (0.15, 0.06)]
to709 = np.linalg.inv(rgb_to_xyz(REC709)) @ rgb_to_xyz(D_GAMUT)

def undo_dlog(y):
    return np.where(y <= 0.14, (y - 0.0929) / 6.025, (10 ** (3.89616 * y - 2.27752) - 0.0108) / 0.9892)

axis = np.linspace(0, 1, N)
b, g, r = np.meshgrid(axis, axis, axis, indexing="ij")  # red changes fastest
x = undo_dlog(np.stack([r, g, b], -1).reshape(-1, 3)) @ to709.T
x = np.maximum(x, 0) * 1.15
x = x * (1 + x / 16) / (1 + x * 0.55) * 1.22  # soft highlights, slightly brighter midtones
y = np.where(x < 0.018, 4.5 * x, 1.099 * np.maximum(x, 1e-9) ** 0.45 - 0.099)
y = np.clip(y, 0, 1)
with open("luts/SkyGrade-Starter.cube", "w") as f:
    f.write(f'TITLE "SkyGrade Starter"\n# DJI D-Log / D-Gamut to Rec.709\nLUT_3D_SIZE {N}\n')
    f.writelines("%.5f %.5f %.5f\n" % tuple(p) for p in y)
mid = 0.18
print("grey 18% ->", np.interp(np.log10(mid * .9892 + .0108) * .256663 + .584555, axis, y.reshape(N, N, N, 3)[range(N), range(N), range(N), 0]))

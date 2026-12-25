"""Makes the vibrant LUTs in app/src/main/looks/luts-dlog/, which come with the app, for DJI drones that record D-Log M, such as the Avata 2.

DJI doesn't publish the D-Log M curve, so the tone curve was shaped by eye on real Avata 2 footage. Each look is:
a tone curve per colour channel, then richer colours, with greens and blues adjusted on their own. Colours that
no longer fit on a screen are squeezed in gently, which is what keeps skies from turning into flat cyan.
"""
import numpy as np

N = 33

# Log level in, screen level out. Shade on grass sits near 0.2, sunlit grass near 0.4 and blue sky near 0.7.
TONES = {
    "natural": ([0, .08, .17, .28, .42, .58, .72, .86, 1], [0, .014, .108, .285, .515, .690, .800, .905, .985]),
    "deep": ([0, .08, .17, .28, .42, .58, .72, .86, 1], [0, .008, .088, .262, .505, .690, .800, .905, .985]),
}
# colour: overall richness. green / blue: extra richness. hue: turns yellowish grass towards green, in degrees.
# sky: how much blues are darkened. warm: shifts neutral tones, from blue (-) to gold (+).
LOOKS = {
    "SkyGrade-Vibrant": dict(tone="natural", colour=1.62, green=0.40, blue=0.75, hue=11, sky=0.045, warm=0.0),
    "SkyGrade-Vibrant-Soft": dict(tone="natural", colour=1.36, green=0.25, blue=0.45, hue=9, sky=0.03, warm=0.0),
    "SkyGrade-Vibrant-Golden": dict(tone="deep", colour=1.62, green=0.30, blue=0.65, hue=6, sky=0.04, warm=0.008),
}

M1 = np.array([[.4122214708, .5363325363, .0514459929], [.2119034982, .6806995451, .1073969566], [.0883024619, .2817188376, .6299787005]])
M2 = np.array([[.2104542553, .7936177850, -.0040720468], [1.9779984951, -2.4285922050, .4505937099], [.0259040371, .7827717662, -.8086757660]])


def curve(x, name):
    """A smooth curve through the points that never goes back down (Fritsch-Carlson)."""
    px, py = map(np.array, TONES[name])
    d = np.diff(py) / np.diff(px)
    m = np.concatenate([[d[0]], 2 * d[:-1] * d[1:] / (d[:-1] + d[1:]), [d[-1]]])
    i = np.clip(np.searchsorted(px, x, side="right") - 1, 0, len(d) - 1)
    h = np.diff(px)[i]
    t = (x - px[i]) / h
    return ((2 * t**3 - 3 * t**2 + 1) * py[i] + (t**3 - 2 * t**2 + t) * h * m[i]
            + (3 * t**2 - 2 * t**3) * py[i + 1] + (t**3 - t**2) * h * m[i + 1])


def to_lab(rgb):
    lin = np.where(rgb <= .04045, rgb / 12.92, ((np.maximum(rgb, 0) + .055) / 1.055) ** 2.4)
    return np.cbrt(lin @ M1.T) @ M2.T


def to_rgb(lab):
    lin = (lab @ np.linalg.inv(M2).T) ** 3 @ np.linalg.inv(M1).T
    return np.where(lin <= .0031308, lin * 12.92, 1.055 * np.maximum(lin, 1e-9) ** (1 / 2.4) - .055)


def near(hue, centre, width):
    """1 at this hue, fading smoothly to 0 `width` degrees away."""
    d = np.abs((hue - centre + 180) % 360 - 180)
    return np.where(d < width, .5 + .5 * np.cos(np.pi * d / width), 0)


def grade(log, look):
    k = LOOKS[look]
    lab = to_lab(curve(np.clip(log, 0, 1), k["tone"]))
    L = lab[..., 0]
    mids = np.clip((L - .3) / .4, 0, 1) * np.clip((1 - L) / .25, 0, 1)  # keeps shadows and white clean
    a, b = lab[..., 1] + k["warm"] * .35 * mids, lab[..., 2] + k["warm"] * mids
    C = np.hypot(a, b)
    hue = np.degrees(np.arctan2(b, a)) % 360
    green, blue = near(hue, 128, 50), near(hue, 240, 60)
    # Pale colours get the most help. Ones that are already strong get less, so nothing goes neon.
    boost = 1 + (k["colour"] - 1 + k["green"] * green + k["blue"] * blue) / (1 + (C / .19) ** 2)
    boost = 1 + (boost - 1) * (1 - .6 * np.clip((L - .82) / .18, 0, 1))
    strong = np.clip(C / .04, 0, 1)  # leaves greys alone
    hue = np.radians(hue + k["hue"] * near(hue, 112, 40) * strong)
    L = L - k["sky"] * blue * strong * np.clip((L - .4) / .3, 0, 1)
    C = C * boost

    def fits(c):
        rgb = to_rgb(np.stack([L, c * np.cos(hue), c * np.sin(hue)], -1))
        return (rgb.min(-1) >= 0) & (rgb.max(-1) <= 1)
    lo, hi = np.zeros_like(C), np.full_like(C, .5)
    for _ in range(24):
        mid = (lo + hi) / 2
        ok = fits(mid)
        lo, hi = np.where(ok, mid, lo), np.where(ok, hi, mid)
    limit, knee = np.maximum(lo, 1e-6), .75
    over = np.maximum(C / limit - knee, 0)
    C = np.where(C > knee * limit, limit * (knee + (1 - knee) * over / (over + 1 - knee)), C)
    return np.clip(to_rgb(np.stack([L, C * np.cos(hue), C * np.sin(hue)], -1)), 0, 1)


def table(look):
    axis = np.linspace(0, 1, N)
    b, g, r = np.meshgrid(axis, axis, axis, indexing="ij")  # red changes fastest
    return grade(np.stack([r, g, b], -1), look)


if __name__ == "__main__":
    for look in LOOKS:
        with open(f"app/src/main/looks/luts-dlog/{look}.cube", "w") as f:
            f.write(f'TITLE "{look.replace("-", " ")}"\n# DJI D-Log M to Rec.709, made for the Avata 2\nLUT_3D_SIZE {N}\n')
            f.writelines("%.5f %.5f %.5f\n" % tuple(p) for p in table(look).reshape(-1, 3))

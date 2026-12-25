"""Makes everything the app has for Samsung Log, as filmed by the Galaxy S24 Ultra: the built-in LUTs in
app/src/main/looks/luts-s24/, and the example photos that show what each one does.

The curve and the colours (BT.2020) are the ones Samsung publishes in its Samsung Log white paper, on
https://developer.samsung.com/mobile/samsung-log-video.html. The numbers were taken from
https://github.com/colorjs/color-space/blob/master/spaces/samsunglog.js. The looks are SkyGrade's own.

Each LUT turns the log levels back into light, moves the colours from BT.2020 to the ones a normal screen has, squeezes
the light into what a screen can show, and then adds the look with the same steps as make_vibrant_luts.py.
Needs numpy and pillow.
"""
import os
import numpy as np
from PIL import Image
import make_vibrant_luts as looks

N = 33
TO_709 = np.array([[1.660491, -.587641, -.072850], [-.124550, 1.132900, -.008349], [-.018151, -.100579, 1.118730]])

# Samsung Log level in, screen level out. Black is .125, middle grey .528, white paper .709, and 1 is 12 times as bright.
TONES = {
    "natural": ([0, .125, .207, .28, .36, .44, .528, .62, .709, .80, .90, 1], [0, .004, .052, .118, .210, .320, .455, .620, .770, .880, .950, .990]),
    "deep": ([0, .125, .207, .28, .36, .44, .528, .62, .709, .80, .90, 1], [0, .002, .036, .094, .182, .295, .440, .620, .775, .885, .952, .990]),
    "soft": ([0, .125, .207, .28, .36, .44, .528, .62, .709, .80, .90, 1], [0, .016, .080, .150, .240, .345, .465, .612, .745, .855, .935, .985]),
}
# These colours are already true to life, so the looks need far less help than the ones for D-Log M.
LOOKS = {
    "S24 Natural": dict(tone="natural", colour=1.20, green=0.03, blue=0.10, hue=2, sky=0.0, warm=0.0),
    "S24 Vibrant": dict(tone="natural", colour=1.46, green=0.32, blue=0.42, hue=6, sky=0.03, warm=0.0),
    "S24 Soft": dict(tone="soft", colour=1.22, green=0.10, blue=0.15, hue=4, sky=0.01, warm=0.002),
    "S24 Golden": dict(tone="deep", colour=1.36, green=0.12, blue=0.25, hue=2, sky=0.03, warm=0.012),
}

D_LOG_M = looks.TONES, looks.LOOKS


def to_light(code):
    return np.where(code >= .206561909, 10 ** ((code - .720504856) / .258984868) - .0003645, .016904 - 10 ** ((code + .24597) / -.20942))


def to_code(light):
    light = np.maximum(light, -.05)
    return np.where(light >= .01, .258984868 * np.log10(np.maximum(light, .01) + .0003645) + .720504856,
                    -.20942 * np.log10(.016904 - np.minimum(light, .01)) - .24597)


def on_screen(code):
    """Samsung Log to log levels with a normal screen's colours."""
    light = to_light(np.clip(code, 0, 1)) @ TO_709.T
    # Colours a screen can't show have a channel below zero. Eases those in, instead of cutting them off.
    top = np.maximum(light.max(-1, keepdims=True), 1e-6)
    far = (top - light) / top
    far = np.where(far > .8, .8 + .2 * (1 - np.exp(-(far - .8) / .2)), far)
    return np.where(top > .001, top * (1 - far), light)


def grade(code, look):
    looks.TONES, looks.LOOKS = TONES, LOOKS
    return looks.grade(to_code(on_screen(code)), look)


def scenes(photos):
    """The app's three D-Log M photos, as the S24 Ultra would have filmed them: made to look normal with one of the D-Log M
    LUTs first, and then turned back into the light that S24 Natural makes that same picture from."""
    looks.TONES, looks.LOOKS = D_LOG_M
    normal = looks.grade(photos, "SkyGrade-Vibrant-Soft")
    looks.TONES = TONES
    codes = np.linspace(.125, 1, 2000)
    light = to_light(np.interp(normal, looks.curve(codes, "natural"), codes))
    return to_code(light @ np.linalg.inv(TO_709).T)


if __name__ == "__main__":
    os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../app/src/main"))
    os.makedirs("looks/luts-s24", exist_ok=True)
    axis = np.linspace(0, 1, N)
    b, g, r = np.meshgrid(axis, axis, axis, indexing="ij")  # red changes fastest
    for look in LOOKS:
        with open(f"looks/luts-s24/{look}.cube", "w") as f:
            f.write(f'TITLE "{look}"\n# Samsung Log (BT.2020) to Rec.709, made for the Galaxy S24 Ultra\nLUT_3D_SIZE {N}\n')
            f.writelines("%.4f %.4f %.4f\n" % tuple(p) for p in grade(np.stack([r, g, b], -1), look).reshape(-1, 3))
    photos = np.asarray(Image.open("res/drawable-nodpi/lut_scenes.webp").convert("RGB")) / 255
    Image.fromarray((scenes(photos).clip(0, 1) * 255 + .5).astype("uint8")).save("res/drawable-nodpi/lut_scenes_s24.webp", quality=92, method=6)

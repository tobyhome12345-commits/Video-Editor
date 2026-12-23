"""Makes the small clips used by the on-device tests. Needs numpy and ffmpeg.

flight_dlog_4k.mp4  4K 10-bit HEVC 29.97 fps with sound, flat log look, camera drifting over hills
flight_4k_8bit.mp4  the same in 8-bit, because emulators often can't decode 10-bit HEVC
portrait.mp4        the same scene, 1080p H.264, with a 90 degree rotation tag
sound_only.mp4      no video track
prores.mov          a codec the phone can't decode
broken.mp4          not a video at all
"""
import os, subprocess, sys
import numpy as np

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
W, H, N = 960, 540, 180
FF = ["ffmpeg", "-y", "-loglevel", "error"]

def ridge(x, seed, base, amp):
    r = np.random.default_rng(seed)
    y = np.zeros_like(x)
    for k in range(1, 8):
        y += np.sin(x * 0.0022 * 1.9**k + r.uniform(0, 6.28)) * amp / 1.75**k
    return base + y

def dlog(x):  # DJI D-Log curve
    return np.where(x <= 0.0078, 6.025 * x + 0.0929, np.log10(np.maximum(x, 1e-6) * 0.9892 + 0.0108) * 0.256663 + 0.584555)

yy, xx = np.mgrid[0:H, 0:W].astype(np.float32)
layers = [(1, 270, 60, .25, (.42, .30, .30)), (2, 320, 70, .5, (.20, .17, .21)),
          (3, 390, 80, 1., (.07, .10, .10)), (4, 470, 80, 2., (.02, .045, .03))]
def frame(i):
    t = np.clip(yy / 330, 0, 1)[..., None]
    img = (1 - t) * np.array([.10, .22, .42]) + t * np.array([1.0, .52, .24])
    d = np.hypot(xx - 640 + i * .1, yy - 225)
    img += (np.exp(-d / 60) * 1.6 + (d < 20) * 3)[..., None] * np.array([1, .75, .45])
    for seed, base, amp, speed, col in layers:
        top = ridge(xx[0] + i * speed * 2.2, seed, base, amp)
        a = np.clip(yy - top[None, :], 0, 1)[..., None]
        haze = np.clip((yy - top[None, :]) / 160, 0, 1)[..., None]
        img = img * (1 - a) + a * np.array(col) * (1.35 - .6 * haze)
    return (np.clip(dlog(img), 0, 1) * 65535).astype("<u2").tobytes()

audio = ["-f", "lavfi", "-i", "aevalsrc=0.15*sin(2*PI*220*t)*(0.6+0.4*sin(2*PI*0.5*t)):s=48000:d=6"]
tags = ["-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709", "-color_range", "tv"]
master = os.path.join(out, "flight_dlog_4k.mp4")
p = subprocess.Popen(FF + ["-f", "rawvideo", "-pix_fmt", "rgb48le", "-s", f"{W}x{H}", "-r", "30000/1001", "-i", "-", *audio,
    "-vf", "scale=3840:2160:flags=bicubic:out_color_matrix=bt709,format=yuv420p10le",
    "-c:v", "libx265", "-preset", "veryfast", "-crf", "24", "-tag:v", "hvc1", "-x265-params", "log-level=error:keyint=30", *tags,
    "-c:a", "aac", "-shortest", "-movflags", "+faststart", master], stdin=subprocess.PIPE)
for i in range(N):
    p.stdin.write(frame(i))
p.stdin.close()
assert p.wait() == 0

def ff(*a): subprocess.run(FF + list(a), check=True)
ff("-i", master, "-vf", "format=yuv420p", "-c:v", "libx265", "-preset", "veryfast", "-crf", "24", "-tag:v", "hvc1",
   "-x265-params", "log-level=error:keyint=30", *tags, "-c:a", "copy", os.path.join(out, "flight_4k_8bit.mp4"))
tmp = os.path.join(out, "tmp.mp4")
ff("-i", master, "-t", "3", "-vf", "crop=1215:2160,scale=1080:1920,transpose=1,format=yuv420p", "-c:v", "libx264", "-crf", "26", "-c:a", "aac", tmp)
ff("-display_rotation", "90", "-i", tmp, "-c", "copy", os.path.join(out, "portrait.mp4"))
os.remove(tmp)
ff("-i", master, "-vn", "-c:a", "copy", os.path.join(out, "sound_only.mp4"))
ff("-i", master, "-t", "0.3", "-vf", "scale=640:360", "-c:v", "prores_ks", "-profile:v", "0", "-c:a", "aac", os.path.join(out, "prores.mov"))
with open(os.path.join(out, "broken.mp4"), "wb") as f:
    f.write(b"this is definitely not a video " * 400)

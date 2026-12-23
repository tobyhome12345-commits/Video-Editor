#!/usr/bin/env python3
"""Measures how shaky videos are, to check that steadying really steadies: tools/check_steady.py before.mp4 after.mp4

Also takes maps from native/examples/steady_data.rs: tools/check_steady.py clip.mp4 out.map0 out.map-35
"movement" is how far the picture moves each frame, and "jerk" how much that changes, in pixels at 848 wide.
Needs numpy and ffmpeg.
"""
import subprocess, sys
import numpy as np

W, H = 424, 240


def frames(path):
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", path, "-map", "0:v:0", "-vf", f"scale={W}:{H},format=gray", "-frames:v", "200",
                          "-f", "rawvideo", "-"], check=True, capture_output=True).stdout
    return np.frombuffer(raw, np.uint8).reshape(-1, H, W).astype(np.float32)


def flow(video):
    """Phase correlation between neighbouring frames, on the detail that survives compression."""
    h, w = H - 40, W - 40
    window = np.outer(np.hanning(h), np.hanning(w))
    smooth = np.exp(-(np.fft.fftfreq(h)[:, None] ** 2 + np.fft.fftfreq(w)[None] ** 2) / (2 * 0.12 ** 2))
    spectra = [np.fft.fft2((f[20:-20, 20:-20] - f[20:-20, 20:-20].mean()) * window) for f in video]
    peak = lambda a, b, c: 0 if a - 2 * b + c == 0 else (a - c) / (a - 2 * b + c) / 2
    moves = []
    for a, b in zip(spectra, spectra[1:]):
        c = np.fft.ifft2(np.conj(a) * b / (np.abs(a * b) + 1e-3) * smooth).real
        y, x = np.unravel_index(c.argmax(), c.shape)
        dy = y + peak(c[y - 1, x], c[y, x], c[(y + 1) % h, x])
        dx = x + peak(c[y, x - 1], c[y, x], c[y, (x + 1) % w])
        moves.append(((dx + w / 2) % w - w / 2, (dy + h / 2) % h - h / 2))
    return np.array(moves) * 848 / W


def warp(video, path):
    maps = np.fromfile(path, np.float32).reshape(-1, 30, 54, 2)
    gy, gx = (np.arange(H) + 0.5) / H * 30 - 0.5, (np.arange(W) + 0.5) / W * 54 - 0.5
    y0, x0 = np.clip(gy.astype(int), 0, 28), np.clip(gx.astype(int), 0, 52)
    wy, wx = (gy - y0)[:, None, None], (gx - x0)[None, :, None]
    for frame, m in zip(video, maps):
        row = lambda y: m[y][:, x0] * (1 - wx) + m[y][:, x0 + 1] * wx
        at = row(y0) * (1 - wy) + row(y0 + 1) * wy
        x, y = np.clip(at[..., 0] * W - 0.5, 0, W - 1.01), np.clip(at[..., 1] * H - 0.5, 0, H - 1.01)
        xi, yi = x.astype(int), y.astype(int)
        fx, fy = x - xi, y - yi
        yield (frame[yi, xi] * (1 - fx) + frame[yi, xi + 1] * fx) * (1 - fy) + (frame[yi + 1, xi] * (1 - fx) + frame[yi + 1, xi + 1] * fx) * fy


first = frames(sys.argv[1])
for path in sys.argv[1:]:
    moves = flow(np.array(list(warp(first, path))) if ".map" in path else frames(path))
    size = lambda v: np.sqrt((v ** 2).sum(1).mean())
    print(f"{path}: movement {size(moves):.2f}, jerk {size(np.diff(moves, axis=0)):.2f}")

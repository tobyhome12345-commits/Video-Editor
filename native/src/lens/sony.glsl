// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2024 Vladimir Pinchuk (https://github.com/VladimirP1)
// SkyGrade: cut down to the lens itself, without the correction some Sony cameras store for each frame.


// Sony native lens model: the camera's lens curve (ray angle at equally spaced image radii) evaluated as a natural
// cubic spline radius -> angle. Layout of params.k1..k6: see sony.rs.
float sony_k(int i) {
    int v = i / 4;
    vec4 q = v == 0 ? params.k1 : v == 1 ? params.k2 : v == 2 ? params.k3 : v == 3 ? params.k4 : v == 4 ? params.k5 : params.k6;
    int c = i - v * 4;
    return c == 0 ? q.x : c == 1 ? q.y : c == 2 ? q.z : q.w;
}
int sony_segments() {
    float n = params.k1.x;
    if (n >= 1.0 && n <= 10.0 && params.k1.y > 0.0 && params.k1.z == 0.0) return int(n);
    return 0;
}
// (y_i, b_i, c_i, d_i) of spline segment i
vec4 sony_segment(int i) {
    float h = params.k1.y;
    float y0 = sony_k(2 + i), y1 = sony_k(3 + i);
    float c0 = i == 0 ? 0.0 : sony_k(13 + i), c1 = sony_k(14 + i); // k[13] holds r_lin, c_0 is 0
    return vec4(y0, (y1 - y0) / h - h * (c1 + 2.0 * c0) / 3.0, c0, (c1 - c0) / (3.0 * h));
}
const float SONY_THETA0 = 0.052359879; // 3 deg, end of the linear region near the optical axis
// Ray angle at normalized image radius r (linear continuation with the end slope outside the knots)
float sony_angle_at(int n, float r) {
    float h = params.k1.y;
    float r_lin = sony_k(13);
    if (r_lin > 0.0 && r < r_lin) return SONY_THETA0 * r / r_lin;
    int i = int(clamp(floor(r / h), 0.0, float(n - 1)));
    vec4 s = sony_segment(i);
    float dx = clamp(r - float(i) * h, 0.0, h);
    float slope = s.y + (2.0 * s.z + 3.0 * s.w * dx) * dx;
    return s.x + (s.y + (s.z + s.w * dx) * dx) * dx + slope * (r - float(i) * h - dx);
}
// Normalized image radius for ray angle theta (inverse of sony_angle_at)
float sony_radius_at(int n, float theta) {
    float h = params.k1.y;
    if (theta <= 0.0) return 0.0;
    float r_lin = sony_k(13);
    if (r_lin > 0.0 && theta < SONY_THETA0) return theta * r_lin / SONY_THETA0;
    int i = 0;
    while (i + 1 < n && theta >= sony_k(3 + i)) { i++; }
    vec4 s = sony_segment(i);
    float y1 = sony_k(3 + i);
    if (theta >= y1) { // past the last knot: linear continuation
        float slope = s.y + (2.0 * s.z + 3.0 * s.w * h) * h;
        return float(n) * h + (slope > 1e-9 ? (theta - y1) / slope : 0.0);
    }
    // Newton on the segment's cubic, starting from the chord
    float dx = h * (theta - s.x) / max(y1 - s.x, 1e-12);
    for (int it = 0; it < 8; ++it) {
        float f = s.x + (s.y + (s.z + s.w * dx) * dx) * dx - theta;
        float fp = s.y + (2.0 * s.z + 3.0 * s.w * dx) * dx;
        if (abs(fp) < 1e-12) break;
        float fix = f / fp;
        dx = clamp(dx - fix, 0.0, h);
        if (abs(fix) < 1e-7) break;
    }
    return float(i) * h + dx;
}

vec2 undistort_point(vec2 pos) {
    int n = sony_segments();
    float r = length(pos);
    // No lens curve: a pinhole, so the image radius is `tan θ`
    if (n == 0) return r < 1e-12? pos : pos * (atan(r) / r);
    if (r < 1e-9) return pos;
    float theta = sony_angle_at(n, r);
    if (theta <= 0.0) return vec2(-99999.0, -99999.0);
    return pos * (theta / r);
}

vec2 distort_point(float x, float y, float z) {
    int n = sony_segments();
    // No lens curve: a pinhole, which has no image of a ray at or past 90°
    if (n == 0) return z > 1e-9? vec2(x, y) / z : vec2(x, y) * 1e9;
    vec2 pos = vec2(x, y);
    float r = length(pos);
    if (r < 1e-12) return vec2(0.0, 0.0);
    float theta = atan(r, z);
    return pos * (sony_radius_at(n, theta) / r);
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 Adrian <adrian.eddy at gmail>
// SkyGrade: cut down to the lens itself, without the correction some Sony cameras store for each frame.
//
// Generic polynomial fisheye projection — proto's `GenericPolynomial` variant.
//   r_normalized = k0·θ + k1·θ² + k2·θ³ + ... + k11·θ¹²
// dimensionless. Pixel scaling by f_x / f_y is done by the main kernel.
// 12 coefficients packed across params.k1.xyzw, k2.xyzw, k3.xyzw. Calibrations
// shorter than 12 terms ride on zero-padded trailing slots.


vec2 undistort_point(vec2 pos) {
    // No calibration: a pinhole, so the image radius is `tan θ`
    if (params.k1 == vec4(0.0) && params.k2 == vec4(0.0) && params.k3 == vec4(0.0)) {
        float r = length(pos);
        return r < 1e-12? pos : pos * (atan(r) / r);
    }

    float theta_d = length(pos);

    bool converged = false;
    float theta = theta_d;

    float scale = 0.0;

    if (abs(theta_d) > 1e-6) {
        theta = 0.0;
        for (int i = 0; i < 15; ++i) {
            float theta2  = theta*theta;
            float theta3  = theta2*theta;
            float theta4  = theta2*theta2;
            float theta5  = theta2*theta3;
            float theta6  = theta3*theta3;
            float theta7  = theta3*theta4;
            float theta8  = theta4*theta4;
            float theta9  = theta4*theta5;
            float theta10 = theta5*theta5;
            float theta11 = theta5*theta6;
            float k0          = params.k1.x;
            float k1_theta1   = params.k1.y * theta;
            float k2_theta2   = params.k1.z * theta2;
            float k3_theta3   = params.k1.w * theta3;
            float k4_theta4   = params.k2.x * theta4;
            float k5_theta5   = params.k2.y * theta5;
            float k6_theta6   = params.k2.z * theta6;
            float k7_theta7   = params.k2.w * theta7;
            float k8_theta8   = params.k3.x * theta8;
            float k9_theta9   = params.k3.y * theta9;
            float k10_theta10 = params.k3.z * theta10;
            float k11_theta11 = params.k3.w * theta11;
            float theta_fix = clamp((theta * (k0 + k1_theta1 + k2_theta2 + k3_theta3 + k4_theta4 + k5_theta5 + k6_theta6 + k7_theta7 + k8_theta8 + k9_theta9 + k10_theta10 + k11_theta11) - theta_d)
                                    /
                                    (k0 + 2.0 * k1_theta1 + 3.0 * k2_theta2 + 4.0 * k3_theta3 + 5.0 * k4_theta4 + 6.0 * k5_theta5 + 7.0 * k6_theta6 + 8.0 * k7_theta7 + 9.0 * k8_theta8 + 10.0 * k9_theta9 + 11.0 * k10_theta10 + 12.0 * k11_theta11), -0.9, 0.9);

            theta -= theta_fix;
            if (abs(theta_fix) < 1e-6) {
                converged = true;
                break;
            }
        }

        scale = theta / theta_d;
    } else {
        converged = true;
    }
    bool theta_flipped = (theta_d < 0.0 && theta > 0.0) || (theta_d > 0.0 && theta < 0.0);

    // Nothing past 180 degrees is a ray the pipeline can carry: the direction is built out of sin(theta),
    // which turns over there, so an angle the Newton wandered past it comes back from behind the camera.
    // See generic_polynomial.rs
    if (abs(theta) >= 3.14159265) { return vec2(-99999.0, -99999.0); }

    if (converged && !theta_flipped) {
        return pos * scale;
    }
    return vec2(-99999.0, -99999.0);
}

vec2 distort_point(float x, float y, float z) {
    // No calibration: a pinhole, which has no image of a ray at or past 90°
    if (params.k1 == vec4(0.0) && params.k2 == vec4(0.0) && params.k3 == vec4(0.0)) return z > 1e-9? vec2(x, y) / z : vec2(x, y) * 1e9;
    vec2 pos = vec2(x, y);

    float r = length(pos);
    // atan2 against the ray's own z, so the angle is right past 90° too
    float theta = atan(r, z);

    float theta2  = theta*theta,
          theta3  = theta2*theta,
          theta4  = theta2*theta2,
          theta5  = theta2*theta3,
          theta6  = theta3*theta3,
          theta7  = theta3*theta4,
          theta8  = theta4*theta4,
          theta9  = theta4*theta5,
          theta10 = theta5*theta5,
          theta11 = theta5*theta6,
          theta12 = theta6*theta6;

    float theta_d = theta   * params.k1.x
                  + theta2  * params.k1.y
                  + theta3  * params.k1.z
                  + theta4  * params.k1.w
                  + theta5  * params.k2.x
                  + theta6  * params.k2.y
                  + theta7  * params.k2.z
                  + theta8  * params.k2.w
                  + theta9  * params.k3.x
                  + theta10 * params.k3.y
                  + theta11 * params.k3.z
                  + theta12 * params.k3.w;

    float scale = r < 1e-12? 1.0 : theta_d / r;

    return pos * scale;
}

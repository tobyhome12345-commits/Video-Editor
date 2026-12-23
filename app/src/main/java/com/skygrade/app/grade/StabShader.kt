package com.skygrade.app.grade

/**
 * The part of the shader that finds where each pixel of a stabilised frame comes from.
 *
 * This is Gyroflow's own calculation (src/qt_gpu/undistort.frag, © Adrian, GPL-3.0-or-later), adapted for phones and
 * cut down to what this app offers. tools/check_shader.mjs compares it with Gyroflow's other version of the same sum.
 */
internal object StabShader {
    /** For frames that aren't stabilised. */
    const val OFF = """
        vec4 frameAt(vec2 at) { return texture(uFrame, at); }
    """

    /** Goes before Gyroflow's functions for the lens, which read these values. */
    const val VALUES = """
        struct StabParams {
            int width, height, output_width, output_height, output_projection, flags, rows;
            float fov, field_limit, input_horizontal_stretch, input_vertical_stretch;
            vec2 f, c, translation2d;
            vec4 k1, k2, k3, k4, k5, k6;
            vec4 digital_lens_params[4];
        };
        uniform StabParams params;
        uniform sampler2D uRows; // four pixels for each row of the sensor: its rotation, then how far the sensor moved
        uniform int uTurn;       // how far the phone turns the clip to show it upright, in quarter turns
    """

    /** Goes after them. */
    const val ON = """
        const vec2 NOWHERE = vec2(-99999.0);

        // A ray is its angle from the middle of the lens, in the direction it points on the picture.
        vec2 ray_unproject(vec2 n, int proj) {
            float r = length(n);
            if (r < 1e-12) return vec2(0.0);
            float theta = atan(r);
            if      (proj == 1) theta = 2.0 * atan(r * 0.5);
            else if (proj == 2) theta = r;
            else if (proj == 3) theta = 2.0 * asin(min(r * 0.5, 1.0));
            else if (proj == 4) theta = asin(min(r, 1.0));
            return n * (theta / r);
        }

        vec3 ray_to_dir(vec2 ray) {
            float theta = length(ray);
            if (theta < 1e-12) return vec3(ray, 1.0);
            return vec3(ray * (sin(theta) / theta), cos(theta));
        }

        vec2 rotate_and_distort(vec2 ray, int row) {
            vec3 d = ray_to_dir(ray);
            vec4 a = texelFetch(uRows, ivec2(0, row), 0);
            vec4 b = texelFetch(uRows, ivec2(1, row), 0);
            vec4 e = texelFetch(uRows, ivec2(2, row), 0);
            vec3 p = vec3(dot(d, a.xyz), dot(d, vec3(a.w, b.xy)), dot(d, vec3(b.zw, e.x)));

            if (params.field_limit > 0.0 && atan(length(p.xy), p.z) > params.field_limit) return NOWHERE;

            vec2 uv = params.f * distort_point(p.x, p.y, p.z);
            if ((params.flags & 256) != 0) { // the camera moves its sensor or lens to steady the picture
                vec4 g = texelFetch(uRows, ivec2(3, row), 0);
                if (g.z > 0.0) uv *= g.z;
                uv += g.xy - e.yz;
                float s = sin(-e.w), co = cos(-e.w);
                uv = vec2(co * uv.x - s * uv.y, s * uv.x + co * uv.y);
            }
            uv += params.c;
            if ((params.flags & 2) != 0) uv = digital_distort_point(uv);
            if (params.input_horizontal_stretch > 0.001) uv.x /= params.input_horizontal_stretch;
            if (params.input_vertical_stretch   > 0.001) uv.y /= params.input_vertical_stretch;
            return uv;
        }

        // Takes and gives a place in the camera's own picture, from 0 to 1 with y going down.
        vec2 source(vec2 at) {
            vec2 size = vec2(params.output_width, params.output_height);
            vec2 pos = at * size + params.translation2d;
            float stretch = params.input_horizontal_stretch > 0.01 ? 1.0 / params.input_horizontal_stretch : 1.0;
            vec2 ray = ray_unproject((pos - size / 2.0) / (params.f * stretch / params.fov), params.output_projection);

            // The camera reads a frame row by row while it moves, so each row has its own rotation. The middle one
            // tells which row this pixel is from.
            bool sideways = (params.flags & 16) != 0;
            int most = sideways ? params.width : params.height;
            int row = clamp(int(floor(0.5 + (sideways ? pos.x : pos.y))), 0, most);
            if (params.rows > 1) {
                vec2 guess = rotate_and_distort(ray, params.rows / 2);
                if (guess.x > -99998.0) row = int(clamp(floor(0.5 + (sideways ? guess.x : guess.y)), 0.0, float(most)));
            }
            vec2 uv = rotate_and_distort(ray, min(row, params.rows - 1));
            return uv.x > -99998.0 ? uv / vec2(params.width, params.height) : vec2(-1.0);
        }

        // Smooth but sharp: a Catmull-Rom curve through 4x4 pixels, in 9 lookups.
        vec4 sharp(vec2 at) {
            vec2 size = vec2(textureSize(uFrame, 0));
            vec2 pos = at * size;
            vec2 mid = floor(pos - 0.5) + 0.5;
            vec2 f = pos - mid;
            vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
            vec2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
            vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
            vec2 w3 = f * f * (-0.5 + 0.5 * f);
            vec2 w12 = w1 + w2;
            vec2 p0 = (mid - 1.0) / size, p3 = (mid + 2.0) / size, p12 = (mid + w2 / w12) / size;
            return max(vec4(0.0),
                (texture(uFrame, vec2(p0.x, p0.y)) * w0.x + texture(uFrame, vec2(p12.x, p0.y)) * w12.x + texture(uFrame, vec2(p3.x, p0.y)) * w3.x) * w0.y +
                (texture(uFrame, vec2(p0.x, p12.y)) * w0.x + texture(uFrame, vec2(p12.x, p12.y)) * w12.x + texture(uFrame, vec2(p3.x, p12.y)) * w3.x) * w12.y +
                (texture(uFrame, vec2(p0.x, p3.y)) * w0.x + texture(uFrame, vec2(p12.x, p3.y)) * w12.x + texture(uFrame, vec2(p3.x, p3.y)) * w3.x) * w3.y);
        }

        vec4 frameAt(vec2 at) {
            vec2 p = vec2(at.x, 1.0 - at.y);
            if (uTurn == 1) p = vec2(p.y, 1.0 - p.x);
            else if (uTurn == 2) p = 1.0 - p;
            else if (uTurn == 3) p = vec2(1.0 - p.y, p.x);
            p = source(p);
            if (uTurn == 1) p = vec2(1.0 - p.y, p.x);
            else if (uTurn == 2) p = 1.0 - p;
            else if (uTurn == 3) p = vec2(p.y, 1.0 - p.x);
            if (any(lessThan(p, vec2(0.0))) || any(greaterThan(p, vec2(1.0)))) return vec4(0.0, 0.0, 0.0, 1.0);
            return sharp(vec2(p.x, 1.0 - p.y));
        }
    """
}

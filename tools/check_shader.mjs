// Runs the app's stabilising shader in a browser and compares where it takes pixels from with Gyroflow's own code.
// First: cargo run --release --example shader_data -- clip.mp4 <dir>. Then: node tools/check_shader.mjs <dir>
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
const { chromium } = createRequire(process.env.NODE_PATH ? process.env.NODE_PATH + '/' : import.meta.url)('playwright');

const dir = process.argv[2];
const kotlin = readFileSync(new URL('../app/src/main/java/com/skygrade/app/grade/StabShader.kt', import.meta.url), 'utf8');
const part = name => kotlin.match(new RegExp(`const val ${name} = """([\\s\\S]*?)"""`))[1];
const { w, h, frames } = JSON.parse(readFileSync(`${dir}/frames.json`));
const jobs = frames.map(x => ({ ...x, functions: undefined,
  code: `#version 300 es\nprecision highp float; precision highp int; precision highp sampler2D;\nuniform sampler2D uFrame;\nin vec2 vPosition; out vec4 outColor;\n` +
    part('VALUES') + x.functions + part('ON') + `\nvoid main() { outColor = vec4(source(vec2(vPosition.x, vPosition.y)), frameAt(vPosition).xy); }`,
  data: readFileSync(`${dir}/${x.file}.in`).toString('base64'), want: readFileSync(`${dir}/${x.file}.want`).toString('base64') }));

const browser = await chromium.launch({ args: ['--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
const page = await browser.newPage();
const results = await page.evaluate(({ w, h, jobs }) => {
  const floats = b => new Float32Array(Uint8Array.from(atob(b), c => c.charCodeAt(0)).buffer);
  const canvas = document.createElement('canvas');
  const gl = canvas.getContext('webgl2');
  if (!gl.getExtension('EXT_color_buffer_float')) return [{ name: 'browser', problem: 'no float textures' }];
  const compile = (type, source) => {
    const s = gl.createShader(type); gl.shaderSource(s, source); gl.compileShader(s);
    if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s));
    return s;
  };
  const texture = (unit, width, height, data) => {
    gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, gl.createTexture());
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA32F, width, height, 0, gl.RGBA, gl.FLOAT, data);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
  };
  return jobs.map(job => { try {
    const p = gl.createProgram();
    gl.attachShader(p, compile(gl.VERTEX_SHADER, `#version 300 es
      out vec2 vPosition; void main() { vPosition = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2); gl_Position = vec4(vPosition * 2.0 - 1.0, 0.0, 1.0); }`));
    gl.attachShader(p, compile(gl.FRAGMENT_SHADER, job.code));
    gl.linkProgram(p);
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p));
    gl.useProgram(p);
    const d = floats(job.data), at = n => gl.getUniformLocation(p, n), want = floats(job.want);
    ['width', 'height', 'output_width', 'output_height'].forEach((n, i) => gl.uniform1i(at('params.' + n), d[i]));
    gl.uniform2f(at('params.f'), d[4], d[5]); gl.uniform2f(at('params.c'), d[6], d[7]);
    ['fov', 'field_limit', 'input_horizontal_stretch', 'input_vertical_stretch'].forEach((n, i) => gl.uniform1f(at('params.' + n), d[8 + i]));
    gl.uniform2f(at('params.translation2d'), d[12], d[13]);
    gl.uniform1i(at('params.output_projection'), d[14]); gl.uniform1i(at('params.flags'), d[15]); gl.uniform1i(at('params.rows'), job.rows);
    for (let i = 0; i < 6; i++) gl.uniform4fv(at('params.k' + (i + 1)), d.slice(20 + i * 4, 24 + i * 4));
    gl.uniform4fv(at('params.digital_lens_params'), d.slice(44, 60));
    gl.uniform1i(at('uFrame'), 0); gl.uniform1i(at('uRows'), 1);
    texture(0, 1, 1, new Float32Array(4)); texture(1, 4, job.rows, d.slice(64, 64 + job.rows * 16));
    texture(2, w, h, null);
    const fb = gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER, fb);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, gl.getParameter(gl.TEXTURE_BINDING_2D), 0);
    gl.viewport(0, 0, w, h); gl.drawArrays(gl.TRIANGLES, 0, 3);
    const got = new Float32Array(w * h * 4); gl.readPixels(0, 0, w, h, gl.RGBA, gl.FLOAT, got);
    let worst = 0, sum = 0, inside = 0, disagree = 0, moved = 0;
    for (let i = 0; i < w * h; i++) {
      const a = [got[i * 4], got[i * 4 + 1]], b = [want[i * 2], want[i * 2 + 1]];
      const ok = v => v[0] >= 0 && v[0] <= 1 && v[1] >= 0 && v[1] <= 1;
      if (ok(a) !== ok(b)) { disagree++; continue; }
      if (!ok(a)) continue;
      const off = Math.hypot((a[0] - b[0]) * d[0], (a[1] - b[1]) * d[1]);
      worst = Math.max(worst, off); sum += off; inside++;
      moved += Math.hypot((a[0] - (i % w + .5) / w) * d[0], (a[1] - (Math.floor(i / w) + .5) / h) * d[1]);
    }
    return { name: job.name, worst, mean: sum / inside, inside, disagree, moved: moved / inside, error: gl.getError() };
  } catch (e) { return { name: job.name, problem: String(e) }; } });
}, { w, h, jobs });
await browser.close();
let bad = 0;
for (const r of results) {
  const fine = !r.problem && !r.error && r.worst < 0.5 && r.inside > 100 && r.disagree < 20;
  if (!fine) bad++;
  console.log(fine ? 'ok  ' : 'BAD ', r.name, r.problem ?? `worst ${r.worst.toFixed(3)} px, mean ${r.mean.toFixed(4)} px, ${r.inside} compared, ${r.disagree} at the edge differ, moved ${r.moved.toFixed(1)} px`);
}
process.exit(bad ? 1 : 0);

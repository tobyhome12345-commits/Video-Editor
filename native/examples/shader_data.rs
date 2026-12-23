// SPDX-License-Identifier: GPL-3.0-or-later
//! Writes what the shader gets for some frames, and where Gyroflow's own code says each pixel should come from, so
//! tools/check_shader.mjs can compare the two: shader_data <clip> <out dir> [lens id]
use nalgebra::Vector2;
use gyroflow_core::stabilization::{ KernelParams, Stabilization, distortion_models::DistortionModel };
use serde_json::json;
use skygrade_stab::{ Clip, HEADER, Settings, lens_functions, search_lenses };

const W: usize = 96;
const H: usize = 54;

/// The same sum Gyroflow does on the processor, from the numbers the shader gets.
fn expected(data: &[f32], rows: usize, lens: &str, digital: Option<&str>) -> Vec<f32> {
    let lens = DistortionModel::from_name(lens);
    let digital = digital.map(DistortionModel::from_name);
    let mut p = KernelParams {
        width: data[0] as i32, height: data[1] as i32, output_width: data[2] as i32, output_height: data[3] as i32,
        f: [data[4], data[5]], c: [data[6], data[7]], fov: data[8], field_limit: data[9],
        input_horizontal_stretch: data[10], input_vertical_stretch: data[11], translation2d: [data[12], data[13]],
        output_projection: data[14] as i32, flags: data[15] as i32, matrix_count: rows as i32,
        k: data[20..44].try_into().unwrap(), digital_lens_params: data[44..60].try_into().unwrap(),
        lens_correction_amount: 1.0, light_refraction_coefficient: 1.0, ..Default::default()
    };
    p.source_rect = [0, 0, p.width, p.height];
    p.output_rect = [0, 0, p.output_width, p.output_height];
    let matrices: Vec<[f32; 16]> = data[HEADER..].chunks_exact(16).take(rows).map(|x| x.try_into().unwrap()).collect();
    let (ow, oh) = (p.output_width as f32, p.output_height as f32);
    let centre = Vector2::new(ow / 2.0, oh / 2.0);
    let stretch = if p.input_horizontal_stretch > 0.01 { 1.0 / p.input_horizontal_stretch } else { 1.0 };
    let f = Vector2::new(data[4] * stretch / data[8], data[5] * stretch / data[8]);
    (0..W * H).flat_map(|i| {
        let at = Vector2::new(((i % W) as f32 + 0.5) / W as f32 * ow, ((i / W) as f32 + 0.5) / H as f32 * oh);
        Stabilization::undistort_coord(at, &p, &matrices, &lens, digital.as_ref(), &[], &centre, &f)
            .map_or([-1.0, -1.0], |uv| [uv.x / data[0], uv.y / data[1]])
    }).collect()
}

fn bytes(v: &[f32]) -> Vec<u8> { v.iter().flat_map(|x| x.to_le_bytes()).collect() }

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let (path, out) = (&args[1], &args[2]);
    std::fs::create_dir_all(out).unwrap();
    let file = std::fs::File::open(path).unwrap();
    let size = file.metadata().unwrap().len();
    let clip = Clip::open(file, size, path).unwrap();
    println!("{}", clip.describe(1));
    let (w, h) = clip.size();
    let mut settings = Settings { smoothness: 0.5, level_horizon: false, steady_zoom: false, gyro_delay_ms: 0.0, lens: args.get(3).cloned() };
    let started = std::time::Instant::now();
    let mut info = clip.configure(&settings);
    println!("configured in {:?}", started.elapsed());
    if info["needsLens"] == true {
        let found = search_lenses("gopro hero6", Some((w, h)));
        println!("needs a lens; {} in the list, using {}", found["lenses"].as_array().unwrap().len(), found["lenses"][0]);
        settings.lens = found["lenses"][0]["id"].as_str().map(str::to_owned);
        info = clip.configure(&settings);
    }
    info["shader"] = json!(info["shader"].as_str().unwrap_or("").len());
    println!("{info}");
    for steady in [false, true] { for level in [false, true] { for smoothness in [0.0, 0.5, 1.0] {
        let started = std::time::Instant::now();
        let x = clip.configure(&Settings { smoothness, level_horizon: level, steady_zoom: steady, gyro_delay_ms: 0.0, lens: settings.lens.clone() });
        println!("smoothness {smoothness} steady {steady} level {level}: zoom {:.3} to {:.3} in {:?}", x["leastZoom"].as_f64().unwrap(), x["mostZoom"].as_f64().unwrap(), started.elapsed());
    } } }
    clip.configure(&settings);
    let mut data = vec![0f32; HEADER + w.max(h) * 16];
    let started = std::time::Instant::now();
    for i in 0..60 { clip.frame(i * 33_333, &mut data).unwrap(); }
    println!("60 frames in {:?}", started.elapsed());

    let mut frames = Vec::new();
    // The clip's own lens, then every other lens model with made-up but sensible numbers, to check their shaders too.
    for (i, ms) in [500, 2000, 5000].into_iter().enumerate() {
        let rows = clip.frame(ms * 1000, &mut data).unwrap();
        frames.push((format!("clip{i}"), args.get(4).map_or("opencv_fisheye", |x| x).to_owned(), None, data.clone(), rows));
    }
    let base = data.clone();
    let rows = frames[0].4;
    let mut model = |lens: &str, digital: Option<&str>, k: &[f32], d: &[f32]| {
        let mut data = base.clone();
        data[20..44].fill(0.0); data[44..60].fill(0.0);
        data[20..20 + k.len()].copy_from_slice(k);
        data[44..44 + d.len()].copy_from_slice(d);
        data[9] = 0.0;
        data[15] = if digital.is_some() { 2.0 } else { 0.0 };
        frames.push((format!("{lens}{}", digital.map(|x| format!("+{x}")).unwrap_or_default()), lens.into(), digital.map(str::to_owned), data, rows));
    };
    let fisheye = [0.05, 0.01, -0.005, 0.001];
    model("opencv_fisheye", None, &fisheye, &[]);
    model("opencv_standard", None, &[-0.1, 0.01, 0.001, 0.001, 0.0], &[]);
    model("poly3", None, &[-0.05], &[]);
    model("poly5", None, &[-0.05, 0.01], &[]);
    model("ptlens", None, &[0.01, -0.02, 0.01], &[]);
    model("insta360", None, &[0.01, 0.01, 0.001, 0.001, 0.001, 0.5], &[]);
    model("generic_polynomial", None, &[1.0, 0.01, -0.02, 0.001], &[]);
    model("sony", None, &[1.0, 0.01, -0.02, 0.001], &[]);
    for d in ["gopro_superview", "gopro6_superview", "gopro_hyperview"] { model("opencv_fisheye", Some(d), &fisheye, &[]); }
    model("opencv_fisheye", Some("digital_stretch"), &fisheye, &[1.1, 1.05]);
    model("gopro", None, &fisheye, &[]);
    model("insta360_v6", None, &fisheye, &[]);
    model("opencv_fisheye", Some("gopro_warp"), &fisheye, &[1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0]);
    // A camera that turns, and moves its sensor, while it reads each frame row by row.
    let rows = h;
    let mut data = base.clone();
    data[15] = 256.0;
    for y in 0..rows {
        let (s, c) = ((y as f32 / rows as f32 - 0.5) * 0.08).sin_cos();
        let part = y as f32 / rows as f32;
        data[HEADER + y * 16..HEADER + y * 16 + 16].copy_from_slice(
            &[c, -s, 0.02, s, c, 0.01, -0.02, -0.01, 1.0, 12.0 * part, -8.0 * part, 0.01 * part, 3.0, 5.0 * part, 1.0 + 0.02 * part, 0.0]);
    }
    frames.push(("rolling".into(), "opencv_fisheye".into(), None, data, rows));
    let list: Vec<_> = frames.iter().map(|(name, lens, digital, data, rows)| {
        let file = name.replace('+', "_");
        std::fs::write(format!("{out}/{file}.in"), bytes(data)).unwrap();
        std::fs::write(format!("{out}/{file}.want"), bytes(&expected(data, *rows, lens, digital.as_deref()))).unwrap();
        json!({ "name": name, "file": file, "rows": rows, "functions": lens_functions(lens, digital.as_deref()) })
    }).collect();
    std::fs::write(format!("{out}/frames.json"), json!({ "w": W, "h": H, "frames": list }).to_string()).unwrap();
}

// SPDX-License-Identifier: GPL-3.0-or-later
//! Writes everything the shader gets for every frame of a clip, with many settings. Two builds of the stabiliser do
//! exactly the same when the files are identical: frames <clip> <out file>
use skygrade_stab::{ Clip, HEADER, Settings, search_lenses };
use std::io::Write;

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let file = std::fs::File::open(&args[1]).unwrap();
    let size = file.metadata().unwrap().len();
    let clip = Clip::open(file, size, &args[1]).unwrap();
    let mut out = std::io::BufWriter::new(std::fs::File::create(&args[2]).unwrap());
    writeln!(out, "{}", clip.describe(200)).unwrap();
    let (w, h) = clip.size();
    let found = search_lenses("gopro hero6", Some((w, h)));
    writeln!(out, "{found}").unwrap();
    let mut data = vec![0f32; HEADER + w.max(h) * 16];
    let started = std::time::Instant::now();
    for lens in found["lenses"].as_array().unwrap().iter().take(3) {
        for steady_zoom in [false, true] { for level_horizon in [false, true] { for smoothness in [0.0, 0.3, 0.5, 1.0] {
            let settings = Settings { smoothness, level_horizon, steady_zoom, gyro_delay_ms: -35.0, lens: lens["id"].as_str().map(str::to_owned), ..Default::default() };
            writeln!(out, "{}", clip.configure(&settings)).unwrap();
            for i in 0..345 {
                data.fill(0.0);
                let rows = clip.frame(i * 33_367, &mut data);
                writeln!(out, "{rows:?}").unwrap();
                for v in &data { out.write_all(&v.to_bits().to_le_bytes()).unwrap(); }
            }
        } } }
    }
    println!("done in {:?}", started.elapsed());
}

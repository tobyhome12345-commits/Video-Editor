// SPDX-License-Identifier: GPL-3.0-or-later
//! For checking on real footage that steadying really steadies: steady_data <clip> <out> <smoothness> <delay ms>...
//! Writes how the camera turned between frames, and for each delay where each pixel of each frame comes from.
mod common;
use common::{ bytes, expected };
use skygrade_stab::{ Clip, HEADER, Settings, load, search_lenses };

const W: usize = 54;
const H: usize = 30;

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let (path, out) = (&args[1], &args[2]);
    let open = || { let f = std::fs::File::open(path).unwrap(); let n = f.metadata().unwrap().len(); (f, n) };
    let (mut f, n) = open();
    let stab = load(&mut f, n, path).unwrap();
    let (fps, frames) = { let p = stab.params.read(); (p.fps, p.frame_count) };
    let gyro = stab.gyro.read();
    let mut turns = Vec::new();
    // Every millisecond, so any delay can be tried.
    for ms in 0..(frames as f64 / fps * 1000.0) as i64 {
        let q = gyro.org_quat_at_timestamp(ms as f64).inverse() * gyro.org_quat_at_timestamp(ms as f64 + 1.0);
        turns.extend(q.scaled_axis().iter().map(|x| *x as f32));
    }
    std::fs::write(format!("{out}.turns"), bytes(&turns)).unwrap();
    let (f, n) = open();
    let clip = Clip::open(f, n, path).unwrap();
    let (w, h) = clip.size();
    let mut settings = Settings { smoothness: args[3].parse().unwrap(), level_horizon: false, steady_zoom: false, gyro_delay_ms: 0.0, lens: None };
    if clip.configure(&settings)["needsLens"] == true {
        let camera = clip.describe(1)["camera"].as_str().unwrap_or("").to_owned();
        let words = std::env::var("LENS").unwrap_or(camera);
        let found = search_lenses(&words, Some((w, h)));
        println!("needs a lens, looked for {words}");
        settings.lens = found["lenses"][0]["id"].as_str().map(str::to_owned);
    }
    let mut data = vec![0f32; HEADER + w.max(h) * 16];
    for delay in &args[4..] {
        settings.gyro_delay_ms = delay.parse().unwrap();
        let info = clip.configure(&settings);
        println!("{path} {fps:.3} fps {frames} frames, delay {delay}, lens {}, aligned {}, zoom {:.3}-{:.3}, readout {:.1} ms", info["lens"], info["aligned"], info["leastZoom"], info["mostZoom"], stab.params.read().frame_readout_time);
        let mut maps = Vec::new();
        for i in 0..frames {
            let rows = clip.frame((i as f64 / fps * 1e6) as i64, &mut data).unwrap();
            maps.extend(expected(&data, rows, "opencv_fisheye", None, (W, H)));
        }
        std::fs::write(format!("{out}.map{delay}"), bytes(&maps)).unwrap();
    }
}

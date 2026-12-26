// SPDX-License-Identifier: GPL-3.0-or-later
//! For tuning the styles: styles <clip> <lens words> <name=settings as JSON>...
//! Replaces the clip's own motion with a made-up drone flight (shakes, banked turns, then a fast whip around), and
//! prints how much of each movement is left, how far the horizon leans, and how far it zooms in.
mod common;
use gyroflow_core::gyro_source::{ Quat64, TimeQuat };
use skygrade_stab::{ Clip, HEADER, Settings, search_lenses };
use nalgebra::Vector3;
use std::f64::consts::{ FRAC_PI_2, TAU };
use std::sync::Arc;

fn turned(axis: Vector3<f64>, angle: f64) -> Quat64 { Quat64::from_scaled_axis(axis * angle) }
fn level() -> Quat64 { turned(Vector3::y(), FRAC_PI_2) * turned(Vector3::z(), FRAC_PI_2) }

fn flight(t: f64, shaky: f64) -> Quat64 {
    let shake = |a: f64, b: f64| shaky * 0.5 * (TAU * a * t).sin() + shaky * 0.4 * (TAU * b * t + 1.0).sin();
    let step = |from: f64, long: f64| { let x = ((t - from) / long).clamp(0.0, 1.0); x * x * (3.0 - 2.0 * x) };
    let bump = |from: f64, long: f64| step(from, long / 3.0) - step(from + long * 2.0 / 3.0, long / 3.0);
    // Two gentle turns, leaning into them, and one fast one.
    let yaw = 45.0 * step(1.0, 3.0) - 60.0 * step(4.5, 2.5) + 140.0 * step(8.5, 0.8) + shake(3.1, 7.3);
    let lean = 18.0 * bump(0.8, 3.4) - 22.0 * bump(4.3, 2.9) + 35.0 * bump(8.3, 1.2) + shake(2.3, 6.1) * 1.5;
    let tilt = -10.0 + 4.0 * (TAU * 0.12 * t).sin() + shake(2.7, 8.3);
    level() * turned(Vector3::y(), yaw.to_radians()) * turned(Vector3::x(), tilt.to_radians()) * turned(Vector3::z(), lean.to_radians())
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let file = std::fs::File::open(&args[1]).unwrap();
    let size = file.metadata().unwrap().len();
    let clip = Clip::open(file, size, &args[1]).unwrap();
    let found = search_lenses(&args[2], Some(clip.size()));
    println!("{}", found["lenses"][0]["name"]);
    let lens = found["lenses"][0]["id"].as_str().map(str::to_owned);
    {
        let mut gyro = clip.manager().gyro.write();
        let times: Vec<i64> = gyro.quaternions.keys().copied().collect();
        gyro.quaternions = Arc::new(times.iter().map(|t| (*t, flight(*t as f64 / 1e6, 1.0))).collect::<TimeQuat>());
    }
    println!("{:<26}{:>27}{:>27}{:>16}{:>14}", "", "speed turn/tilt/lean", "shake turn/tilt/lean", "horizon rms/max", "zoom");
    let mut data = vec![0f32; HEADER + 4096 * 16];
    for each in &args[3..] {
        let (name, json) = each.split_once('=').unwrap();
        let mut settings: Settings = serde_json::from_str(json).unwrap();
        settings.lens = lens.clone();
        let started = std::time::Instant::now();
        let info = clip.configure(&settings);
        let took = started.elapsed();
        assert!(info["error"].is_null() && info["needsLens"].is_null(), "{info}");
        let gyro = clip.manager().gyro.read();
        let path: Vec<(f64, Quat64)> = gyro.quaternions.iter().map(|(t, q)| (*t as f64 / 1e6, if name == "raw" { *q } else if name == "perfect" { flight(*t as f64 / 1e6, 0.0) } else { q * gyro.smoothed_quaternions[t].inverse() }))
            .filter(|x| x.0 > 0.3 && x.0 < 11.0).collect();
        let rms = |v: &[f64]| (v.iter().map(|x| x * x).sum::<f64>() / v.len() as f64).sqrt();
        let speeds: Vec<[f64; 3]> = path.windows(2).map(|w| {
            let e = (w[0].1.inverse() * w[1].1).scaled_axis() / (w[1].0 - w[0].0);
            [e.y.to_degrees(), e.x.to_degrees(), e.z.to_degrees()]
        }).collect();
        // Twenty readings apart, so noise in the numbers doesn't count.
        let (mut speed, mut shake) = (String::new(), String::new());
        for axis in 0..3 {
            let v: Vec<f64> = speeds.iter().map(|x| x[axis]).collect();
            let dt = path[20].0 - path[0].0;
            speed += &format!("{:>9.2}", rms(&v));
            shake += &format!("{:>9.1}", rms(&v.windows(21).map(|w| (w[20] - w[0]) / dt).collect::<Vec<_>>()));
        }
        // The camera's right hand is x. On a level picture it's as high as the camera.
        let leans: Vec<f64> = path.iter().map(|x| (x.1 * Vector3::x()).z.asin().to_degrees()).collect();
        // How far the picture is turned clockwise, before the flight starts: what's on the right comes from higher up then.
        let rows = clip.frame(300_000, &mut data).unwrap();
        let map = common::expected(&data, rows, "opencv_fisheye", None, (9, 9));
        let (a, b) = (&map[4 * 9 * 2 + 6..][..2], &map[4 * 9 * 2 + 10..][..2]);
        let turned = -((b[1] - a[1]) * data[1]).atan2((b[0] - a[0]) * data[0]).to_degrees();
        println!("{name:<26}{speed}{shake}{:>9.1}{:>7.1}{:>7.0}-{:.0}%   turned {turned:.1}  {took:.0?}", rms(&leans), leans.iter().fold(0.0f64, |a, b| a.max(b.abs())),
            (info["leastZoom"].as_f64().unwrap() - 1.0) * 100.0, (info["mostZoom"].as_f64().unwrap() - 1.0) * 100.0);
    }
}

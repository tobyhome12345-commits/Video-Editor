// SPDX-License-Identifier: GPL-3.0-or-later
//! Connects SkyGrade to Gyroflow's engine (gyroflow-core and telemetry-parser).

use gyroflow_core::{ GyroflowCoreError, StabilizationManager, gyro_source::FileLoadOptions, telemetry_parser };
use serde_json::{ Value, json };
use std::io::{ Read, Seek };
use std::sync::{ Arc, atomic::AtomicBool };

#[cfg(target_os = "android")]
mod android;
mod clip;
pub use clip::{ Clip, HEADER, Settings, lens_functions, search_lenses };

/// Reads a clip's motion data the same way Gyroflow does when a video is dropped on it.
///
/// `name` must be different for every clip, because Gyroflow remembers what it read by name.
pub fn load<T: Read + Seek>(stream: &mut T, size: u64, name: &str) -> Result<StabilizationManager, GyroflowCoreError> {
    let video = telemetry_parser::util::get_video_metadata(stream, size)?;
    stream.rewind()?;
    let stab = StabilizationManager::default();
    let frames = (video.duration_s * video.fps).round() as usize;
    stab.init_from_video_data(video.duration_s * 1000.0, video.fps, frames, (video.width, video.height));
    stab.input_file.write().url = name.to_owned();
    stab.load_gyro_data(stream, size, name, true, &FileLoadOptions::default(), |_| (), Arc::new(AtomicBool::new(false)))?;
    Ok(stab)
}

/// Describes the motion data that was found, with up to `points` gyro readings spread over the clip for a chart.
pub fn describe(stab: &StabilizationManager, points: usize) -> Value {
    let gyro = stab.gyro.read();
    let md = gyro.file_metadata.read();
    let imu = &md.raw_imu;
    let quats = &md.quaternions;
    let chart: Vec<Value> = imu.iter().step_by((imu.len() / points.max(1)).max(1))
        .filter_map(|x| x.gyro.map(|g| json!([x.timestamp_ms, g[0], g[1], g[2]]))).collect();
    // DJI drones store the direction the camera points in instead of raw gyro readings.
    let attitude: Vec<Value> = quats.iter().step_by((quats.len() / points.max(1)).max(1)).map(|(t, q)| {
        let (r, p, y) = q.euler_angles();
        json!([*t as f64 / 1000.0, r.to_degrees(), p.to_degrees(), y.to_degrees()])
    }).collect();
    let span = match (quats.keys().next(), quats.keys().next_back(), imu.first(), imu.last()) {
        (Some(a), Some(b), ..) => (b - a) as f64 / 1000.0,
        (.., Some(a), Some(b)) => b.timestamp_ms - a.timestamp_ms,
        _ => 0.0,
    };
    json!({
        "hasMotion": md.has_motion(),
        "source": md.detected_source,
        "gyroReadings": imu.iter().filter(|x| x.gyro.is_some()).count(),
        "orientationReadings": quats.len(),
        "spanMs": span,
        "readoutMs": md.frame_readout_time,
        "lensInClip": md.lens_profile.is_some() || md.lens_geometry_count() > 0,
        "chart": chart,
        "attitude": attitude,
    })
}

// SPDX-License-Identifier: GPL-3.0-or-later
use nalgebra::Vector2;
use gyroflow_core::stabilization::{ KernelParams, Stabilization, distortion_models::DistortionModel };
use skygrade_stab::HEADER;

/// The same sum Gyroflow does on the processor, from the numbers the shader gets, for a grid of w by h pixels.
pub fn expected(data: &[f32], rows: usize, lens: &str, digital: Option<&str>, (w, h): (usize, usize)) -> Vec<f32> {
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
    (0..w * h).flat_map(|i| {
        let at = Vector2::new(((i % w) as f32 + 0.5) / w as f32 * ow, ((i / w) as f32 + 0.5) / h as f32 * oh);
        Stabilization::undistort_coord(at, &p, &matrices, &lens, digital.as_ref(), &[], &centre, &f)
            .map_or([-1.0, -1.0], |uv| [uv.x / data[0], uv.y / data[1]])
    }).collect()
}

pub fn bytes(v: &[f32]) -> Vec<u8> { v.iter().flat_map(|x| x.to_le_bytes()).collect() }

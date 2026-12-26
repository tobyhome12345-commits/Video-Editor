// SPDX-License-Identifier: GPL-3.0-or-later
//! One open clip: works out the smooth camera path, and what the shader needs to draw each frame along it.

use crate::{ describe, load };
use gyroflow_core::{ GyroflowCoreError, StabilizationManager, lens_profile_database::LensProfileDatabase };
use gyroflow_core::stabilization::{ ComputeParams, FrameTransform };
use parking_lot::{ Mutex, RwLock };
use serde_json::{ Value, json };
use std::io::{ Read, Seek, SeekFrom };
use std::sync::{ Arc, LazyLock };

/// Floats before the rows in the buffer that [`Clip::frame`] fills.
pub const HEADER: usize = 64;

/// Gyroflow's own flags for the shader.
const DIGITAL_LENS: i32 = 2;
const SIDEWAYS_READOUT: i32 = 16;
const SENSOR_SHIFT: i32 = 256;

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Settings {
    /// From 0 to 1, as in Gyroflow.
    pub smoothness: f64,
    pub level_horizon: bool,
    /// One zoom for the whole clip, instead of one that slowly follows how much each moment needs.
    pub steady_zoom: bool,
    /// How much of the horizon's tilt goes away when `level_horizon` is on, from 0 to 1.
    #[serde(default = "one")]
    pub level_amount: f64,
    /// How smooth each kind of movement is, next to `smoothness`. All 1 is Gyroflow's way of not telling them apart.
    #[serde(default = "one")]
    pub turning: f64,
    #[serde(default = "one")]
    pub tilting: f64,
    #[serde(default = "one")]
    pub leaning: f64,
    /// How smooth it stays while the camera moves fast, from 0 to 1. Gyroflow's own setting is in the middle.
    #[serde(default = "half")]
    pub fast_moves: f64,
    /// How far it may zoom in, in percent. Smooths less where that isn't enough.
    #[serde(default = "thirty")]
    pub zoom_limit: f64,
    /// One of Gyroflow's `OutputProjection`s: how the picture of a wide lens is flattened. 0 keeps straight lines straight.
    #[serde(default)]
    pub lens_look: i32,
    /// Turns the picture, in degrees. Above 0 is clockwise.
    #[serde(default)]
    pub straighten: f64,
    /// How much later the gyro's clock runs than the video's. Only for cameras that don't line them up.
    pub gyro_delay_ms: f64,
    /// A profile from [`search_lenses`], for clips that don't say what lens they were filmed with.
    pub lens: Option<String>,
}

fn half() -> f64 { 0.5 }
fn one() -> f64 { 1.0 }
fn thirty() -> f64 { 30.0 }

impl Default for Settings {
    /// Gyroflow's own.
    fn default() -> Self { Self {
        smoothness: 0.5, level_horizon: false, steady_zoom: false, level_amount: 1.0, turning: 1.0, tilting: 1.0, leaning: 1.0,
        fast_moves: 0.5, zoom_limit: 30.0, lens_look: 0, straighten: 0.0, gyro_delay_ms: 0.0, lens: None,
    } }
}

/// Works out the smooth camera path.
pub fn smooth(stab: &StabilizationManager, settings: &Settings) {
    let set = |name, value| stab.set_smoothing_param(name, value);
    set("smoothness", settings.smoothness.clamp(0.001, 1.0));
    let axes = [("smoothness_yaw", settings.turning), ("smoothness_pitch", settings.tilting), ("smoothness_roll", settings.leaning)];
    for (name, share) in axes { set(name, (settings.smoothness * share).clamp(0.001, 2.0)); }
    set("per_axis", if axes.iter().any(|x| x.1 != 1.0) { 1.0 } else { 0.0 });
    // The seconds it smooths over in fast moves: 0.03 to 0.3, and Gyroflow's 0.1 in the middle. Much more than that and a
    // quick turn needs so much zoom that there's no picture left.
    set("alpha_0_1s", 0.1 * 3f64.powf(settings.fast_moves.clamp(0.0, 1.0) * 2.0 - 1.0));

    // Levelling takes this turn out with the rest of the tilt, so it's told to leave it in.
    stab.set_additional_rotation_z(settings.straighten);
    let level = if settings.level_horizon { settings.level_amount.clamp(0.0, 1.0) * 100.0 } else { 0.0 };
    stab.set_horizon_lock(level, settings.straighten, false, 0.0, false, 5.0, 500.0, 1.0, f64::INFINITY);

    stab.set_output_projection(settings.lens_look.clamp(0, 4));
    stab.set_adaptive_zoom(if settings.steady_zoom { -1.0 } else { 4.0 });
    stab.set_max_zoom(100.0 + settings.zoom_limit.max(0.0), 5);
    stab.clear_offsets();
    if settings.gyro_delay_ms != 0.0 { stab.set_offset(0, settings.gyro_delay_ms); }
    stab.recompute_blocking();
}

/// Gyroflow's list of lenses. Reading it takes a moment, so that's only done for clips that need it.
static LENSES: LazyLock<Arc<RwLock<LensProfileDatabase>>> = LazyLock::new(|| {
    let mut db = LensProfileDatabase::default();
    db.load_all();
    db.prepare_list_for_ui();
    Arc::new(RwLock::new(db))
});

/// Lens profiles with all the words in `text`, those that fit the shape of the picture first.
pub fn search_lenses(text: &str, size: Option<(usize, usize)>) -> Value {
    let (w, h) = size.unwrap_or((16, 9));
    let shape = |a: usize, b: usize| (a as f64 / b.max(1) as f64 * 1000.0).round() as i32;
    let found = LENSES.read().search(text, &Default::default(), shape(w, h), shape(h, w));
    let fits: Vec<Value> = found.into_iter().filter(|x| !x.1.ends_with(".gyroflow")).take(60)
        .map(|x| json!({ "name": x.0, "id": x.1, "official": x.3 })).collect();
    json!({ "lenses": fits })
}

pub struct Clip {
    stab: StabilizationManager,
    lens_in_clip: bool,
    /// What the frames are drawn with. Replaced in one go, so a frame never mixes old and new settings.
    path: RwLock<Option<Arc<ComputeParams>>>,
    working: Mutex<()>,
}

impl Clip {
    pub fn open<T: Read + Seek>(stream: T, size: u64, name: &str) -> Result<Self, GyroflowCoreError> {
        let stab = load(&mut FullReads(stream), size, name)?;
        let lens_in_clip = {
            let gyro = stab.gyro.read();
            let md = gyro.file_metadata.read();
            md.lens_profile.is_some() || md.lens_geometry_count() > 0
        };
        Ok(Self { stab, lens_in_clip, path: Default::default(), working: Default::default() })
    }

    pub fn describe(&self, points: usize) -> Value { describe(&self.stab, points) }

    /// For checking what comes out.
    pub fn manager(&self) -> &StabilizationManager { &self.stab }

    pub fn size(&self) -> (usize, usize) { self.stab.params.read().size }

    /// Returns "needsLens" when the user has to pick a lens first.
    pub fn configure(&self, settings: &Settings) -> Value {
        let _one_at_a_time = self.working.lock();
        let stab = &self.stab;
        let (width, height) = self.size();
        if width == 0 || height == 0 { return json!({ "error": "The clip has no size" }); }
        if !self.lens_in_clip && let Err(answer) = self.use_listed_lens(settings.lens.as_deref()) { return answer; }

        stab.set_output_size(width, height);
        smooth(stab, settings);

        let mut params = ComputeParams::from_manager(stab);
        // Its own copy of the path, so the next change doesn't touch frames that are still drawn with this one.
        params.gyro = Arc::new(RwLock::new(stab.gyro.read().clone()));
        let fovs = params.fovs.iter().copied().filter(|x| *x > 0.0);
        let zoom = |fov: f64| if fov.is_finite() { 1.0 / fov } else { 1.0 };
        let (most, least) = (zoom(fovs.clone().fold(f64::INFINITY, f64::min)), zoom(fovs.fold(f64::NEG_INFINITY, f64::max)));
        let gyro = stab.gyro.read();
        let aligned = gyro.file_metadata.read().has_accurate_timestamps;
        drop(gyro);
        let lens = params.lens.get_display_name();
        let shader = lens_functions(params.distortion_model.id(), params.digital_lens.as_ref().map(|x| x.id()));
        *self.path.write() = Some(Arc::new(params));
        json!({ "lens": lens, "lensInClip": self.lens_in_clip, "leastZoom": least, "mostZoom": most, "aligned": aligned, "shader": shader })
    }

    fn use_listed_lens(&self, chosen: Option<&str>) -> Result<(), Value> {
        let stab = &self.stab;
        let camera = stab.camera_id.read().as_ref().map(|x| x.get_identifier_for_autoload()).unwrap_or_default();
        let id = {
            let db = LENSES.read();
            chosen.filter(|x| db.contains_id(x)).map(str::to_owned).or_else(|| Some(camera).filter(|x| !x.is_empty() && db.contains_id(x)))
        };
        let Some(id) = id else { return Err(json!({ "needsLens": true })) };
        let mut lens = LENSES.read().get_by_id(&id).cloned().unwrap_or_default();
        let (size, fps) = { let p = stab.params.read(); (p.size, p.fps) };
        lens.adapt_to_video(size, fps, &id);
        // Some profiles know how long the camera takes to read a frame, which matters if the clip doesn't.
        if let Some(ms) = lens.frame_readout_time.filter(|x| x.abs() > 0.0) {
            let mut params = stab.params.write();
            params.frame_readout_time = ms;
            if let Some(direction) = lens.frame_readout_direction { params.frame_readout_direction = direction; }
        }
        *stab.lens.write() = lens;
        Ok(())
    }

    /// Fills `out` with a header and then 16 floats for each row of the sensor, because the camera moves while it reads
    /// a frame. Returns the number of rows, or nothing if the clip isn't configured or `out` is too small.
    pub fn frame(&self, time_us: i64, out: &mut [f32]) -> Option<usize> {
        let path = self.path.read().clone()?;
        let ms = time_us as f64 / 1000.0;
        let frame = path.frame_at_timestamp(ms).clamp(0, path.frame_count.max(1) as i32 - 1) as usize;
        let transform = FrameTransform::at_timestamp(&path, ms, frame);
        let rows = transform.matrices.len();
        if out.len() < HEADER + rows * 16 { return None; }

        let mut flags = 0;
        if path.digital_lens.is_some() { flags |= DIGITAL_LENS; }
        if path.frame_readout_direction.is_horizontal() { flags |= SIDEWAYS_READOUT; }
        if transform.matrices.iter().any(|m| m[9..14].iter().any(|x| *x != 0.0) || m[14] != 1.0) { flags |= SENSOR_SHIFT; }

        let k = transform.kernel_params;
        let (f, c, t, coeffs, digital) = (k.f, k.c, k.translation2d, k.k, k.digital_lens_params);
        out[..HEADER].fill(0.0);
        out[..20].copy_from_slice(&[
            path.width as f32, path.height as f32, path.output_width as f32, path.output_height as f32,
            f[0], f[1], c[0], c[1],
            k.fov, k.field_limit, k.input_horizontal_stretch, k.input_vertical_stretch,
            t[0], t[1], k.output_projection as f32, flags as f32,
            rows as f32, 0.0, 0.0, 0.0,
        ]);
        out[20..44].copy_from_slice(&coeffs);
        out[44..60].copy_from_slice(&digital);
        for (row, to) in transform.matrices.iter().zip(out[HEADER..].chunks_exact_mut(16)) { to.copy_from_slice(row); }
        Some(rows)
    }
}

/// Gyroflow's shader code for a lens, unchanged.
pub fn lens_functions(lens: &str, digital: Option<&str>) -> String {
    macro_rules! files { ($($id:literal),*) => { |id: &str| match id {
        $($id => include_str!(concat!("lens/", $id, ".glsl")),)*
        _ => include_str!("lens/opencv_fisheye.glsl"),
    } } }
    let file = files!("opencv_fisheye", "opencv_standard", "poly3", "poly5", "ptlens", "insta360", "insta360_v6", "sony",
        "generic_polynomial", "gopro", "gopro_superview", "gopro6_superview", "gopro_hyperview", "gopro_warp", "digital_stretch");
    let digital = digital.map_or("vec2 digital_distort_point(vec2 uv) { return uv; }", file);
    format!("{}\n{}\n", file(lens), digital)
}

/// Gyroflow's readers expect one read to fill the whole buffer. A phone can hand over less than that, which would make
/// gyro data look missing, so this keeps reading until the buffer is full.
struct FullReads<T>(T);
impl<T: Read> Read for FullReads<T> {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        let mut done = 0;
        while done < buf.len() {
            match self.0.read(&mut buf[done..]) {
                Ok(0) => break,
                Ok(n) => done += n,
                Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {}
                Err(e) if done == 0 => return Err(e),
                Err(_) => break,
            }
        }
        Ok(done)
    }
}
impl<T: Seek> Seek for FullReads<T> {
    fn seek(&mut self, pos: SeekFrom) -> std::io::Result<u64> { self.0.seek(pos) }
}

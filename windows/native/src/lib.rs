// SPDX-License-Identifier: GPL-3.0-or-later
//! The functions Kotlin calls (GyroReader.kt). Like native/src/android.rs, but clips are opened by path.

use skygrade_stab::{ Clip, HEADER, Settings, search_lenses };
use jni::EnvUnowned;
use jni::objects::{ JByteBuffer, JClass, JString };
use jni::sys::{ jint, jlong };
use serde_json::{ Value, json };
use std::collections::HashMap;
use std::fs::File;
use std::panic::{ AssertUnwindSafe, catch_unwind };
use std::sync::{ Arc, LazyLock, Mutex, atomic::{ AtomicI64, Ordering } };

/// Open clips by number, so using one that was closed is harmless.
static CLIPS: LazyLock<Mutex<HashMap<i64, Arc<Clip>>>> = LazyLock::new(Default::default);
static NEXT: AtomicI64 = AtomicI64::new(1);

fn clip(id: jlong) -> Option<Arc<Clip>> { CLIPS.lock().unwrap().get(&id).cloned() }

fn guarded(work: impl FnOnce() -> Value) -> String {
    catch_unwind(AssertUnwindSafe(work)).unwrap_or_else(|_| json!({ "error": "The gyro engine crashed" })).to_string()
}

/// Looks for motion data in a file, which is only ever read. Returns JSON, with "error" if there is none, or an "id" for the functions
/// below if there is.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_skygrade_app_gyro_GyroNative_open<'c>(
    mut env: EnvUnowned<'c>, _class: JClass<'c>, path: JString<'c>, name: JString<'c>, points: jint,
) -> JString<'c> {
    env.with_env(|env| -> Result<_, jni::errors::Error> {
        let path = path.try_to_string(env)?;
        let name = name.try_to_string(env)?;
        let result = guarded(|| {
            let file = match File::open(&path) { Ok(file) => file, Err(e) => return json!({ "error": e.to_string() }) };
            let size = file.metadata().map(|m| m.len()).unwrap_or(0);
            match Clip::open(file, size, &name) {
                Ok(clip) => {
                    let mut info = clip.describe(points as usize);
                    if info["hasMotion"] == true {
                        let id = NEXT.fetch_add(1, Ordering::Relaxed);
                        info["id"] = id.into();
                        CLIPS.lock().unwrap().insert(id, Arc::new(clip));
                    }
                    info
                }
                Err(e) => json!({ "error": e.to_string() }),
            }
        });
        env.new_string(result)
    }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Works out the smooth camera path for the settings in `settings` (JSON). Takes a moment, and frames keep using the old
/// one until it's done.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_skygrade_app_gyro_GyroNative_configure<'c>(
    mut env: EnvUnowned<'c>, _class: JClass<'c>, id: jlong, settings: JString<'c>,
) -> JString<'c> {
    env.with_env(|env| -> Result<_, jni::errors::Error> {
        let settings = settings.try_to_string(env)?;
        let result = guarded(|| match (clip(id), serde_json::from_str::<Settings>(&settings)) {
            (Some(clip), Ok(settings)) => clip.configure(&settings),
            (None, _) => json!({ "error": "The clip was closed" }),
            (_, Err(e)) => json!({ "error": e.to_string() }),
        });
        env.new_string(result)
    }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Fills a direct buffer with everything the shader needs for the frame shown at `time_us`. Returns the number of rows
/// after the header, or 0 if there's nothing to draw with.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_skygrade_app_gyro_GyroNative_frame<'c>(
    mut env: EnvUnowned<'c>, _class: JClass<'c>, id: jlong, time_us: jlong, buffer: JByteBuffer<'c>,
) -> jint {
    env.with_env(|env| -> Result<_, jni::errors::Error> {
        let bytes = env.get_direct_buffer_capacity(&buffer)?;
        let data = env.get_direct_buffer_address(&buffer)?;
        Ok(catch_unwind(AssertUnwindSafe(|| {
            let out = unsafe { std::slice::from_raw_parts_mut(data.cast::<f32>(), bytes / 4) };
            debug_assert!(out.len() >= HEADER);
            clip(id).and_then(|c| c.frame(time_us, out)).unwrap_or(0) as jint
        })).unwrap_or(0))
    }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Lens profiles that match the words in `text`, as JSON.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_skygrade_app_gyro_GyroNative_lenses<'c>(
    mut env: EnvUnowned<'c>, _class: JClass<'c>, id: jlong, text: JString<'c>,
) -> JString<'c> {
    env.with_env(|env| -> Result<_, jni::errors::Error> {
        let text = text.try_to_string(env)?;
        let result = guarded(|| search_lenses(&text, clip(id).map(|c| c.size())));
        env.new_string(result)
    }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_skygrade_app_gyro_GyroNative_close<'c>(_env: EnvUnowned<'c>, _class: JClass<'c>, id: jlong) {
    let closed = CLIPS.lock().unwrap().remove(&id);
    drop(closed);
}

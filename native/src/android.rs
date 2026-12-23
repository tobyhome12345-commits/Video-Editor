// SPDX-License-Identifier: GPL-3.0-or-later
//! The functions Kotlin calls (GyroNative.kt).

use crate::{ describe, load };
use jni::EnvUnowned;
use jni::objects::{ JClass, JObject, JString };
use jni::sys::jint;
use serde_json::json;
use std::fs::File;
use std::os::fd::FromRawFd;
use std::panic::{ AssertUnwindSafe, catch_unwind };

/// Gyroflow needs the app's context to look at files. Call once, before anything else.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_skygrade_app_gyro_GyroNative_init<'c>(mut env: EnvUnowned<'c>, _class: JClass<'c>, context: JObject<'c>) {
    env.with_env(|env| -> Result<(), jni::errors::Error> {
        static ONCE: std::sync::Once = std::sync::Once::new();
        let context = env.new_global_ref(context)?;
        let vm = env.get_java_vm()?;
        ONCE.call_once(|| {
            unsafe { ndk_context::initialize_android_context(vm.get_raw().cast(), context.as_raw().cast()) };
            // Lives as long as the app does.
            std::mem::forget(context);
        });
        Ok(())
    }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Looks for motion data in an open file. Returns JSON, with "error" if there is none. Doesn't close `fd`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_skygrade_app_gyro_GyroNative_probe<'c>(
    mut env: EnvUnowned<'c>, _class: JClass<'c>, fd: jint, name: JString<'c>, points: jint,
) -> JString<'c> {
    env.with_env(|env| -> Result<_, jni::errors::Error> {
        let name = name.try_to_string(env)?;
        let result = catch_unwind(AssertUnwindSafe(|| {
            let mut file = unsafe { File::from_raw_fd(libc::dup(fd)) };
            let size = file.metadata().map(|m| m.len()).unwrap_or(0);
            match load(&mut file, size, &name) {
                Ok(stab) => describe(&stab, points as usize),
                Err(e) => json!({ "hasMotion": false, "error": e.to_string() }),
            }
        })).unwrap_or_else(|_| json!({ "hasMotion": false, "error": "The gyro reader crashed" }));
        env.new_string(result.to_string())
    }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

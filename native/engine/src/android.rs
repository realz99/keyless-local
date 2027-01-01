//! JNI for `app.keyless.local.speech.Native`. Handles are boxed pointers; Kotlin calls everything from one thread and
//! frees each handle once.

use std::panic::{AssertUnwindSafe, catch_unwind};

use jni::JNIEnv;
use jni::objects::{JClass, JFloatArray, JObjectArray, JString};
use jni::sys::{jboolean, jfloat, jint, jlong, jobject, jstring};

use crate::{Detector, Dictation, Engine};

/// Runs `f`; an error or a panic becomes a Java exception.
fn guard<T>(env: &mut JNIEnv, fallback: T, f: impl FnOnce(&mut JNIEnv) -> Result<T, String>) -> T {
    let e = match catch_unwind(AssertUnwindSafe(|| f(env))) {
        Ok(Ok(v)) => return v,
        Ok(Err(e)) => e,
        Err(_) => "the speech engine crashed".to_string(),
    };
    if !env.exception_check().unwrap_or(true) {
        let _ = env.throw_new("java/lang/IllegalStateException", e);
    }
    fallback
}

fn string(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
    env.get_string(s).map(Into::into).map_err(|e| e.to_string())
}

fn strings(env: &mut JNIEnv, a: &JObjectArray) -> Result<Vec<String>, String> {
    let n = env.get_array_length(a).map_err(|e| e.to_string())?;
    (0..n)
        .map(|i| {
            let o = JString::from(env.get_object_array_element(a, i).map_err(|e| e.to_string())?);
            let s = string(env, &o);
            let _ = env.delete_local_ref(o);
            s
        })
        .collect()
}

fn floats(env: &mut JNIEnv, a: &JFloatArray, n: jint) -> Result<Vec<f32>, String> {
    let mut v = vec![0f32; n.max(0) as usize];
    env.get_float_array_region(a, 0, &mut v).map_err(|e| e.to_string())?;
    Ok(v)
}

fn out(env: &mut JNIEnv, s: &str) -> Result<jstring, String> {
    env.new_string(s).map(|s| s.into_raw()).map_err(|e| e.to_string())
}

fn boxed<T>(v: T) -> jlong {
    Box::into_raw(Box::new(v)) as jlong
}

/// # Safety: `h` is 0 or a live handle to a `T`.
unsafe fn at<'a, T>(h: jlong) -> Result<&'a mut T, String> {
    unsafe { (h as *mut T).as_mut() }.ok_or_else(|| "used after it was freed".to_string())
}

/// # Safety: `h` is 0 or a live handle to a `T`, not used again.
unsafe fn take<T>(h: jlong) -> Option<Box<T>> {
    if h == 0 { None } else { Some(unsafe { Box::from_raw(h as *mut T) }) }
}

/// Pins the calling thread to the fastest cores, which TinyASR's own threads then inherit. Returns how many there are
/// (1 when that is unknown or not allowed).
fn pin_to_big_cores() -> usize {
    let caps: Vec<u32> = (0..64)
        .map_while(|i| std::fs::read_to_string(format!("/sys/devices/system/cpu/cpu{i}/cpu_capacity")).ok())
        .map(|s| s.trim().parse().unwrap_or(0))
        .collect();
    let max = caps.iter().copied().max().unwrap_or(0);
    if max == 0 {
        return 1;
    }
    unsafe {
        let mut set: libc::cpu_set_t = std::mem::zeroed();
        let mut big = 0;
        for (i, &c) in caps.iter().enumerate() {
            if c * 10 >= max * 9 {
                libc::CPU_SET(i, &mut set);
                big += 1;
            }
        }
        if libc::sched_setaffinity(0, std::mem::size_of_val(&set), &set) == 0 { big } else { 1 }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_keyless_local_speech_Native_pinThread(_: JNIEnv, _: JClass) -> jint {
    pin_to_big_cores() as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_keyless_local_speech_Native_load(mut env: JNIEnv, _: JClass, asr: JString, vad: JString, para: JString, threads: jint) -> jlong {
    guard(&mut env, 0, |env| {
        let (asr, vad) = (string(env, &asr)?, string(env, &vad)?);
        let para = if para.is_null() { None } else { Some(string(env, &para)?) };
        Engine::load(&asr, &vad, para.as_deref(), threads as usize).map(boxed)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_keyless_local_speech_Native_free(_: JNIEnv, _: JClass, engine: jlong) {
    drop(unsafe { take::<Engine>(engine) })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_keyless_local_speech_Native_start(
    mut env: JNIEnv, _: JClass, engine: jlong, lang: JString, words: JObjectArray, beam: jint, live: jboolean,
) -> jlong {
    guard(&mut env, 0, |env| {
        let (lang, words) = (string(env, &lang)?, strings(env, &words)?);
        unsafe { at::<Engine>(engine) }?.dictate(&lang, &words, beam as usize, live != 0).map(boxed)
    })
}

/// Hears `n` samples; returns the preview text.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_keyless_local_speech_Native_push(mut env: JNIEnv, _: JClass, dictation: jlong, pcm: JFloatArray, n: jint) -> jstring {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let pcm = floats(env, &pcm, n)?;
        let d = unsafe { at::<Dictation>(dictation) }?;
        d.push(&pcm);
        out(env, &d.preview())
    })
}

/// Ends and frees the dictation; returns its text.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_keyless_local_speech_Native_finish(mut env: JNIEnv, _: JClass, dictation: jlong) -> jstring {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let d = unsafe { take::<Dictation>(dictation) }.ok_or("used after it was freed")?;
        out(env, &d.finish())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_keyless_local_speech_Native_cancel(_: JNIEnv, _: JClass, dictation: jlong) {
    drop(unsafe { take::<Dictation>(dictation) })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_keyless_local_speech_Native_loadDetector(mut env: JNIEnv, _: JClass, model: JString, vad: JString, threads: jint) -> jlong {
    guard(&mut env, 0, |env| {
        let (model, vad) = (string(env, &model)?, string(env, &vad)?);
        Detector::load(&model, &vad, threads as usize).map(boxed)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_keyless_local_speech_Native_freeDetector(_: JNIEnv, _: JClass, detector: jlong) {
    drop(unsafe { take::<Detector>(detector) })
}

/// The spoken one of `candidates`, or null when nothing was said. Its probability goes to `p[0]`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_keyless_local_speech_Native_detect(
    mut env: JNIEnv, _: JClass, detector: jlong, pcm: JFloatArray, n: jint, candidates: JObjectArray, p: JFloatArray,
) -> jobject {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let (pcm, c) = (floats(env, &pcm, n)?, strings(env, &candidates)?);
        let c: Vec<&str> = c.iter().map(String::as_str).collect();
        match unsafe { at::<Detector>(detector) }?.detect(&pcm, &c) {
            Some((lang, prob)) => {
                env.set_float_array_region(&p, 0, &[prob as jfloat]).map_err(|e| e.to_string())?;
                out(env, &lang)
            }
            None => Ok(std::ptr::null_mut()),
        }
    })
}

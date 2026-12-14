//! JNI bridge for `com.anysoftkeyboard.gesturetyping.NativeSwipeDecoder` (Java side owns threading: a handle is
//! built on one thread, then used only on the main thread; it is never shared while being changed).
use crate::{Decoder, Key, Tuning, Word};
use jni::objects::{JCharArray, JClass, JIntArray, JObject};
use jni::sys::{jdouble, jdoubleArray, jint, jlong, jobjectArray};
use jni::JNIEnv;
use std::collections::HashMap;

fn ints(env: &JNIEnv, a: &JIntArray) -> Vec<i32> {
    let n = env.get_array_length(a).unwrap_or(0) as usize;
    let mut v = vec![0i32; n];
    if n > 0 {
        let _ = env.get_int_array_region(a, 0, &mut v);
    }
    v
}

unsafe fn decoder<'a>(h: jlong) -> &'a mut Decoder {
    &mut *(h as *mut Decoder)
}

/// keys: 8 ints per key (x, y, width, height, edgeLeft, edgeRight, edgeTop, edgeBottom).
#[no_mangle]
pub extern "system" fn Java_com_anysoftkeyboard_gesturetyping_NativeSwipeDecoder_nativeCreate(
    env: JNIEnv,
    _c: JClass,
    frequency_factor: jdouble,
    max_suggestions: jint,
    min_point_distance: jint,
    start_threshold: jint,
    keys: JIntArray,
    map_chars: JIntArray,
    map_keys: JIntArray,
    fold_from: JIntArray,
    fold_to: JIntArray,
) -> jlong {
    let k = ints(&env, &keys);
    let keys: Vec<Key> = k
        .chunks_exact(8)
        .map(|f| Key { x: f[0], y: f[1], width: f[2], height: f[3], edge_left: f[4] != 0, edge_right: f[5] != 0, edge_top: f[6] != 0, edge_bottom: f[7] != 0 })
        .collect();
    let by_char: HashMap<u16, usize> =
        ints(&env, &map_chars).into_iter().zip(ints(&env, &map_keys)).map(|(c, k)| (c as u16, k as usize)).collect();
    let fold: HashMap<u16, u16> =
        ints(&env, &fold_from).into_iter().zip(ints(&env, &fold_to)).map(|(a, b)| (a as u16, b as u16)).collect();
    let d = Decoder::new(frequency_factor, max_suggestions.max(1) as usize, min_point_distance, start_threshold, keys, by_char, fold, Tuning::default());
    Box::into_raw(Box::new(d)) as jlong
}

/// chars: every word one after the other; ends[i]: the end (exclusive) of word i in chars.
#[no_mangle]
pub extern "system" fn Java_com_anysoftkeyboard_gesturetyping_NativeSwipeDecoder_nativeSetWords(
    env: JNIEnv,
    _c: JClass,
    h: jlong,
    chars: JCharArray,
    ends: JIntArray,
    freqs: JIntArray,
) {
    let n = env.get_array_length(&chars).unwrap_or(0) as usize;
    let mut all = vec![0u16; n];
    if n > 0 {
        let _ = env.get_char_array_region(&chars, 0, &mut all);
    }
    let ends = ints(&env, &ends);
    let freqs = ints(&env, &freqs);
    let mut start = 0usize;
    let mut words = Vec::with_capacity(ends.len());
    for (i, &e) in ends.iter().enumerate() {
        let e = (e as usize).min(n).max(start);
        words.push(Word { chars: all[start..e].to_vec(), frequency: *freqs.get(i).unwrap_or(&0) });
        start = e;
    }
    unsafe { decoder(h) }.set_words(words);
}

#[no_mangle]
pub extern "system" fn Java_com_anysoftkeyboard_gesturetyping_NativeSwipeDecoder_nativeSetTuning(
    _env: JNIEnv,
    _c: JClass,
    h: jlong,
    coverage_factor: jdouble,
    coverage_tolerance: jdouble,
    shape_factor: jdouble,
    shape_free: jdouble,
    shape_pool: jint,
    skip_corner_penalty: jdouble,
    log_prior: jdouble,
) {
    unsafe { decoder(h) }.set_tuning(Tuning {
        coverage_factor,
        coverage_tolerance,
        shape_factor,
        shape_free,
        shape_pool: shape_pool.max(1) as usize,
        skip_corner_penalty,
        log_prior,
        skip_only_longer: false,
    });
}

#[no_mangle]
pub extern "system" fn Java_com_anysoftkeyboard_gesturetyping_NativeSwipeDecoder_nativeAddPoint(
    _env: JNIEnv,
    _c: JClass,
    h: jlong,
    x: jint,
    y: jint,
) -> jint {
    unsafe { decoder(h) }.add_point(x, y)
}

#[no_mangle]
pub extern "system" fn Java_com_anysoftkeyboard_gesturetyping_NativeSwipeDecoder_nativeClear(_env: JNIEnv, _c: JClass, h: jlong) {
    unsafe { decoder(h) }.clear_gesture();
}

#[no_mangle]
pub extern "system" fn Java_com_anysoftkeyboard_gesturetyping_NativeSwipeDecoder_nativeCandidates(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
) -> jobjectArray {
    let words = unsafe { decoder(h) }.candidates();
    let Ok(arr) = env.new_object_array(words.len() as i32, "java/lang/String", JObject::null()) else {
        return std::ptr::null_mut();
    };
    for (i, w) in words.iter().enumerate() {
        if let Ok(s) = env.new_string(w) {
            let _ = env.set_object_array_element(&arr, i as i32, &s);
            let _ = env.delete_local_ref(s);
        }
    }
    arr.into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_anysoftkeyboard_gesturetyping_NativeSwipeDecoder_nativeWeights(
    env: JNIEnv,
    _c: JClass,
    h: jlong,
) -> jdoubleArray {
    let w = unsafe { decoder(h) }.weights().to_vec();
    let Ok(arr) = env.new_double_array(w.len() as i32) else {
        return std::ptr::null_mut();
    };
    let _ = env.set_double_array_region(&arr, 0, &w);
    arr.into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_anysoftkeyboard_gesturetyping_NativeSwipeDecoder_nativeDestroy(_env: JNIEnv, _c: JClass, h: jlong) {
    if h != 0 {
        drop(unsafe { Box::from_raw(h as *mut Decoder) });
    }
}

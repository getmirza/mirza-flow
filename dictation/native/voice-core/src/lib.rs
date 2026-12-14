//! Microphone capture through AAudio for `app.getmirza.qalam.NativeMic`. libaaudio is opened at run time (dlopen), so
//! a phone without it, or without a function, gets 0 from `nativeOpen` and the app keeps AudioRecord.
//! The capture loop stays on the caller's thread (MicRecorder's worker): `nativeRead` blocks like AudioRecord.read.
use jni::objects::{JByteArray, JClass};
use jni::sys::{jint, jlong};
use jni::JNIEnv;
use std::ffi::{c_void, CStr};
use std::sync::OnceLock;

type Builder = c_void;
type Stream = c_void;

const DIRECTION_INPUT: i32 = 1;
const FORMAT_PCM_I16: i32 = 1;
const PERFORMANCE_LOW_LATENCY: i32 = 12;
const SHARING_SHARED: i32 = 1;
const INPUT_PRESET_VOICE_RECOGNITION: i32 = 6;
const SESSION_ALLOCATE: i32 = 0;

#[allow(non_snake_case)]
struct AAudio {
    createStreamBuilder: unsafe extern "C" fn(*mut *mut Builder) -> i32,
    setDirection: unsafe extern "C" fn(*mut Builder, i32),
    setSampleRate: unsafe extern "C" fn(*mut Builder, i32),
    setChannelCount: unsafe extern "C" fn(*mut Builder, i32),
    setFormat: unsafe extern "C" fn(*mut Builder, i32),
    setPerformanceMode: unsafe extern "C" fn(*mut Builder, i32),
    setSharingMode: unsafe extern "C" fn(*mut Builder, i32),
    setInputPreset: unsafe extern "C" fn(*mut Builder, i32),
    setSessionId: unsafe extern "C" fn(*mut Builder, i32),
    openStream: unsafe extern "C" fn(*mut Builder, *mut *mut Stream) -> i32,
    deleteBuilder: unsafe extern "C" fn(*mut Builder) -> i32,
    requestStart: unsafe extern "C" fn(*mut Stream) -> i32,
    requestStop: unsafe extern "C" fn(*mut Stream) -> i32,
    close: unsafe extern "C" fn(*mut Stream) -> i32,
    read: unsafe extern "C" fn(*mut Stream, *mut c_void, i32, i64) -> i32,
    getSampleRate: unsafe extern "C" fn(*mut Stream) -> i32,
    getChannelCount: unsafe extern "C" fn(*mut Stream) -> i32,
    getFormat: unsafe extern "C" fn(*mut Stream) -> i32,
    getSessionId: unsafe extern "C" fn(*mut Stream) -> i32,
}

fn aaudio() -> Option<&'static AAudio> {
    static LIB: OnceLock<Option<AAudio>> = OnceLock::new();
    LIB.get_or_init(|| unsafe {
        let h = libc::dlopen(c"libaaudio.so".as_ptr(), libc::RTLD_NOW);
        if h.is_null() {
            return None;
        }
        macro_rules! sym {
            ($name:literal) => {{
                let p = libc::dlsym(h, CStr::from_bytes_with_nul($name).ok()?.as_ptr());
                if p.is_null() {
                    return None;
                }
                std::mem::transmute::<*mut c_void, _>(p)
            }};
        }
        Some(AAudio {
            createStreamBuilder: sym!(b"AAudio_createStreamBuilder\0"),
            setDirection: sym!(b"AAudioStreamBuilder_setDirection\0"),
            setSampleRate: sym!(b"AAudioStreamBuilder_setSampleRate\0"),
            setChannelCount: sym!(b"AAudioStreamBuilder_setChannelCount\0"),
            setFormat: sym!(b"AAudioStreamBuilder_setFormat\0"),
            setPerformanceMode: sym!(b"AAudioStreamBuilder_setPerformanceMode\0"),
            setSharingMode: sym!(b"AAudioStreamBuilder_setSharingMode\0"),
            // API 28: the voice-recognition input and a session id (MicRecorder asks Android about silencing by it).
            setInputPreset: sym!(b"AAudioStreamBuilder_setInputPreset\0"),
            setSessionId: sym!(b"AAudioStreamBuilder_setSessionId\0"),
            openStream: sym!(b"AAudioStreamBuilder_openStream\0"),
            deleteBuilder: sym!(b"AAudioStreamBuilder_delete\0"),
            requestStart: sym!(b"AAudioStream_requestStart\0"),
            requestStop: sym!(b"AAudioStream_requestStop\0"),
            close: sym!(b"AAudioStream_close\0"),
            read: sym!(b"AAudioStream_read\0"),
            getSampleRate: sym!(b"AAudioStream_getSampleRate\0"),
            getChannelCount: sym!(b"AAudioStream_getChannelCount\0"),
            getFormat: sym!(b"AAudioStream_getFormat\0"),
            getSessionId: sym!(b"AAudioStream_getSessionId\0"),
        })
    })
    .as_ref()
}

pub struct Mic {
    stream: *mut Stream,
    buf: Vec<i16>,
}

impl Mic {
    /// Opens and starts a 16-bit mono input stream at `sample_rate`; None when AAudio or this exact stream is not there.
    pub fn open(sample_rate: i32) -> Option<Mic> {
        let a = aaudio()?;
        unsafe {
            let mut b: *mut Builder = std::ptr::null_mut();
            if (a.createStreamBuilder)(&mut b) != 0 || b.is_null() {
                return None;
            }
            (a.setDirection)(b, DIRECTION_INPUT);
            (a.setSampleRate)(b, sample_rate);
            (a.setChannelCount)(b, 1);
            (a.setFormat)(b, FORMAT_PCM_I16);
            (a.setPerformanceMode)(b, PERFORMANCE_LOW_LATENCY);
            (a.setSharingMode)(b, SHARING_SHARED);
            (a.setInputPreset)(b, INPUT_PRESET_VOICE_RECOGNITION);
            (a.setSessionId)(b, SESSION_ALLOCATE);
            let mut s: *mut Stream = std::ptr::null_mut();
            let opened = (a.openStream)(b, &mut s);
            (a.deleteBuilder)(b);
            if opened != 0 || s.is_null() {
                return None;
            }
            // The stream must be exactly what the server and the phone's engines read; otherwise AudioRecord.
            if (a.getSampleRate)(s) != sample_rate || (a.getChannelCount)(s) != 1 || (a.getFormat)(s) != FORMAT_PCM_I16 || (a.requestStart)(s) != 0 {
                (a.close)(s);
                return None;
            }
            Some(Mic { stream: s, buf: Vec::new() })
        }
    }

    /// Reads up to `frames` samples, waiting at most `timeout_ms`: the samples (empty on a timeout) or an AAudio error.
    pub fn read(&mut self, frames: usize, timeout_ms: i32) -> Result<&[i16], i32> {
        let a = aaudio().ok_or(-1)?;
        if self.buf.len() < frames {
            self.buf.resize(frames, 0);
        }
        let n = unsafe { (a.read)(self.stream, self.buf.as_mut_ptr() as *mut c_void, frames as i32, timeout_ms.max(0) as i64 * 1_000_000) };
        if n < 0 { Err(n) } else { Ok(&self.buf[..n as usize]) }
    }

    pub fn session_id(&self) -> i32 {
        aaudio().map(|a| unsafe { (a.getSessionId)(self.stream) }.max(0)).unwrap_or(0)
    }
}

impl Drop for Mic {
    fn drop(&mut self) {
        if let Some(a) = aaudio() {
            unsafe {
                (a.requestStop)(self.stream);
                (a.close)(self.stream);
            }
        }
    }
}

/// Opens and starts the stream ([Mic::open]). 0: not available (the app uses AudioRecord).
#[no_mangle]
pub extern "system" fn Java_app_getmirza_qalam_NativeMic_nativeOpen(_env: JNIEnv, _c: JClass, sample_rate: jint) -> jlong {
    Mic::open(sample_rate).map(|m| Box::into_raw(Box::new(m)) as jlong).unwrap_or(0)
}

/// Reads up to `out.length` bytes (whole samples), waiting at most `timeout_ms`. Returns the bytes read, 0 on timeout,
/// or a negative AAudio error (the capture loop ends then, as for a negative AudioRecord read).
#[no_mangle]
pub extern "system" fn Java_app_getmirza_qalam_NativeMic_nativeRead(
    env: JNIEnv,
    _c: JClass,
    h: jlong,
    out: JByteArray,
    timeout_ms: jint,
) -> jint {
    let Some(mic) = (unsafe { (h as *mut Mic).as_mut() }) else { return -1 };
    let frames = env.get_array_length(&out).unwrap_or(0) as usize / 2;
    if frames == 0 {
        return 0;
    }
    match mic.read(frames, timeout_ms) {
        Err(e) => e,
        Ok(samples) => {
            // Little-endian PCM16 like AudioRecord's byte reads (Android is little-endian).
            let bytes = unsafe { std::slice::from_raw_parts(samples.as_ptr() as *const i8, samples.len() * 2) };
            if env.set_byte_array_region(&out, 0, bytes).is_err() { -1 } else { bytes.len() as jint }
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_app_getmirza_qalam_NativeMic_nativeSessionId(_env: JNIEnv, _c: JClass, h: jlong) -> jint {
    unsafe { (h as *mut Mic).as_ref() }.map(|m| m.session_id()).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_app_getmirza_qalam_NativeMic_nativeClose(_env: JNIEnv, _c: JClass, h: jlong) {
    if h != 0 {
        drop(unsafe { Box::from_raw(h as *mut Mic) });
    }
}

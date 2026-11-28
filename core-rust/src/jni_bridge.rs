use core::ffi::{c_char, c_void, CStr};
use std::ffi::CString;

pub type JniEnv = *mut *const *const c_void;
pub type JObject = *mut c_void;
pub type JString = JObject;
pub type JArray = JObject;
pub type JByteArray = JObject;
pub type JIntArray = JObject;
pub type JFloatArray = JObject;
pub type JObjectArray = JObject;

const IDX_NEW_STRING_UTF: usize = 167;
const IDX_GET_STRING_UTF_CHARS: usize = 169;
const IDX_RELEASE_STRING_UTF_CHARS: usize = 170;
const IDX_GET_ARRAY_LENGTH: usize = 171;
const IDX_GET_OBJECT_ARRAY_ELEMENT: usize = 173;
const IDX_NEW_BYTE_ARRAY: usize = 176;
const IDX_GET_BYTE_ARRAY_REGION: usize = 200;
const IDX_GET_INT_ARRAY_REGION: usize = 203;
const IDX_GET_FLOAT_ARRAY_REGION: usize = 205;
const IDX_SET_BYTE_ARRAY_REGION: usize = 208;
const IDX_SET_INT_ARRAY_REGION: usize = 211;
const IDX_SET_FLOAT_ARRAY_REGION: usize = 213;
const IDX_EXCEPTION_CHECK: usize = 228;

pub unsafe fn has_pending_exception(env: JniEnv) -> bool {
    let Some(func): Option<unsafe extern "system" fn(JniEnv) -> u8> =
        (unsafe { fn_ptr(env, IDX_EXCEPTION_CHECK) })
    else {
        return true;
    };
    unsafe { func(env) != 0 }
}

pub fn decode_modified_utf8(bytes: &[u8]) -> Option<String> {
    if let Ok(s) = core::str::from_utf8(bytes) {
        if !s.contains('\0') {
            return Some(s.to_owned());
        }
        return None;
    }
    // JNI GetStringUTFChars の Modified UTF-8（UTF-16 サロゲート対の 3+3 byte 符号化）を正規 UTF-8 へ変換する。
    let mut utf16 = Vec::with_capacity(bytes.len());
    let mut i = 0usize;
    while i < bytes.len() {
        let b0 = bytes[i];
        if b0 < 0x80 {
            if b0 == 0 {
                return None;
            }
            utf16.push(b0 as u16);
            i += 1;
        } else if (b0 & 0xE0) == 0xC0 {
            let b1 = *bytes.get(i + 1)?;
            if (b1 & 0xC0) != 0x80 {
                return None;
            }
            let unit = (((b0 & 0x1F) as u16) << 6) | ((b1 & 0x3F) as u16);
            if unit == 0 {
                return None;
            }
            utf16.push(unit);
            i += 2;
        } else if (b0 & 0xF0) == 0xE0 {
            let b1 = *bytes.get(i + 1)?;
            let b2 = *bytes.get(i + 2)?;
            if (b1 & 0xC0) != 0x80 || (b2 & 0xC0) != 0x80 {
                return None;
            }
            let unit = (((b0 & 0x0F) as u16) << 12)
                | (((b1 & 0x3F) as u16) << 6)
                | ((b2 & 0x3F) as u16);
            utf16.push(unit);
            i += 3;
        } else {
            return None;
        }
    }
    String::from_utf16(&utf16).ok()
}

unsafe fn fn_ptr<F>(env: JniEnv, index: usize) -> Option<F> {
    if env.is_null() {
        return None;
    }
    let table = unsafe { *env };
    if table.is_null() {
        return None;
    }
    let slot = unsafe { *table.add(index) };
    if slot.is_null() {
        return None;
    }
    Some(unsafe { core::mem::transmute_copy(&slot) })
}

pub unsafe fn new_jstring(env: JniEnv, text: &str) -> JString {
    let Ok(c_text) = CString::new(text) else {
        return core::ptr::null_mut();
    };
    let Some(func): Option<unsafe extern "system" fn(JniEnv, *const c_char) -> JString> =
        (unsafe { fn_ptr(env, IDX_NEW_STRING_UTF) })
    else {
        return core::ptr::null_mut();
    };
    unsafe { func(env, c_text.as_ptr()) }
}

pub unsafe fn get_string(env: JniEnv, value: JString) -> Option<String> {
    if value.is_null() {
        return None;
    }
    let get_fn: unsafe extern "system" fn(JniEnv, JString, *mut u8) -> *const c_char =
        unsafe { fn_ptr(env, IDX_GET_STRING_UTF_CHARS)? };
    let rel_fn: unsafe extern "system" fn(JniEnv, JString, *const c_char) =
        unsafe { fn_ptr(env, IDX_RELEASE_STRING_UTF_CHARS)? };
    let ptr = unsafe { get_fn(env, value, core::ptr::null_mut()) };
    if ptr.is_null() {
        return None;
    }
    let converted = decode_modified_utf8(unsafe { CStr::from_ptr(ptr) }.to_bytes());
    unsafe { rel_fn(env, value, ptr) };
    converted
}

pub unsafe fn array_len(env: JniEnv, array: JArray) -> usize {
    if array.is_null() {
        return 0;
    }
    let Some(func): Option<unsafe extern "system" fn(JniEnv, JArray) -> i32> =
        (unsafe { fn_ptr(env, IDX_GET_ARRAY_LENGTH) })
    else {
        return 0;
    };
    let len = unsafe { func(env, array) };
    if unsafe { has_pending_exception(env) } {
        return 0;
    }
    len.max(0) as usize
}

pub unsafe fn read_byte_array_range(
    env: JniEnv,
    array: JByteArray,
    offset: usize,
    count: usize,
    max_len: usize,
) -> Option<Vec<u8>> {
    if array.is_null() {
        return None;
    }
    let total = unsafe { array_len(env, array) };
    if offset >= total {
        return Some(Vec::new());
    }
    let len = count.min(total - offset).min(max_len);
    let Ok(off_i32) = i32::try_from(offset) else {
        return None;
    };
    let Ok(len_i32) = i32::try_from(len) else {
        return None;
    };
    let func: unsafe extern "system" fn(JniEnv, JByteArray, i32, i32, *mut i8) =
        unsafe { fn_ptr(env, IDX_GET_BYTE_ARRAY_REGION)? };
    let mut out = vec![0u8; len];
    if len > 0 {
        unsafe { func(env, array, off_i32, len_i32, out.as_mut_ptr() as *mut i8) };
        if unsafe { has_pending_exception(env) } {
            return None;
        }
    }
    Some(out)
}

pub unsafe fn read_float_array(env: JniEnv, array: JFloatArray, max_len: usize) -> Option<Vec<f32>> {
    if array.is_null() {
        return None;
    }
    let total = unsafe { array_len(env, array) };
    let len = total.min(max_len);
    let Ok(len_i32) = i32::try_from(len) else {
        return None;
    };
    let func: unsafe extern "system" fn(JniEnv, JFloatArray, i32, i32, *mut f32) =
        unsafe { fn_ptr(env, IDX_GET_FLOAT_ARRAY_REGION)? };
    let mut out = vec![0f32; len];
    if len > 0 {
        unsafe { func(env, array, 0, len_i32, out.as_mut_ptr()) };
        if unsafe { has_pending_exception(env) } {
            return None;
        }
    }
    Some(out)
}

pub unsafe fn write_float_array(env: JniEnv, array: JFloatArray, values: &[f32]) -> bool {
    if array.is_null() {
        return false;
    }
    let cap = unsafe { array_len(env, array) };
    let len = cap.min(values.len());
    let Ok(len_i32) = i32::try_from(len) else {
        return false;
    };
    let Some(func): Option<unsafe extern "system" fn(JniEnv, JFloatArray, i32, i32, *const f32)> =
        (unsafe { fn_ptr(env, IDX_SET_FLOAT_ARRAY_REGION) })
    else {
        return false;
    };
    if len > 0 {
        unsafe { func(env, array, 0, len_i32, values.as_ptr()) };
        if unsafe { has_pending_exception(env) } {
            return false;
        }
    }
    true
}

pub unsafe fn read_int_array(env: JniEnv, array: JIntArray, max_len: usize) -> Option<Vec<i32>> {
    if array.is_null() {
        return None;
    }
    let total = unsafe { array_len(env, array) };
    let len = total.min(max_len);
    let Ok(len_i32) = i32::try_from(len) else {
        return None;
    };
    let func: unsafe extern "system" fn(JniEnv, JIntArray, i32, i32, *mut i32) =
        unsafe { fn_ptr(env, IDX_GET_INT_ARRAY_REGION)? };
    let mut out = vec![0i32; len];
    if len > 0 {
        unsafe { func(env, array, 0, len_i32, out.as_mut_ptr()) };
        if unsafe { has_pending_exception(env) } {
            return None;
        }
    }
    Some(out)
}

pub unsafe fn write_int_array(env: JniEnv, array: JIntArray, values: &[i32]) -> bool {
    if array.is_null() {
        return false;
    }
    let cap = unsafe { array_len(env, array) };
    let len = cap.min(values.len());
    let Ok(len_i32) = i32::try_from(len) else {
        return false;
    };
    let Some(func): Option<unsafe extern "system" fn(JniEnv, JIntArray, i32, i32, *const i32)> =
        (unsafe { fn_ptr(env, IDX_SET_INT_ARRAY_REGION) })
    else {
        return false;
    };
    if len > 0 {
        unsafe { func(env, array, 0, len_i32, values.as_ptr()) };
        if unsafe { has_pending_exception(env) } {
            return false;
        }
    }
    true
}

pub unsafe fn new_byte_array(env: JniEnv, bytes: &[u8]) -> JByteArray {
    let Ok(len_i32) = i32::try_from(bytes.len()) else {
        return core::ptr::null_mut();
    };
    let Some(new_fn): Option<unsafe extern "system" fn(JniEnv, i32) -> JByteArray> =
        (unsafe { fn_ptr(env, IDX_NEW_BYTE_ARRAY) })
    else {
        return core::ptr::null_mut();
    };
    let arr = unsafe { new_fn(env, len_i32) };
    if unsafe { has_pending_exception(env) } || arr.is_null() || bytes.is_empty() {
        return if arr.is_null() || unsafe { has_pending_exception(env) } {
            core::ptr::null_mut()
        } else {
            arr
        };
    }
    let Some(set_fn): Option<unsafe extern "system" fn(JniEnv, JByteArray, i32, i32, *const i8)> =
        (unsafe { fn_ptr(env, IDX_SET_BYTE_ARRAY_REGION) })
    else {
        return core::ptr::null_mut();
    };
    unsafe { set_fn(env, arr, 0, len_i32, bytes.as_ptr() as *const i8) };
    if unsafe { has_pending_exception(env) } {
        return core::ptr::null_mut();
    }
    arr
}

pub unsafe fn read_string_array(env: JniEnv, array: JObjectArray, max_len: usize) -> Option<Vec<String>> {
    if array.is_null() {
        return None;
    }
    let len = unsafe { array_len(env, array) };
    if len > max_len {
        return None;
    }
    let elem_fn: unsafe extern "system" fn(JniEnv, JObjectArray, i32) -> JObject =
        unsafe { fn_ptr(env, IDX_GET_OBJECT_ARRAY_ELEMENT)? };
    let mut out = Vec::with_capacity(len);
    for idx in 0..len {
        let item = unsafe { elem_fn(env, array, idx as i32) };
        if unsafe { has_pending_exception(env) } {
            return None;
        }
        let text = unsafe { get_string(env, item) }?;
        out.push(text);
    }
    Some(out)
}

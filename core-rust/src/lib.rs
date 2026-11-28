mod audio_dsp;
mod jni_bridge;
mod media_inspect;
mod photo_dsp;

use core::ffi::c_void;
use jni_bridge::{
    get_string, new_byte_array, read_byte_array_range, read_float_array, read_int_array,
    read_string_array, write_float_array, write_int_array, JByteArray, JFloatArray, JIntArray,
    JObjectArray, JString, JniEnv,
};

const CORE_VERSION: i32 = 3;
const MAX_FLOAT_ARRAY_LEN: usize = 200_000_000;
const MAX_PEAK_BUCKETS: usize = 1_000_000;
const MAX_PARAM_ARRAY_LEN: usize = 256;
const MAX_BOX_BLUR_RADIUS: usize = 512;

fn jni_guard<T>(default: T, body: impl FnOnce() -> T) -> T {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(body)).unwrap_or(default)
}

unsafe fn read_optional_plane(
    env: JniEnv,
    array: JIntArray,
    w: i32,
    h: i32,
) -> Option<Vec<i32>> {
    if array.is_null() || w <= 0 || h <= 0 {
        return None;
    }
    let total = (w as usize).checked_mul(h as usize)?;
    unsafe { read_int_array(env, array, total) }.filter(|v| v.len() >= total)
}

/// Kotlin側へRustコアのバージョンを返す。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeCoreVersion(
    _environment: *mut c_void,
    _class: *mut c_void,
) -> i32 {
    CORE_VERSION
}

/// ParcelFileDescriptor.detachFd() で渡されたFDから ISO BMFF / MKV コンテナ情報を高精度に即時検査する。
#[cfg(unix)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeInspectContainerFd(
    environment: JniEnv,
    _class: *mut c_void,
    fd: i32,
) -> JString {
    jni_guard(core::ptr::null_mut(), || {
        use std::fs::File;
        use std::os::unix::io::FromRawFd;
        if fd < 0 {
            return core::ptr::null_mut();
        }
        let mut file = unsafe { File::from_raw_fd(fd) };
        let wire = media_inspect::inspect_seekable(&mut file).map(|info| info.to_wire_string());
        match wire {
            Some(text) => unsafe { jni_bridge::new_jstring(environment, &text) },
            None => core::ptr::null_mut(),
        }
    })
}

#[cfg(not(unix))]
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeInspectContainerFd(
    _environment: JniEnv,
    _class: *mut c_void,
    _fd: i32,
) -> JString {
    core::ptr::null_mut()
}

/// ファイルパス（WAV または生 PCM16）から直接チャンク読み込みで波形ピーク配列を算出する。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeWaveformFromFile(
    environment: JniEnv,
    _class: *mut c_void,
    path_jstr: JString,
    channels_hint: i32,
    out_peaks_array: JFloatArray,
) -> u8 {
    jni_guard(0, || {
        let Some(path) = (unsafe { get_string(environment, path_jstr) }) else {
            return 0;
        };
        let len = unsafe { jni_bridge::array_len(environment, out_peaks_array) }.min(MAX_PEAK_BUCKETS);
        if len == 0 {
            return 0;
        }
        let mut peaks = vec![0f32; len];
        if audio_dsp::compute_waveform_from_file(&path, channels_hint.max(1) as usize, &mut peaks).is_err() {
            return 0;
        }
        if unsafe { write_float_array(environment, out_peaks_array, &peaks) } { 1 } else { 0 }
    })
}

/// PCM16 WAV の高速区間トリミング（FFmpeg プロセス起動なし）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeTrimWav(
    environment: JniEnv,
    _class: *mut c_void,
    src_jstr: JString,
    dst_jstr: JString,
    start_ms: i64,
    end_ms: i64,
) -> u8 {
    jni_guard(0, || {
        if start_ms < 0 || end_ms <= start_ms {
            return 0;
        }
        let Some(src) = (unsafe { get_string(environment, src_jstr) }) else {
            return 0;
        };
        let Some(dst) = (unsafe { get_string(environment, dst_jstr) }) else {
            return 0;
        };
        if audio_dsp::trim_wav_file(&src, &dst, start_ms as u64, end_ms as u64).is_ok() { 1 } else { 0 }
    })
}

/// 2ステム PCM16 WAV を 1パスで音量調整・混合し、3ファイルへ同時出力する。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeMixTwoWavStems(
    environment: JniEnv,
    _class: *mut c_void,
    vocals_jstr: JString,
    acc_jstr: JString,
    out_v_jstr: JString,
    out_a_jstr: JString,
    out_mix_jstr: JString,
    v_gain: f32,
    a_gain: f32,
) -> u8 {
    jni_guard(0, || {
        let Some(v) = (unsafe { get_string(environment, vocals_jstr) }) else { return 0; };
        let Some(a) = (unsafe { get_string(environment, acc_jstr) }) else { return 0; };
        let Some(ov) = (unsafe { get_string(environment, out_v_jstr) }) else { return 0; };
        let Some(oa) = (unsafe { get_string(environment, out_a_jstr) }) else { return 0; };
        let Some(om) = (unsafe { get_string(environment, out_mix_jstr) }) else { return 0; };
        if audio_dsp::mix_two_stems_wav(&v, &a, &ov, &oa, &om, v_gain, a_gain).is_ok() { 1 } else { 0 }
    })
}

/// 複数の PCM16 WAV ステムを 1パスで音量調整・ソフトリミッター合成して出力する。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeMixMultiWavStems(
    environment: JniEnv,
    _class: *mut c_void,
    paths_jarray: JObjectArray,
    gains_jarray: JFloatArray,
    limit: f32,
    out_jstr: JString,
) -> u8 {
    jni_guard(0, || {
        let Some(paths) = (unsafe { read_string_array(environment, paths_jarray, 1024) }) else {
            return 0;
        };
        let Some(gains) = (unsafe { read_float_array(environment, gains_jarray, 1024) }) else {
            return 0;
        };
        let Some(out_path) = (unsafe { get_string(environment, out_jstr) }) else {
            return 0;
        };
        if audio_dsp::mix_multi_stems_wav(&paths, &gains, limit, &out_path).is_ok() { 1 } else { 0 }
    })
}

/// Videodesk MediaCodec 出力（s16le / f32le）を全サンプル高密度で時間バケット波形へ集計する。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeUpdateTimedPcmPeaks(
    environment: JniEnv,
    _class: *mut c_void,
    bytes_array: JByteArray,
    offset: i32,
    byte_count: i32,
    is_float: u8,
    pts_us: i64,
    duration_us: i64,
    rate_channels: i64,
    out_peaks_array: JFloatArray,
) -> u8 {
    jni_guard(0, || {
        if offset < 0 || byte_count <= 0 {
            return 0;
        }
        let Some(bytes) = (unsafe {
            read_byte_array_range(environment, bytes_array, offset as usize, byte_count as usize, 8_000_000)
        }) else {
            return 0;
        };
        let Some(mut peaks) = (unsafe { read_float_array(environment, out_peaks_array, MAX_PEAK_BUCKETS) }) else {
            return 0;
        };
        if peaks.is_empty() {
            return 0;
        }
        audio_dsp::update_peaks_timed_pcm_bytes(
            &bytes,
            0,
            bytes.len(),
            is_float != 0,
            pts_us,
            duration_us,
            rate_channels,
            &mut peaks,
        );
        if unsafe { write_float_array(environment, out_peaks_array, &peaks) } { 1 } else { 0 }
    })
}

fn i32_vec_as_u32(v: &[i32]) -> &[u32] {
    unsafe { core::slice::from_raw_parts(v.as_ptr() as *const u32, v.len()) }
}

fn i32_vec_as_u32_mut(v: &mut [i32]) -> &mut [u32] {
    unsafe { core::slice::from_raw_parts_mut(v.as_mut_ptr() as *mut u32, v.len()) }
}

/// Photodesk / Lightdesk 共通の高速ディテール補正（シャープ・輝度NR・色NR）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeApplyPhotoDetails(
    environment: JniEnv,
    _class: *mut c_void,
    pixels_array: JIntArray,
    width: i32,
    height: i32,
    mask_array: JIntArray,
    mw: i32,
    mh: i32,
    selection_array: JFloatArray,
    params_array: JFloatArray,
) -> u8 {
    if width <= 0 || height <= 0 {
        return 0;
    }
    jni_guard(0, || {
        let w = width as usize;
        let h = height as usize;
        let Some(total) = w.checked_mul(h) else {
            return 0;
        };
        let Some(mut pixels) = (unsafe { read_int_array(environment, pixels_array, total) }) else {
            return 0;
        };
        let Some(params) = (unsafe { read_float_array(environment, params_array, MAX_PARAM_ARRAY_LEN) }) else {
            return 0;
        };
        let mask_vec = unsafe { read_optional_plane(environment, mask_array, mw, mh) };
        let sel_vec = if !selection_array.is_null() {
            unsafe { read_float_array(environment, selection_array, MAX_PARAM_ARRAY_LEN) }
        } else {
            None
        };
        let mask_opt = mask_vec
            .as_ref()
            .map(|m| (i32_vec_as_u32(m), mw as usize, mh as usize));
        let sel_opt = sel_vec
            .as_ref()
            .and_then(|s| (s.len() >= 4).then(|| [s[0], s[1], s[2], s[3]]));

        if !photo_dsp::apply_details_argb(
            i32_vec_as_u32_mut(&mut pixels),
            w,
            h,
            mask_opt,
            sel_opt,
            &params,
        ) {
            return 0;
        }
        if unsafe { write_int_array(environment, pixels_array, &pixels) } { 1 } else { 0 }
    })
}

/// Photodesk / Lightdesk 共通の高速エフェクト補正（Texture / Clarity / Dehaze / Vignette / Glow）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeApplyPhotoEffects(
    environment: JniEnv,
    _class: *mut c_void,
    pixels_array: JIntArray,
    width: i32,
    height: i32,
    mask_array: JIntArray,
    mw: i32,
    mh: i32,
    selection_array: JFloatArray,
    params_array: JFloatArray,
    glow_all_array: JIntArray,
    gaw: i32,
    gah: i32,
    glow_subj_array: JIntArray,
    gsw: i32,
    gsh: i32,
    glow_bg_array: JIntArray,
    gbw: i32,
    gbh: i32,
) -> u8 {
    if width <= 0 || height <= 0 {
        return 0;
    }
    jni_guard(0, || {
        let w = width as usize;
        let h = height as usize;
        let Some(total) = w.checked_mul(h) else {
            return 0;
        };
        let Some(mut pixels) = (unsafe { read_int_array(environment, pixels_array, total) }) else {
            return 0;
        };
        let Some(params) = (unsafe { read_float_array(environment, params_array, MAX_PARAM_ARRAY_LEN) }) else {
            return 0;
        };
        let mask_vec = unsafe { read_optional_plane(environment, mask_array, mw, mh) };
        let sel_vec = if !selection_array.is_null() {
            unsafe { read_float_array(environment, selection_array, MAX_PARAM_ARRAY_LEN) }
        } else {
            None
        };
        let ga_vec = unsafe { read_optional_plane(environment, glow_all_array, gaw, gah) };
        let gs_vec = unsafe { read_optional_plane(environment, glow_subj_array, gsw, gsh) };
        let gb_vec = unsafe { read_optional_plane(environment, glow_bg_array, gbw, gbh) };

        let mask_opt = mask_vec
            .as_ref()
            .map(|m| (i32_vec_as_u32(m), mw as usize, mh as usize));
        let sel_opt = sel_vec
            .as_ref()
            .and_then(|s| (s.len() >= 4).then(|| [s[0], s[1], s[2], s[3]]));
        let ga_opt = ga_vec
            .as_ref()
            .map(|g| (i32_vec_as_u32(g), gaw as usize, gah as usize));
        let gs_opt = gs_vec
            .as_ref()
            .map(|g| (i32_vec_as_u32(g), gsw as usize, gsh as usize));
        let gb_opt = gb_vec
            .as_ref()
            .map(|g| (i32_vec_as_u32(g), gbw as usize, gbh as usize));

        if !photo_dsp::apply_effects_argb(
            i32_vec_as_u32_mut(&mut pixels),
            w,
            h,
            mask_opt,
            sel_opt,
            &params,
            ga_opt,
            gs_opt,
            gb_opt,
        ) {
            return 0;
        }
        if unsafe { write_int_array(environment, pixels_array, &pixels) } { 1 } else { 0 }
    })
}

/// ARGB配列への高速スライディング Box Blur（背景ぼかし／レンズぼかし縮小面向け）。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeBoxBlurArgb(
    environment: JniEnv,
    _class: *mut c_void,
    pixels_array: JIntArray,
    width: i32,
    height: i32,
    radius: i32,
) -> u8 {
    jni_guard(0, || {
        if width <= 0 || height <= 0 || radius <= 0 || (radius as usize) > MAX_BOX_BLUR_RADIUS {
            return 0;
        }
        let w = width as usize;
        let h = height as usize;
        let Some(total) = w.checked_mul(h) else {
            return 0;
        };
        let Some(mut pixels) = (unsafe { read_int_array(environment, pixels_array, total) }) else {
            return 0;
        };
        if !photo_dsp::box_blur_argb(i32_vec_as_u32_mut(&mut pixels), w, h, radius as usize) {
            return 0;
        }
        if unsafe { write_int_array(environment, pixels_array, &pixels) } { 1 } else { 0 }
    })
}

/// フル解像度画像・縮小ぼかし面・マスクの1パス高速バイリニア合成。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeUpsampleBlendBackgroundBlur(
    environment: JniEnv,
    _class: *mut c_void,
    full_array: JIntArray,
    width: i32,
    height: i32,
    blur_array: JIntArray,
    bw: i32,
    bh: i32,
    mask_array: JIntArray,
    mw: i32,
    mh: i32,
    amount: f32,
    exposure_gain: f32,
    saturation: f32,
) -> u8 {
    jni_guard(0, || {
        if width <= 0 || height <= 0 || bw <= 0 || bh <= 0 || mw <= 0 || mh <= 0 {
            return 0;
        }
        let w = width as usize;
        let h = height as usize;
        let Some(total) = w.checked_mul(h) else {
            return 0;
        };
        let Some(blurred_total) = (bw as usize).checked_mul(bh as usize) else {
            return 0;
        };
        let Some(mask_total) = (mw as usize).checked_mul(mh as usize) else {
            return 0;
        };
        let Some(mut full) = (unsafe { read_int_array(environment, full_array, total) })
            .filter(|v| v.len() >= total)
        else {
            return 0;
        };
        let Some(blurred) = (unsafe { read_int_array(environment, blur_array, blurred_total) })
            .filter(|v| v.len() >= blurred_total)
        else {
            return 0;
        };
        let Some(mask) = (unsafe { read_int_array(environment, mask_array, mask_total) })
            .filter(|v| v.len() >= mask_total)
        else {
            return 0;
        };
        if !photo_dsp::upsample_blend_background_blur(
            i32_vec_as_u32_mut(&mut full),
            w,
            h,
            i32_vec_as_u32(&blurred),
            bw as usize,
            bh as usize,
            i32_vec_as_u32(&mask),
            mw as usize,
            mh as usize,
            amount,
            exposure_gain,
            saturation,
        ) {
            return 0;
        }
        if unsafe { write_int_array(environment, full_array, &full) } { 1 } else { 0 }
    })
}

/// PSD 書き出し用の多チャンネル分離＋PackBits RLE 一括エンコード。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativePsdEncodePackBitsPlanes(
    environment: JniEnv,
    _class: *mut c_void,
    pixels_array: JIntArray,
    width: i32,
    height: i32,
    channels_array: JIntArray,
) -> JByteArray {
    jni_guard(core::ptr::null_mut(), || {
        if width <= 0 || height <= 0 {
            return core::ptr::null_mut();
        }
        let w = width as usize;
        let h = height as usize;
        let Some(total) = w.checked_mul(h) else {
            return core::ptr::null_mut();
        };
        let Some(pixels) = (unsafe { read_int_array(environment, pixels_array, total) }) else {
            return core::ptr::null_mut();
        };
        let Some(chans) = (unsafe { read_int_array(environment, channels_array, 8) }) else {
            return core::ptr::null_mut();
        };
        let Some(encoded) =
            photo_dsp::psd_encode_packbits_planes(i32_vec_as_u32(&pixels), w, h, &chans)
        else {
            return core::ptr::null_mut();
        };
        unsafe { new_byte_array(environment, &encoded) }
    })
}

/// HDR ブラケットフレーム群の位置合わせ＋ゴースト抑制付き線形融合。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeFuseExposureBracket(
    environment: JniEnv,
    _class: *mut c_void,
    flat_pixels_array: JIntArray,
    exposures_array: JFloatArray,
    width: i32,
    height: i32,
    max_shift: i32,
    suppress_ghosting: u8,
    max_rotation_deg: f32,
    out_linear_array: JFloatArray,
) -> u8 {
    jni_guard(0, || {
        if width <= 0 || height <= 0 || max_shift < 0 {
            return 0;
        }
        let Some(exposures) = (unsafe { read_float_array(environment, exposures_array, 64) }) else {
            return 0;
        };
        let w = width as usize;
        let h = height as usize;
        let Some(total) = w.checked_mul(h) else {
            return 0;
        };
        let Some(flat_needed) = total.checked_mul(exposures.len()) else {
            return 0;
        };
        let Some(linear_needed) = total.checked_mul(3) else {
            return 0;
        };
        let Some(flat) = (unsafe {
            read_int_array(environment, flat_pixels_array, flat_needed)
        }).filter(|v| v.len() >= flat_needed) else {
            return 0;
        };
        let mut out_linear = vec![0f32; linear_needed];
        if !photo_dsp::fuse_exposure_bracket_and_tonemap(
            i32_vec_as_u32(&flat),
            &exposures,
            w,
            h,
            max_shift as usize,
            suppress_ghosting != 0,
            max_rotation_deg,
            &mut out_linear,
        ) {
            return 0;
        }
        if unsafe { write_float_array(environment, out_linear_array, &out_linear) } { 1 } else { 0 }
    })
}

/// 線形 HDR RGB配列に対する拡張 Reinhard トーンマップ＋sRGB ARGB 変換。
#[unsafe(no_mangle)]
pub extern "system" fn Java_jp_essential_app_core_EssentialCore_nativeToneMapHdrPixels(
    environment: JniEnv,
    _class: *mut c_void,
    linear_rgb_array: JFloatArray,
    out_pixels_array: JIntArray,
) -> u8 {
    jni_guard(0, || {
        let Some(linear) = (unsafe { read_float_array(environment, linear_rgb_array, MAX_FLOAT_ARRAY_LEN) }) else {
            return 0;
        };
        let count = unsafe { jni_bridge::array_len(environment, out_pixels_array) }.min(MAX_FLOAT_ARRAY_LEN / 3);
        if count == 0 {
            return 0;
        }
        let mut out_pixels = vec![0i32; count];
        if !photo_dsp::tonemap_hdr_pixels(&linear, i32_vec_as_u32_mut(&mut out_pixels)) {
            return 0;
        }
        if unsafe { write_int_array(environment, out_pixels_array, &out_pixels) } { 1 } else { 0 }
    })
}

#[cfg(test)]
mod tests {
    use super::jni_bridge::decode_modified_utf8;

    #[test]
    fn modified_utf8の絵文字サロゲート対を復元できる() {
        // U+1F3B9 (🎹) -> UTF-16: D83C DFB9 -> Modified UTF-8: ED A0 BC ED BE B9
        let raw = [b'/', b'a', b'/', 0xED, 0xA0, 0xBC, 0xED, 0xBE, 0xB9, b'.', b'w', b'a', b'v'];
        assert_eq!(decode_modified_utf8(&raw).as_deref(), Some("/a/🎹.wav"));
    }

    #[test]
    fn modified_utf8のnul文字を含む不正列を拒否する() {
        let raw = [b'a', 0xC0, 0x80, b'b'];
        assert_eq!(decode_modified_utf8(&raw), None);
    }
}

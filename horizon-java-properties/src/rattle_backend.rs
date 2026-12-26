//! Runtime-guarded adapters for the formally verified Rattle `horizon_rattle_java_props` kernels.
//!
//! Rattle's `-O3` backend can emit AVX2, BMI1, and BMI2 instructions on x86-64 Linux without an
//! internal CPUID guard, so every FFI call is gated behind runtime detection of all four features
//! (matching `horizon_simd::Avx2Token`) and falls back cleanly to Horizon's native Rust
//! implementation on older CPUs.

use crate::{Malformed, Properties};
use horizon_rattle_java_props as kernels;

#[inline]
pub fn rattle_avx2_ready() -> bool {
    std::is_x86_feature_detected!("avx")
        && std::is_x86_feature_detected!("avx2")
        && std::is_x86_feature_detected!("bmi1")
        && std::is_x86_feature_detected!("bmi2")
}

#[inline]
pub fn is_proved() -> bool {
    rattle_avx2_ready() && kernels::is_proved()
}

pub fn civil_from_days(days: i64) -> (i64, u32, u32) {
    if rattle_avx2_ready() {
        if let Some(d) = kernels::civil_from_days(days) {
            return (d.year, d.month, d.day);
        }
    }
    crate::civil_from_days_native(days)
}

pub fn days_from_civil(y: i64, m: u32, d: u32) -> i64 {
    if rattle_avx2_ready() {
        if let Some(days) = kernels::days_from_civil(y, m, d) {
            return days;
        }
    }
    crate::days_from_civil_native(y, m, d)
}

pub fn date_string(millis: i64) -> String {
    if rattle_avx2_ready() {
        if let Some(s) = kernels::date_string(millis) {
            return s;
        }
    }
    crate::date_string_native(millis)
}

pub fn decode_file(bytes: &[u8]) -> Vec<char> {
    if rattle_avx2_ready() {
        let cps = kernels::decode_file_utf8_or_latin1(bytes);
        return cps
            .into_iter()
            .map(|c| char::from_u32(c).expect("Rattle proved valid Unicode scalar"))
            .collect();
    }
    crate::decode_file_native(bytes)
}

pub fn load_convert(input: &[char]) -> Result<String, Malformed> {
    if rattle_avx2_ready() {
        let cps: Vec<u32> = input.iter().map(|&c| c as u32).collect();
        return match kernels::load_convert(&cps) {
            Ok(out) => Ok(out
                .into_iter()
                .map(|c| char::from_u32(c).unwrap_or('\u{fffd}'))
                .collect()),
            Err(_) => Err(Malformed),
        };
    }
    crate::load_convert_native(input)
}

pub fn save_convert(s: &str, escape_space: bool, esc_unicode: bool) -> String {
    if rattle_avx2_ready() {
        let cps: Vec<u32> = s.chars().map(|c| c as u32).collect();
        return kernels::save_convert(&cps, escape_space, esc_unicode);
    }
    crate::save_convert_native(s, escape_space, esc_unicode)
}

fn parsed_entries_to_properties(parsed: kernels::ParsedEntries) -> Properties {
    let mut out = Properties::default();
    let mut k_off = 0usize;
    let mut v_off = 0usize;
    for (&k_len, &v_len) in parsed.key_lens.iter().zip(parsed.val_lens.iter()) {
        let key: String = parsed.keys[k_off..k_off + k_len]
            .iter()
            .map(|&c| char::from_u32(c).unwrap_or('\u{fffd}'))
            .collect();
        let val: String = parsed.vals[v_off..v_off + v_len]
            .iter()
            .map(|&c| char::from_u32(c).unwrap_or('\u{fffd}'))
            .collect();
        k_off += k_len;
        v_off += v_len;
        out.map.insert(key, val);
    }
    out
}

pub fn load_locating(text: &[char]) -> Result<Properties, (Malformed, usize)> {
    if rattle_avx2_ready() {
        let cps: Vec<u32> = text.iter().map(|&c| c as u32).collect();
        return match kernels::parse_properties_chars(&cps) {
            Ok(parsed) => Ok(parsed_entries_to_properties(parsed)),
            Err(line) => Err((Malformed, line)),
        };
    }
    crate::load_locating_native(text)
}

pub fn load_file_locating(bytes: &[u8]) -> Result<Properties, (Malformed, usize)> {
    if rattle_avx2_ready() {
        return match kernels::parse_properties_entries(bytes) {
            Ok(parsed) => Ok(parsed_entries_to_properties(parsed)),
            Err(line) => Err((Malformed, line)),
        };
    }
    crate::load_locating_native(&crate::decode_file_native(bytes))
}

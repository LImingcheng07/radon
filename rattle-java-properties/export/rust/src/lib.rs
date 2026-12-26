//! horizon_rattle_java_props, a Rattle library. PROVED. Written by `rattle-litewait export`.
//!
//! PROVED is about the crate's source. The compiled library, and this file, aren't proved.
//! Any thread may call these functions, and many at once.

#![allow(clippy::all, clippy::pedantic)]

use std::sync::OnceLock;

mod library {
    use std::ffi::{c_char, c_int, c_uint, c_void, CStr};

    extern "C" {
        fn memfd_create(name: *const c_char, flags: c_uint) -> c_int;
        fn write(file: c_int, data: *const c_void, size: usize) -> isize;
        fn dlopen(path: *const c_char, flags: c_int) -> *mut c_void;
        fn dlsym(library: *mut c_void, name: *const c_char) -> *mut c_void;
        fn dlerror() -> *const c_char;
    }

    /// The joined library, which `rattle-litewait export` made.
    static BYTES: &[u8] = include_bytes!("../libhorizon_rattle_java_props.so");

    /// Loads it from memory, so that a program needs no other file beside it.
    pub fn load() -> *mut c_void {
        // SAFETY: each pointer is to memory that lives through its call, and the library's own start has no conditions.
        unsafe {
            let file = memfd_create(b"horizon_rattle_java_props\0".as_ptr().cast(), 1);
            assert!(file >= 0, "horizon_rattle_java_props: memfd_create failed: {}", std::io::Error::last_os_error());
            let mut rest = BYTES;
            while !rest.is_empty() {
                let count = write(file, rest.as_ptr().cast(), rest.len());
                assert!(count > 0, "horizon_rattle_java_props: write failed: {}", std::io::Error::last_os_error());
                rest = &rest[count as usize..];
            }
            let path = format!("/proc/self/fd/{file}\0");
            let library = dlopen(path.as_ptr().cast(), 2);
            if library.is_null() {
                panic!("horizon_rattle_java_props: dlopen failed: {}", CStr::from_ptr(dlerror()).to_string_lossy());
            }
            // The file stays open: dlopen knows a library by its path, so the next one to load can't have this number.
            library
        }
    }

    pub fn find(library: *mut c_void, name: &CStr) -> *mut c_void {
        // SAFETY: `library` came from `load`, which never closes it.
        let found = unsafe { dlsym(library, name.as_ptr()) };
        assert!(!found.is_null(), "horizon_rattle_java_props: the library has no {name:?}");
        found
    }
}

struct Api {
    is_proved: unsafe extern "C" fn() -> bool,
    civil_from_days: unsafe extern "C" fn(i64) -> HorizonRattleJavaPropsCivilFromDaysResult,
    days_from_civil: unsafe extern "C" fn(i64, u32, u32) -> HorizonRattleJavaPropsDaysFromCivilResult,
    date_string: unsafe extern "C" fn(i64, *mut u8, usize) -> HorizonRattleJavaPropsDateStringResult,
    decode_file_utf8_or_latin1: unsafe extern "C" fn(*const u8, usize, *mut u32, usize) -> HorizonRattleJavaPropsDecodeFileUtf8OrLatin1Result,
    load_convert: unsafe extern "C" fn(*const u32, usize, *mut u32, usize) -> HorizonRattleJavaPropsLoadConvertResult,
    save_convert: unsafe extern "C" fn(*const u32, usize, bool, bool, *mut u8, usize) -> HorizonRattleJavaPropsSaveConvertResult,
    parse_properties_chars: unsafe extern "C" fn(*const u32, usize, *mut u32, usize, *mut usize, usize, *mut u32, usize, *mut usize, usize) -> HorizonRattleJavaPropsParsePropertiesCharsResult,
    parse_properties_entries: unsafe extern "C" fn(*const u8, usize, *mut u32, usize, *mut usize, usize, *mut u32, usize, *mut usize, usize) -> HorizonRattleJavaPropsParsePropertiesEntriesResult,
}

fn rl_api() -> &'static Api {
    static API: OnceLock<Api> = OnceLock::new();
    API.get_or_init(|| {
        let library = library::load();
        // SAFETY: these are the types that the same export gave the library's functions.
        unsafe {
            Api {
                is_proved: std::mem::transmute(library::find(library, c"horizon_rattle_java_props_is_proved")),
                civil_from_days: std::mem::transmute(library::find(library, c"horizon_rattle_java_props_civil_from_days")),
                days_from_civil: std::mem::transmute(library::find(library, c"horizon_rattle_java_props_days_from_civil")),
                date_string: std::mem::transmute(library::find(library, c"horizon_rattle_java_props_date_string")),
                decode_file_utf8_or_latin1: std::mem::transmute(library::find(library, c"horizon_rattle_java_props_decode_file_utf8_or_latin1")),
                load_convert: std::mem::transmute(library::find(library, c"horizon_rattle_java_props_load_convert")),
                save_convert: std::mem::transmute(library::find(library, c"horizon_rattle_java_props_save_convert")),
                parse_properties_chars: std::mem::transmute(library::find(library, c"horizon_rattle_java_props_parse_properties_chars")),
                parse_properties_entries: std::mem::transmute(library::find(library, c"horizon_rattle_java_props_parse_properties_entries")),
            }
        }
    })
}

/// Whether Rattle proved the crate's source when this was made. The library itself says so.
pub fn is_proved() -> bool {
    // SAFETY: it takes nothing.
    unsafe { (rl_api().is_proved)() }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct CivilDate {
    pub year: i64,
    pub month: u32,
    pub day: u32,
}

#[derive(Clone, Debug, PartialEq)]
pub struct ParsedEntries {
    pub keys: Vec<u32>,
    pub key_lens: Vec<usize>,
    pub vals: Vec<u32>,
    pub val_lens: Vec<usize>,
}

#[repr(C)]
struct HorizonRattleJavaPropsCivilFromDaysResult {
    status: u32,
    value_year: i64,
    value_month: u32,
    value_day: u32,
}

/// ```text
/// Civil date from days since 1970-01-01 (proleptic Gregorian, Howard Hinnant's formula).
/// Returns `None` iff `days > i64::MAX - 719_468` (where `days + 719_468` would overflow `i64`).
///
/// Rattle: pub fn civil_from_days(days: i64) -> Option<CivilDate>
///   ensures { elim result [ | Some out ↦ (days ≤ℤ pos 9223372036854056339) × (1 ≤ out.month) × (out.month ≤ 12) × (1 ≤ out.day) × (out.day ≤ 31) × specs.IsCivilFromDays days out.year out.month out.day | None ↦ pos 9223372036854056339 <ℤ days ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn civil_from_days(days: i64) -> Option<CivilDate> {
    // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
    let rl_it = unsafe { (rl_api().civil_from_days)(days) };
    if rl_it.status == 1 { None } else { Some(CivilDate { year: rl_it.value_year, month: rl_it.value_month, day: rl_it.value_day }) }
}

#[repr(C)]
struct HorizonRattleJavaPropsDaysFromCivilResult {
    status: u32,
    value: i64,
}

/// ```text
/// Days since 1970-01-01 of a civil date (proleptic Gregorian, Howard Hinnant's formula).
/// Returns `None` iff `month` is outside `1..=12`, `day` is outside `1..=31`, or `year` is outside
/// `[-25_252_734_920_000, 25_252_734_920_000]` (overflow-free `i64` range).
///
/// Rattle: pub fn days_from_civil(year: i64, month: u32, day: u32) -> Option<i64>
///   ensures { elim result [ | Some d ↦ (1 ≤ month) × (month ≤ 12) × (1 ≤ day) × (day ≤ 31) × (pos 0 -ℤ pos 25252734920000 ≤ℤ year) × (year ≤ℤ pos 25252734920000) × specs.IsDaysFromCivil year month day d | None ↦ (month < 1) ⊎ (12 < month) ⊎ (day < 1) ⊎ (31 < day) ⊎ (year <ℤ pos 0 -ℤ pos 25252734920000) ⊎ (pos 25252734920000 <ℤ year) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn days_from_civil(year: i64, month: u32, day: u32) -> Option<i64> {
    // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
    let rl_it = unsafe { (rl_api().days_from_civil)(year, month, day) };
    if rl_it.status == 1 { None } else { Some(rl_it.value) }
}

#[repr(C)]
struct HorizonRattleJavaPropsDateStringResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// The JDK `Date.toString` format in UTC: `"EEE MMM dd HH:mm:ss UTC yyyy"`.
/// Total and overflow-free for every `millis: i64` (always returns `Some`).
///
/// Rattle: pub fn date_string(millis: i64) -> Option<String>
///   ensures { elim result [ | Some s ↦ specs.IsDateString millis s | None ↦ ⊥ ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn date_string(millis: i64) -> Option<String> {
    let mut rl_out_value = vec![0u8; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().date_string)(millis, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(String::from_utf8(rl_out_value).expect("the library's text is UTF-8")) }
}

#[repr(C)]
struct HorizonRattleJavaPropsDecodeFileUtf8OrLatin1Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Decodes a `server.properties` byte buffer as strict UTF-8, falling back to whole-file ISO-8859-1.
/// Proved total, panic-free, OOB-free, length-bounded, and valid-scalar-producing for all byte sequences.
///
/// Rattle: pub fn decode_file_utf8_or_latin1(bytes: &[u8]) -> Vec<u32>
///   ensures { (result ≡ specs.decode_file bytes.now) × (length result ≤ length bytes.now) × specs.AllValidScalars result }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn decode_file_utf8_or_latin1(bytes: &[u8]) -> Vec<u32> {
    let mut rl_out_value = vec![0u32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().decode_file_utf8_or_latin1)(bytes.as_ptr(), bytes.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    rl_out_value
}

#[repr(C)]
struct HorizonRattleJavaPropsLoadConvertResult {
    status: u32,
    value_len: usize,
    error: usize,
}

/// ```text
/// JDK `Properties.loadConvert` over Unicode scalar code points.
/// Handles `\uxxxx` (including UTF-16 surrogate pairing and U+FFFD replacement on unpaired surrogates),
/// `\t`, `\r`, `\n`, `\f`, escaped literals, and trailing lone backslash.
/// Returns `Err(offset)` on malformed `\uxxxx`.
///
/// Rattle: pub fn load_convert(chars: &[u32]) -> Result<Vec<u32>, usize>
///   ensures { elim result [ | Ok out ↦ Some out ≡ specs.load_convert_from 0 chars.now | Err _ ↦ specs.load_convert_from 0 chars.now ≡ None ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn load_convert(chars: &[u32]) -> Result<Vec<u32>, usize> {
    let mut rl_out_value = vec![0u32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().load_convert)(chars.as_ptr(), chars.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { Err(rl_it.error) } else { Ok(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleJavaPropsSaveConvertResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// JDK `Properties.saveConvert` over Unicode scalar code points.
/// Proved total, panic-free, valid UTF-8 output matching JDK escaping bit-for-bit.
///
/// Rattle: pub fn save_convert(chars: &[u32], escape_space: bool, escape_unicode: bool) -> String
///   ensures { result ≡ specs.save_convert_prefix chars.now escape_space escape_unicode (length chars.now) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn save_convert(chars: &[u32], escape_space: bool, escape_unicode: bool) -> String {
    let mut rl_out_value = vec![0u8; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().save_convert)(chars.as_ptr(), chars.len(), escape_space, escape_unicode, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    String::from_utf8(rl_out_value).expect("the library's text is UTF-8")
}

#[repr(C)]
struct HorizonRattleJavaPropsParsePropertiesCharsResult {
    status: u32,
    value_keys_len: usize,
    value_key_lens_len: usize,
    value_vals_len: usize,
    value_val_lens_len: usize,
    error: usize,
}

/// ```text
/// Parses already-decoded Unicode scalar code points into `(key, value)` entry arrays,
/// or returns `Err(line)` with the 1-based failing line number on malformed `\uxxxx`.
///
/// Rattle: pub fn parse_properties_chars(chars: &[u32]) -> Result<ParsedEntries, usize>
///   ensures { elim result [ | Ok out ↦ (length out.key_lens ≡ length out.val_lens) × (specs.sum_list out.key_lens ≡ length out.keys) × (specs.sum_list out.val_lens ≡ length out.vals) × (Ok (out.keys, out.key_lens, out.vals, out.val_lens) ≡ specs.parse_entries_fuel chars.now 0 (length chars.now)) | Err ln ↦ (1 ≤ ln) × (Err ln ≡ specs.parse_entries_fuel chars.now 0 (length chars.now)) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn parse_properties_chars(chars: &[u32]) -> Result<ParsedEntries, usize> {
    let mut rl_out_value_keys = vec![0u32; 256];
    let mut rl_out_value_key_lens = vec![0usize; 256];
    let mut rl_out_value_vals = vec![0u32; 256];
    let mut rl_out_value_val_lens = vec![0usize; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().parse_properties_chars)(chars.as_ptr(), chars.len(), rl_out_value_keys.as_mut_ptr(), rl_out_value_keys.len(), rl_out_value_key_lens.as_mut_ptr(), rl_out_value_key_lens.len(), rl_out_value_vals.as_mut_ptr(), rl_out_value_vals.len(), rl_out_value_val_lens.as_mut_ptr(), rl_out_value_val_lens.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value_keys.resize(rl_out_value_keys.len().max(rl_it.value_keys_len), 0);
        rl_out_value_key_lens.resize(rl_out_value_key_lens.len().max(rl_it.value_key_lens_len), 0);
        rl_out_value_vals.resize(rl_out_value_vals.len().max(rl_it.value_vals_len), 0);
        rl_out_value_val_lens.resize(rl_out_value_val_lens.len().max(rl_it.value_val_lens_len), 0);
    };
    rl_out_value_keys.truncate(rl_it.value_keys_len);
    rl_out_value_key_lens.truncate(rl_it.value_key_lens_len);
    rl_out_value_vals.truncate(rl_it.value_vals_len);
    rl_out_value_val_lens.truncate(rl_it.value_val_lens_len);
    if rl_it.status == 1 { Err(rl_it.error) } else { Ok(ParsedEntries { keys: rl_out_value_keys, key_lens: rl_out_value_key_lens, vals: rl_out_value_vals, val_lens: rl_out_value_val_lens }) }
}

#[repr(C)]
struct HorizonRattleJavaPropsParsePropertiesEntriesResult {
    status: u32,
    value_keys_len: usize,
    value_key_lens_len: usize,
    value_vals_len: usize,
    value_val_lens_len: usize,
    error: usize,
}

/// ```text
/// Decodes raw untrusted `server.properties` bytes (UTF-8 with ISO-8859-1 fallback) and parses
/// all `(key, value)` entries, or returns `Err(line)` with the 1-based failing line number.
///
/// Rattle: pub fn parse_properties_entries(bytes: &[u8]) -> Result<ParsedEntries, usize>
///   ensures { elim result [ | Ok out ↦ (length out.key_lens ≡ length out.val_lens) × (specs.sum_list out.key_lens ≡ length out.keys) × (specs.sum_list out.val_lens ≡ length out.vals) × (Ok (out.keys, out.key_lens, out.vals, out.val_lens) ≡ specs.parse_entries_fuel (specs.decode_file bytes.now) 0 (length (specs.decode_file bytes.now))) | Err ln ↦ (1 ≤ ln) × (Err ln ≡ specs.parse_entries_fuel (specs.decode_file bytes.now) 0 (length (specs.decode_file bytes.now))) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn parse_properties_entries(bytes: &[u8]) -> Result<ParsedEntries, usize> {
    let mut rl_out_value_keys = vec![0u32; 256];
    let mut rl_out_value_key_lens = vec![0usize; 256];
    let mut rl_out_value_vals = vec![0u32; 256];
    let mut rl_out_value_val_lens = vec![0usize; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().parse_properties_entries)(bytes.as_ptr(), bytes.len(), rl_out_value_keys.as_mut_ptr(), rl_out_value_keys.len(), rl_out_value_key_lens.as_mut_ptr(), rl_out_value_key_lens.len(), rl_out_value_vals.as_mut_ptr(), rl_out_value_vals.len(), rl_out_value_val_lens.as_mut_ptr(), rl_out_value_val_lens.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value_keys.resize(rl_out_value_keys.len().max(rl_it.value_keys_len), 0);
        rl_out_value_key_lens.resize(rl_out_value_key_lens.len().max(rl_it.value_key_lens_len), 0);
        rl_out_value_vals.resize(rl_out_value_vals.len().max(rl_it.value_vals_len), 0);
        rl_out_value_val_lens.resize(rl_out_value_val_lens.len().max(rl_it.value_val_lens_len), 0);
    };
    rl_out_value_keys.truncate(rl_it.value_keys_len);
    rl_out_value_key_lens.truncate(rl_it.value_key_lens_len);
    rl_out_value_vals.truncate(rl_it.value_vals_len);
    rl_out_value_val_lens.truncate(rl_it.value_val_lens_len);
    if rl_it.status == 1 { Err(rl_it.error) } else { Ok(ParsedEntries { keys: rl_out_value_keys, key_lens: rl_out_value_key_lens, vals: rl_out_value_vals, val_lens: rl_out_value_val_lens }) }
}

#![cfg(all(
    feature = "rattle-verified",
    target_os = "linux",
    target_arch = "x86_64",
    target_env = "gnu",
    target_pointer_width = "64"
))]

use horizon_java_properties::{
    Malformed, Properties, civil_from_days, civil_from_days_native, date_string,
    date_string_native, days_from_civil, days_from_civil_native, decode_file_native,
    load_convert_native, load_locating_native, rattle_backend, save_convert_native,
};

#[test]
fn rattle_library_reports_proved() {
    if !rattle_backend::rattle_avx2_ready() {
        assert!(!rattle_backend::is_proved());
        return;
    }
    assert!(horizon_rattle_java_props::is_proved());
    assert!(rattle_backend::is_proved());
}

#[test]
fn calendar_leap_years_and_epoch_extremes() {
    // Leap years, century non-leap years, 400-year leap years, year 0, negative years, and extremes.
    let dates = [
        (1970, 1, 1),
        (1969, 12, 31),
        (1969, 1, 1),
        (1600, 2, 29),
        (1900, 2, 28),
        (1900, 3, 1),
        (2000, 2, 29),
        (2024, 2, 29),
        (2026, 10, 12),
        (2100, 2, 28),
        (2400, 2, 29),
        (0, 1, 1),
        (0, 2, 29),
        (-1, 12, 31),
        (-400, 2, 29),
        (-100_000, 6, 15),
        (100_000, 12, 31),
        (-25_000_000_000_000, 1, 1),
        (25_000_000_000_000, 12, 31),
    ];
    for (y, m, d) in dates {
        let days = days_from_civil(y, m, d);
        assert_eq!(days, days_from_civil_native(y, m, d), "days mismatch for {y}-{m}-{d}");
        assert_eq!(civil_from_days(days), (y, m, d), "round-trip failed for {y}-{m}-{d}");
        assert_eq!(civil_from_days(days), civil_from_days_native(days));
    }

    // Sweep 2,000 years around epoch day-by-day.
    for days in -365_242i64..=365_242i64 {
        let got = civil_from_days(days);
        let native = civil_from_days_native(days);
        assert_eq!(got, native, "civil_from_days mismatch at days={days}");
        assert!((1..=12).contains(&got.1));
        assert!((1..=31).contains(&got.2));
        assert_eq!(days_from_civil(got.0, got.1, got.2), days);
    }

    // Extreme days and exported boundary rejections.
    for extreme_days in [
        i64::MIN,
        i64::MIN + 1,
        -9_000_000_000_000_000_000,
        9_000_000_000_000_000_000,
        9_223_372_036_854_056_339,
    ] {
        let got = civil_from_days(extreme_days);
        let native = civil_from_days_native(extreme_days);
        assert_eq!(got, native, "extreme days={extreme_days}");
    }
    // Overflow boundary in exported raw kernel returns None cleanly (only invoke on AVX2+BMI1+BMI2).
    if rattle_backend::rattle_avx2_ready() {
        assert!(horizon_rattle_java_props::civil_from_days(9_223_372_036_854_056_340).is_none());
        assert!(horizon_rattle_java_props::civil_from_days(i64::MAX).is_none());
        assert!(horizon_rattle_java_props::days_from_civil(2026, 0, 1).is_none());
        assert!(horizon_rattle_java_props::days_from_civil(2026, 13, 1).is_none());
        assert!(horizon_rattle_java_props::days_from_civil(2026, 1, 0).is_none());
        assert!(horizon_rattle_java_props::days_from_civil(2026, 1, 32).is_none());
        assert!(horizon_rattle_java_props::days_from_civil(i64::MAX, 1, 1).is_none());
        assert!(horizon_rattle_java_props::days_from_civil(i64::MIN, 1, 1).is_none());
    }
}

#[test]
fn date_string_parity_across_extremes() {
    let samples = [
        i64::MIN,
        i64::MIN + 1,
        i64::MIN + 999,
        -62_167_219_200_000, // 0000-01-01
        -62_167_219_200_001, // -0001-12-31 23:59:59
        -86_400_000,
        -1001,
        -1000,
        -999,
        -1,
        0,
        1,
        999,
        1000,
        86_400_000,
        1_791_763_200_000,
        i64::MAX - 1,
        i64::MAX,
    ];
    for millis in samples {
        assert_eq!(
            date_string(millis),
            date_string_native(millis),
            "date_string mismatch at millis={millis}"
        );
    }
    // Deterministic pseudo-random sweep across full i64 range.
    let mut x = 0x9e37_79b9_7f4a_7c15u64;
    for _ in 0..2000 {
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        let millis = x as i64;
        assert_eq!(date_string(millis), date_string_native(millis));
    }
}

#[test]
fn utf8_and_latin1_fallback_parity() {
    let cases: &[&[u8]] = &[
        b"",
        b"ascii=only\n",
        "café=日本語=😀=\u{10FFFF}\n".as_bytes(),
        // Overlong 2-byte, 3-byte, 4-byte -> invalid UTF-8 -> Latin-1 fallback
        &[0xC0, 0xAF],
        &[0xC1, 0xBF],
        &[0xE0, 0x80, 0xAF],
        &[0xF0, 0x80, 0x80, 0xAF],
        // UTF-16 surrogate in UTF-8 (U+D800, U+DFFF) -> invalid UTF-8 -> Latin-1 fallback
        &[0xED, 0xA0, 0x80],
        &[0xED, 0xBF, 0xBF],
        // Past U+10FFFF -> invalid UTF-8 -> Latin-1 fallback
        &[0xF4, 0x90, 0x80, 0x80],
        &[0xF5, 0x80, 0x80, 0x80],
        // Truncated sequences
        &[0xC2],
        &[0xE2, 0x82],
        &[0xF0, 0x9F, 0x98],
        // Valid UTF-8 followed by stray Latin-1 byte -> whole file falls back to Latin-1
        &[0xC3, 0xA9, 0xFF],
        // High Latin-1 bytes
        &[0x80, 0xA0, 0xE9, 0xFE, 0xFF],
        // Boundary valid UTF-8 sequences: U+0080, U+07FF, U+0800, U+D7FF, U+E000, U+FFFF, U+10000, U+10FFFF
        &[0xC2, 0x80],
        &[0xDF, 0xBF],
        &[0xE0, 0xA0, 0x80],
        &[0xED, 0x9F, 0xBF],
        &[0xEE, 0x80, 0x80],
        &[0xEF, 0xBF, 0xBF],
        &[0xF0, 0x90, 0x80, 0x80],
        &[0xF4, 0x8F, 0xBF, 0xBF],
    ];
    for bytes in cases {
        assert_eq!(
            rattle_backend::decode_file(bytes),
            decode_file_native(bytes),
            "decode_file mismatch for {bytes:02X?}"
        );
    }
}

#[test]
fn load_convert_malformed_and_surrogates_parity() {
    let cases = [
        "",
        "plain",
        "\\",
        "\\\\",
        "\\t\\r\\n\\f\\x\\=\\:\\#\\!",
        "\\u0000\\u00e9\\u00E9\\uFFFF",
        "\\uD83D\\uDE00",          // valid surrogate pair -> 😀
        "\\uD83D\\uD83D\\uDE00",   // unpaired high then valid pair -> 😀
        "\\uD83D",                 // trailing unpaired high -> 
        "\\uDE00",                 // lone low surrogate -> 
        "\\uD83D\\",               // unpaired high + trailing lone backslash -> 
        "\\uD83D\\t",              // unpaired high + \t -> \t
        "\\uD83Dx",                // unpaired high + plain char -> x
        "\\u",                     // malformed: too short
        "\\u1",
        "\\u12",
        "\\u123",
        "\\u123G",
        "\\uZZZZ",
        "ok\\u123/",
        "\\uD83D\\uZZZZ",
    ];
    for s in cases {
        let chars: Vec<char> = s.chars().collect();
        assert_eq!(
            rattle_backend::load_convert(&chars),
            load_convert_native(&chars),
            "load_convert mismatch for {s:?}"
        );
    }
}

#[test]
fn save_convert_parity() {
    let inputs = [
        "",
        " ",
        "  leading and trailing  ",
        "a=b:c#d!e\\f",
        "\t\r\n\u{c}\0\u{1f}\u{7f}",
        "café 日本語 😀 \u{10FFFF}",
        "key with spaces",
    ];
    for s in inputs {
        for esc_space in [false, true] {
            for esc_unicode in [false, true] {
                assert_eq!(
                    rattle_backend::save_convert(s, esc_space, esc_unicode),
                    save_convert_native(s, esc_space, esc_unicode),
                    "save_convert mismatch for {s:?} esc_space={esc_space} esc_unicode={esc_unicode}"
                );
            }
        }
    }
}

#[test]
fn parser_continuations_comments_and_error_lines_parity() {
    let cases: &[&[u8]] = &[
        b"",
        b"   \t\x0c\n\r\n\r",
        b"# only comment",
        b"! only bang comment\n",
        b"\\",
        b"\\\n",
        b"\\\n#comment=1\nk=v\n",
        b"  \\\r\n  !comment=2\nz=3\n",
        b"\\\n\n#c=1\nk=v\n",
        b"k=\\\n#v\n",
        b"k=one\\\r\n   two\\\r   three\n",
        b"k=one\\\\\ntwo=2\n",
        b"a\\=b\\:c\\ d=val\\=1\n",
        b"key_only\nkey_sp   \nkey_eq=\nkey_col:\n",
        // Malformed \uxxxx at various line numbers and line ending styles
        b"bad=\\u123\n",
        b"ok=1\nbad=\\uZZZZ",
        b"ok=1\r\nok2=2\r\nbad=\\u12G4\r\n",
        b"ok=1\rbad=\\u12\r",
        b"a=1\nmulti=one\\\n  two\\\n  \\uBAD!\nnext=2\n",
        b"\\uBAD!=val\n",
        b"\\\n#note=\\uZZZZ\nk=v\n",
        // Latin-1 fallback with malformed escape on line 3
        &[b'k', b'=', 0xFF, b'\n', b'a', b'=', b'1', b'\n', b'b', b'=', b'\\', b'u', b'Z', b'Z', b'Z', b'Z'],
        // Valid UTF-8 properties
        "motd=§aWelcome to Horizon! 😀\nlevel-seed=12345\n".as_bytes(),
    ];
    for bytes in cases {
        let verified = Properties::load_file_locating(bytes);
        let native = load_locating_native(&decode_file_native(bytes));
        assert_eq!(verified, native, "load_file_locating mismatch for {bytes:?}");
        assert_eq!(
            Properties::load_file(bytes),
            native.map_err(|(e, _)| e),
            "load_file mismatch for {bytes:?}"
        );
    }
    assert_eq!(
        Properties::load_file_locating(b"a=1\nmulti=one\\\n  two\\\n  \\uBAD!\nnext=2\n"),
        Err((Malformed, 4))
    );
}

#[test]
fn round_trip_store_load_verified_vs_native() {
    let mut p = Properties::default();
    p.put("server-port", "25565".into());
    p.put("motd", " A=B#C!D:E\\F\t\r\n\u{c} 😀 \u{0}".into());
    p.put("leading space key", " trailing space ".into());
    p.put("k=1:2#3!4", "é 日本語 \u{10FFFF}".into());
    p.put("", "empty-key".into());
    p.put("empty-val", "".into());

    for esc_unicode in [false, true] {
        let stored = p.store(Some("Minecraft server properties\n#line2\r\nline3"), &date_string(0), esc_unicode);
        let back = if esc_unicode {
            Properties::load_latin1(stored.as_bytes()).expect("stored latin1 loads")
        } else {
            Properties::load_file(stored.as_bytes()).expect("stored utf8 loads")
        };
        assert_eq!(back, p, "round-trip failed for esc_unicode={esc_unicode}");
    }
}

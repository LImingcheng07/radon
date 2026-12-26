# horizon_rattle_java_props: PROVED

Written by `rattle-litewait export`. Rattle checked the source of the crate and of the C wrapper around it: every contract that is listed here, of the very functions that the library has, and that they have no undefined behaviour for any argument of their types. An empty program that has the whole library also got a verdict, which it can't if anything in it calls foreign code.

The proof does **not** cover:

- the machine code: no theorem covers the compiler's output in a library
- the four lines that give the library the standard heap, which a program has by default
- the step that joins that code to a shared object, and the system's linker and C library
- the glue for Node.js and Java, and the package for each language
- that a caller in C passes pointers to memory of the length it says, and leaves it alone during the call
- running out of stack or memory, which ends the process

`manifest.json` has each function's contract, the hashes, and the version of Rattle. `wrapper/` has the C wrapper's source.

| Function | Contract | If it panics |
|---|---|---|
| `pub fn civil_from_days(days: i64) -> Option<CivilDate>` | ensures `elim result [ \| Some out ↦ (days ≤ℤ pos 9223372036854056339) × (1 ≤ out.month) × (out.month ≤ 12) × (1 ≤ out.day) × (out.day ≤ 31) × specs.IsCivilFromDays days out.year out.month out.day \| None ↦ pos 9223372036854056339 <ℤ days ]` | never |
| `pub fn days_from_civil(year: i64, month: u32, day: u32) -> Option<i64>` | ensures `elim result [ \| Some d ↦ (1 ≤ month) × (month ≤ 12) × (1 ≤ day) × (day ≤ 31) × (pos 0 -ℤ pos 25252734920000 ≤ℤ year) × (year ≤ℤ pos 25252734920000) × specs.IsDaysFromCivil year month day d \| None ↦ (month < 1) ⊎ (12 < month) ⊎ (day < 1) ⊎ (31 < day) ⊎ (year <ℤ pos 0 -ℤ pos 25252734920000) ⊎ (pos 25252734920000 <ℤ year) ]` | never |
| `pub fn date_string(millis: i64) -> Option<String>` | ensures `elim result [ \| Some s ↦ specs.IsDateString millis s \| None ↦ ⊥ ]` | never |
| `pub fn decode_file_utf8_or_latin1(bytes: &[u8]) -> Vec<u32>` | ensures `(result ≡ specs.decode_file bytes.now) × (length result ≤ length bytes.now) × specs.AllValidScalars result` | never |
| `pub fn load_convert(chars: &[u32]) -> Result<Vec<u32>, usize>` | ensures `elim result [ \| Ok out ↦ Some out ≡ specs.load_convert_from 0 chars.now \| Err _ ↦ specs.load_convert_from 0 chars.now ≡ None ]` | never |
| `pub fn save_convert(chars: &[u32], escape_space: bool, escape_unicode: bool) -> String` | ensures `result ≡ specs.save_convert_prefix chars.now escape_space escape_unicode (length chars.now)` | never |
| `pub fn parse_properties_chars(chars: &[u32]) -> Result<ParsedEntries, usize>` | ensures `elim result [ \| Ok out ↦ (length out.key_lens ≡ length out.val_lens) × (specs.sum_list out.key_lens ≡ length out.keys) × (specs.sum_list out.val_lens ≡ length out.vals) × (Ok (out.keys, out.key_lens, out.vals, out.val_lens) ≡ specs.parse_entries_fuel chars.now 0 (length chars.now)) \| Err ln ↦ (1 ≤ ln) × (Err ln ≡ specs.parse_entries_fuel chars.now 0 (length chars.now)) ]` | never |
| `pub fn parse_properties_entries(bytes: &[u8]) -> Result<ParsedEntries, usize>` | ensures `elim result [ \| Ok out ↦ (length out.key_lens ≡ length out.val_lens) × (specs.sum_list out.key_lens ≡ length out.keys) × (specs.sum_list out.val_lens ≡ length out.vals) × (Ok (out.keys, out.key_lens, out.vals, out.val_lens) ≡ specs.parse_entries_fuel (specs.decode_file bytes.now) 0 (length (specs.decode_file bytes.now))) \| Err ln ↦ (1 ≤ ln) × (Err ln ≡ specs.parse_entries_fuel (specs.decode_file bytes.now) 0 (length (specs.decode_file bytes.now))) ]` | never |

## Rust

In Cargo.toml:

```toml
[dependencies]
horizon_rattle_java_props = { path = "path/to/rust" }
```

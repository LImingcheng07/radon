// Preserve Java narrowing conversions, including saturation and wrapping subtraction.
#[inline]
pub fn floor(x: f64) -> i32 {
    let i = x as i32;
    i.wrapping_sub((x < i as f64) as i32)
}

#[inline]
pub fn lfloor(x: f64) -> i64 {
    let i = x as i64;
    i.wrapping_sub((x < i as f64) as i64)
}

#[inline]
pub fn lerp(t: f64, start: f64, end: f64) -> f64 {
    start + t * (end - start)
}

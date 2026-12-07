// Link both upstream C APIs into one static library and one Rust runtime.
pub use tinyasr::*;
pub use tinylid as language_id;

/// Validate a complete staged file without requiring its companion model.
/// # Safety
/// `data` is null or points to `len` readable bytes for this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn tinyasr_validate(data: *const u8, len: usize, vad: i32) -> i32 {
    if data.is_null() || len == 0 || len > 256 * 1024 * 1024 { return 0; }
    // SAFETY: the C caller owns this readable buffer until we return; no references escape.
    let bytes = unsafe { core::slice::from_raw_parts(data, len) };
    i32::from(tinyasr::validate_model(bytes, vad != 0).is_ok())
}

#[cfg(test)]
mod tests {
    #[test]
    fn invalid_imports() {
        assert_eq!(unsafe { super::tinyasr_validate(core::ptr::null(), 0, 0) }, 0);
        let short = b"TZF7";
        assert_eq!(unsafe { super::tinyasr_validate(short.as_ptr(), short.len(), 0) }, 0);
        assert_eq!(unsafe { super::tinyasr_validate(short.as_ptr(), short.len(), 1) }, 0);
    }
}

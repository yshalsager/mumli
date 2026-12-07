#!/usr/bin/env python3
"""Check actual optimized small packaging against the matching debug build."""
from pathlib import Path
import re
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]


def check_apk(optimized: Path, baseline: Path):
    with zipfile.ZipFile(optimized) as small, zipfile.ZipFile(baseline) as debug:
        detector = "assets/models/tinylid.bin"
        assert [n for n in small.namelist() if n.startswith("assets/models/")] == [detector], "small bundled extra models"
        assert small.getinfo(detector).compress_type == zipfile.ZIP_STORED, "detector lost direct APK loading"
        assert small.read(detector) == debug.read(detector), "detector bytes changed"
        assert [n for n in small.namelist() if n.startswith("lib/") and n.endswith(".so")] == [
            "lib/arm64-v8a/libtinyasr_jni.so"], "delivery ABI changed"
        dex = [i for i in small.infolist() if i.filename.endswith(".dex")]
        code = b"".join(small.read(i) for i in dex)
        for source in (ROOT / "app/src/main/java/dev/tinyasr/app").glob("*.java"):
            descriptor = f"Ldev/tinyasr/app/{source.stem};".encode() + b"\0"
            assert descriptor in code, f"app/test entry point renamed or removed: {source.stem}"
        bindings = (ROOT / "app/src/main/java/dev/tinyasr/app/TinyAsr.java").read_text()
        for method in re.findall(r"\bnative\s+\w+(?:\[\])?\s+(\w+)\s*\(", bindings):
            assert method.encode() + b"\0" in code, f"JNI method renamed or removed: {method}"
        for field in ("pendingSaveDisposable", "editorEpoch", "liveSession", "requestedBusy"):
            assert field.encode() + b"\0" in code, f"reflected state removed: {field}"
        dex_before = sum(i.compress_size for i in debug.infolist() if i.filename.endswith(".dex"))
        dex_after = sum(i.compress_size for i in dex)
        assert dex_after < dex_before / 2, "dependency shrinking ineffective"
    before, after = baseline.stat().st_size, optimized.stat().st_size
    assert after < before, "optimized APK is not smaller"
    return before, after, dex_before, dex_after


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("usage: check-small-apk.py optimized.apk matching-debug.apk")
    before, after, dex_before, dex_after = check_apk(Path(sys.argv[1]), Path(sys.argv[2]))
    print(f"Small APK: {before:,} -> {after:,} bytes ({100 * (before - after) / before:.1f}% smaller)")
    print(f"Compressed DEX: {dex_before:,} -> {dex_after:,}; detector, JNI names, app/test entry points and ARM64 preserved")

import importlib.util
from pathlib import Path
import re
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("apk_size", ROOT / "scripts/check-small-apk.py")
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class ApkSizeTest(unittest.TestCase):
    def fixture(self, path, *, baseline=False, change_model=False, rename_jni=False, unshrunk=False):
        names = [f"Ldev/tinyasr/app/{p.stem};" for p in (ROOT / "app/src/main/java/dev/tinyasr/app").glob("*.java")]
        bindings = (ROOT / "app/src/main/java/dev/tinyasr/app/TinyAsr.java").read_text()
        names += re.findall(r"\bnative\s+\w+(?:\[\])?\s+(\w+)\s*\(", bindings)
        names += ["pendingSaveDisposable", "editorEpoch", "liveSession", "requestedBusy"]
        if rename_jni:
            names.remove("nativeLoadPaths")
        code = b"\0".join(n.encode() for n in names) + b"\0"
        if baseline or unshrunk:
            code += b"padding" * 20000
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("assets/models/tinylid.bin", b"changed" if change_model else b"model")
            archive.writestr("lib/arm64-v8a/libtinyasr_jni.so", b"fixture")
            archive.writestr("classes.dex", code)

    def test_preserved_contract_and_reduction(self):
        with tempfile.TemporaryDirectory() as directory:
            small, debug = Path(directory) / "small.apk", Path(directory) / "debug.apk"
            self.fixture(debug, baseline=True)
            self.fixture(small)
            before, after, _, _ = module.check_apk(small, debug)
            self.assertLess(after, before)
            for change in (dict(change_model=True), dict(rename_jni=True), dict(unshrunk=True)):
                self.fixture(small, **change)
                with self.assertRaises(AssertionError):
                    module.check_apk(small, debug)


if __name__ == "__main__":
    unittest.main()

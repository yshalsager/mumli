"""Test unpacking without importing Pyrogram or touching a Telegram session."""
import ast
import gzip
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
module = ast.parse((ROOT / "docs/download_models.py").read_text())
function = next(n for n in module.body if isinstance(n, ast.FunctionDef) and n.name == "unpack")
namespace = dict(Path=Path, gzip=gzip, os=os, sys=sys, tempfile=tempfile)
exec(compile(ast.Module(body=[function], type_ignores=[]), "unpack", "exec"), namespace)
unpack = namespace["unpack"]


class DownloadTest(unittest.TestCase):
    def test_supported_versions(self):
        with tempfile.TemporaryDirectory() as directory:
            src, dest = Path(directory) / "model.gz", Path(directory) / "model.tzf"
            for version in range(1, 8):
                with self.subTest(version=version):
                    data = f"TZF{version}".encode() + b"fixture"
                    src.write_bytes(gzip.compress(data))
                    self.assertEqual(unpack(src, dest), data)
                    self.assertEqual(dest.read_bytes(), data)
                    self.assertFalse(src.exists())

    def test_failures_preserve_previous_pack_and_download(self):
        with tempfile.TemporaryDirectory() as directory:
            src, dest = Path(directory) / "model.gz", Path(directory) / "model.tzf"
            dest.write_bytes(b"previous model")
            src.write_bytes(gzip.compress(b"TZF8unsupported"))
            with self.assertRaises(ValueError):
                unpack(src, dest)
            self.assertEqual(dest.read_bytes(), b"previous model")
            self.assertTrue(src.exists())
            src.write_bytes(gzip.compress(b"TZF7new model"))
            with patch.object(os, "fsync", side_effect=OSError("simulated full disk")):
                with self.assertRaises(OSError):
                    unpack(src, dest)
            self.assertEqual(dest.read_bytes(), b"previous model")
            self.assertTrue(src.exists())
            self.assertEqual(list(Path(directory).glob("*.part")), [])
            with patch.object(Path, "replace", side_effect=OSError("simulated rename failure")):
                with self.assertRaises(OSError):
                    unpack(src, dest)
            self.assertEqual(dest.read_bytes(), b"previous model")
            self.assertTrue(src.exists())
            self.assertEqual(list(Path(directory).glob("*.part")), [])

    def test_companion_asset(self):
        with tempfile.TemporaryDirectory() as directory:
            src, dest = Path(directory) / "vad.gz", Path(directory) / "vad.onnx"
            src.write_bytes(gzip.compress(b"companion fixture"))
            unpack(src, dest, expect_tzf=False)
            self.assertEqual(dest.read_bytes(), b"companion fixture")


if __name__ == "__main__":
    unittest.main()

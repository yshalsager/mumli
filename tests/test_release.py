"""Exercise only the signing function, using fake tools and fake credentials."""
import json
import os
from pathlib import Path
import shlex
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


class ReleaseTest(unittest.TestCase):
    def test_passwords_are_not_process_arguments(self):
        source = (ROOT / "release/make-release.sh").read_text()
        function = source[source.index("sign() {"):source.index("\nsign app/")]
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "unsigned.apk").write_bytes(b"fixture")
            align = root / "zipalign"
            align.write_text("#!/usr/bin/env python3\nimport shutil,sys\nshutil.copyfile(sys.argv[-2],sys.argv[-1])\n")
            signer = root / "apksigner"
            signer.write_text("""#!/usr/bin/env python3
import json,os,pathlib,sys
with open(os.environ['ARGUMENT_LOG'],'a') as out: out.write(json.dumps(sys.argv[1:])+'\\n')
if sys.argv[1]=='sign': pathlib.Path(sys.argv[sys.argv.index('--out')+1]).write_bytes(b'signed fixture')
""")
            align.chmod(0o700)
            signer.chmod(0o700)
            log = root / "arguments.jsonl"
            env = dict(os.environ, SIGNING_KEYSTORE=str(root / "fake.jks"), SIGNING_KEY_ALIAS="fixture",
                       SIGNING_PASSWORD="TEST_KEYSTORE_SECRET", SIGNING_KEY_PASSWORD="TEST_KEY_SECRET",
                       ARGUMENT_LOG=str(log))
            script = "set -eu\n" + f"build_tools={shlex.quote(str(root))}\nassets={shlex.quote(str(root))}\n"
            script += function + f"\nsign {shlex.quote(str(root / 'unsigned.apk'))} signed.apk\n"
            subprocess.run(["bash", "-c", script], env=env, check=True, capture_output=True)
            arguments = json.loads(log.read_text().splitlines()[0])
            self.assertEqual(arguments[arguments.index("--ks-pass") + 1], "env:SIGNING_PASSWORD")
            self.assertEqual(arguments[arguments.index("--key-pass") + 1], "env:SIGNING_KEY_PASSWORD")
            self.assertNotIn("TEST_KEYSTORE_SECRET", " ".join(arguments))
            self.assertNotIn("TEST_KEY_SECRET", " ".join(arguments))
            self.assertEqual((root / "signed.apk").read_bytes(), b"signed fixture")


if __name__ == "__main__":
    unittest.main()

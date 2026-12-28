import json
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci"))
from native_shard import LIBRARIES, shard


class NativeShardTest(unittest.TestCase):
    def test_privileged_diagnostics_must_match_the_edition(self):
        with TemporaryDirectory() as temporary:
            directory = Path(temporary)
            for library in LIBRARIES:
                (directory / f"lib{library}.so").write_bytes(library.encode())
            for edition, wrong in (("extended", b"standard"), ("standard", b"additionalHookMarkers")):
                with self.subTest(edition=edition):
                    (directory / "libripdpi.so").write_bytes(wrong)
                    with self.assertRaisesRegex(ValueError, "privileged"):
                        shard(directory, "x86_64", edition, {}, seal=True)

    def test_each_source_revision_and_library_is_bound_to_the_edition_and_abi(self):
        with TemporaryDirectory() as temporary:
            directory = Path(temporary)
            source = {"networkRevision": "a" * 40, "jniContractSha256": "b" * 64}
            for library in LIBRARIES:
                (directory / f"lib{library}.so").write_bytes(library.encode())
            args = directory, "x86_64", "standard", source
            with self.assertRaises(FileNotFoundError):
                shard(*args, seal=False)
            shard(*args, seal=True)
            shard(*args, seal=False)
            path = directory / "native-shard.json"
            original = json.loads(path.read_text())
            for field, value in {**source, "edition": "extended", "abi": "x86"}.items():
                with self.subTest(field=field):
                    path.write_text(json.dumps({**original, field: "c" * len(value) if field in source else value}))
                    with self.assertRaisesRegex(ValueError, field):
                        shard(*args, seal=False)
            path.write_text(json.dumps(original))
            for library in LIBRARIES:
                with self.subTest(library=library):
                    binary = directory / f"lib{library}.so"
                    binary.write_bytes(b"stale")
                    with self.assertRaisesRegex(ValueError, "libraries"):
                        shard(*args, seal=False)
                    binary.write_bytes(library.encode())

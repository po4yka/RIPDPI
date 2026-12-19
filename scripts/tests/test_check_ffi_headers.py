from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci"))

import check_ffi_headers as sut


class HeaderScanTests(unittest.TestCase):
    def test_new_header_is_found_and_ignored_build_output_is_not(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            crate = root / "native/rust/crates/host/demo"
            (crate / "include").mkdir(parents=True)
            (crate / "swift/build/Headers").mkdir(parents=True)
            (root / ".gitignore").write_text("build/\n")
            (crate / "include/demo.h").write_text("void demo(void);\n")
            (crate / "swift/build/Headers/demo.h").write_text("void demo(void);\n")
            (crate / "swift/build/Cargo.toml").write_text('[dependencies]\nbindgen = "1"\n')
            (crate / "swift/build/bindings.rs").write_text("")
            subprocess.run(["git", "init", "-q"], cwd=root, check=True, capture_output=True)

            with mock.patch.object(sut, "REPO_ROOT", root):
                headers = sut.find_unreviewed_c_headers()
                deps = sut.find_forbidden_ffi_deps()
                generated = sut.find_auto_generated_rust_files()

        self.assertEqual(headers, [Path("native/rust/crates/host/demo/include/demo.h")])
        self.assertEqual(deps, [])
        self.assertEqual(generated, [])


if __name__ == "__main__":
    unittest.main()

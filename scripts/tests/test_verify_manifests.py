#!/usr/bin/env python3
"""W74 行为级用例：MANIFEST 机械复核的解析覆盖、件数守卫与自指排除。

不依赖 Gradle：本文件是 scripts/verify-manifests.py 的行为测试，由 CI 既有
unit-tests step 在 Gradle 之前执行。EXPECTED_TESTS 只统计 Kotlin @Test，故本条
不改变 929 基线。

必红样本（W74 实测，见 evidence/raw/w74/mutation_verify_manifests_w74.txt）：
  1. NEW_ROW 回到 `\\s{2}`：w70 4 空格行解析用例必红；
  2. 删件数声明守卫：declared mismatch 用例必红；
  3. selfref 不计入：自指显式可见用例必红。
"""

import glob
import hashlib
import importlib.util
import os
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).resolve().parents[1] / "verify-manifests.py"
SPEC = importlib.util.spec_from_file_location("verify_manifests_w74", MODULE_PATH)
VM = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VM)

SHA_A = hashlib.sha256(b"alpha\n").hexdigest()
SHA_B = hashlib.sha256(b"beta\n").hexdigest()


class ParseTests(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp(prefix="vm-w74-"))
        self.wave = self.root / "evidence" / "raw" / "w99"
        self.wave.mkdir(parents=True)
        self.manifest = self.wave / "MANIFEST_w99.txt"
        for name, data in (("a.txt", b"alpha\n"), ("b.txt", b"beta\n")):
            (self.root / "evidence" / "raw" / "w99" / name).write_bytes(data)

    def tearDown(self):
        shutil.rmtree(self.root, ignore_errors=True)

    def write(self, text):
        self.manifest.write_text(text, encoding="utf-8")

    def test_new_format_accepts_two_and_four_spaces(self):
        self.write(
            f"{SHA_A}  6  evidence/raw/w99/a.txt\n"
            f"{SHA_B}    5    evidence/raw/w99/b.txt\n"
        )
        parsed = VM.parse_manifest(str(self.manifest), str(self.root))
        self.assertEqual([], parsed["faults"])
        self.assertEqual(2, len(parsed["rows"]))

    def test_old_pipe_format_is_fully_parsed(self):
        self.write(
            "01 | a.txt | " + SHA_A + " | alpha | local | OK\n"
            "02 | b.txt | " + SHA_B + " | beta | local | OK\n"
        )
        parsed = VM.parse_manifest(str(self.manifest), str(self.root))
        self.assertEqual([], parsed["faults"])
        self.assertEqual(2, len(parsed["rows"]))

    def test_declared_count_mismatch_is_fault(self):
        self.write(
            "# 3 件全列\n"
            f"{SHA_A}  6  evidence/raw/w99/a.txt\n"
        )
        parsed = VM.parse_manifest(str(self.manifest), str(self.root))
        self.assertTrue(any("件数声明" in f for f in parsed["faults"]))

    def test_malformed_hex_row_is_fault_not_silently_skipped(self):
        self.write(f"{SHA_A}  not-a-number  evidence/raw/w99/a.txt\n")
        parsed = VM.parse_manifest(str(self.manifest), str(self.root))
        self.assertTrue(any("行形态无法解析" in f for f in parsed["faults"]))

    def test_path_escape_is_fault(self):
        self.write(f"{SHA_A}  5  ../outside.txt\n")
        parsed = VM.parse_manifest(str(self.manifest), str(self.root))
        self.assertTrue(any("路径非法或越界" in f for f in parsed["faults"]))

    def test_duplicate_path_is_fault(self):
        self.write(
            f"{SHA_A}  6  evidence/raw/w99/a.txt\n"
            f"{SHA_A}  6  evidence/raw/w99/a.txt\n"
        )
        parsed = VM.parse_manifest(str(self.manifest), str(self.root))
        self.assertTrue(any("重复路径" in f for f in parsed["faults"]))

    def test_own_verify_output_is_counted_not_hidden(self):
        out = self.wave / "verify_manifests_w99.txt"
        out.write_text("tool output\n", encoding="utf-8")
        digest = hashlib.sha256(b"tool output\n").hexdigest()
        self.write(
            f"{SHA_A}  6  evidence/raw/w99/a.txt\n"
            f"{digest}  12  evidence/raw/w99/verify_manifests_w99.txt\n"
        )
        parsed = VM.parse_manifest(str(self.manifest), str(self.root))
        self.assertEqual([], parsed["faults"])
        result = VM.verify_manifest(str(self.manifest), str(self.root))
        self.assertEqual(1, result["selfref"])
        self.assertEqual(1, result["ok"])

    def test_hash_mismatch_is_bad(self):
        self.write(f"{'0' * 64}  5  evidence/raw/w99/a.txt\n")
        result = VM.verify_manifest(str(self.manifest), str(self.root))
        self.assertEqual(1, len(result["bad"]))
        self.assertTrue(result["bad"][0].startswith("BAD(hash)"))


class RealManifestTests(unittest.TestCase):
    """正控：真实历史清单必须命中预期行数，防止解析器只在自己造的样本上绿。"""

    def test_w70_four_space_alignment_parses_all_15(self):
        root = str(MODULE_PATH.parents[1])
        manifest = os.path.join(root, "evidence", "raw", "w70", "MANIFEST_w70.txt")
        result = VM.verify_manifest(manifest, root)
        self.assertEqual([], result["faults"])
        self.assertEqual(15, result["rows"])
        self.assertEqual([], result["bad"])

    def test_w59_old_table_parses_all_21(self):
        root = str(MODULE_PATH.parents[1])
        manifest = os.path.join(root, "evidence", "raw", "w59", "MANIFEST_w59.txt")
        result = VM.verify_manifest(manifest, root)
        self.assertEqual([], result["faults"])
        self.assertEqual(21, result["rows"])
        self.assertEqual([], result["bad"])

    def test_w73_self_reference_is_explicit(self):
        root = str(MODULE_PATH.parents[1])
        manifest = os.path.join(root, "evidence", "raw", "w73", "MANIFEST_w73.txt")
        result = VM.verify_manifest(manifest, root)
        self.assertEqual(1, result["selfref"])
        self.assertEqual([], result["bad"])

    def test_row_bucket_invariant_all_real_manifests(self):
        """W85 不变式正控：rows == ok + bad + selfref 必须在全部真实清单上成立。

        分桶逻辑改坏（漏计/重计任一桶）时此用例必红 —— summary 六值从此
        可机器对账（与 check-anchors 五元组同物种），不再依赖人眼复算。
        """
        root = str(MODULE_PATH.parents[1])
        for manifest in sorted(glob.glob(
                os.path.join(root, "evidence", "raw", "w*", "MANIFEST_w*.txt"))):
            result = VM.verify_manifest(manifest, root)
            self.assertEqual(
                result["rows"],
                result["ok"] + len(result["bad"]) + result["selfref"],
                msg="不变式破坏：%s rows=%d ok=%d bad=%d selfref=%d"
                    % (manifest, result["rows"], result["ok"],
                       len(result["bad"]), result["selfref"]))


if __name__ == "__main__":
    unittest.main(verbosity=2)

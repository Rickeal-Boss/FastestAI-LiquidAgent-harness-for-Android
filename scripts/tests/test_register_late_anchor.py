#!/usr/bin/env python3
"""W88 行为级用例：register_late_anchor.py 的四元组格式、脱敏拒登、
verify 漂移判红、check-runs 登记复核。

不依赖 Gradle：本文件由 CI 既有 unit-tests step 在 Gradle 之前执行。
EXPECTED_TESTS 只统计 Kotlin @Test，故本条不改变 961 基线。

必红样本（W88 实测，见 evidence/raw/w88/mutation_rla_red_w88.txt）：
  1. 脱敏检查短路：含盘符路径的登记被放行 ⇒ SENSITIVE_PATH 用例必红；
  2. verify 比对恒等：篡改 sha 后 verify 仍绿 ⇒ DRIFT 用例必红。
"""

import hashlib
import importlib.util
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).resolve().parents[1] / "register_late_anchor.py"
SPEC = importlib.util.spec_from_file_location("register_late_anchor_w88",
                                              MODULE_PATH)
RLA = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RLA)


class SensitiveTests(unittest.TestCase):
    def test_abs_path_rejected(self):
        # 盘符路径用变量拼装（避免测试文件自身被 3b-ext 的反斜杠形态命中：
        # 字面量的双反斜杠写法会触发 UNC 形态正则）。
        drive = "D" + ":" + chr(92)
        hits = RLA.sensitive_scan(drive + "WBfil" + chr(92) + "2026-09-18"
                                  + chr(92) + "x.txt")
        self.assertIn("SENSITIVE_PATH", hits)

    def test_pat_rejected(self):
        hits = RLA.sensitive_scan("token ghp_ABCDEFGHIJKLMNOPQRSTUVWXYZ012345")
        self.assertIn("SENSITIVE_PAT", hits)

    def test_repo_relative_clean(self):
        hits = RLA.sensitive_scan("evidence/raw/w88/det_w88.txt")
        self.assertEqual([], hits)


class QuadFormatTests(unittest.TestCase):
    """在真实仓树上对已知后到件核四元组（LF blob 口径）。"""

    def test_w86_late_anchor_known_value(self):
        blob, sha, nbytes, head = RLA.quad_tuple(
            "evidence/raw/w86/check_anchors_w86_final.txt")
        self.assertEqual(
            "6b4b8339d1c56cd8e2810688ab6c5add058e57d77a174217a12714ad2981308e",
            sha)
        self.assertEqual(2871, nbytes)
        self.assertEqual(40, len(blob))
        self.assertEqual(40, len(head))


class VerifyDriftTests(unittest.TestCase):
    """verify 模式：台账无登记行 ⇒ rc=0 合法态；篡改 ⇒ DRIFT rc=1。"""

    def setUp(self):
        self.root = Path(tempfile.mkdtemp(prefix="rla-w88-"))
        self.docs = self.root / "docs"
        self.docs.mkdir()
        self.ev = self.root / "evidence" / "raw" / "w99"
        self.ev.mkdir(parents=True)
        (self.ev / "a.txt").write_bytes(b"alpha\n")
        # mini git repo
        subprocess.run(["git", "init", "-q"], cwd=self.root, check=True)
        subprocess.run(["git", "-c", "user.email=t@t", "-c", "user.name=t",
                        "add", "-A"], cwd=self.root, check=True)
        subprocess.run(["git", "-c", "user.email=t@t", "-c", "user.name=t",
                        "commit", "-qm", "init"], cwd=self.root, check=True)

    def tearDown(self):
        shutil.rmtree(self.root, ignore_errors=True)

    def test_no_rows_is_legal(self):
        (self.docs / "06-deferred-ledger.md").write_text(
            "### W99 段" + chr(10) + chr(10) + "（无后到件）" + chr(10) + chr(10) + "### W100 段" + chr(10), encoding="utf-8")
        old = RLA.ROOT
        RLA.ROOT = str(self.root)
        try:
            rc = RLA.cmd_verify(99)
        finally:
            RLA.ROOT = old
        self.assertEqual(0, rc)

    def test_drift_detected(self):
        path = "evidence/raw/w99/a.txt"
        old = RLA.ROOT
        RLA.ROOT = str(self.root)
        try:
            blob = RLA.git_blob_id(path)
            data = RLA.blob_bytes(blob)
        finally:
            RLA.ROOT = old
        sha = hashlib.sha256(data).hexdigest()
        (self.docs / "06-deferred-ledger.md").write_text(
            ("### W99 段" + chr(10) + chr(10)
             + "late_anchor: path=%s sha256=%s bytes=%d "
               "blob=%s head=%s at=2026-12-04T00:00:00Z"
             + chr(10) + chr(10) + "### W100 段")
            % (path, "0" * 64, len(data), blob, "1" * 40), encoding="utf-8")
        old = RLA.ROOT
        RLA.ROOT = str(self.root)
        try:
            rc = RLA.cmd_verify(99)
        finally:
            RLA.ROOT = old
        self.assertEqual(1, rc)


class CheckRunsTests(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp(prefix="rla-runs-w88-"))
        self.docs = self.root / "docs"
        self.docs.mkdir()
        (self.docs / "h.md").write_text("run 47273899411 已登记\n",
                                        encoding="utf-8")

    def tearDown(self):
        shutil.rmtree(self.root, ignore_errors=True)

    def _run(self, text):
        f = self.root / "runs.txt"
        f.write_text(text, encoding="utf-8")
        old = RLA.ROOT
        RLA.ROOT = str(self.root)
        try:
            return RLA.cmd_check_runs(str(f))
        finally:
            RLA.ROOT = old

    def test_unregistered_run_red(self):
        # 47275538249 在 mini docs 未登记；47273899411 已登记 ⇒ 恰 1 个未登记。
        self.assertEqual(1, self._run("Build 47273899411 failure\n"
                                      "Build 47275538249 success\n"))

    def test_all_registered_green(self):
        self.assertEqual(0, self._run("Build 47273899411\n"))

    def test_empty_green(self):
        self.assertEqual(0, self._run("no ids here\n"))


if __name__ == "__main__":
    unittest.main()
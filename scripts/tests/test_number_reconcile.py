#!/usr/bin/env python3
"""W116 行为级用例：number-reconcile.py 的退出码契约与输出定式。

覆盖（外审两源 P1：数字多载体并存）：
  1. 全一致 ⇒ rc=0；
  2. 目标值不在源集合 ⇒ rc=1 + 逐值 MISMATCH；
  3. 目标未命中（漏登，非 optional）⇒ rc=2；
  4. spec 缺失 / 无法解析 ⇒ rc=2；
  5. `--root` 生效（对拷贝树跑），target 路径逃逸 ⇒ rc=2；
  6. optional target 零命中 ⇒ SKIP 且 rc=0；
  7. `--wave latest` 选最大波号目录；
  8. 源自身多值 ⇒ WARN 但不阻断（T ⊆ S 仍成立）。
CLI 形态用 subprocess 真跑（判据脚本的入口本身就是契约的一部分）。
"""

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "number-reconcile.py"


class NumberReconcileTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory(prefix="nr-w116-")
        self.addCleanup(self._tmp.cleanup)
        self.root = Path(self._tmp.name)

    def _write(self, rel, text):
        path = self.root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return path

    def _spec(self, wave=116, checks=None, raw_text=None):
        rel = "evidence/raw/w%d/numbers.json" % wave
        if raw_text is not None:
            return self._write(rel, raw_text)
        return self._write(rel, json.dumps(
            {"wave": "w%d" % wave, "checks": checks or []},
            ensure_ascii=False, indent=2))

    def _run(self, *args):
        return subprocess.run(
            [sys.executable, str(SCRIPT)] + list(args),
            capture_output=True, text=True, encoding="utf-8", errors="replace")

    def _base(self, source_text="scanned=1908\n", target_text="scanned=1908\n",
              optional=False, wave=116):
        self._write("evidence/raw/w%d/g7_secretgate_w%d.txt" % (wave, wave),
                    source_text)
        self._write("docs/w%d-dispatch.md" % wave, target_text)
        target = {"file": "docs/w%d-dispatch.md" % wave, "pattern": r"scanned=(\d+)"}
        if optional:
            target["optional"] = True
        self._spec(wave=wave, checks=[{
            "key": "scanned",
            "source": "evidence/raw/w%d/g7_secretgate_w%d.txt" % (wave, wave),
            "pattern": r"scanned=(\d+)",
            "targets": [target],
        }])

    def test_consistent_tree_is_rc0(self):
        self._base()
        result = self._run("--wave", "116", "--root", str(self.root))
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        last = result.stdout.strip().splitlines()[-1]
        self.assertEqual("summary: wave=w116 checks=1 mismatches=0 faults=0 rc=0", last)

    def test_value_mismatch_is_rc1(self):
        self._base(target_text="scanned=1910\n")
        result = self._run("--wave", "116", "--root", str(self.root))
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("MISMATCH key=scanned file=docs/w116-dispatch.md got=1910 "
                      "expected∈{1908}", result.stdout)
        self.assertTrue(result.stdout.strip().splitlines()[-1].endswith("rc=1"),
                        result.stdout)

    def test_target_zero_hit_is_rc2(self):
        self._base(target_text="scanned 未登记\n")
        result = self._run("--wave", "116", "--root", str(self.root))
        self.assertEqual(2, result.returncode, result.stdout + result.stderr)
        self.assertIn("目标未命中", result.stdout)

    def test_spec_missing_is_rc2(self):
        self._write("docs/w116-dispatch.md", "scanned=1908\n")
        result = self._run("--wave", "116", "--root", str(self.root))
        self.assertEqual(2, result.returncode, result.stdout + result.stderr)
        self.assertIn("spec 文件缺失", result.stdout)

    def test_spec_broken_json_is_rc2(self):
        self._spec(raw_text="{ not json")
        result = self._run("--wave", "116", "--root", str(self.root))
        self.assertEqual(2, result.returncode, result.stdout + result.stderr)
        self.assertIn("无法解析 JSON", result.stdout)

    def test_root_is_honoured_and_target_escape_is_rc2(self):
        # 逃逸目标即使内容一致也必须 rc=2（用 --root 前缀校验把住）。
        outside = Path(str(self.root) + "_outside.txt")
        outside.write_text("scanned=1908\n", encoding="utf-8")
        self.addCleanup(lambda: outside.unlink() if outside.exists() else None)
        self._base()
        rel_escape = "../" + outside.name
        self._write("evidence/raw/w116/g7_secretgate_w116.txt", "scanned=1908\n")
        self._spec(checks=[{
            "key": "scanned",
            "source": "evidence/raw/w116/g7_secretgate_w116.txt",
            "pattern": r"scanned=(\d+)",
            "targets": [{"file": rel_escape, "pattern": r"scanned=(\d+)"}],
        }])
        result = self._run("--wave", "116", "--root", str(self.root))
        self.assertEqual(2, result.returncode, result.stdout + result.stderr)
        self.assertIn("目标路径非法或逃逸", result.stdout)

    def test_optional_target_zero_hit_is_skip_rc0(self):
        self._base(target_text="未提到该数字\n", optional=True)
        result = self._run("--wave", "116", "--root", str(self.root))
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("SKIP  key=scanned", result.stdout)

    def test_wave_latest_resolves_max_dir(self):
        for wave in (115, 116):
            self._base(wave=wave)
        result = self._run("--wave", "latest", "--root", str(self.root))
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("summary: wave=w116 checks=1 mismatches=0 faults=0 rc=0",
                      result.stdout)

    def test_source_multi_value_warns_but_passes(self):
        self._base(source_text="scanned=1908\nscanned=1910\n",
                   target_text="scanned=1908\n")
        result = self._run("--wave", "116", "--root", str(self.root))
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("WARN key=scanned 源命中多值：{1908,1910}", result.stdout)


if __name__ == "__main__":
    unittest.main(verbosity=2)

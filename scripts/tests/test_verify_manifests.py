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


class SelftestPaperGuardTests(unittest.TestCase):
    """W113（外审 P1）：--selftest-paper 的 PASS 去重 + CASES 对账判据。

    W112 g6 纸实锤：缺 G1、末尾重复 G9 仍凑够 52 条，旧判据只数 PASS 行数放行。
    新判据必须：① CASES 解析 48 条（含 `\\"` 转义还原）；② 真缺陷纸必红（正控）；
    ③ 补齐后的纸放行（不误伤）。
    """

    @classmethod
    def setUpClass(cls):
        cls.root = str(MODULE_PATH.parents[1])
        cls.real_paper = os.path.join(
            cls.root, "evidence", "raw", "w112", "g6_selftest_w112.txt")

    def _write_tmp_paper(self, lines):
        tmp = Path(tempfile.mkdtemp(prefix="vm-w113-"))
        wave = tmp / "evidence" / "raw" / "w112"
        wave.mkdir(parents=True)
        paper = wave / "g6_selftest_w112.txt"
        paper.write_text("\n".join(lines) + "\n", encoding="utf-8")
        self.addCleanup(shutil.rmtree, tmp, ignore_errors=True)
        return str(paper)

    def test_cases_parse_yields_48_with_unescaped_quotes(self):
        cases = VM.parse_selftest_cases(self.root)
        self.assertIsNotNone(cases)
        self.assertEqual(48, len(cases))
        g19 = [c for c in cases if c[0] == "G19"]
        self.assertEqual(1, len(g19))
        # shell 双引号内的 \" 已还原，与 selftest 实际 print 的 PASS 行同形
        self.assertIn('log("Authorization=" + secret)', g19[0][1])

    def test_cases_source_missing_is_fail_closed(self):
        tmp = Path(tempfile.mkdtemp(prefix="vm-w113-"))
        self.addCleanup(shutil.rmtree, tmp, ignore_errors=True)
        self.assertIsNone(VM.parse_selftest_cases(str(tmp)))

    def test_w112_defective_paper_is_fault(self):
        faults = VM.check_selftest_paper(self.real_paper, self.root)
        self.assertTrue(any("重复" in f for f in faults), faults)
        self.assertTrue(
            any("CASES 缺 PASS 行" in f and " G1  " in f for f in faults), faults)

    def test_repaired_paper_passes(self):
        # W114 订正：原版修补 W112 真纸（补 G1 / 去重复 G9）——其 G10 cap 行描述是
        # W112 时点值，W114 改 CASES 描述后真纸修补形态不再可复用。改从**当前**
        # CASES ∪ 循环外控制白名单合成完整纸，验证「补齐纸放行（不误伤）」语义不变。
        cases = VM.parse_selftest_cases(self.root)
        self.assertIsNotNone(cases)
        entries = list(cases) + list(VM.SELFTEST_CONTROL_ENTRIES)
        lines = [
            "head = " + "a" * 40,
            "cmd  = bash scripts/arch-guard-selftest.sh（%d 条 CASES + %d 条循环外独立控制 = %d）"
            % (len(cases), len(VM.SELFTEST_CONTROL_ENTRIES), len(entries)),
            "-------------------------------------------------------------------",
        ] + ["PASS  %-5s %s" % e for e in entries]
        paper = self._write_tmp_paper(lines)
        self.assertEqual([], VM.check_selftest_paper(paper, self.root))

    def test_missing_control_entry_is_fault(self):
        # W115（外审 EXT-C P1-3，M6 堵口）⑦：删掉一条循环外控制 PASS（VAC-G1b）+
        # 抬头同步 52→51 ⇒ EXT-C 实测旧判据全绿。⑦⑧ 必须红。
        cases = VM.parse_selftest_cases(self.root)
        self.assertIsNotNone(cases)
        controls = list(VM.SELFTEST_CONTROL_ENTRIES)
        kept = [c for c in controls if c[0] != "VAC-G1b"]
        entries = list(cases) + kept
        lines = [
            "head = " + "a" * 40,
            "cmd  = bash scripts/arch-guard-selftest.sh（%d 条 CASES + %d 条循环外独立控制 = %d）"
            % (len(cases), len(kept), len(entries)),
            "-------------------------------------------------------------------",
        ] + ["PASS  %-5s %s" % e for e in entries]
        paper = self._write_tmp_paper(lines)
        faults = VM.check_selftest_paper(paper, self.root)
        self.assertTrue(any("控制缺 PASS 行" in f and "VAC-G1b" in f for f in faults), faults)
        self.assertTrue(any("!= CASES" in f for f in faults), faults)

    def test_latest_paper_rejects_incomplete_new_wave_dir(self):
        # W115（外审 EXT-B P3-2 / EXT-C P2-2，M7 堵口）：新批目录（最大 wN）无
        # g6 纸 ⇒ latest 必须 None（不得回退旧波纸静默绿）。
        tmp = Path(tempfile.mkdtemp(prefix="vm-w115-m7-"))
        self.addCleanup(shutil.rmtree, tmp, ignore_errors=True)
        raw = tmp / "evidence" / "raw"
        (raw / "w114").mkdir(parents=True)
        (raw / "w119").mkdir(parents=True)
        cases = VM.parse_selftest_cases(self.root)
        entries = list(cases) + list(VM.SELFTEST_CONTROL_ENTRIES)
        lines = ["head = " + "a" * 40] + ["PASS  %-5s %s" % e for e in entries]
        (raw / "w114" / "g6_selftest_w114.txt").write_text(
            "\n".join(lines) + "\n", encoding="utf-8")
        self.assertIsNone(VM.latest_selftest_paper(str(tmp)))
        # 最大目录补齐 g6 纸后必须返回它（正控）
        (raw / "w119" / "g6_selftest_w119.txt").write_text(
            "\n".join(lines) + "\n", encoding="utf-8")
        found = VM.latest_selftest_paper(str(tmp))
        self.assertIsNotNone(found)
        self.assertTrue(found.replace("\\", "/").endswith("w119/g6_selftest_w119.txt"), found)

    def test_real_w114_paper_passes_full_chain(self):
        # W115（外审 EXT-A P3-9 收口）：保留一条**真实纸**放行用例 —— W114 g6 纸
        # 是当前 CASES ∪ 控制白名单下的真实产物，⑦⑧ 双向断言下必须零 FAULT。
        # 注意 self.real_paper 指向 w112 缺陷纸（另有用例钉它必红），本用例专取 w114。
        real_114 = os.path.join(self.root, "evidence", "raw", "w114", "g6_selftest_w114.txt")
        faults = VM.check_selftest_paper(real_114, self.root)
        self.assertEqual([], faults)

    def test_synthetic_duplicate_is_fault(self):
        cases = VM.parse_selftest_cases(self.root)
        first = cases[0]
        lines = [
            "head = " + "a" * 40,
            "cmd  = bash scripts/arch-guard-selftest.sh（48 条 CASES + 0 条循环外独立控制 = 2）",
            "-------------------------------------------------------------------",
            "PASS  %-5s %s" % first,
            "PASS  %-5s %s" % first,
        ]
        paper = self._write_tmp_paper(lines)
        faults = VM.check_selftest_paper(paper, self.root)
        self.assertTrue(any("重复" in f for f in faults), faults)

    def test_forged_extra_pass_is_fault(self):
        """W114（外审 P2，M3 反向绕过堵口）：伪造 `PASS ZZZ` + 抬头总数同步 +1，
        ①-⑤ 全过（行数自洽、无重复、CASES 全在），必须由 ⑥ 出处断言判红。"""
        cases = VM.parse_selftest_cases(self.root)
        entries = list(cases) + list(VM.SELFTEST_CONTROL_ENTRIES)
        forged = ("ZZZ", "伪造条目：不在 CASES 也不在控制白名单")
        all_entries = entries + [forged]
        lines = [
            "head = " + "a" * 40,
            "cmd  = bash scripts/arch-guard-selftest.sh（%d 条 CASES + %d 条循环外独立控制 = %d）"
            % (len(cases), len(VM.SELFTEST_CONTROL_ENTRIES) + 1, len(all_entries)),
            "-------------------------------------------------------------------",
        ] + ["PASS  %-5s %s" % e for e in all_entries]
        paper = self._write_tmp_paper(lines)
        faults = VM.check_selftest_paper(paper, self.root)
        self.assertTrue(any("无出处" in f and " ZZZ  " in f for f in faults), faults)

    def test_latest_selftest_paper_discovers_max_wave(self):
        import re as _re
        # W115 口径：最大**目录**必须有自己的 g6 纸（M7 堵口）。本用例改为 tmp 构造，
        # 不依赖真实仓库当前是否已落本波 g6 纸——避免「W115 主批未跑 selftest 前」的
        # 时点假红；真实仓库发现器由本波 g8 纸覆盖。
        tmp = Path(tempfile.mkdtemp(prefix="vm-w115-maxwave-"))
        self.addCleanup(shutil.rmtree, tmp, ignore_errors=True)
        raw = tmp / "evidence" / "raw"
        cases = VM.parse_selftest_cases(self.root)
        entries = list(cases) + list(VM.SELFTEST_CONTROL_ENTRIES)
        lines = ["head = " + "a" * 40] + ["PASS  %-5s %s" % e for e in entries]
        for n in (112, 114, 119):
            d = raw / ("w%d" % n)
            d.mkdir(parents=True)
            (d / ("g6_selftest_w%d.txt" % n)).write_text(
                "\n".join(lines) + "\n", encoding="utf-8")
        found = VM.latest_selftest_paper(str(tmp))
        self.assertIsNotNone(found)
        name = os.path.basename(found)
        m = _re.fullmatch(r"g6_selftest_w(\d+)\.txt", name)
        self.assertIsNotNone(m, name)
        self.assertEqual(119, int(m.group(1)))

    def test_latest_selftest_paper_missing_is_none(self):
        tmp = Path(tempfile.mkdtemp(prefix="vm-w114-"))
        self.addCleanup(shutil.rmtree, tmp, ignore_errors=True)
        self.assertIsNone(VM.latest_selftest_paper(str(tmp)))


if __name__ == "__main__":
    unittest.main(verbosity=2)

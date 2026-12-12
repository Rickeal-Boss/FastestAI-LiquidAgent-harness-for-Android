#!/usr/bin/env python3
"""W121（用户裁决 1 ①）：⑩ 执行来源认证 · 轻量形态的行为用例。

attest() 是纯对账核心（网络无关）—— 正控 + 七类负控（数字不符 / run 失败 /
step 跳过 / 未登记 / 缺汇总行 / head 漂移 / 无 run）。解析器另测：CI 日志时间戳
前缀不锚行首、登记表反引号容忍。
"""

import importlib.util
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).resolve().parents[1] / "attest-selftest.py"
SPEC = importlib.util.spec_from_file_location("attest_selftest_w121", MODULE_PATH)
AT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(AT)

RUN = {"id": 48986133357, "status": "completed", "conclusion": "success",
       "head_sha": "75d143551913f524c379354d7ee9eeedc2893b05"}
JOBS = [{"id": 150671911508, "name": "Arch guard (29 guards + mutation selftest)",
         "conclusion": "success",
         "steps": [{"name": "Mutation selftest (守卫自证)", "conclusion": "success"}]}]
LOGS = "2026-12-12T14:41:06.3812224Z selftest: 52/52 PASS  （38s）\n"
PAPER = ("# g6\nwave = w120\nhead = 04c51d2ca03037f384f91ab56a2fa7384600a950\n"
         "commit = 75d143551913f524c379354d7ee9eeedc2893b05（主批交付树）\n"
         "note = selftest 52/52 PASS（1632s 独占串行）\n"
         "arch-guard-selftest: head = 04c51d2ca03037f384f91ab56a2fa7384600a950"
         "  at = 2026-12-12T13:51:26Z\n")
HEADS = {"75d143551913f524c379354d7ee9eeedc2893b05"}


class AttestCoreTests(unittest.TestCase):
    def test_positive_control_passes(self):
        self.assertEqual([], AT.attest(RUN, JOBS, LOGS, PAPER, HEADS, RUN["head_sha"]))

    def test_summary_number_mismatch_is_fault(self):
        faults = AT.attest(RUN, JOBS, "selftest: 51/52 PASS", PAPER, HEADS,
                           RUN["head_sha"])
        self.assertTrue(any("不一致" in f for f in faults), faults)

    def test_run_failure_is_fault(self):
        faults = AT.attest(dict(RUN, conclusion="failure"), JOBS, LOGS, PAPER,
                           HEADS, RUN["head_sha"])
        self.assertTrue(any("conclusion=failure" in f for f in faults), faults)

    def test_mutation_step_skipped_is_fault(self):
        bad_jobs = [{"id": 1, "name": "Arch guard", "conclusion": "success",
                     "steps": [{"name": "Mutation selftest (守卫自证)",
                                "conclusion": "skipped"}]}]
        faults = AT.attest(RUN, bad_jobs, LOGS, PAPER, HEADS, RUN["head_sha"])
        self.assertTrue(any("Mutation selftest step conclusion=skipped" in f
                            for f in faults), faults)

    def test_unregistered_code_tree_is_fault(self):
        faults = AT.attest(RUN, JOBS, LOGS, PAPER, set(), RUN["head_sha"])
        self.assertTrue(any("登记表" in f for f in faults), faults)

    def test_missing_summary_line_is_fault(self):
        faults = AT.attest(RUN, JOBS, "no summary here", PAPER, HEADS,
                           RUN["head_sha"])
        self.assertTrue(any("缺 `selftest:" in f for f in faults), faults)

    def test_head_sha_drift_is_fault(self):
        faults = AT.attest(RUN, JOBS, LOGS, PAPER, HEADS, "a" * 40)
        self.assertTrue(any("head_sha=" in f for f in faults), faults)

    def test_missing_run_is_fault(self):
        faults = AT.attest(None, JOBS, LOGS, PAPER, HEADS, "a" * 40)
        self.assertTrue(any("无 Build run" in f for f in faults), faults)

    def test_arch_guard_job_missing_is_fault(self):
        faults = AT.attest(RUN, [{"id": 2, "name": "Lint", "conclusion": "success",
                                  "steps": []}], LOGS, PAPER, HEADS,
                           RUN["head_sha"])
        self.assertTrue(any("无 Arch guard job" in f for f in faults), faults)

    def test_paper_commit_drift_is_fault(self):
        # 纸 commit 行 != index code_tree ⇒ 纸树脱钩必红（用户裁决 1「纸内嵌执行头对账」）。
        bad = PAPER.replace("75d143551913f524c379354d7ee9eeedc2893b05", "c" * 40)
        faults = AT.attest(RUN, JOBS, LOGS, bad, HEADS, RUN["head_sha"])
        self.assertTrue(any("纸树脱钩" in f for f in faults), faults)

    def test_paper_missing_commit_line_is_fault(self):
        bad = "\n".join(ln for ln in PAPER.splitlines()
                        if not ln.startswith("commit = ")) + "\n"
        faults = AT.attest(RUN, JOBS, LOGS, bad, HEADS, RUN["head_sha"])
        self.assertTrue(any("缺 `commit" in f for f in faults), faults)

    def test_paper_embedded_head_outside_domain_is_fault(self):
        # 内嵌执行头既不等于纸 head 也不等于纸 commit ⇒ ⑯-b 同义复算失败必红。
        bad = PAPER.replace(
            "arch-guard-selftest: head = 04c51d2ca03037f384f91ab56a2fa7384600a950",
            "arch-guard-selftest: head = " + "d" * 40)
        faults = AT.attest(RUN, JOBS, LOGS, bad, HEADS, RUN["head_sha"])
        self.assertTrue(any("内嵌执行头" in f for f in faults), faults)

    def test_paper_missing_embedded_head_is_fault(self):
        bad = "\n".join(ln for ln in PAPER.splitlines()
                        if not ln.startswith("arch-guard-selftest:")) + "\n"
        faults = AT.attest(RUN, JOBS, LOGS, bad, HEADS, RUN["head_sha"])
        self.assertTrue(any("缺内嵌执行头" in f for f in faults), faults)


class ParseTests(unittest.TestCase):
    def test_log_summary_with_timestamp_prefix(self):
        # CI 日志行首是 ISO 时间戳前缀 —— 锚 `^` 会恒 miss（实测后修）。
        self.assertEqual((52, 52), AT.parse_selftest_summary(LOGS))

    def test_log_summary_missing(self):
        self.assertIsNone(AT.parse_selftest_summary("nothing here"))

    def test_paper_summary(self):
        self.assertEqual((52, 52), AT.parse_paper_selftest(PAPER))

    def test_registry_row_with_backticks(self):
        # w105 §五 排版带反引号：| `48986133357` | Build | `75d1435…` |
        text = ("| run id | 类型 | head | 说明 |\n"
                "|---|---|---|---|\n"
                "| `48986133357` | Build | `75d143551913f524c379354d7ee9eeedc2893b05`"
                " | W120 主批 tip |\n"
                "| `48986133354` | Secret scan | `75d143551913f524c379354d7ee9eeedc2893b05`"
                " | 同上 |\n")
        heads = AT.parse_registry_heads(text)
        self.assertEqual({"75d143551913f524c379354d7ee9eeedc2893b05"}, heads)

    def test_registry_row_without_backticks(self):
        # g0 证据纸形态（无反引号）同判。
        text = "| 48969215141 | Build       | 04c51d2ca03037f384f91ab56a2fa7384600a950 | tip |\n"
        self.assertEqual({"04c51d2ca03037f384f91ab56a2fa7384600a950"},
                         AT.parse_registry_heads(text))

    def test_index_code_tree_pending(self):
        self.assertIsNone(AT.parse_index_code_tree("# index\ncode_tree = pending\n"))
        self.assertEqual(
            "75d143551913f524c379354d7ee9eeedc2893b05",
            AT.parse_index_code_tree("# index\ncode_tree = 75d143551913f524c379354d7ee9eeedc2893b05\n"))


if __name__ == "__main__":
    unittest.main(verbosity=2)

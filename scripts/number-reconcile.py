#!/usr/bin/env python3
"""数字对账机器化（W116 新建；外审两源 P1）。

为什么需要（根因链）：
  - W115：`scanned` 三值并存 —— 证据纸 `1908` / 四处交付件 `1910` / 台账 `1899`；
  - 功能占比两值并存 —— 派单卡 `40%` / 机器纸 `23%`。
  两次都是「同一个数字在多个载体各写一遍，靠人复算保持一致」。
本工具把「逐格 diff」钉成代码：一个数字一个定义（spec），源头唯一（source），
其余载体只许**转录**（target），且 target 的取值集合必须是 source 集合的子集。

spec 文件：`<root>/evidence/raw/w<N>/numbers.json`

    {
      "wave": "w116",
      "checks": [
        {
          "key": "scanned",
          "source": "evidence/raw/w116/g7_secretgate_w116.txt",
          "pattern": "scanned=(\\d+)",
          "targets": [
            {"file": "docs/w116-dispatch.md", "pattern": "scanned=(\\d+)"},
            {"file": "docs/handoff-20261211-wave116.md",
             "pattern": "scanned=(\\d+)", "optional": true}
          ]
        }
      ]
    }

语义（严格，写死）：
  - `source` / `target.file` 路径相对 `root`；`realpath` 前缀校验，
    绝对路径 / `..` / 逃逸 ⇒ rc=2；
  - `source` 必须存在、pattern 至少命中 1 次，取值集合 = S
    （|S|>1 允许，但打印 WARN 行 —— 源自身多值 = 口径未收敛，可见但不阻断）；
  - 每个 `target`：文件必须存在（缺失 ⇒ rc=2）；pattern 至少命中 1 次，否则
    `optional` 为假 ⇒ rc=2（漏登），为真 ⇒ 打印 SKIP 行；命中值集合 = T，
    要求 `T ⊆ S`，否则 rc=1 并逐值打印
    `MISMATCH key=... file=... got=<v> expected∈<S>`；
  - 只读文件、不写盘；UTF-8 `errors="replace"`；输出按 key / 文件名排序（确定性）；
  - 末行定式：`summary: wave=w<N> checks=<n> mismatches=<m> faults=<f> rc=<rc>`。

退出码：
  0 全一致；1 有值不一致；2 故障（spec 缺失 / 解析失败、源文件缺失、源模式 0 命中、
  目标文件缺失、路径逃逸、spec 字段缺失）。

用法：
  python3 scripts/number-reconcile.py --wave 116
  python3 scripts/number-reconcile.py --wave latest
  python3 scripts/number-reconcile.py --wave 115 --root <拷贝树>   # 负控：对拷贝树跑
"""

import argparse
import json
import os
import re
import sys


def _read_text(path: str) -> str:
    """只读取证口径：UTF-8 + errors=replace（截断字节不得让工具崩）。"""
    with open(path, "rb") as f:
        return f.read().decode("utf-8", "replace")


def _safe_path(root: str, rel_text):
    """相对路径 → (abs_real, rel)；非法 / 绝对 / `..` / 逃逸出 root ⇒ None。"""
    raw = (rel_text or "").strip().replace("\\", "/")
    if not raw:
        return None
    if os.path.isabs(raw) or re.match(r"^[A-Za-z]:/", raw) or raw.startswith("//"):
        return None
    if any(part == ".." for part in raw.split("/")):
        return None
    root_real = os.path.realpath(root)
    abs_path = os.path.realpath(os.path.join(root_real, raw))
    try:
        if os.path.commonpath([root_real, abs_path]) != root_real:
            return None
    except ValueError:  # 跨盘符（Windows）同样视为逃逸
        return None
    return abs_path, os.path.relpath(abs_path, root_real).replace("\\", "/")


def _hits(text: str, pattern: str):
    """返回 (values, err)。values 保留命中顺序；pattern 无分组时取整段命中。"""
    try:
        rx = re.compile(pattern)
    except re.error as exc:
        return None, "正则无法编译：%s" % exc
    values = []
    for m in rx.finditer(text):
        values.append((m.group(1) if m.groups() else m.group(0)).strip())
    return values, None


def _resolve_wave(root: str, wave_arg: str):
    """`latest` → evidence/raw 下最大波号；`116` / `w116` → 116。返回 (n, err)。"""
    if wave_arg == "latest":
        raw_dir = os.path.join(root, "evidence", "raw")
        if not os.path.isdir(raw_dir):
            return None, "evidence/raw 不存在（fail-closed）"
        best = None
        best_n = -1
        for name in os.listdir(raw_dir):
            m = re.fullmatch(r"w(\d+)", name)
            if not m or not os.path.isdir(os.path.join(raw_dir, name)):
                continue
            n = int(m.group(1))
            if n > best_n:
                best_n, best = n, name
        if best is None:
            return None, "evidence/raw 下无 w<N> 目录（fail-closed）"
        return best_n, None
    text = (wave_arg or "").strip()
    if text.startswith("w"):
        text = text[1:]
    if not re.fullmatch(r"\d+", text):
        return None, "波号形态不合法：%r（须 116 / w116 / latest）" % wave_arg
    return int(text), None


def _load_spec(root: str, wave_label: str):
    """读取并做结构校验。返回 (spec, faults, summary_ready)。"""
    rel = "evidence/raw/%s/numbers.json" % wave_label
    target = _safe_path(root, rel)
    if target is None:
        print("FAULT spec: 路径非法或越界：%s" % rel)
        return None, 1
    abs_path, disp = target
    if not os.path.isfile(abs_path):
        print("FAULT spec: spec 文件缺失：%s" % disp)
        return None, 1
    try:
        spec = json.loads(_read_text(abs_path))
    except (ValueError, OSError) as exc:
        print("FAULT spec: 无法解析 JSON（%s）：%s" % (disp, exc))
        return None, 1
    if not isinstance(spec, dict):
        print("FAULT spec: 顶层须为对象：%s" % disp)
        return None, 1
    declared = spec.get("wave")
    if declared is not None and declared != wave_label:
        print("FAULT spec: `wave` 声明 %r != 目标波 %s：%s" % (declared, wave_label, disp))
        return None, 1
    checks = spec.get("checks")
    if not isinstance(checks, list) or not checks:
        print("FAULT spec: `checks` 须为非空数组：%s" % disp)
        return None, 1
    return checks, 0


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        description="数字对账机器化：一个数字一个定义，其余载体只许转录（W116）")
    parser.add_argument("--wave", required=True,
                        help="波号：116 / w116 / latest（evidence/raw 下最大 wN）")
    parser.add_argument("--root", default=None,
                        help="仓库根（默认本脚本上级目录；负控用拷贝树）")
    args = parser.parse_args(argv)

    root = (os.path.abspath(args.root) if args.root
            else os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    wave_n, wave_err = _resolve_wave(root, args.wave)
    wave_label = "w%d" % wave_n if wave_n is not None else "w?"

    faults = 0
    mismatches = 0
    checks_count = 0

    if wave_err is not None:
        print("FAULT spec: %s" % wave_err)
        faults += 1
    else:
        checks, spec_faults = _load_spec(root, wave_label)
        faults += spec_faults
        if checks is not None:
            # 先做条目级结构校验 + key 去重（fail-closed），再按 key 排序执行。
            seen_keys = set()
            for idx, item in enumerate(checks):
                if not isinstance(item, dict):
                    print("FAULT spec: checks[%d] 须为对象" % idx)
                    faults += 1
                    continue
                key = item.get("key")
                if not isinstance(key, str) or not key.strip():
                    print("FAULT spec: checks[%d] 缺 `key`" % idx)
                    faults += 1
                    continue
                if key in seen_keys:
                    print("FAULT spec: 重复 key：%s" % key)
                    faults += 1
                seen_keys.add(key)
            valid = []
            for item in checks:
                if not isinstance(item, dict):
                    continue
                key = item.get("key")
                source = item.get("source")
                pattern = item.get("pattern")
                targets = item.get("targets")
                if not (isinstance(key, str) and key.strip()):
                    continue
                if not (isinstance(source, str) and source.strip()
                        and isinstance(pattern, str) and pattern):
                    print("FAULT key=%s spec 条目缺 `source` / `pattern`" % key)
                    faults += 1
                    continue
                if not isinstance(targets, list):
                    print("FAULT key=%s spec 条目 `targets` 须为数组" % key)
                    faults += 1
                    continue
                bad_target = False
                for t in targets:
                    if not (isinstance(t, dict) and isinstance(t.get("file"), str)
                            and t.get("file") and isinstance(t.get("pattern"), str)
                            and t.get("pattern")):
                        print("FAULT key=%s spec 条目 target 缺 `file` / `pattern`" % key)
                        faults += 1
                        bad_target = True
                if not bad_target:
                    valid.append(item)
            checks_count = len(valid)

            for item in sorted(valid, key=lambda it: it["key"]):
                key = item["key"]
                src = _safe_path(root, item["source"])
                if src is None:
                    print("FAULT key=%s 源路径非法或逃逸：%s" % (key, item["source"]))
                    faults += 1
                    continue
                abs_src, rel_src = src
                if not os.path.isfile(abs_src):
                    print("FAULT key=%s 源文件缺失：%s" % (key, rel_src))
                    faults += 1
                    continue
                s_values, s_err = _hits(_read_text(abs_src), item["pattern"])
                if s_err is not None:
                    print("FAULT key=%s 源 pattern 无效（%s）：%s"
                          % (key, s_err, rel_src))
                    faults += 1
                    continue
                s_set = set(s_values)
                if not s_set:
                    print("FAULT key=%s 源模式 0 命中（pattern=%s）：%s"
                          % (key, item["pattern"], rel_src))
                    faults += 1
                    continue
                s_sorted = sorted(s_set)
                if len(s_sorted) > 1:
                    print("WARN key=%s 源命中多值：{%s}（口径未收敛，仍按集合判）"
                          % (key, ",".join(s_sorted)))

                for t in sorted(item["targets"], key=lambda it: it["file"]):
                    tgt = _safe_path(root, t["file"])
                    if tgt is None:
                        print("FAULT key=%s 目标路径非法或逃逸：%s" % (key, t["file"]))
                        faults += 1
                        continue
                    abs_t, rel_t = tgt
                    if not os.path.isfile(abs_t):
                        print("FAULT key=%s 目标文件缺失：%s" % (key, rel_t))
                        faults += 1
                        continue
                    t_values, t_err = _hits(_read_text(abs_t), t["pattern"])
                    if t_err is not None:
                        print("FAULT key=%s 目标 pattern 无效（%s）：%s"
                              % (key, t_err, rel_t))
                        faults += 1
                        continue
                    t_set = set(t_values)
                    if not t_set:
                        if t.get("optional"):
                            print("SKIP  key=%s file=%s（optional，pattern 0 命中）"
                                  % (key, rel_t))
                        else:
                            print("FAULT key=%s 目标未命中（漏登）：file=%s pattern=%s"
                                  % (key, rel_t, t["pattern"]))
                            faults += 1
                        continue
                    for value in sorted(t_set - s_set):
                        print("MISMATCH key=%s file=%s got=%s expected∈{%s}"
                              % (key, rel_t, value, ",".join(s_sorted)))
                        mismatches += 1

    if faults:
        rc = 2
    elif mismatches:
        rc = 1
    else:
        rc = 0
    print("summary: wave=%s checks=%d mismatches=%d faults=%d rc=%d"
          % (wave_label, checks_count, mismatches, faults, rc))
    return rc


if __name__ == "__main__":
    sys.exit(main())

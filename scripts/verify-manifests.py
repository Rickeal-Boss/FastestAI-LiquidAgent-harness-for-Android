#!/usr/bin/env python3
"""MANIFEST 证据清单机械复核（W73 新增；收尾契约步骤④的可执行形态）。

为什么需要（根因链）：
  - W58 P0：MANIFEST 声明哈希按 Windows CRLF 工作树算，入仓 LF 归一后不符；
  - W72：镜像复发 —— 声明哈希按 LF 归一算，但 *.png binary 本不该归一，入仓 blob 不符
    （深色截图 1 件失准，2026-11-30 外审独立复算确认）。
  两型根因相同：**「生成口径」只有文档、没有机械复核**。本工具把口径钉成代码。

口径（与 .gitattributes 一致，二者必须同步改）：
  - 文本类（*.txt 等声明 text eol=lf 的件）：读工作树字节后 **LF 归一**（仅 CRLF→LF）再算
    sha256/字节数 —— 与 `git show HEAD:<path>` 的 blob 等价（W58 根因的机械防线）；
  - 二进制类（*.png / *.jar / *.apk 等声明 binary 的件）：**原始字节直接算，禁止任何归一**
    （W72 根因的机械防线）；
  - 文本件另做 NUL 检查：含 NUL 的文本证据不可 grep = 可复核性缺陷（W72 g3_selftest 57 NUL 前科）。

支持两种 MANIFEST 行格式：
  新格式（w70 起）：`<sha256>  <bytes>  <path>`（全字段校验）
  旧格式（w59–w67）：`<序号> | <文件名> | <sha256> | ...`（无字节列 ⇒ 只校验哈希；文件名相对本清单目录）

判定：全部 OK ⇒ rc=0；任一 BAD ⇒ rc=1；工具自身故障（找不到清单 / 某清单零可解析行）⇒ rc=2。
必红自证：把任一行哈希改掉一位 ⇒ 该行 BAD、rc=1（W73 实跑留档 evidence/raw/w73/）。

用法：
  python scripts/verify-manifests.py             # 全仓 evidence/raw/*/MANIFEST_w*.txt
  python scripts/verify-manifests.py --wave 72   # 只验某一波
"""

import glob
import hashlib
import os
import re
import subprocess
import sys
from datetime import datetime, timezone

# 与 .gitattributes 的 `*.xxx binary` 声明同步（改一处必须改两处）
BINARY_EXTS = {".png", ".jpg", ".jpeg", ".jar", ".apk", ".webp", ".p12", ".keystore"}

NEW_ROW = re.compile(r"^([0-9a-f]{64})\s{2}(\d+)\s{2}(\S+)$")
OLD_ROW = re.compile(r"^\s*\d+\s*\|\s*([^|\s]+)\s*\|\s*([0-9a-f]{64})\s*\|")


def repo_root() -> str:
    here = os.path.dirname(os.path.abspath(__file__))
    return os.path.dirname(here)


def head_sha() -> str:
    try:
        out = subprocess.run(
            ["git", "rev-parse", "HEAD"], capture_output=True, text=True, timeout=10
        )
        if out.returncode == 0:
            return out.stdout.strip()
    except Exception:  # noqa: BLE001 — 无 git 环境（selftest 副本）走占位符
        pass
    return "<non-git-tree>"


def read_bytes(path: str) -> bytes:
    with open(path, "rb") as f:
        return f.read()


def normalized(data: bytes) -> bytes:
    """LF 归一：仅把 CRLF 折成 LF（与 git text eol=lf 的 clean 行为一致）。"""
    return data.replace(b"\r\n", b"\n")


def verify_rows(manifest: str, rows):
    """rows: [(declared_hash, declared_bytes_or_None, abs_path, label)] → (ok, bad_list)"""
    ok = 0
    bad = []
    for declared, declared_bytes, abs_path, label in rows:
        rel = os.path.relpath(abs_path, repo_root()).replace("\\", "/")
        if not os.path.isfile(abs_path):
            bad.append(f"MISSING  {rel}  （清单声明存在、工作树不存在）")
            continue
        data = read_bytes(abs_path)
        ext = os.path.splitext(abs_path)[1].lower()
        if ext in BINARY_EXTS:
            calc, calcn, algo = data, len(data), "raw"
        else:
            calc = normalized(data)
            calcn = len(calc)
            algo = "lf-norm"
        digest = hashlib.sha256(calc).hexdigest()
        if digest != declared:
            bad.append(
                f"BAD(hash)  {rel}  declared={declared[:12]}/{declared_bytes}  "
                f"actual={digest[:12]}/{calcn}  algo={algo}"
            )
            continue
        if declared_bytes is not None and str(calcn) != str(declared_bytes):
            bad.append(
                f"BAD(bytes)  {rel}  declared={declared_bytes}  actual={calcn}  algo={algo}"
            )
            continue
        if ext not in BINARY_EXTS:
            nul = data.count(b"\x00")
            if nul:
                bad.append(
                    f"BAD(nul)  {rel}  含 {nul} 个 NUL 字节（文本证据不可 grep；"
                    "W72 g3_selftest 前科，重跑取证时避免 pty/tee 混入）"
                )
                continue
        ok += 1
    return ok, bad


def main() -> int:
    wave = None
    args = sys.argv[1:]
    if args[:1] == ["--wave"] and len(args) >= 2:
        wave = args[1]
    elif args:
        print("usage: python scripts/verify-manifests.py [--wave N]", file=sys.stderr)
        return 2

    root = repo_root()
    os.chdir(root)
    pattern = f"evidence/raw/w{wave or '*'}/MANIFEST_w{wave or '*'}.txt"
    manifests = sorted(glob.glob(pattern))
    if not manifests:
        print(f"FAULT: 未找到清单（pattern={pattern}）—— 段/目录改名时不得当通过", file=sys.stderr)
        return 2

    print(f"verify-manifests: head = {head_sha()}  ts = "
          f"{datetime.now(timezone.utc).strftime('%Y-%m-%dT%H:%M:%SZ')}")

    total_ok = total_bad = 0
    for m in manifests:
        base = os.path.dirname(m)
        rows = []
        raw = read_bytes(m).decode("utf-8", "replace")
        for line in raw.splitlines():
            s = line.strip()
            mm = NEW_ROW.match(s)
            if mm:
                rows.append((mm.group(1), int(mm.group(2)), mm.group(3), mm.group(3)))
                continue
            mo = OLD_ROW.match(s)
            if mo:
                p = os.path.join(base, mo.group(1)).replace("\\", "/")
                rows.append((mo.group(2), None, p, mo.group(1)))
        if not rows:
            print(f"FAULT: {m} 零可解析行（格式变了？改格式必须先改本工具）", file=sys.stderr)
            return 2
        ok, bad = verify_rows(m, rows)
        total_ok += ok
        total_bad += len(bad)
        state = "OK" if not bad else f"BAD({len(bad)})"
        print(f"  {m}  rows={len(rows)}  {state} {ok}/{len(rows)}")
        for b in bad:
            print(f"      {b}")

    print(f"summary: manifests={len(manifests)} rows={total_ok + total_bad} "
          f"ok={total_ok} bad={total_bad}  rc={0 if total_bad == 0 else 1}")
    return 0 if total_bad == 0 else 1


if __name__ == "__main__":
    sys.exit(main())

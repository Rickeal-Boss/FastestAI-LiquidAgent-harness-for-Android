#!/usr/bin/env python3
"""MANIFEST 证据清单机械复核（W73 新增；W74 修格式盲区与自指）。

为什么需要（根因链）：
  - W58 P0：MANIFEST 声明哈希按 Windows CRLF 工作树算，入仓 LF 归一后不符；
  - W72：镜像复发 —— 声明哈希按 LF 归一算，但 *.png binary 本不该归一，入仓 blob 不符；
  - W73：工具把 w70 清单的 4 空格对齐行静默漏成 3/15，且把自身输出列入清单造成
    自指红态；两条都是「判据覆盖面」缺陷，不是证据内容缺陷。
  三类根因相同：**「生成口径 / 解析覆盖面」只有文档、没有机械复核**。本工具把口径钉成代码。

口径（与 .gitattributes 一致，二者必须同步改）：
  - 文本类（*.txt 等声明 text eol=lf 的件）：读工作树字节后 **LF 归一**（仅 CRLF→LF）再算
    sha256/字节数 —— 与 `git show HEAD:<path>` 的 blob 等价（W58 根因的机械防线）；
  - 二进制类（*.png / *.jar / *.apk 等声明 binary 的件）：**原始字节直接算，禁止任何归一**
    （W72 根因的机械防线）；
  - 文本件另做 NUL 检查：含 NUL 的文本证据不可 grep = 可复核性缺陷（W72 g3_selftest 57 NUL 前科）。

支持三种 MANIFEST 行格式：
  新格式（w70 起）：`<sha256>  <bytes>  <path>`，列间允许任意空白（W73 曾因恰好两空格漏扫）；
  旧格式（w59–w67）：`<序号> | <文件名> | <sha256> | ...`（无字节列 ⇒ 只校验哈希；
    文件名相对本清单目录）；兼容带前导 `|` 的表格行。
  标题里的「N 件全列 / N 件全覆盖 / N 制品」是件数声明，必须等于实际解析行数。

自指：`verify_manifests_w<本波>.txt` 是工具自己的输出，永远不纳入自身清单校验，
  但必须显式打印 `selfref=1` 并计入 summary，**不静默隐藏**。W74 起新清单不得再列它。

判定：
  rc=0 全部 OK；rc=1 任一 BAD（哈希 / 字节 / NUL / 缺文件）；
  rc=2 工具或清单格式故障（找不到清单 / 零可解析行 / 行无法解析 / 件数声明不符 /
  重复路径 / 路径逃逸）。rc=2 不得当通过。
必红自证：改任一行哈希一位 ⇒ rc=1；把新格式列宽改成非 `\\s+` 可解析 ⇒ rc=2；
  隐藏自指文件 ⇒ `selfref` 计数测试必红。证据见 evidence/raw/w74/。

用法：
  python scripts/verify-manifests.py             # 全仓 evidence/raw/*/MANIFEST_w*.txt
  python scripts/verify-manifests.py --wave 72   # 只验某一波
  python scripts/verify-manifests.py --selftest-paper evidence/raw/w104/g6_selftest_w104.txt
      # W104（ⓒ）：附加 selftest 证据纸「抬头 head / 声明总数 T / 正文 PASS 行数」自洽校验。
      # 不传该参数时完全走老口径（26 份 manifest 差集校验），老波纸格式差异不判红。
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

# 任意空白分隔：W73 的 `\s{2}` 在 w70 的 4 空格对齐行上静默漏扫 12/15 件。
NEW_ROW = re.compile(r"^([0-9a-f]{64})\s+(\d+)\s+(\S.*)$")
OLD_ROW = re.compile(r"^\s*\|?\s*\d+\s*\|\s*([^|]+?)\s*\|\s*([0-9a-f]{64})\s*\|")
DECLARED_COUNT = re.compile(r"(\d+)\s*(?:件全列|件全覆盖|制品)")
HEX64_AT_START = re.compile(r"^[0-9a-f]{64}\b")
PIPE_NUMBER = re.compile(r"^\|?\s*\d+\s*\|")
MANIFEST_NAME = re.compile(r"MANIFEST_w(\d+)\.txt$")

# W104（ⓒ g6 纸内自洽）：selftest 证据纸的抬头 head / 声明总数 T / 正文 PASS 行。
# 抬头 head 用「行首 head =」锁定，避开正文第 7 行「arch-guard-selftest: head = ...」。
PAPER_HEAD = re.compile(r"^head\s*=\s*([0-9a-fA-F]{40})\s*$")
PAPER_DECLARED_TOTAL = re.compile(r"CASES\s*\+\s*\d+\s*条循环外独立控制\s*=\s*(\d+)")
PAPER_TOTAL_FALLBACK = re.compile(r"=\s*(\d+)\s*[；;]")
PAPER_PASS_LINE = re.compile(r"^PASS\s")
# W113（外审 P1）：PASS 行条目形态 —— `PASS  <id>  <描述>`（pass_case 的 printf 口径）。
PAPER_PASS_ENTRY = re.compile(r"^PASS\s{2}(\S+)\s+(.*)$")
# W113：arch-guard-selftest.sh 的 CASES 数组条目（首两字段 = 守卫 ID | 描述）。
# 描述字段可含 `\"` 转义引号（G19），故字符类只排 `|`。
SELFTEST_CASE_LINE = re.compile(r'\s*"([^|]+)\|([^|]+)\|')
# W114（外审 P2，M3 反向绕过堵口）：循环外独立控制的 (id, 描述) 白名单 ——
# 这些 PASS 行不来自 CASES 数组，来自 arch-guard-selftest.sh 的循环外控制函数
# （run_g11_exprbody_control 两条 + VAC-G1b / VAC-G21 两条）。静态登记 + 漂移即红：
# selftest 侧改了控制描述而这里没同步 ⇒ 纸内新描述不在 CASES ∪ 本表 ⇒ FAULT（fail-closed）。
SELFTEST_CONTROL_ENTRIES = [
    ("G11", "表达式体正控①：同文件块体孪生 180 行必红（守卫未空转）"),
    ("G11", "表达式体正控②：150 行表达式体不误报"),
    ("VAC-G1b", "清空扫描目标 ⇒ G1b 报 VACUOUS（不是 OK）"),
    ("VAC-G21", "空转条数超基线 ⇒ G21 棘轮判红"),
]


def display_path(root: str, path: str) -> str:
    """展示层脱敏：一律输出相对仓库的 POSIX 路径，绝不回显本机绝对路径。"""
    try:
        return os.path.relpath(os.path.abspath(path), root).replace("\\", "/")
    except Exception:  # noqa: BLE001 — 任何异常都不许泄漏本机路径
        return "<path>"


def parse_selftest_cases(root: str):
    """W113（外审 P1）：从 scripts/arch-guard-selftest.sh 解析 CASES 清单。

    返回 [(id, desc)]；脚本缺失 / 数组为空 ⇒ None（调用方 fail-closed 判 FAULT）。
    CASES 描述里 shell 双引号内的 `\\"` 转义在此还原为 `"`（与 selftest 实际
    print 出的 PASS 行同形，否则 G19 等含引号证据串永远对不上）。
    """
    path = os.path.join(root, "scripts", "arch-guard-selftest.sh")
    if not os.path.isfile(path):
        return None
    try:
        text = read_bytes(path).decode("utf-8", "replace")
    except OSError:
        return None
    cases = []
    in_arr = False
    for line in text.splitlines():
        if line.startswith("CASES=("):
            in_arr = True
            continue
        if not in_arr:
            continue
        if line.startswith(")"):
            break
        m = SELFTEST_CASE_LINE.match(line)
        if m:
            cases.append((m.group(1), m.group(2).replace('\\"', '"')))
    return cases or None


def check_selftest_paper(path: str, root: str):
    """W104（ⓒ）+ W113（外审 P1）+ W114（外审 P1/P2）：selftest 证据纸自洽对账。

    ① 抬头 head = <40位hex> 合法；② 抬头声明总数 T 存在；③ 正文 `PASS ` 行数 == T；
    ④ **PASS 行 (id, 描述) 去重**（同条目出现两次 = 凑数，W112 g6 实锤：缺 G1、重复 G9
    仍凑够 52 条放行）；⑤ **与 arch-guard-selftest.sh 的 CASES 清单对账** —— 每条
    CASES 的 (id, 描述) 必须在纸内有对应 PASS 行；⑥ **反向出处对账（W114，M3 堵口）**——
    纸内每条 PASS 必须属于 CASES ∪ 循环外控制白名单（W113 实测：伪造 `PASS ZZZ` +
    抬头 52→53 可绕过 ①-⑤）。任一缺失或不符 ⇒ FAULT，由 main 合并成 rc≠0（判红），
    不得 vacuous 绿。只读这一个文件 + CASES 源；不传 --selftest-paper /
    --selftest-paper-latest 时本函数不被调用，老波口径零变化。
    """
    faults = []
    abs_path = path if os.path.isabs(path) else os.path.join(root, path)
    disp = display_path(root, abs_path)
    if not os.path.isfile(abs_path):
        return [f"selftest-paper 文件不存在：{disp}"]
    lines = read_bytes(abs_path).decode("utf-8", "replace").splitlines()

    head = None
    for line in lines:
        m = PAPER_HEAD.match(line)
        if m:
            head = m.group(1)
            break
    if head is None:
        faults.append("抬头缺少合法 head = <40位hex> 行")

    declared = None
    for line in lines:
        m = PAPER_DECLARED_TOTAL.search(line)
        if m:
            declared = int(m.group(1))
            break
    if declared is None:
        # 格式漂移兜底：cmd 抬头行里 「= T；」形态仍可机械读出，避免主理人写法微调致假红。
        for line in lines[:30]:
            if line.lstrip().startswith("cmd"):
                m = PAPER_TOTAL_FALLBACK.search(line)
                if m:
                    declared = int(m.group(1))
                    break
    if declared is None:
        faults.append("抬头缺少总数声明（形如「… 条 CASES + … 条循环外独立控制 = T」）")

    pass_lines = sum(1 for line in lines if PAPER_PASS_LINE.match(line))
    if declared is not None and pass_lines != declared:
        faults.append(f"正文 PASS 行数 {pass_lines} != 抬头声明总数 {declared}")

    # W113（外审 P1）④：PASS 行条目去重。
    pass_entries = []
    for line in lines:
        m = PAPER_PASS_ENTRY.match(line)
        if m:
            pass_entries.append((m.group(1), m.group(2).rstrip()))
    seen = {}
    for entry in pass_entries:
        seen[entry] = seen.get(entry, 0) + 1
    for entry, count in seen.items():
        if count > 1:
            faults.append(
                "PASS 行重复（凑数嫌疑）×%d：PASS  %s  %s" % (count, entry[0], entry[1]))

    # W113（外审 P1）⑤：与 CASES 清单对账（fail-closed：解析不出清单即 FAULT）。
    cases = parse_selftest_cases(root)
    if cases is None:
        faults.append("无法解析 scripts/arch-guard-selftest.sh 的 CASES 清单（fail-closed）")
    else:
        paper_set = set(pass_entries)
        missing = [c for c in cases if c not in paper_set]
        for c in missing:
            faults.append("CASES 缺 PASS 行：PASS  %s  %s" % c)
        # W114（外审 P2，M3 堵口）⑥：反向对账 —— 纸内每条 PASS 必须有出处
        # （CASES ∪ 循环外控制白名单）。W113 实测：追加一条伪造 `PASS ZZZ` 并把
        # 抬头 52→53，旧判据全部通过（总数自洽 + 去重不命中 + CASES 全在）。
        # 本断言堵死「多写一行」方向：无出处的 PASS 行一律 FAULT。
        allowed = set(cases) | set(SELFTEST_CONTROL_ENTRIES)
        for entry in paper_set:
            if entry not in allowed:
                faults.append(
                    "PASS 行无出处（不在 CASES ∪ 循环外控制白名单）：PASS  %s  %s" % entry)
        # W115（外审 EXT-C P1-3，M6 堵口）⑦：正向对账 —— 循环外控制白名单 ⊆ 纸内 PASS。
        # EXT-C 实测（变异 M6）：删掉一条控制 PASS（VAC-G1b）+ 抬头 52→51 ⇒ ①-⑥ 全绿
        # ——「少写一行真实守卫正控」与「多写一行伪造」是同级的门禁绕过方向。静态登记 +
        # 漂移即红：selftest 侧控制清单若与本表漂移，⑥（新描述无出处）或⑦（旧条目缺行）
        # 必有一边红。
        missing_controls = [c for c in SELFTEST_CONTROL_ENTRIES if c not in paper_set]
        for c in missing_controls:
            faults.append(
                "循环外控制缺 PASS 行（控制白名单 ⊄ 纸）：PASS  %s  %s" % c)
        # W115（同上）⑧：声明总数 == len(CASES) + len(控制) —— 抬头与两份源清单同时
        # 对账，杜绝「删控制 + 同步改抬头」的凑数形态（M6 的完整链）。
        if declared is not None and declared != len(cases) + len(SELFTEST_CONTROL_ENTRIES):
            faults.append(
                "抬头声明总数 %d != CASES %d + 循环外控制 %d（删控制凑数嫌疑）"
                % (declared, len(cases), len(SELFTEST_CONTROL_ENTRIES)))

    if not faults:
        print(f"selftest-paper: {disp}  head={head[:12]}…  "
              f"total={declared}  pass={pass_lines}  cases={len(cases)}  自洽 OK")
    return faults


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


def _safe_rel(path_text: str, root: str, base: str):
    """返回 (abs_path, repo_relative)；越界 / 绝对路径 / `..` 返回 None。"""
    raw = path_text.strip().replace("\\", "/")
    if not raw:
        return None
    if os.path.isabs(raw) or re.match(r"^[A-Za-z]:/", raw) or raw.startswith("//"):
        return None
    if any(part == ".." for part in raw.split("/")):
        return None
    abs_path = os.path.normpath(os.path.join(base, raw))
    root_abs = os.path.abspath(root)
    try:
        if os.path.commonpath([root_abs, os.path.abspath(abs_path)]) != root_abs:
            return None
    except ValueError:
        return None
    rel = os.path.relpath(abs_path, root_abs).replace("\\", "/")
    return abs_path, rel


def self_ref_path(manifest_path: str):
    m = MANIFEST_NAME.search(os.path.basename(manifest_path))
    if not m:
        return None
    wave = m.group(1)
    return f"evidence/raw/w{wave}/verify_manifests_w{wave}.txt"


def declared_count(text: str):
    for line in text.splitlines()[:20]:
        m = DECLARED_COUNT.search(line)
        if m:
            return int(m.group(1))
    return None


def parse_manifest(manifest_path: str, root: str):
    """解析清单。返回 dict(rows, selfref, faults, declared)。

    rows 元素：hash / bytes / abs / rel / label / selfref。
    """
    raw = read_bytes(manifest_path).decode("utf-8", "replace")
    base = os.path.dirname(manifest_path)
    declared = declared_count(raw)
    own = self_ref_path(manifest_path)
    rows = []
    faults = []
    backslash_rows = []
    for lineno, line in enumerate(raw.splitlines(), 1):
        s = line.strip()
        if not s or s.startswith("#") or s.startswith(">") or s.startswith("----"):
            continue
        mm = NEW_ROW.match(s)
        if mm:
            # W83（外审 P3-5 兜底）：清单路径必须正斜杠（W76 台账起口径）。
            # 旧版在 _safe_rel 里静默 `replace("\\","/")` 归一 ⇒ W79（13 处）/
            # W82（18 处）反斜杠清单照样 rc=0，纸面路径不可直接复制复核。
            # 归一保留（历史件不判红，W29 字节冻结），但**登记为可见故障之外的
            # 提示行**，并在 summary 里计数 ⇒ 「静默归一」变「可观测」。
            if "\\" in mm.group(3):
                backslash_rows.append(lineno)
            target = _safe_rel(mm.group(3), root, root)
            if target is None:
                faults.append(f"line {lineno}: 路径非法或越界：{mm.group(3)[:80]}")
                continue
            abs_path, rel = target
            rows.append(
                {
                    "hash": mm.group(1),
                    "bytes": int(mm.group(2)),
                    "abs": abs_path,
                    "rel": rel,
                    "label": rel,
                    "selfref": rel == own,
                }
            )
            continue
        mo = OLD_ROW.match(s)
        if mo:
            target = _safe_rel(mo.group(1), root, base)
            if target is None:
                faults.append(f"line {lineno}: 路径非法或越界：{mo.group(1)[:80]}")
                continue
            abs_path, rel = target
            rows.append(
                {
                    "hash": mo.group(2),
                    "bytes": None,
                    "abs": abs_path,
                    "rel": rel,
                    "label": rel,
                    "selfref": rel == own,
                }
            )
            continue
        if HEX64_AT_START.match(s) or PIPE_NUMBER.match(s):
            faults.append(f"line {lineno}: 行形态无法解析（拒绝静默跳过）：{s[:100]}")
    seen = {}
    for row in rows:
        if row["rel"] in seen:
            faults.append(f"重复路径：{row['rel']}（line {seen[row['rel']]} 与后续行）")
        else:
            seen[row["rel"]] = "?"
    if not rows:
        faults.append("零可解析行（格式变了？改格式必须先改本工具）")
    if declared is not None and declared != len(rows):
        faults.append(f"件数声明 {declared} != 实际解析行数 {len(rows)}")
    return {"rows": rows, "faults": faults, "declared": declared,
            "backslash_rows": backslash_rows}


def verify_rows(rows):
    """返回 (ok, bad, selfref)。selfref 行只计数、不校验（工具输出不得自证）。"""
    ok = 0
    bad = []
    selfref = 0
    for row in rows:
        if row["selfref"]:
            selfref += 1
            continue
        rel = row["rel"]
        abs_path = row["abs"]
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
        if digest != row["hash"]:
            bad.append(
                f"BAD(hash)  {rel}  declared={row['hash'][:12]}/{row['bytes']}  "
                f"actual={digest[:12]}/{calcn}  algo={algo}"
            )
            continue
        if row["bytes"] is not None and str(calcn) != str(row["bytes"]):
            bad.append(
                f"BAD(bytes)  {rel}  declared={row['bytes']}  actual={calcn}  algo={algo}"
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
    return ok, bad, selfref


def verify_manifest(manifest_path: str, root: str):
    parsed = parse_manifest(manifest_path, root)
    ok, bad, selfref = verify_rows(parsed["rows"])
    return {
        "rows": len(parsed["rows"]),
        "ok": ok,
        "bad": bad,
        "selfref": selfref,
        "faults": parsed["faults"],
        "declared": parsed["declared"],
        "backslash_rows": parsed.get("backslash_rows") or [],
    }


def latest_selftest_paper(root: str):
    """W114（外审 P1，判据机器化）+ W115（外审 EXT-B P3-2 / EXT-C P2-2，M7 堵口）。

    自动发现**最新波**的 g6 纸：扫 `evidence/raw/w<N>/g6_selftest_w<N>.txt`。
    fail-closed 三态（任一命中 ⇒ None，调用方判 FAULT，不得静默回退旧纸）：
      ① 证据目录不存在 / 无任何 g6 纸；
      ② **目录号对齐（W115 新增）**：`evidence/raw/` 下最大波号目录 W 里没有
         `g6_selftest_W.txt` —— 新批建了证据目录却没放 g6 纸（EXT-C 变异 M7 实测：
         旧版回退上一波纸并全绿，新批纸静默漏检）；
      ③ 批粒度跳跃（W115 新增）：新波目录名跳号（如 w114 → w120）时同样按最大
         目录号对齐 —— 「最新批目录必须有自己的 g6 纸」与波号连续性无关。
    """
    raw_dir = os.path.join(root, "evidence", "raw")
    if not os.path.isdir(raw_dir):
        return None
    best = None
    best_n = -1
    max_dir_n = -1
    for name in os.listdir(raw_dir):
        m = re.fullmatch(r"w(\d+)", name)
        if not m:
            continue
        n = int(m.group(1))
        if n > max_dir_n:
            max_dir_n = n
        cand = os.path.join(raw_dir, name, f"g6_selftest_w{n}.txt")
        if n > best_n and os.path.isfile(cand):
            best = cand
            best_n = n
    if best is None:
        return None
    # M7 堵口：最新批目录（最大 wN）必须有自己的 g6 纸；best 只认「有纸的最大号」，
    # 若它小于最大目录号 ⇒ 新批目录缺纸 ⇒ fail-closed（不回退旧纸静默绿）。
    if best_n < max_dir_n:
        return None
    return best


def main() -> int:
    wave = None
    selftest_paper = None
    paper_latest = False
    args = sys.argv[1:]
    i = 0
    while i < len(args):
        a = args[i]
        if a == "--wave" and i + 1 < len(args):
            wave = args[i + 1]
            i += 2
        elif a.startswith("--wave="):
            wave = a.split("=", 1)[1]
            i += 1
        elif a == "--selftest-paper" and i + 1 < len(args):
            selftest_paper = args[i + 1]
            i += 2
        elif a.startswith("--selftest-paper="):
            selftest_paper = a.split("=", 1)[1]
            i += 1
        elif a == "--selftest-paper-latest":
            paper_latest = True
            i += 1
        else:
            print("usage: python scripts/verify-manifests.py [--wave N] "
                  "[--selftest-paper PATH] [--selftest-paper-latest]", file=sys.stderr)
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

    total_ok = total_bad = total_rows = total_selfref = total_faults = 0
    total_backslash = 0
    for m in manifests:
        result = verify_manifest(m, root)
        total_rows += result["rows"]
        total_ok += result["ok"]
        total_bad += len(result["bad"])
        total_selfref += result["selfref"]
        total_faults += len(result["faults"])
        bs = len(result.get("backslash_rows") or [])
        total_backslash += bs
        state = "OK" if not result["bad"] and not result["faults"] else "BAD"
        # W76（外审 P2-4 根因修复）：glob 在 Windows 上用 os.sep 拼非通配段 ⇒ 输出里出现
        # `evidence/raw\w59\MANIFEST_w59.txt` 这类混合分隔符，纸面路径无法直接复制复核。
        # 只在**展示层**归一为 POSIX `/`：解析侧 `_safe_rel` 早已把 `\` 折成 `/`，判定语义零变化。
        disp = m.replace(os.sep, "/") if os.sep != "/" else m
        print(
            f"  {disp}  rows={result['rows']}  verified={result['ok']}  "
            f"selfref={result['selfref']}  backslash={bs}  {state}"
        )
        for fault in result["faults"]:
            print(f"      FAULT  {fault}")
        for bad in result["bad"]:
            print(f"      {bad}")

    rc = 2 if total_faults else (0 if total_bad == 0 else 1)
    # W85（外审 R4 建议 2 / B-2）：summary 计数机器对账不变式（与 check-anchors
    # 五元组同物种）。逐行分桶后每一行必有归属 ⇒ rows == ok + bad + selfref 恒成立
    # （faults 行在分桶前已 continue、不进 rows；bad 行含 MISSING/BAD(hash)/BAD(bytes)/
    # BAD(nul) 四形态）。全仓 26 份 manifest 预核验逐份成立（411 == 410 + 0 + 1）。
    # 不变式破坏 = 解析或分桶逻辑改坏 ⇒ 判红（rc=2），不得静默。
    if total_rows != total_ok + total_bad + total_selfref:
        print(
            f"FAULT: 不变式破坏 rows({total_rows}) != "
            f"ok({total_ok}) + bad({total_bad}) + selfref({total_selfref})"
            , file=sys.stderr
        )
        return 2
    print(
        f"summary: manifests={len(manifests)} rows={total_rows} ok={total_ok} "
        f"bad={total_bad} selfref={total_selfref} faults={total_faults} "
        f"backslash={total_backslash}  rc={rc}"
    )
    # W104（ⓒ）：附加纸内自洽校验。不传参数时此段不执行 ⇒ 老波 26 份差集口径零变化。
    # W114（外审 P1，判据机器化）：`--selftest-paper-latest` 由 CI 调用 —— 自动发现
    # 最新波 g6 纸并跑同一判据，把「每波纸是否被判据检查」从人工动作变成推送门禁；
    # 显式路径形态保留（g8 纸正/负控、单纸复核用），老波零变化。
    if paper_latest:
        discovered = latest_selftest_paper(root)
        if discovered is None:
            print("FAULT  selftest-paper-latest: 证据目录无任何 g6 纸（fail-closed）")
            rc = 2 if rc == 0 else rc
        else:
            selftest_paper = discovered
    if selftest_paper is not None:
        paper_faults = check_selftest_paper(selftest_paper, root)
        for fault in paper_faults:
            print(f"FAULT  selftest-paper: {fault}")
        if paper_faults:
            rc = 2 if rc == 0 else rc
    return rc


if __name__ == "__main__":
    sys.exit(main())

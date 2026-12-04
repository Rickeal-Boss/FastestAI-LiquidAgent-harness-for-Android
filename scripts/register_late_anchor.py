#!/usr/bin/env python3
"""后到件四元组登记与复核（W88 / W87 契约⑬ 断根）。

背景：W86 P1-1 / W87 P1-2 同型病根 —— 后到件（绿纸、终态 check-anchors）的
锚点靠人工手抄，抄错过格（W86 假锚 7cd9807f 实为 CRLF 工作树口径，LF blob
正确值 6b4b8339；W87 绿纸经 3 笔人工订正）。W87 交接 §八 ⑬ 只写了命令文本
没落代码，本脚本把四元组生成机械化：sha256 / bytes / blob / head / at 五项
均不经人手。

用法：
  python scripts/register_late_anchor.py <wave> <path>   # 登记（stdout 一行）
  python scripts/register_late_anchor.py --verify <wave> # 复核台账内登记行
  python scripts/register_late_anchor.py --check-runs <file>  # run id 登记复核

口径（与 check-anchors.py / MANIFEST 纪律一致）：
  - blob id      = `git hash-object <path>`
  - 内容 sha256  = `git cat-file blob <blob> | sha256sum`（LF 归一 blob 口径，
                   工作树 CRLF 字节不是锚 —— W85 绿纸已确立）
  - 字节数       = `git cat-file -s <blob>`
  - head         = `git rev-parse HEAD`
  - at           = `date -u`（UTC ISO 8601）

退出码：0 通过 / 1 判红（漂移 / 未登记 run / 脱敏命中）/ 2 故障。
本地工具：不进 CI、不新增 G 编号、不改任何证据字节。
"""
import argparse
import datetime
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# 脱敏前置（防泄漏）：登记路径指向仓外绝对路径形态 ⇒ 拒登。
# 仓内相对路径（evidence/raw/...）合法；盘符 / UNC / 用户目录形态一律命中。
SENSITIVE_PATH_RE = re.compile(
    r"(?:^|[\"'\s])"
    r"(?:[A-Za-z]:[\\/]|\\\\[A-Za-z0-9_.-]+|\/c\/Users\/|\/d\/WBfil)"
)
PAT_RE = re.compile(r"(?:ghp_|github_pat_)[A-Za-z0-9_]{20,}")
RUN_ID_RE = re.compile(r"\b(4[0-9]{9,11})\b")
LATE_LINE_RE = re.compile(
    r"late_anchor:\s*path=(\S+)\s+sha256=([0-9a-f]{64})\s+bytes=(\d+)\s+"
    r"blob=([0-9a-f]{40})\s+head=([0-9a-f]{40})\s+at=(\S+)"
)


def sh(args):
    return subprocess.run(args, cwd=ROOT, capture_output=True, text=True)


def git_blob_id(path):
    r = sh(["git", "hash-object", path])
    return r.stdout.strip() if r.returncode == 0 else None


def blob_bytes(blob):
    r = subprocess.run(["git", "cat-file", "blob", blob], cwd=ROOT,
                       capture_output=True)
    return r.stdout if r.returncode == 0 else None


def blob_bytes_direct(path):
    """未入仓文件（working tree only）的 blob 内容：hash-object 后 cat-file
    读不到 ⇒ 退回按 git 口径读工作树（LF 归一由 .gitattributes 保证，
    与 hash-object 的 clean 过滤一致）。"""
    r = subprocess.run(["git", "show", ":" + path], cwd=ROOT,
                       capture_output=True)
    if r.returncode == 0:
        return r.stdout
    with open(os.path.join(ROOT, path), "rb") as f:
        data = f.read()
    return data.replace(b"\r\n", b"\n")


def head_sha():
    r = sh(["git", "rev-parse", "HEAD"])
    return r.stdout.strip() if r.returncode == 0 else None


def now_utc():
    return datetime.datetime.now(datetime.timezone.utc).strftime(
        "%Y-%m-%dT%H:%M:%SZ")


def sensitive_scan(text):
    """返回命中的形态名列表（空 = 干净）。"""
    hits = []
    if SENSITIVE_PATH_RE.search(text):
        hits.append("SENSITIVE_PATH")
    if PAT_RE.search(text):
        hits.append("SENSITIVE_PAT")
    return hits


def quad_tuple(path):
    """计算四元组 (blob, sha256, bytes, head)。失败抛 RuntimeError。"""
    blob = git_blob_id(path)
    if blob is None:
        raise RuntimeError("git hash-object 失败：%s（非 git 树？）" % path)
    data = blob_bytes(blob)
    if data is None:
        # 未入仓文件：cat-file 读不到，按工作树口径（LF 归一）读。
        data = blob_bytes_direct(path)
    if data is None:
        raise RuntimeError("blob 内容读取失败：%s" % path)
    import hashlib
    sha = hashlib.sha256(data).hexdigest()
    return blob, sha, len(data), head_sha()


def cmd_register(wave, path):
    # 脱敏前置：先扫输入路径自身，再扫将输出的登记行（防自指递归）。
    hits = sensitive_scan(path)
    if hits:
        print("RED %s：登记路径命中脱敏形态，拒登" % ",".join(hits))
        return 1
    if not os.path.exists(os.path.join(ROOT, path)):
        print("FAULT：文件不存在：%s" % path)
        return 2
    try:
        blob, sha, nbytes, head = quad_tuple(path)
    except RuntimeError as e:
        print("FAULT：%s" % e)
        return 2
    at = now_utc()
    line = ("late_anchor: path=%s sha256=%s bytes=%d blob=%s head=%s at=%s"
            % (path, sha, nbytes, blob, head, at))
    hits = sensitive_scan(line)
    if hits:
        print("RED %s：登记行命中脱敏形态，拒登" % ",".join(hits))
        return 1
    print(line)
    return 0


def ledger_wave_text(wave):
    """取台账中 `### W<n> 段` 到下一个 `### W` 之间的文本。"""
    ledger = os.path.join(ROOT, "docs", "06-deferred-ledger.md")
    if not os.path.exists(ledger):
        return None
    with open(ledger, encoding="utf-8") as f:
        text = f.read()
    m = re.search(r"^### W%d 段.*?$(.*?)^### W\d+ 段" % wave,
                  text, re.S | re.M)
    if m:
        return m.group(1)
    # 末段（无后继段头）
    m = re.search(r"^### W%d 段.*?$(.*)\Z" % wave, text, re.S | re.M)
    return m.group(1) if m else ""


def cmd_verify(wave):
    seg = ledger_wave_text(wave)
    if seg is None:
        print("FAULT：台账不存在")
        return 2
    rows = LATE_LINE_RE.findall(seg)
    if not rows:
        # 合法态：不是每波都有后到件（NO_LATE_ANCHOR_ROWS 不判红）。
        print("summary: wave=%d late_anchor_rows=0 NO_LATE_ANCHOR_ROWS rc=0"
              % wave)
        return 0
    bad = 0
    for path, sha_reg, bytes_reg, blob_reg, head_reg, at_reg in rows:
        if not re.fullmatch(r"[0-9a-f]{40}", head_reg) or \
                not re.match(r"\d{4}-\d{2}-\d{2}T", at_reg):
            print("BAD  %s head/at 格式非法" % path)
            bad += 1
            continue
        if not os.path.exists(os.path.join(ROOT, path)):
            print("BAD  %s 不存在" % path)
            bad += 1
            continue
        try:
            blob, sha, nbytes, _ = quad_tuple(path)
        except RuntimeError as e:
            print("FAULT：%s" % e)
            return 2
        drift = []
        if sha != sha_reg:
            drift.append("sha256 登记=%s 实际=%s" % (sha_reg, sha))
        if nbytes != int(bytes_reg):
            drift.append("bytes 登记=%s 实际=%d" % (bytes_reg, nbytes))
        if blob != blob_reg:
            drift.append("blob 登记=%s 实际=%s" % (blob_reg, blob))
        if drift:
            print("DRIFT %s %s" % (path, "; ".join(drift)))
            bad += 1
        else:
            print("OK   %s" % path)
    print("summary: wave=%d late_anchor_rows=%d ok=%d bad=%d rc=%d"
          % (wave, len(rows), len(rows) - bad, bad, 1 if bad else 0))
    return 1 if bad else 0


def cmd_check_runs(file_path):
    if not os.path.exists(file_path):
        print("FAULT：文件不存在：%s" % file_path)
        return 2
    with open(file_path, encoding="utf-8", errors="replace") as f:
        text = f.read()
    ids = sorted(set(RUN_ID_RE.findall(text)))
    if not ids:
        print("summary: run_ids=0 rc=0")
        return 0
    docs = os.path.join(ROOT, "docs")
    unregistered = []
    for rid in ids:
        r = subprocess.run(["grep", "-rq", rid, docs],
                           capture_output=True, text=True)
        if r.returncode != 0:
            unregistered.append(rid)
    for rid in unregistered:
        print("UNREGISTERED_RUN %s" % rid)
    print("summary: run_ids=%d unregistered=%d rc=%d"
          % (len(ids), len(unregistered), 1 if unregistered else 0))
    return 1 if unregistered else 0


def main():
    ap = argparse.ArgumentParser(description="后到件四元组登记与复核（W88）")
    ap.add_argument("wave", nargs="?", type=int, help="波次号（登记模式）")
    ap.add_argument("path", nargs="?", help="仓内相对路径（登记模式）")
    ap.add_argument("--verify", type=int, metavar="WAVE",
                    help="复核台账内该波 late_anchor 行")
    ap.add_argument("--check-runs", metavar="FILE",
                    help="复核文本内 run id 是否已在 docs/ 登记")
    args = ap.parse_args()
    if args.verify is not None:
        return cmd_verify(args.verify)
    if args.check_runs is not None:
        return cmd_check_runs(args.check_runs)
    if args.wave is None or args.path is None:
        ap.print_usage()
        return 2
    return cmd_register(args.wave, args.path)


if __name__ == "__main__":
    sys.exit(main())
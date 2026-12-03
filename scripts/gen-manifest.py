#!/usr/bin/env python3
"""证据清单生成器（W83 / 外审 P3-5 根因修复）。

背景：W76 台账起口径「本波起路径统一正斜杠」，但生成器一直**不在仓**、
靠人肉拼 ⇒ W79（13 处）/ W82（18 处）反斜杠反复回退。本脚本把生成口径
固化进仓：路径一律 POSIX `/`（`as_posix()`），文本类 LF 归一、二进制类
原始字节（与 .gitattributes / verify-manifests.py 口径一致）。

用法：
  python scripts/gen-manifest.py <wave> [out]
    <wave> = 波次号（如 83）；out 缺省 evidence/raw/w<wave>/MANIFEST_w<wave>.txt

口径（与 verify-manifests.py 严格对齐）：
  - 每行 = `<sha256>  <bytes>  <path>`（两空格分隔）
  - 文本类（.txt/.md/.py/.sh/.json/.log/.xml…）：LF 归一后实算
  - 二进制类（.png/.apk/.jar…）：原始字节实算、禁止归一
  - selfref（清单自身）行照写，verify-manifests 只计数不校验
"""
import hashlib
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

BINARY_EXTS = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp",
               ".apk", ".jar", ".p12", ".keystore", ".zip"}


def normalized(data: bytes) -> bytes:
    return data.replace(b"\r\n", b"\n")


def sha_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def main() -> int:
    if len(sys.argv) < 2:
        print("usage: python scripts/gen-manifest.py <wave> [out]", file=sys.stderr)
        return 2
    wave = sys.argv[1]
    if not wave.isdigit():
        print("wave must be numeric", file=sys.stderr)
        return 2
    default_out = os.path.join("evidence", "raw", "w%s" % wave,
                               "MANIFEST_w%s.txt" % wave)
    out = sys.argv[2] if len(sys.argv) > 2 else default_out
    target_dir = os.path.join(ROOT, "evidence", "raw", "w%s" % wave)
    if not os.path.isdir(target_dir):
        print("dir not found: %s" % target_dir, file=sys.stderr)
        return 2

    names = sorted(os.listdir(target_dir))
    lines = []
    for fn in names:
        if fn == os.path.basename(out):
            continue
        full = os.path.join(target_dir, fn)
        if not os.path.isfile(full):
            continue
        with open(full, "rb") as fh:
            data = fh.read()
        ext = os.path.splitext(fn)[1].lower()
        if ext in BINARY_EXTS:
            blob = data
        else:
            blob = normalized(data)
        rel = "evidence/raw/w%s/%s" % (wave, fn)  # 恒正斜杠
        lines.append("%s  %d  %s" % (sha_bytes(blob), len(blob), rel))

    header = [
        "# MANIFEST W%s — 证据清单（文本 LF 归一 / 二进制原始字节，双口径）" % wave,
        "",
        "> 口径：每行 = `sha256  bytes  path`；文本类按 LF 归一实算；二进制类按原始字节实算。",
        "> 生成器 `scripts/gen-manifest.py`（W83 固化；路径恒 POSIX `/`）。",
        "",
    ]
    body = "\n".join(header) + "\n".join(lines) + "\n"
    out_full = out if os.path.isabs(out) else os.path.join(ROOT, out)
    os.makedirs(os.path.dirname(out_full), exist_ok=True)
    with open(out_full, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(body)
    print("wrote %s (%d rows)" % (os.path.relpath(out_full, ROOT), len(lines)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
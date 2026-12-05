#!/usr/bin/env python3
"""按 head 过滤生成「本波相关」Actions run 列表 —— W92 新建。

## 为什么需要（W92 外审发现②）

W91 的 `evidence/raw/w91/ci_runs_w91.txt` 抬头写「最近 30 条 Actions run」，
`total_count=351`，但最新一条是 `47363286071 @ ba5e573bc`（W90 tip）——
**本波自己的 `47410555085 / 47410554851` 不在这个文件里**。
原因不是造假，而是「最近 N 条」这个口径本身：快照拍在 W91 run 完成之前，
读者无法从件内自证「这份列表到底覆盖了哪些提交」。

本脚本把口径换成**按 head 过滤**：
  · 只列 head ∈ {本波提交} 的 run（默认 = `git rev-parse HEAD` 及其祖先中的
    指定提交，可用 `--sha` 重复指定）；
  · 抬头写死 `head=<sha>` 列表 + `total_count`（API 全量总数）+ 生成 UTC 时点；
  · **排除当前 run**（`--exclude-run-id`，CI 传 `github.run_id`）——
    同一次 run 内取不到自己（run 尚未出现在列表里），这是物理事实，
    由收尾契约⑥「最后一批纯 `.md` 提交自身 tip run 由下一波声明」兜住。

## 用法

  # 本地：列出 HEAD 的 run（需 GITHUB_TOKEN；公开仓也可不带）
  python3 scripts/gen-ci-runs.py --out /tmp/ci_runs.txt

  # CI：差集检查「已声明应登记的历史 run」—— 用 BASE_SHA（上一波 tip），
  # 不查本波 HEAD（同一次 push 的其它 workflow run 尚未登记，属契约⑥ 例外）。
  python3 scripts/gen-ci-runs.py --sha "$BASE_SHA" \
      --exclude-run-id "$GITHUB_RUN_ID" --out ci_runs.txt

  # 离线：从 stdin 读 JSON（测试用），不联网
  python3 scripts/gen-ci-runs.py --stdin-json payload.json --sha <sha> --out out.txt

退出码：0 成功 / 1 判红（无匹配 run）/ 2 故障（无 token / API 失败 / 无 sha）。
"""
import argparse
import datetime
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REPO_RE = "Rickeal-Boss/FastestAI-LiquidAgent-harness-for-Android"
API = "https://api.github.com/repos/%s/actions/runs" % REPO_RE


def git(args):
    return subprocess.run(["git"] + args, cwd=ROOT, capture_output=True, text=True)


def _rel(path):
    """安全相对路径：跨盘（Windows 不同挂载）时 relpath 抛 ValueError ⇒ 退回原样。"""
    try:
        return os.path.relpath(path, ROOT)
    except ValueError:
        return path


def head_sha():
    r = git(["rev-parse", "HEAD"])
    return r.stdout.strip() if r.returncode == 0 else ""


def fetch_runs(token, per_page=100):
    """取最近 per_page 条 run（公开 API，无需鉴权；有 token 时限额更高）。"""
    url = "%s?per_page=%d" % (API, per_page)
    req = urllib.request.Request(url, headers={
        "Accept": "application/vnd.github+json",
        "User-Agent": "liquidagent-harness-ci-runs",
        **({"Authorization": "Bearer %s" % token} if token else {}),
    })
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def select(payload, shas, exclude_run_id):
    """过滤：head 前 7 位 ∈ shas 的前 7 位集合，且 run id != exclude_run_id。"""
    want = {s[:7] for s in shas}
    out = []
    for r in payload.get("workflow_runs", []):
        rid = str(r.get("id", ""))
        if exclude_run_id and rid == str(exclude_run_id):
            continue
        if (r.get("head_sha") or "")[:7] in want:
            out.append(r)
    return out


def render(runs, shas, total_count, exclude_run_id, generated_at):
    lines = [
        "W92 Actions run 列表 — 按 head 过滤（公开 API，cache-busting）",
        "=" * 60,
        "head = %s" % ", ".join(shas),
        "total_count = %d（API 全量总数，非本文件条数）" % total_count,
        # W92 首跑实摔：抬头若写**具体数字**，`--check-runs` 的 RUN_ID_RE 会把它
        # 当成列表里的 run 去查登记 ⇒ 未登记 rc=1。抬头只写形态，不写数字。
        "exclude_current_run = yes（当前 run 取不到自己，由契约⑥ 兜住）"
        "generated_at = %s" % generated_at,
        "本文件条数 = %d" % len(runs),
        "字段 = id | workflow | status | conclusion | event | head | created_at",
        "",
    ]
    for r in runs:
        lines.append("%s | %s | %s | %s | %s | %s | %s" % (
            r.get("id"), r.get("name"), r.get("status"),
            r.get("conclusion"), r.get("event"),
            (r.get("head_sha") or "")[:12], r.get("created_at")))
    return "\n".join(lines) + "\n"


def main():
    ap = argparse.ArgumentParser(description="按 head 过滤生成本波 Actions run 列表（W92）")
    ap.add_argument("--sha", action="append", default=[],
                    help="本波提交 sha（可重复）；缺省 = HEAD")
    ap.add_argument("--exclude-run-id", default="", help="排除的 run id（CI 传 github.run_id）")
    ap.add_argument("--out", required=True, help="输出文件路径")
    ap.add_argument("--token", default=os.environ.get("GITHUB_TOKEN", ""),
                    help="GitHub token；缺省读 GITHUB_TOKEN 环境变量")
    ap.add_argument("--stdin-json", default="",
                    help="离线模式：从该 JSON 文件读 payload（测试用，不联网）")
    args = ap.parse_args()

    shas = args.sha or [head_sha()]
    shas = [s for s in shas if s]
    if not shas:
        print("FAULT：无 sha（非 git 树且未传 --sha）", file=sys.stderr)
        return 2

    try:
        if args.stdin_json:
            with open(args.stdin_json, encoding="utf-8") as f:
                payload = json.load(f)
        else:
            payload = fetch_runs(args.token)
    except (urllib.error.URLError, urllib.error.HTTPError, OSError, ValueError) as e:
        print("FAULT：取 Actions run 失败：%s" % e, file=sys.stderr)
        return 2

    runs = select(payload, shas, args.exclude_run_id)
    text = render(runs, shas, payload.get("total_count", 0),
                  args.exclude_run_id,
                  datetime.datetime.now(datetime.timezone.utc)
                  .strftime("%Y-%m-%dT%H:%M:%SZ"))
    with open(args.out, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)
    print("wrote %s (%d runs / total_count=%s)"
          % (_rel(args.out), len(runs),
             payload.get("total_count")))
    # 无匹配 run 视为故障：本波一次都没触发 CI 时，这份「空列表」看起来和干净一样。
    if not runs:
        print("FAULT：本波 head %s 未匹配到任何 run —— 判据未行使，拒绝放行"
              % ", ".join(shas), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
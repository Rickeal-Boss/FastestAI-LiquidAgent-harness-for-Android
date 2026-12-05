#!/usr/bin/env bash
# 段级宣称 → 行级留痕 机械映射校验（W70 裁 5，外审 P1-1 根因收口）。
#
# 背景：W68/W69 连续两波出现「段级写了实现、行级没写」——段落宣称某行已留痕，
# 实际该行内没有本波波次号（W24-01 四次复现）。人工列举不可靠 ⇒ 收尾契约工具化。
#
# 用法：bash scripts/check-row-annotations.sh <波次号>   # 例：70
#       bash scripts/check-row-annotations.sh --latest   # 从台账最后一个「### W<n> 段」取波次
# 判定：
#   解析 docs/06-deferred-ledger.md 的「### W<n> 段」正文，抽出全部 W<数字>-<数字> ID，
#   逐个查台账表格行（^| W<id> |）内是否含「W<n>」注记字样。
#   rc=0 全部覆盖；rc=1 存在未覆盖清单（打印清单）；rc=2 段不存在（fault，不得当通过）。
# 空命中语义：段存在但零 ID ⇒ rc=0 并打印「NO_IDS（本段未宣称行级留痕）」——
#   这是合法形态（纯裁决段），不判红。段不存在 ⇒ rc=2（改名/没写段，必须显式暴露）。
#
# 注：本脚本是收尾契约工具、不是 arch-guard 的 G 编号守卫（M3 冻结净 0，不新增 G）。
set -u

WAVE="${1:-}"
if [ -z "$WAVE" ]; then
  echo "usage: bash scripts/check-row-annotations.sh <wave-number>|--latest" >&2
  exit 2
fi
LEDGER="docs/06-deferred-ledger.md"
if [ ! -f "$LEDGER" ]; then
  echo "FAULT: $LEDGER not found (run from repo root)" >&2
  exit 2
fi
# W95（P2-1）：`--latest` 从台账最后一个「### W<n> 段」取波次 —— 杜绝「收尾写错波次号
# 把唯一自检关掉」（W94 实摔：段写 94、契约写 93）。
if [ "$WAVE" = "--latest" ]; then
  WAVE="$(grep -oE '^### W[0-9]+ 段' "$LEDGER" | tail -1 | grep -oE '[0-9]+' | head -1)"
  if [ -z "$WAVE" ]; then
    echo "FAULT: 台账里找不到任何「### W<n> 段」，--latest 无法取值" >&2
    exit 2
  fi
  echo "[row-annotations] --latest ⇒ W$WAVE"
fi

# 取「### W<n> 段」到下一个「### W」或文件尾之间的正文
seg="$(awk -v w="$WAVE" '
  $0 ~ "^### W" w " 段" { grab=1; next }
  grab && /^### W/ { exit }
  grab { print }
' "$LEDGER")"

if [ -z "$seg" ]; then
  echo "FAULT: '### W${WAVE} 段' not found in $LEDGER —— 段未落笔，不得当通过"
  exit 2
fi

ids="$(printf '%s\n' "$seg" | grep -oE 'W[0-9]+-[0-9]+' | sort -u)"
if [ -z "$ids" ]; then
  echo "OK NO_IDS: W${WAVE} 段未提及任何挂账 ID（纯裁决段，合法）"
  exit 0
fi

# W95（裁决①的判据形态）：「段级 + 派单卡」显式载体声明。
# 形态（只在段正文内逐行）：`row-annotation-exempt: W9-08 W5-02 | carrier=docs/w95-dispatch.md`
# 语义收紧：
#   · 只对**本段提及**的 ID 生效（不生效于未点名的历史行）；
#   · carrier 文件必须存在（悬空借口 ⇒ rc=2），且必须是 `docs/w<波次>-dispatch.md`；
#   · 每个 exempt ID 都计入输出，不做静默吸收（EXEMPT 与 OK 同等可见）。
exempt_ids=""
exempt_file=""
exempt_line="$(printf '%s\n' "$seg" | grep -E '^row-annotation-exempt: ' | head -1 || true)"
if [ -n "$exempt_line" ]; then
  exempt_ids="$(printf '%s\n' "$exempt_line" | sed -E 's/^row-annotation-exempt:[[:space:]]*//; s/[[:space:]]*\|.*$//' | tr ' ' '\n' | grep -E '^W[0-9]+-[0-9]+$' | sort -u)"
  exempt_file="$(printf '%s\n' "$exempt_line" | sed -E 's/.*carrier=([^ ]+).*/\1/')"
  if [ -z "$exempt_ids" ] || [ "$exempt_file" = "$exempt_line" ]; then
    echo "FAULT: row-annotation-exempt 形态非法（要求：row-annotation-exempt: W1-2 W3-4 | carrier=docs/w<n>-dispatch.md）" >&2
    exit 2
  fi
  case "$exempt_file" in
    docs/w"$WAVE"-dispatch.md) : ;;
    *) echo "FAULT: carrier=$exempt_file 不是本波派单卡（docs/w${WAVE}-dispatch.md）" >&2; exit 2 ;;
  esac
  if [ ! -f "$exempt_file" ]; then
    echo "FAULT: carrier 文件不存在：$exempt_file（悬空载体不得当通过）" >&2
    exit 2
  fi
fi

missing=""
total=0
covered=0
exempted=0
while IFS= read -r id; do
  [ -n "$id" ] || continue
  total=$((total+1))
  row="$(grep -F "| $id |" "$LEDGER" | head -1 || true)"
  if [ -z "$row" ]; then
    missing="$missing\n  $id: 段内提及但台账无此行（G20 亦会判缺）"
    continue
  fi
  case "$row" in
    *"W${WAVE}"*) covered=$((covered+1)); continue ;;  # 行内含本波注记 ⇒ 覆盖
  esac
  if [ -n "$exempt_ids" ] && printf '%s\n' "$exempt_ids" | grep -qx "$id"; then
    exempted=$((exempted+1)); continue
  fi
  missing="$missing\n  $id: 行内无 W${WAVE} 注记（段级宣称行级留痕未落地）"
done <<< "$ids"

if [ -n "$missing" ]; then
  printf 'RED row-annotations: W%s 段提及 %d 个 ID，未覆盖清单:%b\n' "$WAVE" "$total" "$missing"
  exit 1
fi
if [ "$exempted" -gt 0 ]; then
  echo "OK row-annotations: W${WAVE} 段提及 $total 个 ID，行内注记 $covered / 段+派单卡载体 $exempted（$(printf '%s' "$exempt_ids" | tr '\n' ' ')，carrier=$exempt_file）"
else
  echo "OK row-annotations: W${WAVE} 段提及 $total 个 ID，行内均含 W${WAVE} 注记"
fi
exit 0

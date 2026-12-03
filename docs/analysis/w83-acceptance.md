# W83 验收物 — 锚点校验器 head 覆盖 / 门禁两处收口 / 清单反斜杠可观测 / 拆分参数订正

> 基线 `main 1d7d8f7`（W82 tip）。**代码批 `c06463b`**、证据批 `d350bf4`。现役仓 `harness-v2`。
> 本件为实测值 + 外审值 + 推断三标注；凡未实测的写「未行使」。

## 一、结论速览

| 面 | 结果 | 证据 |
|---|---|---|
| head 覆盖（A-2/P1-2） | **真修**：`HEAD_RE` 反引号可选 + selftest 补走 `HEAD_RE` 态；head 非空 0→13 | `check_anchors_w83.txt` |
| 门禁 INTERNAL 旁路（A-3/P2-3） | **真修**：`INTERNAL=1`+`PATHS` 空 rc=2；非空打 `GATE_SCOPE_INTERNAL` | `g0_secret_gate_w83.txt` 四态 |
| 汇总行 + tracked（A-4/P3-6） | **真修**：`route2=0` 纯整数；tracked 报红打文件名 | `g0` + 副本树实测 |
| 反斜杠（A-5/P3-5） | **可观测化**：逐件 `backslash=N` + summary 合计 31，rc=0 | `g5_verify_manifests_w83.txt` |
| 拆分参数（A-1/P1-1） | **订正**：`liquid/` 4079 行（非 886）、4321 合计、8279 拆后 | `docs/w82-dispatch.md` §3.4 |
| 变更报告（A-6/P2-1） | **重出**：`1720a7e..c06463b` 35 文件 | `changed_files_report_w83.txt` |
| 真机 | 三模型（A 逐字 / B 固定输出 / C 逐字）+ 停止三证 + journal 0 孤儿 | `device_probe_w83.txt` |
| 结构余量 | core-design 12600/12600、core-kernel 449/450 未动 | `g2_…txt` |

## 二、改动面（逐文件，脚本生成口径）

| 文件 | 改动 | 行为影响 |
|---|---|---|
| `scripts/check-anchors.py` | `HEAD_RE` 反引号可选（兼容 `` `head = sha` `` / 裸两种）；selftest 增第五类 head 形态态（真走 `HEAD_RE`） | head 元从「生产路径零覆盖」变「13/26 覆盖」；判定语义不变 |
| `scripts/w46-local-secret-gate.sh` | `INTERNAL=1`+`PATHS` 空 ⇒ rc=2；非空 ⇒ 打 `GATE_SCOPE_INTERNAL`；汇总行 `sed` 取纯数字；tracked 明细保留并回放 | 静默旁路消除；汇总行机器可解析；报红带文件名 |
| `scripts/verify-manifests.py` | 逐件 `backslash_rows` 统计 + summary `backslash=N` | 反斜杠从「静默归一」变「可观测」；rc 语义不变 |
| `scripts/gen-manifest.py`（新） | 清单生成器固化进仓，路径恒 POSIX `/` | 断 P3-5 根因（生成器不在仓） |

**零 `@Test` 增删**（958→958）、**零阈值改动**、**零新增 Gradle 模块**、**零 CI job**。

## 三、门禁四态（真修，逐态实测）

| 入参 | 期望 | 实测 |
|---|---|---|
| 默认入口（探针落面内） | 命中 RED | rc=1，`RED ignored: _w83p/probe.txt` |
| `GATE_SELFTEST_PATHS=docs` | fail-closed | rc=2，`SCOPE_LIMITED=docs` + `SELF_FAULT` |
| `INTERNAL=1 PATHS=docs`（探针落面外） | **响亮放行** | 打 `GATE_SCOPE_INTERNAL=docs`，rc=0（不再静默） |
| `INTERNAL=1`（PATHS 空） | 故障红 | rc=2，`SELF_FAULT internal-scope without GATE_SELFTEST_PATHS` |

## 四、锚点校验器（A-2 真修）

- **旧态**：`HEAD_RE` 只认 `` head = `sha` ``（0 处），docs 实际 `` `head = sha` `` 14 / 裸 10 ⇒ 生产路径 head 元 **0/26 覆盖**；`--selftest` 六态全走手工喂 `check_one`、绕过 `scan_docs`。
- **新态**：`HEAD_RE` 反引号可选；补第五类 selftest 态（backtick / 裸 / 冒号否定 / non-git-tree）；head 非空 **13/26**、26 条 0 误差、selftest 11 态全绿。
- **反向必红**：临时改一位 head ⇒ `mismatches=1` + `head 不符：登记 …4b0 / 实际 …4b9`（已还原）。

## 五、守恒与闸门

| 闸 | 结果 |
|---|---|
| arch-guard | `PASS ok=27 vacuous=1 violation=0 fault=0`；全仓 40224/42500、core-design 12600/12600、core-kernel 449/450、G12 183/200 |
| 门禁 selftest | GREEN `SELFTEST_FAILS=0` rc=0 |
| fulltest | **958/0/0/0**（15 模块有结果；16 include 含 core-overlay 无测试源集，历史既定） |
| verify-manifests | 25 份/399 行/ok=398/bad=0/selfref=1/faults=0/backslash=31 rc=0 |
| Python unittest | 15/15 OK |
| DET | DET-1 双删重编同 sha `d3f25e58…` / 68,558,522 B；DET-2 装机包同 sha（本波零 `.kt` 改动，无增量残留） |

## 六、真机（Android 13 有线 adb，唤醒三步法，端点 A–C 代称）

- 模型 A：逐字 `W83ECHO1` ✅（1.8k in / 85 out）
- 模型 B：固定输出 `This is the final answer`（**模型行为，非 app 缺陷**；usage/缓存正常；逐字判据 ⛔ 模型侧）
- 模型 C：逐字 `W83ECHO3` ✅（1.9k in / 169 out）
- 停止三证：UI 回「发送」/ journal `cancelled=true` activeMs=21374 / 日志 `run cancelled chars=3480 rounds=1`
- journal 128→138 行 5 对 0 孤儿（全库 69 对：true 9 / false 60）

## 七、CI（公开 API 四字段）

- **代码面交付锚 = `dd57a26` 的 Build `47029368166` success**（五 job 全 success；head_sha=`dd57a26f15a0…`；push `1d7d8f7..dd57a26` 含代码批 `c06463b` + 证据批 `d350bf4` + 收尾批 `dd57a26`）。
- **Secret 面**：`dd57a26` Secret `47029368388` failure（3b-ext 命中台账描述句 `C:/temp/secret.txt`）⇒ 修复批 `c22206b` 脱敏后 Secret `47031185841` success（`c22206b` 纯 `.md`，Build 按 paths-ignore 跳过）。
- 收尾/修复批按 W29 只声明存在、不作交付锚。CI 四字段 curl 直连 + cache-busting 实取。

## 八、未做 / 边界

- **未做**：`core-design` 模块级拆分（参数已订正，用户未给值）；`core-kernel` 二选一；发现 A；两版定版；MCP 端到端；1M 满窗；`retryMillis` 消费（A-9，登记观察）；显式 LENGTH 端到端（A-10，登记观察）。
- **不写成通过**：MCP ⛔vacuous；1M R4 永久不得写通过；模型 B 逐字 ⛔（模型侧）；端点 D 未行使。
- **证据字节冻结**：`evidence/raw/w79|w80|w81|w82/**` 本波零改动。
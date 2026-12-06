# W99 交接 — 大改波第一段：诊断出口 B + 模式轴 + 四工具放行

> 基线 `main c9397dd`（W98 批Q tip），代码 tip `173eae5`（批B）。本波性质：**大改波第一段**，用户字面「可拆多小波、MCP 不测、不本地编译、不做真机、停于外部审查」。
> 现役仓 `harness-v2`。**本波未开工批C–G**（如实标注，不是「维持现状」）。判定四态 ✅/⚠️/⛔/⛔vacuous。

## 一、本波做了什么（一段话）

按用户「读记忆 + 上波 handoff + OPEN 行 + 两份外审件 + 你的方向件 + 研讨终版 + 截图参照」推进，把 W99 拆成七批、**落地批A（诊断日志出口 B）与批B（模式轴 + 工作区完全读写）**。批A 的关键判断是「守卫必须落在两条写入通道的唯一汇合点」而非开关装配处：只在 `DiagnosticLogSink.install()` 判会漏掉 `ConversationOps.persist()` 的直写通道；导出件另做一次脱敏与形态校验，**不假设 `logs/` 干净**。批B 的关键判断是「模式压过放行」与「工具面单源」：`allowedSpecs()` 一处收窄，提示词、指纹、预算、请求体四处同源；执行层再闸一次，历史重放的写类调用也执行不到。同波修掉 `arch-guard` G11 的一处**判据误报**（表达式体函数被错配成 199 行），上限一字未动。Kotlin `@Test` 1002 → 1021。

## 二、裁决（对外审与分歧的取舍）

| # | 议题 | 裁决 | 根因 |
|---|---|---|---|
| 1 | 是否先拆 `core-context` / 两处 398 文件 | **不拆**（本波落点不写这三个文件） | 拆包的必要性由「要改它」触发；压缩路线本波不接，硬拆只加回归面 |
| 2 | `intent` 活判据化 | **不做** | 会撞 398/400；③④ 未接线，收益是账行语义、不是用户可见错误 |
| 3 | 证据主数字 | **以实算 40871 / 2976 为 W98 基线**；W99 全部按实算（本波 41922/42500） | 契约⑯「以当波机器输出为锚」；W98 三处相等是三处同抄 |
| 4 | 发送队列 / 顶栏弹窗 / 任务列表 | 不进 W99，W101 | 交互与视觉波；用户已把 W101 定为 UI 审美全面改进 |
| 5 | Markdown / tok/s / 前台服务与通知 | 不进 W99，W100 | 依赖真机 `finish` 截图与生命周期实测；本波无真机 |
| 6 | 诊断导出页放哪 | `:app`（生成器在 `:core-data`） | `isProbeLine` 是 `:app` 内 internal；`PROBE_FORMS` 下沉共享模块是 W97/W98 两次真红的高风险面 |
| 7 | 「工作区完全读写」开关放哪 | `:feature-tools` 工具页 | `:feature-settings` 实测 3497/3500，加一行即撞 G10；工具页本来就承载审批属性展示 |
| 8 | G11 误报 | **修判据**（新 fun 先清 pending），不动上限 | 误报会把「表达式体函数」算成 199 行，是判据本身错，不是代码长 |

## 三、代码落点（逐项）

| # | 文件 | 改动 |
|---|---|---|
| A1 | `core-data/AgentLogFileStore` | 采集开关 `@Volatile` + 守卫 `appendBlocking()` 首行 + `directory()` 只读口 |
| A2 | `core-data/DiagnosticsExporter`（新） | 格式常量、元信息六字段、`collect`（保留期 / fail-closed / 形态谓词注入）、`write` 固定名覆盖 |
| A3 | `core-data/SettingsRepository` | `diagnosticsCapture`（默认 ON）；`agentMode`；`workspaceFullAccess`（默认 false） |
| A4 | `core-data/AppContainer` | `diagnosticsDir()`（与 `file_paths.xml` 同源） |
| A5 | `app/DiagnosticsShare`（新） | 授权面真值源 + `ACTION_SEND` + FileProvider（两棵子树） |
| A6 | `app/ui/DiagnosticsScreen`（新） | 预览页与一次性交接（写盘在 VM、分享在 Composable） |
| A7 | `app/DiagnosticLogSink` / `LiquidHarnessApplication` | `install(Flow<Boolean>)` 接管采集开关 |
| A8 | `app/AppNavHost` / `feature-settings/*` | 设置一行入口 + 一行采集开关；诊断路由；沙箱/工具入口同型回调 |
| A9 | XML / manifest / `SandboxShare` | 第二棵 `<files-path>`、两段各一条 exclude、三处「一棵子树」措辞同步 |
| B1 | `core-model/AgentMode`（新） | 三态 + `allows(spec)` + `PLAN_TOOLS` + `fromStorage` fail-closed |
| B2 | `core-agent/AgentRequest` / `AgentPromptComposer` | `mode` / `workspaceFullAccess`；`[MODE]` 段（首位、三态互异、含「不能派发子 Agent」） |
| B3 | `core-agent-loop/TurnContext` / `TurnLoop` / `ContextBudget` / `PreStepBudget` | `allowedSpecs()` 单源，四处切换 |
| B4 | `core-agent-loop/ToolCallExecutor` / `ToolApprovalFlow` | 模式闸门；四工具放行短路（含 `mode.allows` 前提、通道先行） |
| B5 | `core-chat/ChatUiState` / `core-chat-state/*` | `mode` 字段、`setMode`、`newConversation` 保留当前模式、请求两字段 |
| B6 | `feature-chat/ChatScreen` + strings | 三段选择器（流式中禁用）；压缩确认框外提以守 120 行 |
| B7 | `feature-tools/ToolsScreen` / `ToolsGraph` + strings | 放行开关（读/写口由外壳注入，模块仍不依赖 `core-data`） |
| B8 | `scripts/arch-guard.sh` | G11 `pending` 误报修正（无阈值改动） |

## 四、判据与证据

| 闸 | 结果 | 件 |
|---|---|---|
| arch-guard | **PASS ok=27 vacuous=1 violation=0 fault=0**；全仓 **41922/42500** | `evidence/raw/w99/g1_archguard_w99.txt`（head 173eae5、dirty no、rc=0） |
| w55 写点自检 | **19 认领 / 14 现场渲染 / 11 反向哨兵 rc=0** | `evidence/raw/w99/g2_w55_w99.txt` |
| verify-manifests | **41 manifests / 566 rows / 565 OK / selfref=1 / rc=0** | `evidence/raw/w99/verify_manifests_w99_final.txt`（late_anchor 已登记台账） |
| Kotlin `@Test` | **1021**（批A +9、批B +10） | `build.yml EXPECTED_TESTS: '1021'` 同提交对账 |
| CI（收口提交 `3c22f2d`） | Build `47672145912` **五 job 全 success**：Assemble Debug / Unit tests（`Reconcile` + 实跑 1021/0/0/0）/ Arch guard（含 mutation selftest）/ Secret scan / Lint | `evidence/raw/w99/ci_runs_w99.txt` |
| **G2 fulltest** | **✅ 1021 / 0 / 0 / 0**（CI 侧行使，19 模块 + 1 登记豁免） | `evidence/raw/w99/g3_fulltest_w99.txt`（CI Build `47672145912` 的 Unit tests job） |
| 真机 | **⛔ 未行使**（用户明示不做真机波） | 预览页渲染 / 分享面板 / 模式切换 / 放行免卡一律待人工验收 |

## 五、波内真红（如实）

| run | 结论 | 根因 | 处置 |
|---|---|---|---|
| `47667579051` Build @ d89a61c | failure | `Verify evidence manifests` 差集：`UNREGISTERED_RUN 47655463992`（W98 tip 的 run 未登记，契约㉒ 断链）；其余四 job success | 派单卡 §五 补表 |
| `47670819666` Build @ 173eae5 | failure | 同上：`UNREGISTERED_RUN 47668241308`（派单卡提交的 Secret run 未登记）；其余四 job success | 派单卡 §五 补表 |

> 两次红的共同形态是「**每推一次要为上一次 tip 补登记**」。本波把 W98 tip、批A、派单卡、批B 四组 run 全部登记进派单卡 §五 与 `ci_runs_w99.txt`；本交接自身 tip 的 run 依契约㉒ 由**下一波首推**补登记。**不写成「流程噪声」**。

## 六、四栏制边界

- ⓐ 永久边界：1M 满窗真压、MCP 端到端（用户明示不测）、内核级 400 真机面（条件触发 + 永久不得写成通过）。
- ⓑ 已结案：源码预览、`--sync` / `sensitive_scan` 字面销案 —— 维持。
- ⓒ 条件触发钩子：`core-context` 拆包、端点管理 UI、D12 重启持久化 —— 维持（本波未触）。
- ⓓ 待字面：沿用；本波新增「不进 W99」的具名截止波表（派单卡 §四）。

## 七、批C–G（未开工，下一轮承接）

| 批 | 内容 | 为什么停下 | 开批前必须先做 |
|---|---|---|---|
| C | 会话身份持久化 + 每会话沙箱 + 分支共享 + `memory.md` 落沙箱 | 需真机验证跨 sid 分享 / 切会话写盘；且同时改 tool 装配与 memory 存储 | 腾 `:app`（1599/1600）与 `:feature-settings`（3497/3500）行位 |
| D | 提示词模板 / 会话快照 + 二级页 + `/compact [focus]` | 页面入口无行位；快照若落持久化依赖 C | 同上；或把预览页从 `:app` 迁到 `:feature-chat` 腾 ~314 行 |
| E | `plan_set` / `plan_update` + progress 五格 | 依赖 D 的模式段与 `AgentEvent` 归约器改动 | C/D 定稿 |
| F | `skill_create` + 自由添加 skill | 写类工具体 + `SkillImportValidator` 的 `\` / `%2e` / NUL / 盘符面必须同波补 | 同上 |
| G | 证据/交接收口 | —— | 各批完成即随批落纸 |

**建议下一轮第一件事**：把 `DiagnosticsScreen`（314 行）从 `:app` 迁到 `:feature-chat`（模块余 1332），由 `:app` 传 `isProbeLine` 谓词 —— 一次腾出让 `:app` 回到 ~1285/1600，批C/D 的路由才有位置。这是本波实测出来的**唯一硬前置**。

## 八、交外审制品

**含**：本交接；`docs/w99-dispatch.md`；`docs/06-deferred-ledger.md` W99 段；`docs/analysis/w99-acceptance.md`；`evidence/raw/w99/`（g1 / g2 / ci_runs / MANIFEST / 终态绿纸）；批A+B 的代码 diff。

**不含（硬边界）**：会话历史 / 凭据 / 端点标识（型号名、URL、provider 名）/ 设备型号 / 本机路径 / 用户截图原图（只记形态）/ 整段 logcat /「建议下一链做什么」类前瞻指令（本交接 §七 是**已完成工作的下一步排期**，不是给外审的行动指令）。

## 九、边界声明

`未触发 ≠ 已通过`；`测试全绿 ≠ 口径被验证`；本波**无本地编译**（编译与单测结论只来自 CI 五 job）、**无真机**（设备侧行为全部未行使）；`EXPECTED_CLAIMS 19` 未动；零新增 G 编号 / CI job / 模块；状态列 216/53/153/10 零动、段 73→74；不触发 `release.yml`。

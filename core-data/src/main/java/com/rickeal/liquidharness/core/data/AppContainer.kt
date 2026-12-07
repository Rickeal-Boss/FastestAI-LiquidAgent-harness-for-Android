package com.rickeal.liquidharness.core.data

import android.content.ClipboardManager
import android.content.Context
import com.rickeal.liquidharness.core.agent.AgentRunner
import com.rickeal.liquidharness.core.agent.journal.AgentRunJournal
import com.rickeal.liquidharness.core.agent.journal.FreezeClock
import com.rickeal.liquidharness.core.agent.policy.AgentPolicy
import com.rickeal.liquidharness.core.agent.tool.ToolContext
import com.rickeal.liquidharness.core.agent.tool.ToolRegistry
import com.rickeal.liquidharness.core.agent.tool.registerBuiltins
import com.rickeal.liquidharness.core.engine.RemoteLlmEngine
import com.rickeal.liquidharness.core.engine.SecretProvider
import com.rickeal.liquidharness.core.engine.provider.OpenAiCompatibleAdapter
import com.rickeal.liquidharness.core.model.ProviderKind
import com.rickeal.liquidharness.core.model.RemoteEndpoint
import com.rickeal.liquidharness.core.net.HttpTransport
import com.rickeal.liquidharness.core.net.UnsafeUrlException
import com.rickeal.liquidharness.core.net.UrlGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 手写 DI 的唯一装配点（禁 Hilt / Koin）。
 *
 * ## 为什么这个类必须保持短
 *
 * 旧仓 `AppContainer` 实测 861 行，最后变成「什么都装」的上帝对象 —— 加一个能力就要
 * 动它一次，而它被所有 UI 依赖，等于每次改动都全量重编译 + 全量回归。
 * 本类只做三件事：**持有**（repository / store 单例）、**装配**（引擎与内核）、
 * **生命周期**（`applicationContext` 一个引用）。任何业务判断都不许进来。
 *
 * ## 为什么引擎按端点造、而 runner 按 endpointId 缓存
 *
 * 端点可编辑（换模型 / baseUrl）：引擎单例会让 `stop()` 定位到旧流 ⇒ 点了停止停不掉，
 * 故「按端点造」。runner 则**不能每次 new**：`runMutex` 是实例字段，每次 new 等于每次换锁
 * （旧实现正是如此，单测复用同实例所以一直绿 —— 典型判据空转）。缓存键带配置指纹
 * （[RunnerKey]）：端点或窗口档位变即重建，否则 W4-07 复现。失效走 `removeIfIdle`：
 * 无条件 remove 会在旧实例正忙时换掉 `runMutex` ⇒ 双 runner 并发窗口（W6 / P2）。
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    /** 全部私有数据集中在 `filesDir/harness/` 一层，便于导出与清理。 */
    private val dataDir: File = File(appContext.filesDir, "harness")

    val jsonFiles: JsonFileStore = JsonFileStore(dataDir)

    /** per-session 沙箱文件根（`sandboxes/<sid>`）；sid 白名单校验见 [sandboxFilesFor]。 */
    fun sandboxFiles(sandboxId: String): JsonFileStore = sandboxFilesFor(dataDir, sandboxId)

    val endpoints: EndpointStore = EndpointStore(jsonFiles)

    val secrets: EndpointSecretStore = EndpointSecretStore(
        dir = File(dataDir, "secrets"),
        cipher = AndroidKeyStoreCipher(),
    )

    val settings: SettingsRepository = SettingsRepository.create(appContext)
    // W9-01 P1-3：活跃端点响应式流（能力位变化即时刷新），实现抽到 ActiveEndpointFlow.kt。
    val activeEndpointFlow: Flow<RemoteEndpoint?> = activeEndpointFlow(settings.activeEndpointId, endpoints)

    /**
     * 当前会话已物化上下文的字符数（W7）。`feature-chat/ChatViewModel` 写、
     * `feature-settings/SettingsViewModel` 读 —— 两端分属不同 `feature-*` 且
     * `AGENTS.md` §四禁止 feature-* 互依，故经本进程级快照中转。
     * 详见 [SessionFootprintStore] 的语义边界。
     */
    val sessionFootprint: SessionFootprintStore = SessionFootprintStore()

    /** 当前会话身份（`conversation.json`）：conversationId 分历史，sandboxId 定工具根。 */
    val sessionStore: SessionStore = SessionStore(jsonFiles)

    val logs: AgentLogFileStore = AgentLogFileStore(File(dataDir, "logs"))

    /**
     * W99 诊断产物目录：`filesDir/harness/diagnostics/`。
     *
     * 与 `harness/logs/` **分开两棵子树**：前者是脱敏导出件（进 `file_paths.xml` 白名单），
     * 后者是原始账行（**不进**白名单）。路径只在这里拼一次，`file_paths.xml` 与
     * `DiagnosticsExporter` 都对齐本方法 —— 两处各写一份字面量会静默漂移。
     */
    fun diagnosticsDir(): File = File(dataDir, "diagnostics")

    /** run journal（R5/W61）：run 边界事件溯源，单一实例跨 runner 共享；落盘失败被吞。 */
    val runJournalFiles: FileRunJournalStore = FileRunJournalStore(File(dataDir, FileRunJournalStore.FILE_NAME))
    val runJournal: AgentRunJournal = AgentRunJournal(sink = { line -> runJournalFiles.append(line) })


    val runRecovery: RunRecoveryStore = RunRecoveryStore(runJournalFiles, runJournal)

    /** 冻结源：elapsedRealtime 含深度睡眠、uptime 不含 ⇒ 差值是冻结累计；每次 run 新建。 */
    private val frozenNanos: () -> Long = {
        // 两者均为开机累计量，FreezeClock 在 run 起点采样后相减即本 run 冻结增量。
        android.os.SystemClock.elapsedRealtimeNanos() -
            android.os.SystemClock.uptimeMillis() * com.rickeal.liquidharness.core.agent.journal.FreezeClock.NANOS_PER_MILLI
    }

    private val transport: HttpTransport = HttpTransport()

    /** 引擎侧在发请求那一刻现取密钥（`00-brief` A7），故这里只是端口的薄封装。 */
    private val secretProvider: SecretProvider = secrets.asSecretProvider()

    val probe: EndpointProbe = EndpointProbe(transport)

    /** 附件导入（W3 多模态）。解码在 IO 线程内，构造期零工作。 */
    val attachments: AttachmentImporter = AttachmentImporter(appContext)

    /**
     * 长期记忆。文件版（`memory.json`），与端点清单同一个 `dataDir`。
     *
     * 记忆正文在**每个 run 开始时快照一次**进 system（见 `ChatViewModel.runOnce`），
     * run 内不变 —— 这是 prompt cache 前缀稳定的前提。
     *
     * [memoryMutex] 同时传给全局实例与 per-session 的 md 视图实例：同一 `memory.json`
     * 被设置页（upsert/delete）与模型 memory_write 两条路径写，锁不共享会丢更新。
     */
    private val memoryMutex = kotlinx.coroutines.sync.Mutex()

    val memory: com.rickeal.liquidharness.core.agent.memory.MemoryStore =
        FileMemoryStore(jsonFiles, mutex = memoryMutex)

    /**
     * 技能目录。来源顺序 = 优先级：**用户目录在前**，内置 assets 在后。
     *
     * 先到先得意味着用户导入的同名技能会覆盖内置版（用户意图优先），
     * 而不是「内置受保护」—— 后者会让用户永远改不掉一个不合适的技能。
     */
    val skills: com.rickeal.liquidharness.core.agent.skill.SkillCatalog by lazy {
        val userDir = File(dataDir, "skills").apply { mkdirs() }
        com.rickeal.liquidharness.core.skills.SkillCatalogImpl(
            listOf(
                com.rickeal.liquidharness.core.skills.FileSkillSource(userDir),
                com.rickeal.liquidharness.core.skills.AssetSkillSource(appContext.assets),
            )
        )
    }

    /** MCP server 配置（不含明文 token）。 */
    val mcpServers: McpServerStore = McpServerStore(jsonFiles)

    /** MCP 工具装配器（传输层复用 `:core-net` 的连接池与代理配置）。 */
    val mcpTools: McpToolSources by lazy { McpToolSources(NetMcpTransport(transport)) }

    /**
     * 按端点造引擎。W1 只有 OpenAI 兼容族 —— 另外两族的 adapter 是 W2，
     * 现在放行会得到一个「能建端点但发不出请求」的假象，故 fail-fast。
     */
    fun engineFor(endpoint: RemoteEndpoint): RemoteLlmEngine {
        require(endpoint.kind == ProviderKind.OPENAI_COMPATIBLE) {
            "provider not supported in this build: " + endpoint.kind.name
        }
        return RemoteLlmEngine(
            endpoint = endpoint,
            adapter = OpenAiCompatibleAdapter(),
            transport = transport,
            secrets = secretProvider,
        )
    }

    /** 当前会话选中的沙箱（工具页 / 设置页 MCP 同步的无参入口读它）。 */
    @Volatile
    private var activeSandboxId: String = "default"

    /** per-session 工具根缓存：同 sid 复用、异 sid 隔离、sid 白名单 fail-closed。 */
    private val sessionRegistry = SessionRegistry(builder = { sandboxId -> buildTools(sandboxId) })

    /**
     * 按 sandboxId 装配工具面（内置 6 个 + 记忆 / 技能）。
     *
     * 沙箱根 = `sandboxes/<sid>/workspace`，记忆的 md 工作副本同在本沙箱内；**真值源仍是
     * 全局 `memory.json`**（跨会话长期记忆语义不变，见 [FileMemoryStore]），md 只是工作副本。
     *
     * ## 🔴 `getSystemService()` 绝不能出现在字段初始化期
     *
     * W78 P0：Service 字段初始化期调 `getSystemService()` 抛 NPE，而本类在
     * `Application.onCreate` 构造 ⇒ 启动即崩，三层闸门全绿也发现不了（没有判据在构造期跑）。
     * 故装配推迟到「第一次真要用某会话的工具」；`mkdirs()` 失败不抛（返回值忽略）——
     * 工具自己会给明确错误，比在 DI 装配期崩掉可诊断得多。
     */
    private fun buildTools(sandboxId: String): ToolRegistry {
        val workspace = sandboxFiles(sandboxId).file("workspace")
        workspace.mkdirs()
        val toolContext = ToolContext(
            sandboxDir = workspace,
            appContext = appContext,
            clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager,
        )
        // 注册结果在此处无处分支：内置路径恒 Ok，唯一可失败路径「跨来源同名覆盖」只存在于
        // `registerContributed`。显式丢弃而不是包一层假处理 —— 让返回值在这里被真正读过再放掉。
        return ToolRegistry().also { registry ->
            registerBuiltins(registry, toolContext)
            // W3 能力面：记忆三件套 / 技能两件套。随 APK 编译进来，故走 `register`。
            val sessionMemory = FileMemoryStore(
                jsonFiles,
                markdownFile = sandboxFiles(sandboxId).file("memory.md"),
                mutex = memoryMutex,
            )
            com.rickeal.liquidharness.core.agent.tool.tools.memoryTools(sessionMemory)
                .forEach { registry.register(it) }
            com.rickeal.liquidharness.core.agent.tool.tools.skillTools(skills)
                .forEach { registry.register(it) }
            // ⚠️ `speak` **默认不注册**（W3 真机实测后关闭）：某 OPPO 机型的默认 TTS
            // `com.iflytek.speechsuite` 会把工具协程挂住 40s+ 且点停止无法中断（阻塞调用
            // 不在挂起点上）—— 会挂死 run 的工具比没有更糟。实现与单测保留，换 TTS 正常的
            // 设备后取消下面注释即可启用（**能力缺口**，非「已支持」）。
            // com.rickeal.liquidharness.core.agent.tool.tools.speakTools(toolContext)
            //     .forEach { registry.register(it) }
        }
    }

    /**
     * 一次 run 的提示词上下文（记忆 + 技能一级披露）。
     *
     * W37 拆分：实现迁至 `PromptContextAssembler.kt`（G10 单文件上限），本方法保留为
     * 一行门面；语义、降级与取消纪律零变更。`PromptContext` 同文件迁为顶层类。
     */
    suspend fun promptContext(): PromptContext = assemblePromptContext()

    /**
     * 取 [sandboxId] 的工具注册表（**切会话即换根**，canonical #4）。
     *
     * 无参重载留给工具页与设置页的 MCP 同步（那两处的入参类型是 `() -> ToolRegistry`）：
     * 返回「最近一次会话层选中的根」，会话层首次调用前是 `sandboxes/default`。
     *
     * 首次求值某 sid 会做 `mkdirs()` + `getSystemService()`（阻塞），调用方应在 IO 线程 ——
     * 会话层的 MCP 同步发生在 `viewModelScope` 首帧，这是已知的冷启动抖动点
     * （登记在 `docs/notes/w3-provider-matrix.md`）。
     */
    fun toolRegistry(sandboxId: String): ToolRegistry =
        sessionRegistry.forSession(sandboxId).also { activeSandboxId = sandboxId }

    /** 见上一条：无参 = 「当前会话」的那个根（工具页 / 设置页用）。 */
    fun toolRegistry(): ToolRegistry = toolRegistry(activeSandboxId)

    /**
     * 内核门面：按 endpointId + sandboxId 缓存，配置指纹变了就重建（[RunnerCache]）。
     * 缓存是互斥语义的前提（`runMutex` 在实例里，每次 new 等于每次换锁）。
     *
     * `supportsTools=false` 的端点给**空注册表**而非 null：否则模型调一个协议层发不出去
     * 的工具，用户看到「反复说要用工具但什么都没发生」。空注册表 = 工具面不存在。
     *
     * `suspend`（W2 外审 §四.1）：首次装配 [buildTools] 会 `mkdirs()` + `getSystemService()`
     * （阻塞），旧普通函数在 `viewModelScope` 首帧主线程做磁盘 IO ⇒ 掉帧。整段包进
     * `withContext(IO)`，`getOrBuild` 构造 lambda 里的 [AgentRunner] 也一起在 IO 段。
     * 构造期仍不碰系统服务（W78 纪律不变），变的只是首帧落在哪个线程。
     */
    private val runners = RunnerCache<AgentRunner>()

    /**
     * 取本端点可用的 runner。
     *
     * **每次调用都现读一次窗口档位**并把它算进缓存键：用户改「上下文窗口」之后，
     * 下一次 run 就拿到新预算（W4-07 的缺陷正是「不换端点不重启就永远不生效」）。
     *
     * ⚠️ 这不是热更新：policy 依旧是 run 级快照，在途 run 手里那份 [AgentPolicy]
     * 不会被改写 —— 一次 run 中途改预算会让「这一轮压不压缩」在轮与轮之间跳变，
     * 那是最难排查的一类不一致。这里保证的只是「下一次 run 用新值」。
     */
    suspend fun agentRunnerFor(endpoint: RemoteEndpoint, sandboxId: String): AgentRunner = withContext(Dispatchers.IO) {
        val windowCap = settings.maxContextTokens.first()
        // 自动压缩开关（W6 调试项）：它此前是 `AgentPolicy.compressContext` 的**零写入点**
        // 声明 —— 一旦有人接进设置页并默认关，全部压缩会静默消失且无任何日志。现在它
        // 有真实写入点，且必须进 `RunnerKey`（否则改了不生效，与 W4-07 同型）。
        val compress = settings.compressContext.first()
        // keepWhile：**在途 run 未结束就绝不换实例**。换掉等于换掉 `runMutex` ——
        // 新实例的锁是空闲的，此时再发一次就是两条并发 run 写同一份历史。
        // 新配置不会丢，只是推迟到这一轮跑完后的下一次取用才生效。
        runners.getOrBuild(
            // sandboxId 进键（C2a）：切会话必须换 runner，否则工具面还指着旧沙箱根。
            RunnerKey(endpoint, windowCap, compress, sandboxId),
            keepWhile = { it.isBusy },
        ) {
            AgentRunner(
                engine = RemoteEngineBridge(engineFor(endpoint)),
                tools = if (endpoint.supportsTools) toolRegistry(sandboxId) else ToolRegistry(),
                policy = AgentPolicy(maxContextTokens = windowCap, compressContext = compress),
                journal = runJournal,
                newFreezeClock = { FreezeClock(frozenNanos = frozenNanos) },
            )
        }
    }

    suspend fun activeEndpoint(): RemoteEndpoint? {
        val id = settings.activeEndpointId.first() ?: return null
        return endpoints.get(id)
    }

    /**
     * 保存端点 + 密钥，并保证「首次保存的端点自动成为活跃端点」。
     *
     * 顺序是有讲究的：**先判 URL → 再落密钥 → 最后写清单**。
     * - 先判 URL：不安全的目标不许进清单（否则它会成为「已保存但一发请求就被拦」的僵尸端点）；
     * - 密钥写失败必须抛错：Keystore 异常时静默返回会让用户以为 key 存上了，
     *   之后每次请求都 401，排查方向完全错（`04-risk-register.md` R11）；
     * - 写成功但**解不开**（`hasUsable=false`）同样抛错，且**不回滚密文**：
     *   删掉会丢失「为什么解不开」的现场（Keystore 被清 / 密文被截断 / 换机恢复），
     *   而下次保存会原地覆盖。保留一份不可用密文的风险，低于失去唯一的诊断线索。
     * - 清单最后写：`hasSecret` 要按**写完之后**的真实状态回写，否则列表页的
     *   「已保存密钥」标记永远是 false（旧实现的缺陷）。
     *
     * ## `hasSecret` 用 `hasUsable` 而不是 `hasFile`（W2 外审 §四.1）
     *
     * `hasFile` 只判文件存在：写盘成功但**用当前 Keystore 解不开**时它会返回 true，
     * 于是清单写 `hasSecret=true`、UI 显示「已配置」，而每次请求必然 401。
     * 这里改成写完立刻真解密一次：
     * - 解不开 ⇒ 抛 [EndpointSaveError.SECRET_WRITE_FAILED]（「写了但用不了」必须说出来，
     *   比静默 hasSecret=true 诚实）；
     * - 解得开 ⇒ `hasSecret=true`，与「发请求时真的能取到密钥」同源。
     */
    suspend fun saveEndpoint(endpoint: RemoteEndpoint, apiKey: String?): List<RemoteEndpoint> {
        val safeUrl = try {
            UrlGuard.requireAllowed(endpoint.baseUrl, endpoint.allowPrivateNetwork)
        } catch (e: UnsafeUrlException) {
            // 只把原因码带出去，不把 core-net 的类型泄漏到 UI 层。
            throw EndpointSaveException(EndpointSaveError.UNSAFE_URL, e.message ?: e.reason.name)
        }
        val normalized = endpoint.copy(baseUrl = safeUrl)

        val hasSecret = withContext(Dispatchers.IO) {
            if (apiKey != null && !secrets.write(normalized.id, apiKey)) {
                throw EndpointSaveException(
                    EndpointSaveError.SECRET_WRITE_FAILED,
                    "failed to persist api key",
                )
            }
            val usable = secrets.hasUsable(normalized.id)
            // 写成功却解不开 = Keystore 刚换过密钥 / 密文被截断。此时回写 hasSecret=true
            // 会制造「显示已配置但请求 401」的假象（R11 的触发信号）。
            if (apiKey != null && !usable) {
                throw EndpointSaveException(
                    EndpointSaveError.SECRET_WRITE_FAILED,
                    "api key written but cannot be decrypted",
                )
            }
            usable
        }

        val saved = endpoints.upsert(normalized.copy(hasSecret = hasSecret))
        // 配置变了 ⇒ 旧 runner 的引擎还指着旧 baseUrl / modelId，必须失效重建。
        // 放在 upsert 之后：保存失败时不该丢掉仍与磁盘一致的那个实例。
        //
        // ⚠️ 必须走 removeIfIdle 而不是 remove（W6 / P2）：无条件 remove 之后下一次
        // getOrBuild 必然重建实例，而重建会换掉 `runMutex` —— 旧实例正跑着一条 run 时，
        // 新实例的锁是空闲的 ⇒ 再发一次就是两条并发 run 写同一份历史。
        // 忙的时候推迟失效：新配置晚一轮生效，好过并发写同一份状态。
        runners.removeIfIdle(normalized.id) { it.isBusy }
        if (settings.activeEndpointId.first() == null) {
            settings.setActiveEndpointId(normalized.id)
        }
        return saved
    }

    /**
     * 把真实运行学到的窗口写回端点（W5-02 的学习式写回终点）。
     *
     * ## 传递链（不新增任何模块边）
     *
     * `OpenAiCompatibleAdapter` 解析 400 的 `maximum context length is N`
     * → `GenerationEvent.Failed.contextLimitHint` → `RunState`
     * → `AgentEvent.Failed.contextLimitHint` → 宿主（`ChatViewModel` 的 run 收尾）
     * → **本方法** → `EndpointStore` → `endpoints.json`。
     *
     * ## 为什么不做「探窗口」请求
     *
     * 要探就必须故意发一个超窗请求（1M ≈ 115 s + 一次计费，免费池上还会撞 429）。
     * 「从真实 400 学习」是唯一可接受的通道，所以本方法只在**真的失败过**之后被调用。
     *
     * ## 为什么要顺手失效 runner 缓存
     *
     * `verifiedContextLength` 参与预算算式，而 runner 的缓存键含整个 endpoint
     * ⇒ 下一次 `agentRunnerFor` 本来就会重建。这里显式失效只是让「值已落盘」与
     * 「缓存已清」同一时刻发生；忙的时候照样推迟（`removeIfIdle`）。
     *
     * @param verified 服务端回报的真实窗口。`<= 0` 一律忽略（网关噪声不许写进预算）。
     */
    suspend fun recordContextLimit(endpointId: String, verified: Int) {
        val updated = endpoints.recordVerifiedContextLength(endpointId, verified) ?: return
        val applied = updated.firstOrNull { it.id == endpointId }?.verifiedContextLength
        com.rickeal.liquidharness.core.agent.log.AgentLogStore.info(
            "context_limit_learned endpoint=" + endpointId + " verified=" + applied
        )
        runners.removeIfIdle(endpointId) { it.isBusy }
    }

    /** 删端点必须**同时删密钥**：否则 Keystore 里留下一份无主密钥（`01-architecture` §十一）。 */
    suspend fun deleteEndpoint(id: String): List<RemoteEndpoint> {
        val remaining = endpoints.remove(id)
        withContext(Dispatchers.IO) { secrets.remove(id) }
        runners.remove(id)
        if (settings.activeEndpointId.first() == id) {
            settings.setActiveEndpointId(remaining.firstOrNull()?.id)
        }
        return remaining
    }
}

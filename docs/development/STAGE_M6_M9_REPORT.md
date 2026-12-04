# SmartQA 阶段性开发报告（M6–M9）

- 分支：`qt`
- 时间：2026-12-04
- 本轮范围：**只做非真实 API 的工作**。`LLM_ENABLED=false`、`LLM_ADAPTER=disabled`，
  未配置任何真实 Key，未向阿里云发起任何网络请求。
- 结论：多轮上下文已真正进入模型请求（不再只是会话管理层自娱自乐）；
  问答链路 8 条分支全部钉死；前端补齐多轮会话页并完成分包；
  安全与并发回归中发现并修复 1 个真实缺陷（并发重复提交死锁）。

## 一、基线与提交

基线提交（已核实全部存在）：`1063e9f`、`d7f3144`、`2a8fee0`、`9350086`、`509f866`、
`629709e`、`4078895`、`790483d`。

本轮提交：

| 提交 | 内容 |
|---|---|
| `bee92f7` | feat(M6)：结构化历史上下文进入模型请求 |
| `1434fe9` | test(M7)：8 条问答链路分支回归 |
| `a585f33` | feat(M8)：小程序多轮会话页 + Web 分包 |
| `9e61f49` | fix(M9)：并发重复提交回放胜者结果 |
| 本文档提交 | docs(M10)：报告 / API / 部署文档 |

## 二、M6：多轮上下文与模型整合

### 2.1 问题定位

M2 已把会话、消息、证据落库，`ContextResolver` 也做了指代消解，但 `ModelRequest`
只有 `question + systemInstruction + evidence` 三个字段——**历史一条都没传给模型**。
后果是：模型看不到「他」指的是谁，只能依赖上游把问题改写对；一旦改写没命中，
生成分支就失去上下文，且没有任何机制约束「历史不能被当成知识」。

### 2.2 设计

新增三层，职责严格分离：

| 组件 | 职责 | 不做什么 |
|---|---|---|
| `ConversationContextBuilder` | 把落库消息裁剪成「可安全送模型」的窗口 | 不做语义改写、不读库 |
| `ModelRequest.history` | 结构化承载历史（`role + content`） | 不合并进 evidence，不进允许引用集合 |
| `QaService#ask(request, user, history)` | 历史只影响生成提示词 | 不影响检索、证据门禁与分支判定 |

关键约束：

1. **只取当前会话、当前代次**：窗口由 `SessionService.prepare` 按
   `session_id + context_epoch` 查好后再裁剪，重置后的旧消息根本不会进入窗口。
2. **只取成功轮次，且成对取**：`status=SUCCESS` 且有正文才算可用回答；没有可用回答的那一轮，
   连提问一起丢弃。避免把「抱歉，知识库没有…」当成模型已知结论喂回去。
3. **三重预算**：3 轮 / 800 字 / 单条 240 字（可配 `qa.context.*`），从最近往前取，
   超预算先截断回答、再整轮丢弃，窗口永远从「用户提问」开始。
4. **历史里的证据编号一律抹掉**：历史回答中出现的 `EV-xxx` 替换为 `[历史来源已移除]`。
   理由很实际——本轮 `allowedEvidenceIds` 只含本轮证据，模型若复述旧编号必然被判伪造引用；
   与其让校验兜底，不如在入口消除诱因。
5. **历史不进证据**：`evidence` 与 `allowedEvidenceIds` 只来自本轮检索结果，
   所以历史中的任何来源都无法被合法引用。
6. **冲突以证据为准**：有历史时追加 `HISTORY_INSTRUCTION`，明确「历史只用于理解指代、
   不是知识来源、与证据冲突时以证据为准、证据不足时必须说无法确定」。
7. **旧接口零变更**：`ModelRequest` 保留 6 参构造器（历史为空），
   `QaService.ask(request, userId)` 等价于空历史，单轮提示词与 M5 逐字一致。
8. **不同用户/会话严格隔离**：窗口的输入永远来自 `SessionService.prepare`，
   它先做 `owner_id` 校验，跨用户直接 403。

### 2.3 逐条对照任务书 12 项要求

| # | 要求 | 落地方式 | 验证 |
|---|---|---|---|
| 1 | 检查现有实现 | 读完 `SessionService` / `QaService` / `ModelRequest` / `ModelClient` | — |
| 2 | 增加结构化历史（不破坏接口） | `ModelRequest` 新构造器 + 旧构造器委托 | `QaServiceGenerationTest` 15 项全过 |
| 3 | system / user / assistant | `ConversationRole` 三值，协议名小写映射 | `AliyunChatRequestHistoryTest` |
| 4 | 区分当前问题/历史/证据 | 三者分字段；适配器里各自成条 | 同上（消息顺序断言） |
| 5 | 历史只辅助理解 | `HISTORY_INSTRUCTION` 第 1、2 条 | `QaServiceHistoryTest` |
| 6 | 事实回答依据本轮证据 | 门禁与检索完全不看历史 | `noEvidenceNeverCallsModelEvenWithHistory` |
| 7 | 不得把历史错误回答当知识 | 历史不入 evidence/允许引用集合；`HISTORY_AS_KNOWLEDGE` 场景必被拒 | `historyCannotBecomeKnowledge` |
| 8 | 最大轮数与长度限制 | `qa.context.max-turns/max-chars/max-message-chars`，含硬上限收敛 | `ConversationContextBuilderTest` |
| 9 | 截断与安全处理 | 抹证据编号、压缩空白、去控制字符、截断标记 | 同上 + `AliyunChatRequestHistoryTest` |
| 10 | 用户/会话隔离 | `prepare` 先校验归属；窗口只读本会话 | `usersDoNotShareHistory` / `newSessionDoesNotInherit` |
| 11 | 重置后不用旧上下文 | `context_epoch` 过滤 | `resetDropsContextButKeepsHistory` |
| 12 | 旧单轮接口兼容 | 旧签名保留；无历史时系统指令逐字一致 | `noHistoryKeepsSingleTurnPrompt` |

### 2.4 重点场景验证（真实 MySQL + 真实 Neo4j）

`MultiTurnContextIntegrationTest`（7 项）：

- 三轮链：`张三是谁` → `他的职称是什么`（改写为「张三的职称是什么」，答「教授」）
  → `他属于哪个学院`（改写为「张三属于哪个学院」，答「计算机学院」）；
  6 条消息全部落库，逐轮可追溯。
- 新会话不继承：同一用户第二个会话第一轮窗口为空；无上下文时「他是什么职称」不被改写且拒答。
- 跨用户：他人会话的历史读取与上下文获取均为 403。
- 重置：窗口立即为空，但历史消息仍保留 4 条。
- 长历史：连续 6 轮后窗口仍只有最近 3 轮（6 条），总字数 ≤ 800。
- 无证据不编造：上一轮答过职称，这一轮问工资 → 仍 `INSUFFICIENT`，正文不含「教授/计算机学院」。

## 三、M7：整体问答链路

`QaChainBranchRegressionTest`（8 项）把需求第三节的 8 条路径各钉一条断言：

| # | 路径 | 断言要点 |
|---|---|---|
| 1 | FAQ 直答 | `DIRECT`，模型一次不调 |
| 2 | 模板直答 | `DIRECT`，答案即模板答案 |
| 3 | 图谱直答 | `DIRECT`，答案即三元组拼句 |
| 4 | 证据充分 | `GENERATED`，返回证据 = 模型真实引用的证据 |
| 5 | 证据不足 | `INSUFFICIENT` + `INSUFFICIENT_EVIDENCE`，模型一次不调 |
| 6 | 模型不可用 | `FALLBACK` + `degraded=true` + 固定前缀，绝不标 `GENERATED` |
| 7 | 伪造引用 | 整条拒绝，伪造 ID 不出现在响应；有真实证据时回退原文 |
| 8 | 历史与证据冲突 | 回答只含本轮证据结论（教授），不含历史结论（副教授） |

**没有为了让测试通过而修改任何已验收的业务规则。**

## 四、M8：前端与接口

### 4.1 检查结论（先说明事实）

- Web 端是**管理员控制台**（用户/管理员/实体/关系/问题/模板/反馈/日志/图谱），
  没有终端用户问答界面；`/qa/**` 在 `SecurityConfig` 中只对 `ROLE_WECHAT_USER` 开放。
- 小程序端原有首页走的是**旧接口** `/apart` + `/add_chatting`，没有使用 M2 的会话 API。
- 因此「Web 侧多轮会话 UI」不是遗漏，而是**权限模型的必然结果**：
  要让管理员也能问答，必须放宽 `/qa/**` 的角色白名单，这属于修改已验收的安全规则，
  本轮**没有做**。多轮会话能力由小程序承载。

### 4.2 小程序新增多轮会话页

`pages/chat/chat`（新增，未改动任何既有页面逻辑）：

- 会话：创建、下拉切换、关闭；
- 历史：`/qa/session/{id}/messages`，逐条展示问题、改写后问题、回答、状态；
- 来源：每条回答可展开「查看来源（N）」，展示 `sourceType / evidenceId / content / sourceId`；
- 上下文重置：带确认弹窗，提示「历史仍保留」；
- 降级与错误：`degraded` 显示黄色提示，`INSUFFICIENT` / `ERROR` 显示对应文案，
  `LLM_DISABLED` / `LLM_CALL_FAILED` / `LLM_OUTPUT_REJECTED` 有专门文案；
- 鉴权：全部请求走 `utils/request.js`，自动带 `Authorization: Bearer`，
  401 统一清理登录态回登录页，403 明确提示；
- 入口：个人中心新增「多轮智能问答」，`app.json` 注册页面。

### 4.3 Web 分包

| 指标 | 优化前 | 优化后 |
|---|---|---|
| 业务入口 `index` | 1,215.98 KB | **10.02 KB** |
| `vendor-element` | （含在 index 内） | 788.90 KB |
| `vendor-vis` | 621.64 KB（随业务 chunk） | 621.64 KB，**按需下载** |
| `vendor-vue` | （含在 index 内） | 154.14 KB |
| `vendor`（axios/qs 等） | （含在 index 内） | 264.55 KB |

做法：`manualChunks` 按第三方库分包（长期缓存）+ `GraphView` 改 `defineAsyncComponent`
（vis-network 只在打开图谱类页面时下载）。首屏 JS 从约 1.8 MB 降到约 1.2 MB。

**如实说明**：`vendor-element`（788.90 KB）仍超过 500 KB。实测把 Element Plus 改成
逐组件注册后体积几乎无变化（787.22 KB）——它的 ESM 入口保留副作用，tree-shaking 收益接近 0；
同时逐组件注册必须自己补 `$message/$confirm/$alert` 全局方法，回归风险明显。
因此**没有**做这个改动，而是把告警阈值设为 800 KB，让告警重新对业务代码膨胀敏感。
若后续要真正压下来，需要引入 `unplugin-vue-components` 做编译期按需，属于独立任务。

## 五、M9：安全与并发

### 5.1 鉴权（真实 HTTP 端到端）

`ApiSecurityIntegrationTest` 9/9 通过：401（未登录读/写管理接口）、错误密码 401、
BCrypt 登录签发真实 JWT、超管 200、普通管理员越权 403、小程序用户访问管理接口 403、
小程序用户读他人数据 403、篡改令牌 401。

测试账号按 M5 的隔离原则处理：新建 `it_super` / `it_admin` / `13900000001` 三个专用账号，
口令**运行时随机生成**并用 BCrypt 落库，明文只写进 `backend/target/it-accounts.properties`
（构建目录，不入库）。SQL 只做 `INSERT ... ON DUPLICATE KEY UPDATE`，**不删除任何既有数据**。

### 5.2 并发重复提交：发现并修复真实缺陷

`SessionConcurrencyIntegrationTest` 首次运行即失败：

```
org.springframework.dao.DeadlockLoserDataAccessException:
MySQLTransactionRollbackException: Deadlock found when trying to get lock
```

根因：两个请求带同一 `requestId` 同时进入 `SessionService.record`，
`qa_message` 的唯一索引 `(session_id, request_id, role)` 与 `qa_session` 的乐观锁更新
形成锁环——一个事务等唯一索引、另一个等行锁，MySQL 判定死锁并回滚其中一个。
`record` 只捕获了 `DuplicateKeyException`，死锁异常直接冒泡成 500。

修复（`9e61f49`）：

- 新增 `SessionService.replayIfRecorded`：先看这一轮是否已被保存；
- `ConversationService.persist`：捕获 `DataAccessException` → 回放已保存结果；
  没有可回放结果时重试 1 次；仍失败则**如实**在 `message` 中说明「未写入历史」，
  不伪装成已保存。
- 连续 3 次重复运行并发用例均通过；库里始终只有 1 条 USER + 1 条 ASSISTANT。

### 5.3 迁移校验

`SchemaMigrationIntegrationTest`（5 项）连真实库断言：4 张新表存在、
唯一索引 `uk_qa_message_request (session_id, request_id, role)` 存在、
`context_epoch` 列存在、外键 `fk_qa_session_owner` 为 `RESTRICT`，
并静态检查迁移脚本**不含** `DROP TABLE / TRUNCATE / DELETE FROM` 与对既有业务表的 `ALTER`。

## 六、测试结果

命令：

```bash
cd backend
mvn -o test      # 需先加载 .env 与测试账号环境变量，见部署文档
```

| 指标 | 数值 |
|---|---|
| 用例总数 | **278** |
| 失败 | **0** |
| 错误 | **0** |
| 跳过 | **2**（均为设计内） |

跳过原因逐项说明：

| 用例 | 原因 | 是否应修 |
|---|---|---|
| `RagRecallEvaluationTest` | 需显式 `SMARTQA_RAG_EVAL=true` 才跑，会打真实召回集 | 否，设计内开关 |
| `ImportPathGuardTest.rejectsSymlinkEscapingBase` | 当前 Windows 未开启开发者模式，无法创建符号链接 | 否，环境限制；逻辑由同类的其它 13 项覆盖 |

关键测试类：

| 测试类 | 数量 | 环境 |
|---|---|---|
| `ApiSecurityIntegrationTest` | 9 | 真实 HTTP + MySQL |
| `GraphEvidenceRealNeo4jTest` | 6 | 真实 Neo4j（嵌入式实例） |
| `MultiTurnContextIntegrationTest` | 7 | 真实 MySQL + Neo4j |
| `SessionConversationIntegrationTest` | 8 | 真实 MySQL + Neo4j |
| `SessionConcurrencyIntegrationTest` | 2 | 真实 MySQL（并发） |
| `SchemaMigrationIntegrationTest` | 5 | 真实 MySQL |
| `QaChainBranchRegressionTest` | 8 | Mock 模型 |
| `QaServiceHistoryTest` | 5 | Mock 模型 |
| `ConversationContextBuilderTest` | 10 | 纯单元 |
| `AliyunChatRequestHistoryTest` | 6 | 纯单元 |

`mvn -o package` 成功，产物 `target/springboot-0.0.1-SNAPSHOT.jar`（49.7 MB），
已确认包含 `ConversationContextBuilder` / `ConversationMessage`。

前端：`npm run build` 成功，无 chunk 体积告警。

## 七、明确未做的事（不要误读为已完成）

1. **真实阿里云 API 未接入**。所有模型相关测试使用 Mock 或本地 HTTP 桩；
   报告中的 `modelMode=MOCK` 就是 Mock，不代表真实模型输出质量。
   进入真实 API 阶段的门槛：配置 `LLM_BASE_URL / LLM_MODEL / LLM_API_KEY` 并显式
   `LLM_ENABLED=true`、`LLM_ADAPTER=aliyun`。
2. **Web 端没有问答界面**，原因是 `/qa/**` 仅对小程序用户开放；如需支持管理员问答，
   要先改安全规则（属于功能+安全评审，不在本轮）。
3. **Element Plus 体积未真正压下来**（见 4.3 的实测与取舍）。
4. **小程序新页面未在微信开发者工具中真机预览**：本轮只保证代码、注册、接口契约正确，
   UI 视觉与交互需在开发者工具中人工过一遍。
5. `vendor-vis` 仍是 621.64 KB，只是不再进入首屏。

## 八、给下一阶段的建议

1. 先在本地小流量验证真实模型：`temperature`、超时、重试、引用 JSON 解析稳定性；
2. 真实模型接入后重跑 `QaChainBranchRegressionTest`——尤其第 7、8 项，
   真实模型比 Mock 更容易「挂着来源说别的事实」；
3. 观察 `model_call_event` 的成功率/延迟分布，再决定 `qa.context.max-turns` 是否需要收紧；
4. Element Plus 按需引入单独排期，用 `unplugin-vue-components` 做，附回归清单。

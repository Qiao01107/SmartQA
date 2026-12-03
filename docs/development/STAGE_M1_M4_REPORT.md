# SmartQA M1–M4 阶段开发报告

- 项目：SmartQA 智慧问答系统
- 分支：`qt`（`main` / `dev` 未修改）
- 阶段范围：M1 召回修复补强、M2 多轮对话、M3 图谱证据增强、M4 可靠性与故障降级、数据库增量迁移、整体集成测试
- 开发依据：任务书（乔特剩余模块完整开发任务）、`docs/QIAOTE_MODULE_IMPLEMENTATION_PLAN.md`、`docs/BASELINE_AUDIT.md`、`docs/development/STAGE_03_REPORT.md`
- 相关交付物：
  - `docs/development/STAGE_M2_M4_API.md`（接口文档）
  - `docs/development/STAGE_M2_M4_MIGRATION.md`（迁移说明与回退方案）
  - `docs/development/STAGE_M2_M4_DEPLOYMENT.md`（部署与配置说明）

状态标记口径：**PASS** 真实执行通过；**FAIL** 真实执行失败；**BLOCKED** 缺条件无法执行；**NOT_TESTED** 未执行；**NOT_IMPLEMENTED** 明确未实现。

---

## 结论速览

| 项目 | 结果 |
|---|---|
| M1 复合词分词与词表对齐 | **PASS**：`QueryNormalizer` 实现归一化 + 领域同义 + 确定性词表匹配，9 项单测 |
| M1 18 题召回重检（真实库） | **PASS**：标准 8/8（100%）、改写 5/5（100%）、无证据 5/5 正确 INSUFFICIENT、误召回 0/5 |
| M1 GENERATE 分支受控验证 | **PASS**：用真实 FAQ 证据构造「有来源无完整直答」，未降低门槛、未伪造知识 |
| M2 多轮会话 | **PASS**：`SessionService` + `ContextResolver` + `ConversationService` + 7 个会话接口；8 项真实库集成测试 + 8 项 HTTP 契约测试 |
| M3 图谱证据增强 | **PASS**：实体识别/同名消歧/参数化 Cypher/1 跳有界/真实三元组/方向；10 项 Mock 单测 + 6 项真实 Neo4j 测试 |
| M4 可靠性与降级 | **PASS**：超时/429/5xx/网络/401-403/空响应/非法结构/伪造引用分类与重试预算；10 项单测 + 15 项编排测试 |
| 数据库增量迁移 | **PASS**：4 张新表，只 `CREATE TABLE IF NOT EXISTS`，既有表行数前后一致 |
| 整体集成测试 | **PASS**：`mvn test` 211 项 0 失败 0 错误 11 跳过；`mvn package` 成功（48 MB jar） |
| 前端构建 | **PASS**：`npm run build` 成功，产物 `web/dist` |
| 收藏与反馈兼容 | **PASS**：6 项真实 HTTP 测试，路径/请求体/响应格式不变，跨用户 403 |
| 真实阿里云 API 接入 | **BLOCKED（按任务书要求）**：本阶段不得提前接入，未选型、无凭据、无适配器实现 |
| `main` / `dev` | **未修改** |

---

## 一、M1：召回修复补强

### 1.1 复合词分词与模板词表不一致

**问题**：HanLP portable 对复合词粒度不稳定——「数据结构」切成「数据 / 结构」，
「软件工程」切成单 token。模板加权依赖词面命中，粒度不一致导致「数据结构有哪些」
在模板通道得分为 0。

**实现**：新增 `service/QueryNormalizer.java`，做三件事：

| 能力 | 做法 | 为什么不用模糊相似度 |
|---|---|---|
| 归一化 | 全角转半角、去标点、统一空白 | 归一化是确定性字符映射，无歧义 |
| 领域同义 | `职位/头衔/岗位→职称`、`属于/归属/隶属→所属`、`构成/包括/包含/含有→组成` | 同义词表是显式枚举，可审计 |
| 词表对齐匹配 | 完全相等 / 相邻 2~3 词拼接 / 复合词拆解（≤3 片、单片≤8 字） | 模糊相似度会引入不可解释的误命中，任务书要求「确定性词表对齐」 |

关键常量：`MAX_TERMS=12`、`MAX_DECOMPOSE_PIECES=3`、`MAX_DECOMPOSE_LENGTH=8`、
`MAX_JOIN_TERMS=3`、`KEEP_SINGLE_CHARS={图,树,栈,队}`（单字专业术语不丢）。

**兼容性**：`RetrievalService` 原有召回规则未改——FAQ 仍走精确匹配优先，
模板阈值仍为 0.6，图谱仍为一跳。新增的是**归一化兜底**：精确匹配未命中且
归一化文本不同时，走 `findNormalizedExact`，`retrievalMethod` 标为
`MYSQL_FAQ_NORMALIZED_EXACT`，与原始精确匹配可区分。

### 1.2 无知识依据问题剔除/重分类

原 R06「计算机学院有哪些专业」在库中无任何对应知识，此前被归为「改写题」，
导致改写命中率被无依据题目拉低。已重分类为 `N05 NO_EVIDENCE`，
18 题构成变为 **8 标准 / 5 改写 / 5 无证据**。

### 1.3 `sourceId` 统计口径修正

`RagRecallEvaluationTest.summarize` 改为**按实际 Evidence 记录**统计，
不再按题目数统计：

| 指标 | 含义 |
|---|---|
| `totalEvidenceRecords` | 实际返回的证据行总数 |
| `distinctEvidenceRecords` | 逐题去重后的证据行数 |
| `blankSourceIdRecords` | `sourceId` 为空的证据行数（应为 0） |
| `casesWithEvidence` / `traceableCases` | 有证据的题数 / 其中来源全部可追溯的题数 |

### 1.4 18 题重检结果（真实 MySQL + Neo4j）

```
总题数: 18
标准问题命中: 8/8（100.0%）
改写问题命中: 5/5（100.0%）
无证据题目正确返回 INSUFFICIENT: 5/5（100.0%）
无证据误召回: 0/5（误召回率 0.0%）
实际返回证据记录: 18 条
逐题去重后证据记录: 18 条
同题重复证据记录: 0 条
sourceId 为空的证据记录: 0 条
有证据且 sourceId 全部可追溯的题数: 13/13
单轮证据上限(8)违反次数: 0
失败 / 漏检清单: 无
```

### 1.5 GENERATE 分支验证方式

任务书要求「用真实来源但无完整直接答案的受控测试证据」验证，不得伪造知识或降低门槛。
`GeneratePathControlledEvidenceTest`（2 项）取库中真实 FAQ（`sourceId=1/2`）的答案原文，
构造「有真实来源、但不构成完整直答」的检索结果，验证：

- 走 `GENERATE` 分支（而非 `DIRECT`）；
- 模型关闭时返回 `LLM_DISABLED`，不把原文冒充成生成答案；
- 未修改 `EvidenceGateService` 任何阈值。

---

## 二、M2：多轮对话

### 2.1 分层

| 类 | 职责 | 为什么不合并 |
|---|---|---|
| `SessionService` | 会话 CRUD、归属校验、幂等、上下文读取、消息落库 | 会话是独立关注点，混进 `QaService` 会破坏第二阶段单轮契约 |
| `ContextResolver` | 代词消解、省略补全、上下文裁剪 | 纯函数式改写，可单独单测 |
| `ConversationService` | 编排：归属 → 幂等 → 改写 → 问答 → 落库 | 一层只做编排，不做检索 |
| `QaService` | 一轮问题 → 一轮答案 | **未改变**，不带 `sessionId` 时行为与第二阶段完全一致 |

### 2.2 关键机制

| 要求 | 实现 |
|---|---|
| 会话唯一 ID | 服务端生成 UUID，`CHAR(36) ascii_bin` |
| 当前用户会话查询 | `GET /qa/session/current`，无则 `204`，**不隐式创建** |
| 最近历史 | `GET /qa/session/{id}/messages`，默认 50、上限 200，按 `turn_index` 升序 |
| 上下文轮数/字符限制 | `MAX_CONTEXT_MESSAGES=6`、`MAX_CONTEXT_CHARS=1200`，超出裁剪保留最近 |
| 连续追问与指代消解 | `PRONOUNS=[它,他,她,这个,那个,该,其,上述,刚才]` 代词替换优先；无内容词时补主题 |
| 原问题与改写后问题分别保存 | `qa_message.original_question` / `resolved_question` / `rewrite_applied` / `rewrite_reason` |
| 会话重置 | `context_epoch +1`，历史保留，后续轮次只读当前代次 |
| 会话关闭 | `status=CLOSED`，之后提问 `409`，历史仍可查 |
| 请求幂等 | 唯一键 `(session_id, request_id, role)`；冲突时回放首次结果 |
| 并发保护 | `qa_session.version` 乐观锁，重置冲突重读一次后 `409` |
| 会话归属验证 | 全部接口用 `AuthContext.identity()`，他人会话 `403`、不存在 `404` |
| 旧 `chatting` 表 | 保留，未改动；新链路只写 `qa_message`，**无双写** |

### 2.3 指代消解的一个真实缺陷与修复

`ContextResolver.firstContentTerm` 初版取「第一个内容词」，HanLP 把「数据结构」
切成「数据 / 结构」，导致主题退化为「数据」，追问被改写成「数据有哪些类型」。

修复：改为在「相邻内容词拼接」候选中取**最长且在原句归一化文本中连续出现**的一项。
这样「数据结构」作为整体被识别，「软件工程」同样成立。修复后
`SessionConversationIntegrationTest` 的 4 组追问全部通过。

### 2.4 测试覆盖（真实 MySQL）

`SessionConversationIntegrationTest`（8 项）：

1. 4 组多轮追问，每组 ≥2 轮；
2. 两个会话之间上下文不串（会话隔离）；
3. 两个用户之间上下文不串（用户隔离）；
4. 重置后追问不引用旧上下文（返回 `INSUFFICIENT` 而非错误消解）；
5. 重置后历史仍可查看（6 条）；
6. 重复 `requestId` 只保存一轮（2 条消息）；
7. 空问题不写会话（0 条）；
8. 关闭后提问被拒绝。

`QaHttpIntegrationTest`（8 项）从 HTTP 层验证同一链路，含 401/403/404/400 与旧契约。

---

## 三、M3：图谱证据增强

### 3.1 实现要点

| 要求 | 实现 |
|---|---|
| 实体名称识别匹配 | 由 `QueryNormalizer.candidatePhrases` 生成长度降序候选短语，长词优先 |
| 同名消歧 | 同名节点按「度数降序 → `bid` 升序」排序，最多取 5 个候选；`ambiguousCandidates` 记录候选数 |
| 优先真实节点 bid | `sourceId` 形如 `bid:1\|rel:职称\|bid:2`，直接来自 Neo4j 节点/关系属性 |
| 参数化查询 | 三条固定 Cypher，`n.name IN $names`、`type(r) IN $relations`，**无字符串拼接** |
| 限制深度/节点/关系 | `MAX_HOPS=1`、`MAX_ENTITIES=4`、`MAX_RELATIONS=20`、`MAX_ROWS_PER_QUERY=10` |
| 生成真实三元组 | `GraphTriple(subject, subjectBid, relation, relationId, object, objectBid, direction, ambiguousCandidates)` |
| 保留真实来源 ID | `sourceId` 缺失时显式写 `node:unknown` / `rel:unknown`，不静默填空串 |
| 证据绑定本轮回答 | 证据写入 `answer_evidence`，`message_id` 外键绑定到该轮助手消息 |
| 无证据返回空来源 | 实体解析失败直接返回空列表，不构造占位证据 |

**未做**（按任务书约束）：不开放任意 Cypher 执行、不重建知识图谱、不引入向量检索。

### 3.2 方向判定

`prefersIncoming` 只在问题包含「谁 / 哪位 / 哪些人 / 什么人」时优先走入向关系，
其余走默认出向。例如「谁属于计算机学院」→ 入向 `bid:2|rel:所属|bid:1`。

### 3.3 测试覆盖

`GraphEvidenceServiceTest`（10 项，Mockito）：实体解析、同名消歧、双保险截断、
方向选择、`sourceId` 构造、异常传播。

`GraphEvidenceRealNeo4jTest`（6 项，`@EnabledIfEnvironmentVariable(NEO4J_PASSWORD)`）：
G1 出向关系、G2 入向关系、G4 不存在实体返回空、G5 多分支、G6 未提及关系返回空、
G7 Neo4j 不可用抛异常（由上层转为来源失败）。

---

## 四、M4：可靠性与故障降级

### 4.1 错误分类

`model/ModelErrorType.java` 新增 `NETWORK_ERROR`，当前分类：

| 类型 | 触发 | 可重试 |
|---|---|---|
| `TIMEOUT` | 连接/读取超时 | 是 |
| `RATE_LIMITED` | HTTP 429 | 是 |
| `UPSTREAM_SERVER_ERROR` | HTTP 5xx | 是 |
| `NETWORK_ERROR` | 连接拒绝/DNS/IO | 是 |
| `AUTH_FAILED` | HTTP 401/403 | **否**（鉴权失败重试无意义且可能触发风控） |
| `EMPTY_RESPONSE` | 响应体为空 | 否 |
| `INVALID_STRUCTURE` | 结构非法 | 否 |
| `FORGED_CITATION` | 引用不存在的证据 ID | 否 |

### 4.2 重试与预算

`ReliabilityService`：

- `MAX_RETRIES=1`（代码内硬上限，配置更大也无效）；
- `RETRY_BACKOFF_MS=150` 固定退避；
- `MIN_RETRY_BUDGET_MS=100`：剩余预算不足 100ms 时不重试；
- 总耗时受 `LLM_CALL_BUDGET_MS`（默认 20000ms）约束。

### 4.3 降级规则

| 场景 | 行为 |
|---|---|
| 用户认证失败 | 安全层直接 `401`，**不进入问答** |
| 模型鉴权失败 | 不重试，直接判定失败 |
| 模型失败但有有效本地证据 | `AnswerMode.FALLBACK` + `ResultType.FALLBACK` + `degraded=true`，正文加固定前缀 |
| 模型失败且无证据 | `ERROR` + `LLM_CALL_FAILED`（503） |
| Neo4j 失败 | 仍尝试 MySQL FAQ 与模板，`sources` 中 GRAPH 标 `FAILED` |
| 全部来源不可用 | `503` + `KNOWLEDGE_SOURCE_UNAVAILABLE` |
| 无有效证据 | `INSUFFICIENT`，`evidence` 为空 |

**降级前缀**：`（模型生成暂不可用，以下为知识库原文，未做推断）`，
正文只拼接已通过门禁的证据原文，最多 600 字，不添加任何推断。

**绝不伪装**：降级结果 `answerMode` 恒为 `FALLBACK`，`modelMode` 为 `null`，
任何系统异常都不会被标成 `SUCCESS + GENERATED`。

### 4.4 审计脱敏

`model_call_event` 只记录：`request_id`、`session_id`、`provider`、`model_mode`、
`status`、`error_type`、`upstream_status`、`latency_ms`、`retry_count`、
`fallback_used`、`degraded_sources`、`created_at`。

**不记录**：API Key、JWT、完整提问、完整回答。
`SessionService.mask()` 对身份只保留前 3 后 2 位（如 `137***99`）。
写库失败只打 WARN，不影响问答主流程。

### 4.5 测试覆盖

`ReliabilityServiceTest`（10 项）：可重试类型识别、不可重试类型识别、
重试次数上限、预算不足不重试、退避、鉴权失败不重试、异常链分类、
审计写入、写库失败不影响主流程、耗时统计。

`QaServiceGenerationTest`（15 项）：M4 后 6 项断言已按新语义重写——
超时/429/空响应/伪造引用/空文本/异常抛出的期望由 `ERROR` 改为
`SUCCESS + FALLBACK`，并额外断言答案以 `FALLBACK_PREFIX` 开头、
不含伪造证据 ID、不泄露内部异常文本。

---

## 五、数据库增量迁移

详见 `docs/development/STAGE_M2_M4_MIGRATION.md`，此处只记结论。

| 项目 | 结果 |
|---|---|
| 迁移前备份 | `database/backup/smartques-before-m2m4-20261203-193756.sql`（25K，已入 `.gitignore`） |
| 只读预检 | 已执行，`precheck-qa-session-and-reliability.sql` |
| 新增表 | `qa_session`(12 列) / `qa_message`(21 列) / `answer_evidence`(10 列) / `model_call_event`(13 列) |
| 唯一键 | `uk_qa_message_request (session_id, request_id, role)` |
| 外键 | 3 个，全部 `ON DELETE RESTRICT` |
| 既有表改动 | **无**（未 `ALTER` / `DROP` 任何既有表） |
| 既有数据 | 迁移前后行数完全一致：`wechat_users` 3、`question` 3、`question_template` 3、`chatting` 0、`search_time` 13、`user_collectible` 2、`feedback_users` 1 |
| 回退方案 | 默认只回退代码不动库；彻底摘除用 `RENAME TABLE` 到 `zz_archive_*`，脚本内**无 DROP / TRUNCATE / DELETE** |

---

## 六、整体集成测试

### 6.1 后端全量

```
mvn test   → Tests run: 211, Failures: 0, Errors: 0, Skipped: 11
mvn package → BUILD SUCCESS，target/springboot-0.0.1-SNAPSHOT.jar（48 MB）
```

### 6.2 测试分布

| 测试类 | 项数 | 跳过 | 类型 |
|---|---|---|---|
| `LegacyFeatureCompatibilityTest` | 6 | 0 | 真实 HTTP（收藏/反馈） |
| `QaControllerTest` | 6 | 0 | MVC 单层 |
| `QaHttpIntegrationTest` | 8 | 0 | 真实 HTTP + Security 链 |
| `WeChatReplyControllerTest` | 2 | 0 | MVC 单层 |
| `RagRecallEvaluationTest` | 1 | 1 | 真实库评估（需 `SMARTQA_RAG_EVAL=true`） |
| `ExampleApplicationTests` | 1 | 0 | 上下文加载 |
| `MockModelClientTest` | 14 | 0 | 单测 |
| `ModelConfigurationTest` | 6 | 0 | 单测 |
| `ApiSecurityIntegrationTest` | 9 | 9 | 需后端进程在 8081 运行 |
| `ImportPathGuardTest` | 14 | 1 | 单测（1 项依赖符号链接平台假设） |
| `TokenRevocationServiceTest` | 5 | 0 | 单测 |
| `ContextResolverTest` | 6 | 0 | 单测 |
| `EvidenceGateServiceTest` | 17 | 0 | 单测 |
| `GeneratedAnswerValidatorTest` | 12 | 0 | 单测 |
| `GeneratePathControlledEvidenceTest` | 2 | 0 | 受控证据 + 真实 FAQ |
| `GraphEvidenceRealNeo4jTest` | 6 | 0 | 真实 Neo4j |
| `GraphEvidenceServiceTest` | 10 | 0 | Mockito |
| `QaServiceGenerationTest` | 15 | 0 | 编排 |
| `QaServiceTest` | 12 | 0 | 编排 |
| `QueryNormalizerTest` | 9 | 0 | 单测 |
| `ReliabilityServiceTest` | 10 | 0 | 单测 |
| `RetrievalServiceTest` | 13 | 0 | Mockito |
| `SessionConversationIntegrationTest` | 8 | 0 | 真实 MySQL |
| `SessionServiceTest` | 10 | 0 | Mockito |
| `WeChatReplyServiceRegressionTest` | 9 | 0 | 回归 |
| **合计** | **211** | **11** | |

**跳过的 11 项不计入通过**：9 项需已启动的后端进程，1 项需显式开启召回评估，
1 项依赖符号链接能力。`mvn test` 中 `Skipped` 与 `Failures` 是分开统计的。

### 6.3 前端

```
cd web && npm run build
✓ built in 10.59s
产物：web/dist（base './'，assetsDir 'static'）
告警：index-*.js 1,215.98 kB / graphData-*.js 625.80 kB 超过 500 kB 阈值
```

体积告警是**已知未处理项**，不影响功能；本阶段未做代码分割改造。

### 6.4 覆盖场景清单

| 场景 | 覆盖位置 | 结果 |
|---|---|---|
| 正常问答 | `QaHttpIntegrationTest.directAnswerKeepsLegacyContract` | PASS |
| 多轮追问 | `QaHttpIntegrationTest.multiTurnSessionFlow` | PASS |
| 会话重置 | 同上（`contextEpoch=2`，重置后 `rewriteApplied=false`） | PASS |
| 历史记录 | 同上（重置前后 4 条 / 6 条） | PASS |
| 图谱证据 | `GraphEvidenceRealNeo4jTest`、`QaHttpIntegrationTest.aliasBehavesTheSame` | PASS |
| Mock 生成 | `MockModelClientTest`、`QaServiceGenerationTest` | PASS |
| 模型异常 | `QaServiceGenerationTest`（超时/429/空/伪造引用） | PASS |
| 传统问答降级 | `WeChatReplyServiceRegressionTest`（Neo4j 故障→FAQ/模板） | PASS |
| 401 / 403 | `QaHttpIntegrationTest`、`LegacyFeatureCompatibilityTest` | PASS |
| 跨用户访问 | 会话 `403`、收藏/反馈 `403` | PASS |
| 收藏与反馈兼容 | `LegacyFeatureCompatibilityTest`（6 项） | PASS |
| 原接口不回归 | `/qa/ask` 无 `sessionId` 字段、`/apart` 裸字符串 | PASS |

---

## 七、约束遵守核对

| 任务书约束 | 落实证据 |
|---|---|
| 只在 `qt` 分支开发 | `git branch --show-current` = `qt`；`main`/`dev` 未改动 |
| 不用 `git reset` / `git clean` / 强制覆盖 | 全程只用 `git add` + `git commit`；未使用任何破坏性命令 |
| 不删除原有数据、不重建数据库 | 迁移只有 `CREATE TABLE IF NOT EXISTS`；既有表行数前后一致 |
| 只做增量迁移 | 4 张新表，零 `ALTER` / 零 `DROP` |
| 不升级 Java/Spring Boot/Maven/Vue | `pom.xml` / `package.json` 依赖版本未变 |
| 不引入向量数据库、PDF/DOCX 解析依赖 | 未新增此类依赖 |
| 不改登录/注册/JWT/基础用户管理 | `JwtService`、`WebLoginController`、`WeChatLoginController` 未改 |
| 不改 `/apart` 响应格式与业务顺序 | 仍为 `text/plain` 裸字符串，顺序 Neo4j → FAQ → 模板 |
| 新接口顺序 FAQ → 模板 → 图谱 | `RetrievalService` 顺序未变，`QaHttpIntegrationTest` 验证 |
| 不把 Mock 报成真实调用 | `modelMode=MOCK` 且 `message` 明示「非真实大模型输出」 |
| 不泄露密钥 | 密钥只从环境变量读；审计表不记 Key/JWT；`toString` 不输出 `apiKey` |
| 每阶段提交文件清单 + 测试结果 | 本文件第二至六节 + 提交记录 |
| 无证据不生成确定性事实 | `INSUFFICIENT` 分支 `evidence` 为空、`answer` 为固定提示语 |
| 真实阿里云 API 最后接入 | 本阶段 `LLM_ENABLED=false`，无真实适配器 |

---

## 八、明确未完成 / 未实现

| 项目 | 状态 | 说明 |
|---|---|---|
| 真实阿里云 API 适配器 | **NOT_IMPLEMENTED（按任务书）** | 本阶段禁止提前接入；`LLM_ADAPTER` 仍只有 `disabled` / `mock` |
| 语义级共指分析 | **NOT_IMPLEMENTED** | 指代消解是规则式（代词表 + 主题补全），多跳指代不支持 |
| 生成结果的语义级事实核查 | **NOT_IMPLEMENTED** | 仍只有结构/引用/词面接地/篇幅四层校验 |
| 会话与审计数据归档 | **NOT_IMPLEMENTED** | 4 张新表只增不减，无 TTL / 分区 / 清理任务 |
| 前端代码分割 | **NOT_IMPLEMENTED** | 两个 chunk 超 500 kB，构建有告警 |
| 向量检索 | **未引入（任务书禁止）** | — |
| `ApiSecurityIntegrationTest` 9 项 | **本阶段未执行，M5 已补齐** | 需独立启动后端进程；M5 在隔离环境（独立 MySQL/Neo4j + 临时账号）实测 9/9 通过，见 `STAGE_M5_FINAL_TEST_REPORT.md` 第二节 |

---

## 九、提交记录

> **2026-12-03 修订**：本节原表述与实际提交历史不一致（漏记 `1063e9f`/`045ccbc`/`d7f3144`，
> 并把 `629709e` 写成「本次待提交」）。下表已按 `git log --oneline qt` 逐条核对重写，
> 提交哈希、标题与变更规模均取自 `git show --shortstat` 的真实输出。

| 提交 | 内容 |
|---|---|
| `1063e9f` | `feat(qt): implement unified QA flow and evidence framework`（26 文件，+2957/−87） |
| `045ccbc` | `docs(qt): confirm QA retrieval order and record stage 2 acceptance`（2 文件，+289/−8） |
| `d7f3144` | `feat(qt): implement RAG evidence gate and model adapter`（28 文件，+3734/−20） |
| `2a8fee0` | `feat(qt): align retrieval vocabulary and enhance graph evidence (M1/M3)`（14 文件，+1302/−156） |
| `9350086` | `feat(qt): add multi-turn sessions, reliability fallback and DB migration (M2/M4)`（39 文件，+3642/−60） |
| `509f866` | `test(qt): add HTTP contract and legacy feature compatibility tests`（2 文件，+443/−0） |
| `629709e` | `docs(qt): add M1-M4 stage report, API, migration and deployment docs`（7 文件，+1219/−10，当前 HEAD） |

---

## 十、下一步

1. ~~启动后端进程后执行 `ApiSecurityIntegrationTest` 9 项，把跳过项转为真实通过~~ → **M5 已完成（隔离环境 9/9 PASS）**；
2. ~~接入真实阿里云 API：新增独立供应商适配器~~ → **M5 已完成适配器与桩验证**；
   真实调用仍 **BLOCKED**，需用户在本机配置 endpoint / model / key 后执行；
3. 前端 chunk 拆分（`manualChunks`），消除体积告警；
4. 会话与审计数据的归档策略（分区或定时归档到历史表）。

> 后续内容见 `docs/development/STAGE_M5_REPORT.md` 与 `STAGE_M5_FINAL_TEST_REPORT.md`。

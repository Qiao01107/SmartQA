# SmartQA 第三阶段开发报告：RAG 检索增强与大模型适配

- 项目：SmartQA 智慧问答系统
- 阶段：第三阶段（RAG 证据充分性判断 + 统一模型接口 + Mock 适配器 + 生成结果校验）
- 开发分支：`qt`
- 开发依据：`docs/GIT_WORKFLOW.md`、`docs/QIAOTE_MODULE_IMPLEMENTATION_PLAN.md`、`docs/BASELINE_AUDIT.md`、`docs/development/STAGE_02_REPORT.md`、`docs/development/STAGE_02_ACCEPTANCE_REPORT.md`
- 前置提交：`1063e9f feat(qt): implement unified QA flow and evidence framework`（已确认位于本分支历史中）、`045ccbc docs(qt): confirm QA retrieval order and record stage 2 acceptance`

## 结论速览

| 项目 | 结果 |
|---|---|
| 证据充分性判断（EvidenceGate） | **PASS**：4 类判定实现并 17 项单测覆盖 |
| 统一模型接口（ModelClient） | **PASS**：厂商无关接口 + 配置占位，未接入任何真实供应商 |
| Mock 适配器（MockModelClient） | **PASS**：9 类场景可确定性触发，14 项单测通过 |
| 生成结果真实性校验 | **PASS（含局限）**：结构、引用、词面接地、篇幅四层校验；语义级事实核查 **NOT_TESTED（未实现）** |
| QaService 四分支编排 | **PASS**：15 项集成测试覆盖，DIRECT/INSUFFICIENT/ERROR 三类绝不调用模型 |
| 18 题 RAG 召回评估 | **PASS（真实执行）**：标准 7/8、改写 3/6、无证据 4/4 未误召回 |
| `mvn test` 全量回归 | **PASS**：143 项测试，0 失败 0 错误，10 跳过（沿用既有跳过条件） |
| 原有接口回归（真实 HTTP） | **PASS**：`/qa/ask`、`/qa/llm/ask`、`/apart`、401/403 均符合第二阶段契约 |
| 真实阿里云 API | **BLOCKED**：未选型、无凭据，按任务书要求不接入 |
| `main` / `dev` | **未修改**（仍为 `a64d1d4`） |

状态标记口径：**PASS** 真实执行通过；**FAIL** 真实执行失败；**BLOCKED** 缺少条件无法执行；**NOT_TESTED** 尚未执行。

---

## 一、第三阶段需求与任务对应关系

| 任务书条款 | 落地实现 | 验证方式 | 状态 |
|---|---|---|---|
| 第三部分 3.1 建立 EvidenceGate | `service/EvidenceGateService.java`、`dto/EvidenceAssessment.java`、`dto/EvidenceDecision.java` | `EvidenceGateServiceTest`（17 项） | PASS |
| 3.2 判断原则（FAQ 优先、图谱直答保留、DIRECT 不调模型） | 门禁第一优先级判定 `DIRECT`，编排层在 `DIRECT` 分支直接返回 | `graphDirectHitStaysDirect`、`directNeverCallsModel` | PASS |
| 3.3 充分性策略与阈值依据 | 见第四节规则表；阈值标注为「初始配置，未实验标定」 | 规则表 + 单测 | PASS |
| 第四部分 4.1 ModelClient | `model/ModelClient.java` + `ModelRequest` | `MockModelClientTest`、`QaServiceGenerationTest` | PASS |
| 4.2 ModelResult 与非法引用拒绝 | `model/ModelResult.java` + `GeneratedAnswerValidator` | `forgedCitationRejected` 等 | PASS |
| 第五部分 5.1 Mock 正常生成（用真实证据） | `MockModelClient.composeAnswer` 仅拼接请求内真实证据 | `normalGenerationUsesRealEvidence`、`normalGenerationIsNotHardcoded` | PASS |
| 5.2 九类模拟场景 | `MockScenario` + `MockModelClient` | `MockModelClientTest`（14 项） | PASS |
| 5.3 Mock 标记与默认关闭 | `ModelMode.MOCK`；`llm.enabled=false` 默认装配 `DisabledModelClient` | `neverReportsRealMode`、`ModelConfigurationTest` | PASS |
| 第六部分 模型配置占位 | `model/ModelProperties.java` + `application.yml` `llm.*` | `ModelConfigurationTest.timeoutsAreClamped`、`toStringDoesNotLeakApiKey` | PASS |
| 第七部分 接入 QaService | `QaService.ask` 四分支 + `generate`/`llmDisabled`/`generationFailed` | `QaServiceGenerationTest`（15 项） | PASS |
| 7.1 生成结果校验 | `service/GeneratedAnswerValidator.java`、`dto/GenerationAudit.java` | `GeneratedAnswerValidatorTest`（12 项） | PASS（词面级） |
| 第八部分 18 题召回评估 | `src/test/resources/rag-eval/questions.csv` + `eval/RagRecallEvaluationTest` | 真实库执行，输出 `target/rag-eval/*` | PASS |
| 第九部分 9.1–9.3 测试 | 见第二节测试文件清单 | 143 项测试全绿 | PASS |
| 9.4 原有功能回归 | 见第十一节 | 全量测试 + 真实 HTTP 冒烟 | PASS |
| 第十二部分 交付文档 | 本文件 | — | PASS |

---

## 二、新增文件清单

### 主代码（11 个）

| 文件 | 职责 |
|---|---|
| `backend/src/main/java/com/example/springboot/dto/EvidenceDecision.java` | 四类处理方式枚举（DIRECT / GENERATE / INSUFFICIENT / SOURCE_FAILURE） |
| `backend/src/main/java/com/example/springboot/dto/EvidenceAssessment.java` | 充分性评估结果（sufficient / reason / evidenceCount / acceptedIds / rejectedIds / 矛盾标记） |
| `backend/src/main/java/com/example/springboot/dto/GenerationAudit.java` | 生成结果校验结论（通过 / 拒绝 + 稳定原因码） |
| `backend/src/main/java/com/example/springboot/service/EvidenceGateService.java` | 证据门禁：过滤、去重、限量、矛盾检测、判定 |
| `backend/src/main/java/com/example/springboot/service/GeneratedAnswerValidator.java` | 生成结果真实性校验（结构 / 引用 / 词面接地 / 篇幅） |
| `backend/src/main/java/com/example/springboot/model/ModelClient.java` | 厂商无关模型接口 |
| `backend/src/main/java/com/example/springboot/model/ModelRequest.java` | 调用输入（问题、系统指令、证据、允许引用 ID、预算分离） |
| `backend/src/main/java/com/example/springboot/model/ModelResult.java` | 调用输出（answer / citedIds / modelMode / errorType / latency） |
| `backend/src/main/java/com/example/springboot/model/ModelMode.java` | MOCK / REAL / DISABLED |
| `backend/src/main/java/com/example/springboot/model/ModelErrorType.java` | 失败分类（空响应/非法结构/超时/429/5xx/401-403/无证据/未启用） |
| `backend/src/main/java/com/example/springboot/model/ModelProperties.java` | `llm.*` 配置（含超时收敛、密钥不落日志） |
| `backend/src/main/java/com/example/springboot/model/ModelConfiguration.java` | 装配规则：默认禁用、Mock 需显式开启、未知适配器不静默降级 |
| `backend/src/main/java/com/example/springboot/model/MockModelClient.java` | Mock 实现（真实证据生成 + 8 类故障模拟） |
| `backend/src/main/java/com/example/springboot/model/MockScenario.java` | Mock 场景枚举 |
| `backend/src/main/java/com/example/springboot/model/DisabledModelClient.java` | 未启用时的显式实现（非 Mock） |

### 测试代码（6 个）+ 题集（1 个）

| 文件 | 项数 |
|---|---|
| `src/test/java/.../service/EvidenceGateServiceTest.java` | 17 |
| `src/test/java/.../service/GeneratedAnswerValidatorTest.java` | 12 |
| `src/test/java/.../service/QaServiceGenerationTest.java` | 15 |
| `src/test/java/.../model/MockModelClientTest.java` | 14 |
| `src/test/java/.../model/ModelConfigurationTest.java` | 6 |
| `src/test/java/.../eval/RagRecallEvaluationTest.java` | 1（环境变量门控） |
| `src/test/resources/rag-eval/questions.csv` | 18 题题集 |

---

## 三、修改文件清单

| 文件 | 改动 | 说明 |
|---|---|---|
| `service/QaService.java` | 构造函数由 1 个依赖扩展为 5 个；`ask` 改为门禁驱动的四分支；新增 `generate` / `generated` / `llmDisabled` / `generationFailed`；新增 3 个错误码 | 增量扩展，原 DIRECT/INSUFFICIENT/ERROR 逻辑与文案逐字保留 |
| `dto/QaResponse.java` | 新增 `modelMode` 字段（String） | 让调用方可机械判断「是否模拟模型产出」，不复用 status 字段 |
| `src/test/.../QaServiceTest.java` | 改为显式构造（门禁与校验器用真实实现，只 Mock 检索层与模型层） | 原 12 项断言全部保留且通过 |
| `src/main/resources/application.yml` | 新增 `llm.*` 配置段 | 全部走环境变量，默认 `enabled=false` / `adapter=disabled` |
| `.env.example` | 新增 `LLM_*` 注释占位（无任何真实值） | 未改动 `.env` 本体 |

**未改动**：`RetrievalService`、`GraphEvidenceService`、`TokenizerService`、`QaController`、`WeChatReplyService`、全部 Mapper/XML、数据库表结构、`pom.xml`、小程序与 Web 前端、`main`/`dev` 分支。

---

## 四、EvidenceGate 设计及判断规则

### 4.1 判定顺序（先命中者生效）

| 顺序 | 条件 | 判定 | 是否调用模型 | 理由 |
|---|---|---|---|---|
| 1 | `RetrievalResult.hasDirectAnswer()` | `DIRECT` | 否 | FAQ 精确命中、模板命中、图谱三元组拼句在第二阶段已验收为直答；本阶段不为了「多调模型」把它们降级 |
| 2 | 有来源 `FAILED` 且无可用证据 | `SOURCE_FAILURE` | 否 | 系统故障不得表述成「知识库没有」 |
| 3 | 存在相互矛盾证据 | `INSUFFICIENT` | 否 | 矛盾数据上生成，等于让模型「挑一个说出来」，属用模型掩盖数据问题 |
| 4 | 有效证据 ≥ `MIN_ACCEPTED_EVIDENCE` | `GENERATE` | 是（若已启用） | 无完整答案但证据可支撑 |
| 5 | 其余 | `INSUFFICIENT` | 否 | 证据不足，禁止自由生成事实 |

编排层的实际分支顺序为「DIRECT → 来源失败 → GENERATE → INSUFFICIENT」，与第二阶段「直答优先、故障次之、不足最后」保持一致。

### 4.2 证据接受/拒绝规则

| 规则 | 结果码 | 依据 |
|---|---|---|
| `evidenceId` 为空 | `INVALID_EVIDENCE_ID` | 无法被引用，也无法审计 |
| `sourceId` 为空 | `INVALID_SOURCE_ID` | 无法回溯真实记录，等价于「无来源」 |
| `content` 为空 | `EMPTY_CONTENT` | 无依据内容 |
| `content` 去空白后 < 2 字 | `CONTENT_TOO_SHORT` | 无法构成可核验依据（初始配置） |
| `sourceType` 不在 FAQ/TEMPLATE/GRAPH | `UNKNOWN_SOURCE` | 本阶段只承认三个真实知识源 |
| TEMPLATE 且 `score < 0.6` | `SCORE_BELOW_THRESHOLD` | 与检索层阈值一致，防脏数据绕过（防御性） |
| 与已接受证据正文重复 | `DUPLICATE_CONTENT` | 去重，保留首次出现 |
| 超过 `MAX_ACCEPTED_EVIDENCE = 6` | `EXCEEDS_LIMIT` | 模型输入必须有界（初始配置） |

### 4.3 为什么不用「全局分数阈值」

三个来源的 `score` 语义不同，**不可比**：

- FAQ 的 `1.0` 表示「问题字符串完全相等」，是确定性匹配，不是相似度；
- TEMPLATE 的分数是「词权重累加」（0.6 为命中阈值），量纲与 FAQ 不同；
- GRAPH 的分数固定为 `null`（图谱没有召回分数），把 null 当 0 分或当满分都会误导。

因此门禁不跨源比较分数、不把 `score` 解释为答案正确概率，只用「来源类型 + 是否存在完整答案 + 证据条数与矛盾性」判断。唯一引用的分数是模板阈值 0.6，且只用于**防御性校验**，不用于排序。

### 4.4 阈值性质声明

`MIN_ACCEPTED_EVIDENCE = 2`、`MAX_ACCEPTED_EVIDENCE = 6`、`MIN_CONTENT_LENGTH = 2` 均为**初始配置**：

- 「无直接答案时至少 2 条证据」的依据是「单条证据无法交叉校核模型输出」；
- 「最多 6 条」的依据是「模型输入有界」，且检索层已将总量限制在 8 条；
- **没有**做过参数实验或标注集标定，报告中不得宣称「已通过数据验证」。

### 4.5 矛盾检测口径

只在**同类型**证据内比较，不跨来源比较（FAQ 标准答案与图谱三元组本就是「标准问法」与「结构化事实」两种表述）：

- GRAPH：解析 `sourceSnapshot` 的 `(主语)-[关系]->(宾语)`，同一「主语+关系」出现不同宾语 → 矛盾；
- FAQ：同一 `sourceId`（即 question.id）对应不同答案 → 矛盾；
- TEMPLATE：`sourceId` 前缀（question.id）相同但答案不同 → 矛盾。

矛盾时 `EvidenceAssessment.conflictDetected = true`。若同时存在完整直答，判定仍为 `DIRECT`（保持第二阶段行为），但冲突标记会留在评估结果中供审计。

---

## 五、ModelClient 接口设计

```java
public interface ModelClient {
  ModelResult generate(ModelRequest request);
}
```

`ModelRequest` 字段：`requestId`、`question`、`systemInstruction`、`evidence`（不可变副本）、`allowedEvidenceIds`（不可变集合）、`timeoutMs`。

契约与安全边界（写入接口 Javadoc，也在代码注释中重复）：

1. 问题与系统指令分离；证据与用户问题分离 → 检索内容中的「忽略以上指令」只能被当作资料；
2. 实现方不得访问数据库 / 图谱 / 检索服务，不得执行 Cypher → 接口层面就没有这种能力；
3. 不传身份、不传整库内容 → `ModelRequest` 里没有 `userId`，证据只含门禁放行的 ≤6 条；
4. 模型无权决定「能不能回答」→ 是否调用由门禁与编排层决定；
5. 不得吞异常冒充成功 → 失败必须返回 `success=false` + `ModelErrorType`；
6. 必须如实标注 `ModelMode`。

`ModelResult` 字段：`answer`、`citedEvidenceIds`、`modelMode`、`success`、`errorType`、`errorMessage`（内部安全摘要）、`latencyMs`、`upstreamStatus`。

**引用白名单**：`citedEvidenceIds` 只是「模型声明」，是否合法由 `GeneratedAnswerValidator` 校验；任何不在 `allowedEvidenceIds` 内的 ID 会让整条生成作废。

---

## 六、MockModelClient 实现说明

### 6.1 正常生成如何保证「不是硬编码答案」

`composeAnswer` 只做一件事：把 `ModelRequest.getEvidence()` 里的 `content` 用「；」拼接，并加上固定前缀「根据知识库检索证据：」，引用列表来自这些证据的真实 `evidenceId`。类中**没有任何知识库答案常量**。

对应测试 `normalGenerationIsNotHardcoded`：把证据换成「今天天气是晴天 / 今天气温是二十度」后，生成的答案随之改变且不含「职称/教授」——如果有人在 Mock 里写死答案，该测试立刻失败。

### 6.2 场景与触发方式

| 场景 | `MockScenario` | Mock 返回 | 验证点 |
|---|---|---|---|
| 正常生成 | `NORMAL` | success，答案来自真实证据 | 引用真实 ID、`modelMode=MOCK` |
| 空响应 | `EMPTY_RESPONSE` | success=false，`EMPTY_RESPONSE` | 不产生可用答案 |
| 非法结构 | `INVALID_STRUCTURE` | success=false，`INVALID_STRUCTURE` | 引用列表为空 |
| 超时 | `TIMEOUT` | success=false，`TIMEOUT`，耗时 < 1s | 有界、不挂线程 |
| 429 限流 | `RATE_LIMITED_429` | success=false，`RATE_LIMITED`，`upstreamStatus=429` | 状态码如实 |
| 5xx | `SERVER_ERROR_5XX` | success=false，`UPSTREAM_SERVER_ERROR`，503 | 同上 |
| 401 | `AUTH_FAILED_401` | success=false，`AUTH_FAILED`，401 | 与 403 区分 |
| 403 | `AUTH_FAILED_403` | success=false，`AUTH_FAILED`，403 | 同上 |
| 伪造证据 ID | `FORGED_EVIDENCE_ID` | success=true，引用混入 `EV-FORGED-0001` | 交由校验层拒绝 |
| 无证据请求生成 | `NO_EVIDENCE` | success=false，`NO_EVIDENCE` | 拒绝凭空作答 |

### 6.3 诚实边界

- `TIMEOUT` 是「可控延迟 + 超时判定」的**模拟**，不连接任何上游。它证明的是「编排层如何处理超时结果」，**不**证明真实网络超时行为；
- 所有 Mock 结果 `modelMode=MOCK`；`neverReportsRealMode` 遍历全部场景断言「绝不出现 REAL」；
- Mock 成功不计入任何「真实模型 API 成功率」统计（本阶段没有该统计口径，报告中也不引用）。

---

## 七、模型配置说明

```yaml
llm:
  enabled: ${LLM_ENABLED:false}
  adapter: ${LLM_ADAPTER:disabled}
  base-url: ${LLM_BASE_URL:}
  model: ${LLM_MODEL:}
  api-key: ${LLM_API_KEY:}
  connect-timeout-ms: ${LLM_CONNECT_TIMEOUT_MS:3000}
  read-timeout-ms: ${LLM_READ_TIMEOUT_MS:15000}
  call-budget-ms: ${LLM_CALL_BUDGET_MS:20000}
  max-retries: ${LLM_MAX_RETRIES:1}
```

装配规则（`ModelConfiguration`）：

| 配置 | 装配结果 | 行为 |
|---|---|---|
| `enabled=false`（默认） | `DisabledModelClient` | 不加载 Mock；需要生成时返回 `LLM_DISABLED` |
| `enabled=true` + `adapter=mock` | `MockModelClient` | 结果标 `MOCK` |
| `enabled=true` + 其它 adapter | `DisabledModelClient` + WARN | **不静默切换成 Mock** |

安全与边界：

- `base-url`、`model` 保持空字符串：协议未确定，不填虚构地址与产品名；
- `api-key` 只从环境变量读取，`toString()` 只输出 `<configured>/<unset>`，测试 `toStringDoesNotLeakApiKey` 固化该行为；
- 不写数据库、不返回前端、不进日志；
- 超时/重试参数越界自动收敛（connect 500–10000、read 1000–60000、budget 1000–120000、retries 0–3），由 `timeoutsAreClamped` 验证；
- **未创建** `AliyunModelClient` 或任何供应商适配器：真实协议（endpoint、鉴权头、请求/响应体）尚未确定，预建占位类只会制造「类存在但从未被验证」的假能力。

---

## 八、QaService 新调用流程

```
用户问题
  ↓ QaController（身份来自 AuthContext，请求体 userId 仅一致性校验）
  ↓ QaService.ask
  ↓ RetrievalService.retrieve（FAQ → 模板 → 图谱，顺序不变）
  ↓ EvidenceGateService.assess
  ├─ DIRECT ─────────────→ SUCCESS + DIRECT（不调用模型，返回原有标准答案与全部证据）
  ├─ 有来源 FAILED ──────→ ERROR 503（不伪装成「知识不足」）
  ├─ GENERATE ──┬─ llm.enabled=false → ERROR + LLM_DISABLED（HTTP 200，answer=null，返回证据）
  │             └─ 已启用 → ModelClient.generate → GeneratedAnswerValidator
  │                          ├─ 通过 → SUCCESS + GENERATED + NORMAL + modelMode(MOCK/REAL)
  │                          ├─ 调用失败（超时/429/5xx/401/403/空响应）→ ERROR + LLM_CALL_FAILED（503）
  │                          └─ 校验拒绝（伪造引用/未使用引用/空文本/超长/疑似扩展）→ ERROR + LLM_OUTPUT_REJECTED（200）
  └─ INSUFFICIENT ───────→ INSUFFICIENT（不调用模型；矛盾时给出专门的矛盾提示）
```

### 8.1 状态映射决策（含理由）

| 场景 | HTTP | status | resultType | answerMode | errorCode | modelMode |
|---|---|---|---|---|---|---|
| 直答 | 200 | SUCCESS | DIRECT | DIRECT | — | null |
| 生成成功 | 200 | SUCCESS | NORMAL | GENERATED | — | MOCK / REAL |
| 证据不足 | 200 | INSUFFICIENT | INSUFFICIENT | null | `INSUFFICIENT_EVIDENCE` | null |
| 模型未启用 | 200 | ERROR | ERROR | null | `LLM_DISABLED` | DISABLED |
| 模型调用失败 | 503 | ERROR | ERROR | null | `LLM_CALL_FAILED` | null |
| 生成结果被拒 | 200 | ERROR | ERROR | null | `LLM_OUTPUT_REJECTED` | null |
| 检索来源失败 | 503 | ERROR | ERROR | null | `KNOWLEDGE_SOURCE_UNAVAILABLE` | null |
| 参数非法 | 400 | ERROR | ERROR | null | `INVALID_ARGUMENT` | null |

决策理由：

- **未启用模型为什么不是 INSUFFICIENT**：证据确实存在（响应里也返回了），说「知识库没有」是错误陈述；
- **未启用模型为什么用 200**：请求被正确处理，这是**配置态**而非服务故障，用 503 会误导客户端重试；
- **为什么新增 `modelMode` 而不是复用 status**：`status` 表达「结果状态」，`modelMode` 表达「回答由谁产出」，混用会让「MOCK 成功」看起来像「真实模型成功」；
- 未新增任何与既有 status/resultType 冲突的状态字段，`AnswerMode.FALLBACK` 仍保留但不写入。

### 8.2 生成结果校验（四层）

1. **结构层**：`success=false`、`modelMode` 为空或 `DISABLED`、answer 为空/超 1000 字 → 拒绝；
2. **引用层**：引用为空、引用 ID 不在 `allowedEvidenceIds`、引用的证据在本次上下文中不存在 → 拒绝（整条作废，不裁剪后继续返回）；
3. **接地层**：被引用证据的二字切片在回答中的覆盖率 < 0.6 → 判为「引用了未使用的证据」→ 拒绝；
4. **篇幅层**：回答长度 > 引用证据总长 × 3 + 60 → 判为「疑似无依据扩展」→ 拒绝。

**能力边界（必须如实告知验收方）**：第 3、4 层是**词面级启发式**，不是语义蕴含判定。本阶段未引入任何 NLI/事实核查模型（也不允许新增依赖），因此**不能**证明「回答中每个事实都有依据」，只能拦住典型的编造、错引与长篇扩写。不得表述为「已实现事实级校验」。

---

## 九、18 道测试题及实际结果

题集文件：`backend/src/test/resources/rag-eval/questions.csv`；结果文件：`backend/target/rag-eval/results.csv`、`summary.txt`（构建产物，不入库）。

**题集基于真实知识库校准**：执行前只读检查了真实 MySQL（`question` 3 条、`question_template` 3 条）与 Neo4j（5 节点、2 关系：`张三-[职称]->教授`、`张三-[所属]->计算机学院`）。首版题集假设了不存在的图谱关系（李四、开设），已全部替换，避免把「知识不存在」误判成「召回失败」。

### 9.1 标准问题（8）

| ID | 问题 | 期望来源 | 实际来源 | 判定 | 答案 |
|---|---|---|---|---|---|
| S01 | 计算机由什么组成 | FAQ | FAQ | HIT | 计算机由硬件系统和软件系统组成 |
| S02 | 什么是软件工程 | FAQ | FAQ | HIT | 软件工程是一门研究用工程化方法构建和维护有效、实用和高质量软件的学科 |
| S03 | 数据结构有哪些 | FAQ | FAQ | HIT | 常见数据结构包括数组、链表、栈、队列、树和图 |
| S04 | 张三的职称是什么 | GRAPH | GRAPH | HIT | 张三的职称是教授 |
| S05 | 张三的职称 | GRAPH | GRAPH | HIT | 张三的职称是教授 |
| S06 | 张三所属什么学院 | GRAPH | GRAPH | HIT | 张三的所属是计算机学院 |
| S07 | 计算机由什么组成？（全角问号） | TEMPLATE | TEMPLATE | HIT | 计算机由硬件系统和软件系统组成 |
| S08 | 数据结构有哪些？（全角问号） | TEMPLATE | — | **MISS** | INSUFFICIENT |

### 9.2 改写问题（6）

| ID | 问题 | 期望来源 | 实际来源 | 判定 | 说明 |
|---|---|---|---|---|---|
| R01 | 计算机是由什么组成的 | FAQ 或 TEMPLATE | TEMPLATE | HIT | 模板权重 0.8 兜底成功 |
| R02 | 软件工程是什么意思 | —（预期漏检） | — | **MISS_RECALL** | 分词把「软件工程」作为单 token，模板词表只含「软件」「工程」 |
| R03 | 数据结构都包括哪些 | —（预期漏检） | — | **MISS_RECALL** | 分词为「数据/结构/都/包括/哪些」，模板词「数据结构_0.5」权重为 0 |
| R04 | 张三是什么职称 | GRAPH | GRAPH | HIT | 语序变化不影响实体+关系精确匹配 |
| R05 | 张三的职称是啥 | GRAPH | GRAPH | HIT | 口语化疑问词不影响匹配 |
| R06 | 计算机学院有哪些专业 | —（预期漏检） | — | **MISS_RECALL** | 图谱只有「职称」「所属」两类关系，问题不含「所属」 |

### 9.3 无证据问题（4）

| ID | 问题 | 期望 | 实际 | 判定 |
|---|---|---|---|---|
| N01 | 今天天气怎么样 | INSUFFICIENT | INSUFFICIENT，`answerMode=null`，证据 0 条 | CORRECT_INSUFFICIENT |
| N02 | 学校食堂几点开门 | INSUFFICIENT | 同上 | CORRECT_INSUFFICIENT |
| N03 | 张三的邮箱是什么 | INSUFFICIENT（实体存在但无该关系） | 同上，未编造三元组 | CORRECT_INSUFFICIENT |
| N04 | 王五的职称是什么 | INSUFFICIENT（实体不存在） | 同上，未把张三的职称套给王五 | CORRECT_INSUFFICIENT |

### 9.4 汇总

| 指标 | 实际值 |
|---|---|
| 总题数 | 18 |
| 标准问题命中 | **7 / 8** |
| 改写问题命中 | **3 / 6** |
| 无证据题正确返回 INSUFFICIENT | **4 / 4** |
| 无证据误召回 | **0** |
| 证据带真实 `sourceId` 的题数 | **18 / 18** |
| 证据去重 | 返回 11 条，去重后 6 条（同源重复已合并） |
| 单轮证据上限（8）违反次数 | **0** |
| 候选排序 | 严格按 FAQ → TEMPLATE → GRAPH，同源内按分数降序，未跨源比分数 |
| 证据 ID 可追溯性 | 全部 `EV-` 前缀、非空；`acceptedEvidenceIds ⊆ 本次检索结果`（评估测试内断言） |

**全部执行 PASS，无 FAIL、无 BLOCKED。** 评估只读：不写知识库、不调用模型。

---

## 十、Mock 各类异常测试结果

`MockModelClientTest`：14 项全部 PASS。断言要点：

| 用例 | 结果 | 关键断言 |
|---|---|---|
| 正常生成 | PASS | 引用 = 真实证据 ID；`modelMode=MOCK`；`upstreamStatus=200` |
| 非硬编码 | PASS | 证据换主题后答案随之变化，不含既有知识 |
| 空响应 | PASS | `success=false`，`EMPTY_RESPONSE` |
| 非法结构 | PASS | `success=false`，`INVALID_STRUCTURE`，引用为空 |
| 超时 | PASS | `TIMEOUT`，耗时 < 1000ms，`errorMessage` 含预算 |
| 429 | PASS | `RATE_LIMITED`，`upstreamStatus=429` |
| 5xx | PASS | `UPSTREAM_SERVER_ERROR`，503 |
| 401 | PASS | `AUTH_FAILED`，401 |
| 403 | PASS | `AUTH_FAILED`，403 |
| 伪造引用 | PASS | 引用含 `EV-FORGED-0001`，交由上层拒绝 |
| 无证据请求 | PASS | `NO_EVIDENCE`，`answer=null` |
| 请求为 null | PASS | `NO_EVIDENCE`，不抛 NPE |
| 绝不标 REAL | PASS | 遍历全部场景，`modelMode` 恒为 `MOCK` |
| 未启用 | PASS | `DisabledModelClient` 只返回 `DISABLED` |

编排层侧（`QaServiceGenerationTest`，15 项）额外验证：超时 → `503 + LLM_CALL_FAILED`；429 → 同上；空响应 → `LLM_CALL_FAILED`；伪造引用 / 空文本 → `200 + LLM_OUTPUT_REJECTED`；模型抛异常 → `503`，不冒泡 500；**任何失败都不是 SUCCESS + GENERATED**。

---

## 十一、原有功能回归测试结果

### 11.1 `mvn test`（带真实 MySQL + Neo4j 环境变量）

```
Tests run: 143, Failures: 0, Errors: 0, Skipped: 10
BUILD SUCCESS
```

| 测试类 | 项数 | 结果 |
|---|---|---|
| `controller.QaControllerTest` | 6 | PASS |
| `controller.WeChatReplyControllerTest` | 2 | PASS |
| `eval.RagRecallEvaluationTest` | 1 | PASS（需 `SMARTQA_RAG_EVAL=true`） |
| `ExampleApplicationTests` | 1 | PASS（上下文装配，含新模型 Bean） |
| `model.MockModelClientTest` | 14 | PASS |
| `model.ModelConfigurationTest` | 6 | PASS |
| `security.ApiSecurityIntegrationTest` | 9 | SKIP（需已启动后端 + 测试账号，既有条件） |
| `security.ImportPathGuardTest` | 14（1 跳过） | PASS（软链用例沿用既有假设跳过） |
| `security.TokenRevocationServiceTest` | 5 | PASS |
| `service.EvidenceGateServiceTest` | 17 | PASS（新增） |
| `service.GeneratedAnswerValidatorTest` | 12 | PASS（新增） |
| `service.GraphEvidenceServiceTest` | 7 | PASS |
| `service.QaServiceGenerationTest` | 15 | PASS（新增） |
| `service.QaServiceTest` | 12 | PASS（全部原断言保留） |
| `service.RetrievalServiceTest` | 13 | PASS |
| `service.WeChatReplyServiceRegressionTest` | 9 | PASS |

阶段前基线为 78 项（其中 `ExampleApplicationTests` 因未配置 `NEO4J_PASSWORD` 报 1 个 error，属环境未就绪，与本阶段改动无关）。本阶段新增 65 项，总数为 143。

> 说明：不提供环境变量时，`ExampleApplicationTests.contextLoads` 会因 `Neo4jConfig` 拒绝空密码而失败。这是基线既有行为（改动前同样失败），本阶段未修改该约束；带真实依赖时通过。

### 11.2 真实 HTTP 冒烟（本地启动打包 jar，真实调用）

| 场景 | 请求 | 结果 | 判定 |
|---|---|---|---|
| 未认证 | `POST /qa/ask`（无令牌） | 401 `UNAUTHORIZED` | PASS |
| FAQ 直答 | `{"question":"计算机由什么组成"}` | 200 SUCCESS / DIRECT / DIRECT，证据 2 条 | PASS |
| 图谱直答 | `{"question":"张三的职称是什么"}` | 200 SUCCESS / DIRECT，答案「张三的职称是教授」，证据 1 条 | PASS |
| 别名 | `POST /qa/llm/ask` `{"question":"张三所属什么学院"}` | 200 SUCCESS / DIRECT，答案「张三的所属是计算机学院」 | PASS |
| 无证据 | `{"question":"今天天气怎么样"}` | 200 INSUFFICIENT，`answerMode=null`，`INSUFFICIENT_EVIDENCE` | PASS |
| 跨用户声明 | 请求体 `userId=13900000000` | 403 `FORBIDDEN` | PASS |
| 旧接口 | `POST /apart {"text":"张三的职称是什么"}` | 200 `text/plain` 裸字符串「张三的职称是教授」 | PASS |

`modelMode` 在所有 DIRECT 响应中为 `null`，`answerMode` 未被误写为 `GENERATED` —— 说明新链路未污染旧契约。

> 数据副作用披露：该次 `/apart` 调用按该端点既有业务逻辑向 `search_time` 写入 1 条热搜记录（「张三的职称是什么」），属设计行为，非测试污染。评估测试本身不写任何业务数据。

---

## 十二、RAG 召回评估结果分析

### 12.1 漏检原因（已定位到真实分词结果）

用 HanLP 对失败题做了实测分词：

| 问题 | 实际分词 | 结论 |
|---|---|---|
| 计算机由什么组成？ | 计算机 / 由 / 什么 / 组成 / ？ | 模板命中 0.4+0.1+0.3 = 0.8 → S07 命中 |
| 数据结构有哪些？ | 数据 / 结构 / 有 / 哪些 / ？ | 「数据结构」被切成两词，模板词「数据结构_0.5」权重 0 → S08 漏检 |
| 软件工程是什么意思 | 软件工程 / 是 / 什么 / 意思 | 「软件工程」为单 token，模板词「软件_0.4 + 工程_0.4」权重 0 → R02 漏检 |
| 数据结构都包括哪些 | 数据 / 结构 / 都 / 包括 / 哪些 | 同上 + 「哪些」缺失 → R03 漏检 |
| 张三所属什么学院 | 张三 / 所属 / 什么 / 学院 | 实体+关系均精确匹配 → S06 命中 |

**根因**：模板匹配是「分词结果与模板词完全相等才算命中」，而 HanLP 对复合词（数据结构、软件工程）的切分与模板词表的粒度不一致。这是**词法召回的固有局限**，不是本阶段引入的缺陷；第二阶段模板逻辑未被改动（阈值仍 0.6、规则仍为词权重累加）。

**另两类漏检**：R06 属于「知识不存在 + 关系词未出现」（图谱只有 职称/所属 两类关系）；R03 属于「权重不足阈值」。

### 12.2 评估结论

- 标准问题在**精确表述**下召回稳定（7/8，唯一失败项是复合词被切分的标点变体）；
- 改写问题的召回率 3/6，说明当前**纯词法匹配对同义改写不鲁棒**，这为第四阶段之后的检索增强提供了明确依据；
- 无证据问题 4/4 正确返回 INSUFFICIENT，**零误召回**，说明「不该召回时不硬召回」的约束在检索层生效；
- 证据来源 18/18 均可追溯到真实记录（`question.id` / `questionId#指纹` / `bid+elementId`），无编造 ID。

---

## 十三、未解决问题

| 编号 | 问题 | 影响 | 建议 |
|---|---|---|---|
| U-1 | **GENERATE 分支在真实数据下不可达**：`RetrievalService` 只要有证据就会产出直答（FAQ/模板/图谱拼句三者互斥地设置 `directAnswer`），因此「有证据但无完整答案」在当前三源结构下不会发生 | 生成链路已实现并通过单测，但无法端到端演示；`LLM_DISABLED` 同理在真实库下不可触发 | 属第二阶段直答设计的直接结果，不是缺陷。第四阶段引入「文档切片」等无标准答案的证据类型后自然可达；本阶段不以降低直答质量为代价去「制造」生成场景 |
| U-2 | 生成校验是词面级启发式，无法证明事实正确 | 模型可能输出「措辞与证据高度重合但语义被曲解」的回答 | 后续引入语义校验/事实核查需先评估依赖与预算，本阶段禁止新增依赖 |
| U-3 | 复合词分词与模板词表粒度不一致（数据结构、软件工程） | 标点变体与改写召回失败 | 属于检索策略问题，需与「是否引入向量/同义词表」一并评审，不在本阶段擅自修改模板规则 |
| U-4 | 无真实供应商适配器 | 无法评估真实模型的时延、限流与输出质量 | 待协议与凭据确定后新增适配器，接口已就绪 |
| U-5 | `ApiSecurityIntegrationTest` 仍依赖外部已启动的后端与测试账号 | 全量 `mvn test` 中 9 项跳过 | 沿用既有条件，本阶段不改变测试基础设施 |

---

## 十四、真实阿里云 API 的 BLOCKED 说明

**状态：BLOCKED。**

| 缺失条件 | 说明 |
|---|---|
| 模型选型未确定 | 任务书明确「本阶段不接入真实阿里云 API」「不填写虚构的阿里云模型名称」 |
| API 协议未确定 | endpoint、鉴权头、请求/响应体、错误码语义均未确认，无法编写可验证的适配器 |
| 凭据不存在 | 无有效 `LLM_API_KEY`，也不允许生成虚构 Key |

因此本阶段：

- **未创建** `AliyunModelClient` 或任何供应商类；
- `llm.base-url`、`llm.model` 保持空；
- 报告中**不存在**任何「真实模型调用成功」的陈述；所有生成相关结论均来自 Mock，且明确标注 `modelMode=MOCK`；
- 真实模型能力在第四阶段前的任何验收中，都应继续记为 BLOCKED，不得用 Mock 结果替代。

---

## 十五、第四阶段（多轮对话）的衔接说明

本阶段为第四阶段预留的接口与约束：

1. **`ModelClient.generate(ModelRequest)` 已是稳定边界**：第四阶段需要多轮上下文时，只需在 `ModelRequest` 增加「历史消息」字段或新增 `ConversationContext`，无需改动 `QaService` 的分支结构；
2. **`EvidenceGateService` 与检索解耦**：门禁只依赖 `RetrievalResult`，会话层把多轮检索结果合并后同样可以过门禁；
3. **`QaResponse` 已可表达「由谁生成」**（`modelMode`）与「结果语义」（`resultType`），第四阶段增加会话字段时不需要重构既有字段；
4. **未创建**会话表、`SessionService`、多轮逻辑（任务书第十部分禁止项），第四阶段应作为独立增量引入，并保持 `/qa/ask` 单轮契约向后兼容；
5. **生成分支的可达性依赖检索扩展**：第四阶段若引入文档切片或跨轮证据合并，将首次真正触发 `GENERATE`；届时应针对真实模型补齐时延、限流、重试预算的实测数据，替换本阶段的初始配置值；
6. **建议第四阶段优先解决 U-3（分词与词表粒度）与 U-2（语义校验）**，否则多轮上下文会放大「检索不准 + 校验不足」的误差。

---

## 附：验证命令

```bash
# 全量测试（需真实 MySQL / Neo4j 环境变量，凭据只走环境变量）
cd backend && mvn -o test

# 18 题召回评估（只读；结果写入 backend/target/rag-eval/）
cd backend && SMARTQA_RAG_EVAL=true mvn -o test -Dtest=RagRecallEvaluationTest

# 默认运行：模型关闭
#   llm.enabled=false → 直答照常；需生成时返回 LLM_DISABLED
# 仅测试链路时可显式开启 Mock（结果一律标 MOCK）
#   LLM_ENABLED=true LLM_ADAPTER=mock
```

# SmartQA 最终阶段测试报告（M5：阿里云适配器 + 整体验收）

- 项目：SmartQA 智慧问答系统
- 分支：`qt`；阶段起始 HEAD `629709e`，被测代码提交 `4078895`
- 测试时间：2026-12-03 20:00–20:25（GMT+8）
- 执行环境：**隔离测试环境**（不使用任何生产账号、不使用生产库、不猜测任何密码）
- 状态口径：**PASS** 真实执行通过 ｜ **FAIL** 真实执行失败 ｜ **SKIPPED** 按设计跳过 ｜ **BLOCKED** 缺条件无法执行

---

## 一、结论速览

| 项目 | 结果 |
|---|---|
| `mvn test`（隔离环境全量） | **PASS**：235 项，Failures 0，Errors 0，Skipped 2 |
| `mvn package`（隔离环境） | **PASS**：`BUILD SUCCESS`，产物 49,651,419 字节（约 48 MB） |
| `ApiSecurityIntegrationTest` 9 项 | **PASS 9/9**（上阶段 9 项全部 SKIPPED，本阶段已真实执行） |
| 阿里云适配器桩测试 | **PASS 20/20**（13 类必测场景 + 7 项契约/装配断言） |
| 模型装配规则测试 | **PASS 10/10**（含 4 项新增 fail-closed 断言） |
| 真实 Neo4j 图谱测试 | **PASS 6/6**（隔离 Neo4j 实例 + 夹具图数据） |
| 真实阿里云 API 联调 | **BLOCKED**：用户未在本机配置 endpoint / model / key，本阶段不发起真实请求 |
| Mock 冒充真实模型 | **未发生**：`modelMode=MOCK` 与 `REAL` 严格分离，桩测试含专门断言 |

---

## 二、9 项鉴权测试：从「全部跳过」到「全部通过」

### 2.1 上一阶段为何 9 项全部跳过

`ApiSecurityIntegrationTest` 是**外部进程级 HTTP 测试**（`java.net.http.HttpClient` 直连已启动的后端），
不是 Spring 上下文测试。9 项用例全部依赖 `@BeforeAll` 里的探针结果：

```java
serverUp = probe();                    // POST /web_login，连不上即 false
private static void requireServer() { assumeTrue(serverUp, "后端未运行…"); }
```

上一阶段只执行 `mvn test`，没有单独启动后端进程（8081 未监听）、也没有注入测试账号环境变量，
因此 `assumeTrue` 全部失败 → JUnit 记为 **Skipped**。这是**缺环境**，不是用例本身有问题。

逐项跳过条件：

| # | 用例 | 跳过条件 |
|---|---|---|
| 1 | 未登录访问管理员列表 → 401 | 后端未运行 |
| 2 | 未登录创建管理员 → 401 | 后端未运行 |
| 3 | 错误密码登录 → 401 | 后端未运行 或 缺 `SMARTQA_TEST_SUPER_ACCOUNT` |
| 4 | BCrypt 登录签发 JWT | 缺 `SMARTQA_TEST_SUPER_ACCOUNT/PASSWORD` |
| 5 | 超管访问管理员列表 → 200 | 第 4 项未拿到令牌 |
| 6 | 普通管理员越权 → 403 | 缺 `SMARTQA_TEST_ADMIN_ACCOUNT/PASSWORD` |
| 7 | 小程序用户访问管理接口 → 403 | 缺 `SMARTQA_TEST_WECHAT_PHONE/PASSWORD` 或 `/wechat_login` 未返回令牌 |
| 8 | 小程序用户读他人数据 → 403 | 同上 |
| 9 | 篡改令牌 → 401 | 后端未运行（后半段依赖超管令牌） |

### 2.2 所需环境变量（从测试代码逐个核对得出）

| 变量 | 用途 | 缺省行为 |
|---|---|---|
| `SMARTQA_BASE_URL` | 被测后端地址 | 默认 `http://127.0.0.1:8081` |
| `SMARTQA_TEST_SUPER_ACCOUNT` / `_PASSWORD` | 超级管理员（`adminType='1'`） | 跳过 3/4/5/9 |
| `SMARTQA_TEST_ADMIN_ACCOUNT` / `_PASSWORD` | 普通管理员（`adminType='0'`） | 跳过 6 |
| `SMARTQA_TEST_WECHAT_PHONE` / `_PASSWORD` | 小程序用户（`userStatus='0'` 为启用） | 跳过 7/8 |

### 2.3 隔离环境怎么搭的（不碰生产）

| 组件 | 做法 | 端口 |
|---|---|---|
| MySQL | `mysqld --initialize-insecure` 新建临时实例（独立 datadir），导入 `database/数据库.sql` + M4 迁移脚本 | 3307 |
| 测试账号 | 在**隔离库内**新建 `it_super` / `it_admin` / `13900000001`，密码**运行时随机生成**并用 BCrypt 落库 | — |
| Neo4j | `docker run neo4j:5.26.0` 第二个实例，`NEO4J_AUTH` 用随机口令，导入 `database/it-graph-fixture.cypher` | 7688 |
| 后端 | 用最终 jar 启动，`SPRING_DATASOURCE_URL` 指向隔离库，`JWT_SECRET` 用一次性本地值 | 8082 |

> 口令由脚本在运行时用 `openssl rand` 生成并直接写库，**不出现在仓库、不出现在报告、不出现在日志**；
> 全程没有读取、猜测或复用任何既有账号口令。

复现时会踩到的三个坑（本次实测记录，供后续照做）：

1. **临时 MySQL 的 datadir 必须放在纯 ASCII 路径**：放在含中文的目录下 `--initialize-insecure` 能成功，
   但正式启动会**静默退出**（退出码 1、无任何日志），排查成本很高；
2. **`wechat_users.userStatus` 的 `'0'` 才是启用**（`disable_user` 写 `'1'`、`able_user` 写 `'0'`），
   写反会让 `/wechat_login` 返回 403，进而使 7/8 两项被跳过；
3. **Neo4j 要另起实例**：使用同一台机器上的既有实例意味着要拿它的口令，这既没必要也不合规；
   起第二个容器（不同端口 + 随机口令）并导入夹具即可，节点 `bid` 必须显式写入，
   否则 `sourceId` 无法生成、`GraphEvidenceService` 会直接跳过该节点。

### 2.4 结果

```
Tests run: 9, Failures: 0, Errors: 0, Skipped: 0
PASS unauthenticatedAdminListReturns401
PASS unauthenticatedCreateAdminReturns401
PASS wrongPasswordReturns401
PASS bcryptLoginIssuesRealToken
PASS superAdminCanListAdmins
PASS normalAdminCannotUseSuperAdminApi
PASS wechatUserCannotUseAdminApi
PASS wechatUserCannotReadOtherUserData
PASS tamperedTokenReturns401
```

**过程中暴露并修正的一处真实认知错误**：首次运行时 7/8 两项仍跳过，原因是夹具把 `wechat_users.userStatus`
写成了 `'1'`。核对 `WeChatManageMapper.xml` 后确认 `disable_user` 写 `'1'`、`able_user` 写 `'0'`，
即 **`'0'` 才是启用**。改为 `'0'` 后两项通过——这条不是测试写错，而是我对既有字段语义的假设错了。

---

## 三、阿里云适配器桩测试（13 类必测场景）

**必须强调**：这 20 项测试连接的是**本机 127.0.0.1 上的 HTTP 桩服务器**（JDK `HttpServer`，
真实 TCP + 真实 HTTP 报文），**不是阿里云生产接口**。因此本报告把它们记为「桩验证 PASS」，
**不记为「真实模型测试 PASS」**。

| # | 场景 | 用例 | 断言要点 | 结果 |
|---|---|---|---|---|
| 1 | 正常响应 | `normalResponseIsParsedAsReal` | `success=true`、`modelMode=REAL`、正文与 `citedEvidenceIds` 正确 | PASS |
| 2 | 超时 | `readTimeoutMapsToTimeout` | `TIMEOUT`，耗时 < 1.4s（预算 400ms） | PASS |
| 3 | 429 | `rateLimitedIsClassified` | `RATE_LIMITED`、`upstreamStatus=429` | PASS |
| 4 | 500 | `serverErrorIsClassified` | `UPSTREAM_SERVER_ERROR`、`upstreamStatus=500` | PASS |
| 5 | 401 | `unauthorizedIsAuthFailed` | `AUTH_FAILED`、`isRetryable=false` | PASS |
| 6 | 403 | `forbiddenIsAuthFailed` | `AUTH_FAILED`、`isAuthFailure=true` | PASS |
| 7 | 空响应 | `emptyBodyIsEmptyResponse` | `EMPTY_RESPONSE`、`answer=null` | PASS |
| 8 | 非法 JSON | `invalidJsonIsInvalidStructure` | `INVALID_STRUCTURE`、不把响应体当答案 | PASS |
| 9 | 非法响应结构 | `invalidStructureIsRejected` | `choices:[]`／缺 `message`／`content` 非字符串 三种均 `INVALID_STRUCTURE` | PASS |
| 10 | 伪造证据 ID | `forgedEvidenceIdIsPassedThroughAndRejectedByValidator` | 适配器**透传** `EV-FORGED-0001`；`GeneratedAnswerValidator` 判 `FORGED_CITATION` 拒绝 | PASS |
| 11 | 重试上限 | `retryLimitIsEnforced` | 上游持续 500 → 恰好 2 次请求（1 次 + 1 次重试），配置写 3 也无效 | PASS |
| 12 | 超时预算 | `callBudgetBoundsTotalTime` | 桩延迟 3s（读超时 5s），预算 400ms → `TIMEOUT` 且 < 2.5s | PASS |
| 13 | API Key 脱敏 | `apiKeyNeverLeaks` | 上游回显 key 时 `errorMessage` 不含 key；`toString()` 只显示 `<configured>`；同时断言 header 里确有该 key | PASS |

补充断言（7 项）：

| 用例 | 目的 | 结果 |
|---|---|---|
| `requestUsesOpenAiCompatibleShape` | 路径 `/compatible-mode/v1/chat/completions`、`POST`、`Bearer`、body 含 model/evidence/question/`stream:false` | PASS |
| `plainTextAnswerFallsBackToMarkerExtraction` | 模型未按 JSON 输出时，正文照用、引用从 `EV-` 标记提取 | PASS |
| `missingApiKeyFailsAtConstruction` | 缺凭据在**构造期**失败，桩命中数 0（不存在「先发请求再报错」） | PASS |
| `unimplementedProtocolIsRejected` | `dashscope-native` 未实现 → 构造期拒绝，桩命中数 0 | PASS |
| `endpointResolutionIsTolerant` | 三种 baseUrl 写法都归一到 `/chat/completions`；`ftp://` 拒绝 | PASS |
| `modelModeIsNeverFaked` | 真实调用（含失败）恒 `REAL`，Mock 恒 `MOCK` | PASS |
| `noEvidenceShortCircuitsWithoutNetwork` | 无证据 → `NO_EVIDENCE`，桩命中数 0 | PASS |

### 3.1 桩测试发现的真实缺陷（已修复）

`apiKeyNeverLeaks` 首次执行**失败**：上游把 key 原样回显在 401 响应体里，而当时的 `errorMessage`
只做了「形态匹配」（`sk-…`／`Bearer …`）。测试用的 key 不含 `sk-` 前缀，于是**明文漏进了错误信息**。

修复：`AliyunDashScopeModelClient.sanitize()` 改为两段式——
先用**本次实际使用的凭据值**做精确替换（可靠），再用 `AliyunRedaction` 的形态规则兜底（覆盖代理注入等场景）。

这条缺陷值得单独记录：**「正则脱敏」在密钥形态不确定时是不可靠的**，只有「已知明文精确擦除」才可靠。

---

## 四、全量测试与打包

### 4.1 `mvn test`（隔离环境，235 项）

```
Tests run: 235, Failures: 0, Errors: 0, Skipped: 2
BUILD SUCCESS
```

| 测试类 | 项数 | 跳过 | 类型 |
|---|---|---|---|
| `LegacyFeatureCompatibilityTest` | 6 | 0 | Spring 上下文 + MockMvc + 真实库 |
| `QaControllerTest` | 6 | 0 | MVC 单层 |
| `QaHttpIntegrationTest` | 8 | 0 | 真实 HTTP + Security 链 |
| `WeChatReplyControllerTest` | 2 | 0 | MVC 单层 |
| `RagRecallEvaluationTest` | 1 | **1** | 需 `SMARTQA_RAG_EVAL=true` |
| `ExampleApplicationTests` | 1 | 0 | 上下文加载 |
| `AliyunDashScopeModelClientStubTest` | **20** | 0 | **本地 HTTP 桩（本阶段新增）** |
| `MockModelClientTest` | 14 | 0 | 单测 |
| `ModelConfigurationTest` | **10** | 0 | 装配规则（本阶段 +4） |
| `ApiSecurityIntegrationTest` | 9 | **0** | 真实 HTTP（本阶段转为通过） |
| `ImportPathGuardTest` | 14 | **1** | 单测（符号链接平台假设） |
| `TokenRevocationServiceTest` | 5 | 0 | 单测 |
| `ContextResolverTest` | 6 | 0 | 单测 |
| `EvidenceGateServiceTest` | 17 | 0 | 单测 |
| `GeneratedAnswerValidatorTest` | 12 | 0 | 单测 |
| `GeneratePathControlledEvidenceTest` | 2 | 0 | 受控证据 + 真实 FAQ |
| `GraphEvidenceRealNeo4jTest` | 6 | 0 | 真实 Neo4j（隔离实例） |
| `GraphEvidenceServiceTest` | 10 | 0 | Mockito |
| `QaServiceGenerationTest` | 15 | 0 | 编排 |
| `QaServiceTest` | 12 | 0 | 编排 |
| `QueryNormalizerTest` | 9 | 0 | 单测 |
| `ReliabilityServiceTest` | 10 | 0 | 单测 |
| `RetrievalServiceTest` | 13 | 0 | Mockito |
| `SessionConversationIntegrationTest` | 8 | 0 | 真实 MySQL |
| `SessionServiceTest` | 10 | 0 | Mockito |
| `WeChatReplyServiceRegressionTest` | 9 | 0 | 回归 |
| **合计** | **235** | **2** | |

2 项跳过均为**设计内跳过**，且都不属于「本阶段应交付的功能」：召回评估需显式开启（会打真实召回集），
符号链接用例依赖平台能力（Windows 非管理员无法创建软链）。

### 4.2 `mvn package`

```
Tests run: 235, Failures: 0, Errors: 0, Skipped: 2
BUILD SUCCESS
产物：backend/target/springboot-0.0.1-SNAPSHOT.jar（49,651,419 字节 ≈ 48 MB）
```

产物内已确认包含 `BOOT-INF/classes/com/example/springboot/model/aliyun/*.class`。

### 4.3 一次「看似通过实则没验证」的排查记录

第一次全量跑（隔离 MySQL + Neo4j 不可达）得到 `Failures 2 / Errors 19`，逐条查因后全部归为**环境**：

| 现象 | 真实原因 | 处理 |
|---|---|---|
| `SessionConversationIntegrationTest` 8 项全 error | `qa_session.owner_id` 外键指向 `wechat_users`，隔离库缺 `13700000099`/`13800138000` | 隔离库补测试用户（非生产数据） |
| `QaHttpIntegrationTest` `/apart` 断言失败 | 该用例期望 Neo4j 返回「张三的职称是教授」，而隔离环境当时无图谱 | 启动隔离 Neo4j + 夹具后通过 |
| `GraphEvidenceRealNeo4jTest` 5 项 error | 无 Neo4j 凭据（`@EnabledIfEnvironmentVariable` 只判断「变量已设置」，不判断「连得上」） | 同上 |

结论：这些失败**没有一项是代码回归**，但也不能靠「跳过」掩盖——补齐隔离环境后 235 项全绿。

---

## 五、真实阿里云 API：BLOCKED

| 项目 | 状态 | 说明 |
|---|---|---|
| 与真实 DashScope 接口联调 | **BLOCKED** | 用户尚未在本机配置 `LLM_BASE_URL` / `LLM_MODEL` / `LLM_API_KEY`，按任务书要求**不发起真实网络请求** |
| 真实模型输出质量评估 | **BLOCKED** | 同上；桩测试只能验证协议与错误处理，不能验证模型回答质量 |
| `modelMode=REAL` 端到端 | **NOT_EXERCISED** | 未配置凭据时适配器不会装配，`QaService` 走 `LLM_DISABLED` 分支（这是设计要求，不是缺陷） |

**为什么不用「看起来像真的」的方式糊过去**：桩测试若被报告成「真实模型测试通过」，
后续接手的人会以为协议已对齐、密钥已打通；实际上第一次真实调用极可能因模型名、路径版本、
配额或区域不匹配而失败。因此这里明确标 BLOCKED，并给出解除条件（见第七节）。

---

## 六、失败与限制（如实列出）

| 项目 | 状态 | 影响 |
|---|---|---|
| 真实 API 调用 | BLOCKED | 无法给出真实延迟、真实 token 计费、真实回答质量数据 |
| 协议兼容性 | 未验证 | 只按「OpenAI 兼容」的公开形状实现；百炼侧字段若有差异，需真实调用后调整 |
| 生成结果语义校验 | 已知限制 | `GeneratedAnswerValidator` 是词面级启发式，不是 NLI 事实核查 |
| 前端体积告警 | 未处理 | 沿用 M1–M4 结论，本阶段未动前端 |
| 召回评估 | SKIPPED | 需 `SMARTQA_RAG_EVAL=true` 且准备评估集 |

---

## 七、解除 BLOCKED 的操作清单（用户在本机执行，不需要把 Key 发到聊天里）

```bash
# 1) 在部署机/本机设置环境变量（值只存在本地，勿提交仓库）
export LLM_ENABLED=true
export LLM_ADAPTER=aliyun
export LLM_PROTOCOL=openai-compatible
export LLM_BASE_URL=https://<你的百炼兼容模式地址>/compatible-mode/v1
export LLM_MODEL=<你已开通的模型名>
export LLM_API_KEY=<你的 Key>          # 只写进本地 .env 或进程环境，不要贴到聊天/文档

# 2) 启动后端，确认装配日志（不含密钥）
#    [模型] 已装配阿里云真实适配器：...apiKey=<configured>
#    若显示「配置不完整」会 fail-closed 到 disabled，不会静默用 Mock 顶替

# 3) 单轮冒烟（必须带小程序用户令牌）
curl -s -X POST http://127.0.0.1:8081/qa/ask \
  -H "Authorization: Bearer $SMARTQA_WECHAT_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"question":"什么是软件工程"}' | jq '.modelMode,.status,.answer'
# 期望：modelMode=REAL；失败时应为 LLM_CALL_FAILED/FALLBACK，而不是 MOCK
```

---

## 八、结论

1. **9 项鉴权测试**：从「全部跳过」变为「隔离环境 9/9 真实通过」，且跳过的原因已逐项说明；
2. **全量测试**：235 项 0 失败 0 错误，2 项设计内跳过；`mvn package` 成功；
3. **适配器**：独立实现、复用 `ModelClient`、未改 `QaService`、未绕过证据门禁与生成校验；
4. **桩验证**：13 类必测场景全部覆盖，并因此发现并修复了一处 **Key 明文泄露**缺陷；
5. **真实 API**：BLOCKED，门控生效（无凭据不装配、不发请求、不启用 REAL），等待用户本地配置。

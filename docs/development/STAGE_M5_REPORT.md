# SmartQA 最终阶段开发报告（M5：阿里云模型接入与整体收尾）

- 项目：SmartQA 智慧问答系统
- 分支：`qt`（`main` / `dev` 未修改）；阶段起始 HEAD `629709e`，阶段提交 `4078895`
- 阶段范围：收尾核查、阿里云百炼真实适配器、本地 HTTP 桩验证、真实 API 门控、整体验收
- 相关交付物：
  - `backend/src/main/java/com/example/springboot/model/aliyun/`（适配器源码，5 个类）
  - `backend/src/test/java/com/example/springboot/model/aliyun/`（桩服务器 + 20 项桩测试）
  - `database/it-graph-fixture.cypher`（隔离图谱夹具）
  - `docs/development/STAGE_M5_CONFIG_EXAMPLE.md`（配置示例）
  - `docs/development/STAGE_M5_FINAL_TEST_REPORT.md`（最终测试报告）
  - `docs/development/STAGE_M2_M4_API.md`、`STAGE_M2_M4_DEPLOYMENT.md`（本阶段追加章节）

---

## 一、收尾核查（先查证，再改文档）

| 核查项 | 命令 | 结果 |
|---|---|---|
| 当前分支 | `git branch --show-current` | `qt` |
| 当前 HEAD | `git rev-parse HEAD` | `629709ea8ee8dffc0fe1b00bb894189d4d79e524` |
| 工作区是否干净 | `git status --porcelain` | 空输出（干净） |
| `629709e` 是否存在 | `git show --stat 629709e` | 存在，7 文件 +1219/−10，即当前 HEAD |
| 过时提交记录 | 对照 `git log --oneline qt` | `STAGE_M1_M4_REPORT.md` 第九节漏记 `1063e9f`/`045ccbc`/`d7f3144`，且把 `629709e` 写成「本次待提交」→ **已按真实 `git show --shortstat` 重写** |
| 9 项跳过原因 | 读 `ApiSecurityIntegrationTest` | 全部因「后端进程未启动 + 缺测试账号环境变量」触发 `assumeTrue` → 记为 Skipped，详见最终测试报告 2.1 |

**为什么先核查再改**：`STAGE_M1_M4_REPORT.md` 是上一阶段的结论性文档，若直接在其上添加新内容而不核对历史，
会把「文档写过的」当成「实际发生的」。本次所有数字都来自命令输出，不来自记忆或推测。

---

## 二、适配器实现

### 2.1 复用边界（未改动任何既有链路）

| 既有组件 | 是否改动 | 说明 |
|---|---|---|
| `ModelClient` 接口 | **未改** | 适配器只实现 `generate(ModelRequest)`，签名与契约原样 |
| `MockModelClient` | **保留** | 一行未动，仍恒返回 `modelMode=MOCK` |
| `DisabledModelClient` | **保留** | 一行未动，仍恒返回 `DISABLED` |
| `QaService` | **未改** | 检索 → 门禁 → 生成 → 校验 → 降级/审计 的顺序和分支一个未动 |
| `EvidenceGateService` | **未改** | 适配器无任何「是否有权限回答」的判断，无法绕过门禁 |
| `GeneratedAnswerValidator` | **未改** | 伪造引用仍由校验层拒绝；适配器**刻意不做引用过滤** |
| `ReliabilityService` | **未改** | 重试上限、退避、预算、审计仍由它统一负责 |

### 2.2 新增类清单

| 类 | 职责 | 关键设计 |
|---|---|---|
| `AliyunProtocol` | 协议取值枚举 | `openai-compatible`（已实现）/ `dashscope-native`（登记但**未实现**，选了就拒绝装配） |
| `AliyunChatRequest` | 请求体构造 | 系统指令与证据**分成两条 message**；不发送未确认支持的 `response_format`/`tools`/`top_p` |
| `AliyunChatResponseParser` | 响应归一化 | 成功/失败二选一的 `sealed interface`；缺字段即 `INVALID_STRUCTURE`，不猜字段 |
| `AliyunRedaction` | 出站文本脱敏 | `Bearer`/`sk-`/`api_key=` 三类形态兜底 + 截断摘要 |
| `AliyunDashScopeModelClient` | HTTP 调用 + 错误分类 | OkHttp（既有依赖，不新增）；单次调用超时 = `min(本轮预算, 读超时)` |

### 2.3 协议与配置外置

| 配置项 | 环境变量 | 默认值 | 代码中是否写死 |
|---|---|---|---|
| 是否启用 | `LLM_ENABLED` | `false` | — |
| 适配器 | `LLM_ADAPTER` | `disabled` | — |
| 协议 | `LLM_PROTOCOL` | `openai-compatible` | 仅枚举取值，不含地址/产品名 |
| 服务地址 | `LLM_BASE_URL` | 空 | **不写死** |
| 模型名称 | `LLM_MODEL` | 空 | **不写死** |
| 凭据 | `LLM_API_KEY` | 空 | **不写死、不落库、不回显、不进日志** |
| 连接超时 | `LLM_CONNECT_TIMEOUT_MS` | 3000 | 沿用既有项 |
| 读取超时 | `LLM_READ_TIMEOUT_MS` | 15000 | 沿用既有项 |
| 调用预算 | `LLM_CALL_BUDGET_MS` | 20000 | 沿用既有项 |

**为什么协议要做成配置**：任务书要求「不要在未确认协议的情况下假定阿里云接口格式」。
代码里只要有一处 `if (aliyun)` 就顺手拼出 URL，这个假设就被固化了；做成枚举 + 装配期校验，
协议错了会在启动阶段显式拒绝，而不是在第一次真实调用时给一个难解释的 400。

### 2.4 错误分类映射（沿用既有 `ModelErrorType`，不新增枚举值）

| 上游现象 | 分类 | 是否重试 |
|---|---|---|
| 连接/读取/调用超时 | `TIMEOUT` | 是 |
| 连接被拒、DNS 失败、IO 异常 | `NETWORK_ERROR` | 是 |
| 429 | `RATE_LIMITED` | 是 |
| 5xx | `UPSTREAM_SERVER_ERROR` | 是 |
| 401 / 403 | `AUTH_FAILED` | **否** |
| 200 但空体 / 空正文 | `EMPTY_RESPONSE` | 否 |
| 非法 JSON / 缺 `choices` / 缺 `message.content` / 400-4xx | `INVALID_STRUCTURE` | 否 |
| 无证据请求 | `NO_EVIDENCE` | 否（不发请求） |

重试次数与预算**不在适配器里实现**：`ReliabilityService` 已有硬上限（最多 1 次）与预算检查，
适配器再实现一套会形成「双层重试」，把上游压力放大。

### 2.5 引用（citation）处理的关键取舍

- 适配器**要求**模型输出 `{"answer": "...", "citedEvidenceIds": [...]}`；
- 模型若输出纯文本，则从正文里的 `EV-` 标记提取（宽松但**不编造**：提不到就是空列表）；
- 模型写了不存在的 ID，适配器**原样透传**，由 `GeneratedAnswerValidator` 判 `FORGED_CITATION` 拒绝。

> 这一点是刻意的：如果适配器「顺手把非法 ID 挑掉」，校验层就永远看不到伪造引用，
> 等于用实现细节绕过了安全校验。桩测试 `forgedEvidenceIdIsPassedThroughAndRejectedByValidator`
> 就是防止后人「优化」掉这条语义。

### 2.6 装配与门控（fail-closed）

`ModelConfiguration` 的装配顺序：

```
llm.enabled=false                      → DisabledModelClient
adapter=mock                           → MockModelClient（显式，永不自动）
adapter=aliyun + 协议未实现             → DisabledModelClient + WARN
adapter=aliyun + 缺 BASE_URL/MODEL/KEY → DisabledModelClient + WARN（列出缺哪项）
adapter=aliyun + 配置齐全               → AliyunDashScopeModelClient
其它 adapter                            → DisabledModelClient + WARN
```

「配置不齐全时选择 disabled 而不是 mock」是本阶段最重要的一条产品决策：
`LLM_DISABLED` 会如实告诉用户「有证据但模型不可用」，而 Mock 会给出一段看起来正常的假答案。

---

## 三、本地桩验证方法

- **不用 Mockito 桩 `ModelClient`**：那只能验证编排层的分支，验证不了「请求到底发没发、header 带没带、
  body 长什么样、超时是谁抛的」；
- 用 JDK 自带 `com.sun.net.httpserver` 真实监听 127.0.0.1 随机端口，按脚本返回状态码/响应体/延迟；
- 脚本用完可 `repeat()`，用于验证重试次数；
- 记录每次请求的方法、路径、`Authorization`、body，供断言。

13 类必测场景全部覆盖，另加 7 项契约/装配断言，逐项结果见最终测试报告第三节。

---

## 四、整体验收

| 项目 | 结果 |
|---|---|
| `mvn test`（隔离环境） | 235 项，0 失败，0 错误，2 跳过，`BUILD SUCCESS` |
| `mvn package`（隔离环境） | `BUILD SUCCESS`，48 MB jar，内含 aliyun 包 |
| 9 项鉴权测试 | 隔离环境 **9/9 PASS** |
| 真实 API | **BLOCKED**（用户未在本机配置凭据） |

隔离环境：MySQL 3307（临时实例）、Neo4j 7688（docker 第二实例 + 夹具）、后端 8082。
账号与口令均为运行时随机生成，**未使用任何生产账号，未猜测任何密码**。

---

## 五、提交记录

| 提交 | 内容 |
|---|---|
| `4078895` | `feat(qt): add aliyun dashscope model adapter with local http stub tests`（18 文件，+2288/−27）：适配器 5 类 + 桩服务器与 20 项桩测试 + 装配规则 4 项新增断言 + 图谱夹具 + 文档 3 份 + `application.yml` 协议项 + M1–M4 报告修正 |

历史提交核对结果见 `STAGE_M1_M4_REPORT.md` 第九节（本阶段已修正）。

---

## 六、明确未完成

| 项目 | 状态 | 说明 |
|---|---|---|
| 真实阿里云 API 联调 | **BLOCKED** | 等用户在本机配置 `LLM_BASE_URL`/`LLM_MODEL`/`LLM_API_KEY` 后执行 |
| 百炼原生协议（`/api/v1/services/...`） | **NOT_IMPLEMENTED** | 协议未确认，只登记取值，选了会拒绝装配 |
| 多轮对话上下文送入模型 | **NOT_IMPLEMENTED** | 当前模型调用仍是单轮（`ModelRequest` 无历史字段），与 M2 会话链路的整合留给后续 |
| 回答质量/幻觉率评估 | **NOT_IMPLEMENTED** | 需真实调用 + 人工标注集，本阶段不具备条件 |
| 前端 chunk 拆分 | **NOT_IMPLEMENTED** | 沿用 M1–M4 的已知告警 |

---

## 七、下一步

1. 用户在本机配置三项真实配置，执行 `STAGE_M5_FINAL_TEST_REPORT.md` 第七节的冒烟命令，把 BLOCKED 转为 PASS/FAIL；
2. 若百炼侧字段与 OpenAI 兼容协议有差异，按真实报错调整 `AliyunChatRequest`/`AliyunChatResponseParser`，
   **不修改** `QaService` 与校验层；
3. 用真实调用结果标定 `GeneratedAnswerValidator` 的 `USED_RATIO_THRESHOLD` 与 `MAX_EXPANSION_RATIO`；
4. 前端 `manualChunks` 拆分，消除 500 kB 告警。

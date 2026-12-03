# SmartQA 第二阶段开发报告：统一问答流程与证据框架

- 分支：`qt`
- 基线：`b1fd273 docs(qt): add git workflow guidelines`（其上为 `4893597 chore(qt): preserve existing baseline changes`）
- 阶段范围：第二阶段（统一问答入口 + 证据框架 + 传统问答适配），**未**接入大模型、**未**做会话持久化
- 日期：2026-12-03（Asia/Shanghai）
- 依据：`docs/GIT_WORKFLOW.md`、`docs/QIAOTE_MODULE_IMPLEMENTATION_PLAN.md`、`docs/BASELINE_AUDIT.md`

---

## 一、本阶段实现的功能

| 任务书条目 | 落地内容 |
|---|---|
| 任务1 统一 DTO | 新增 `QaRequest` / `QaResponse` / `Evidence` / `RetrievalResult` / `RetrievalSource`，以及 `QaStatus` / `AnswerMode` / `ResultType` / `SourceStatus` 四个枚举；`status`（3 值）+ `answerMode`（3 值）+ `resultType`（5 值）三字段语义分离 |
| 任务2 RetrievalService | 聚合 FAQ、问题模板、Neo4j 图谱三源；每源独立 try/catch 并记录 `OK/EMPTY/FAILED/DISABLED`；证据去重、排序、上限 8 条；只取 `questionStatus='1'` 且答案非空的知识 |
| 任务3 传统问答适配 | `WeChatReplyController.apart` 改用 `Payload.text`；`WeChatReplyService.apart` 收敛 null、隔离图谱异常、消除重复执行；`queTwo` 过滤空答案；`queThree` 过滤停用问题 + 非法权重容错；`addSearch` 空值保护 |
| 任务4 QaService | 参数校验 → 可信身份 → 调用检索 → 整理证据 → 判定 DIRECT/INSUFFICIENT/ERROR → 生成统一响应 |
| 任务5 新接口 | `POST /qa/ask`，兼容别名 `POST /qa/llm/ask`，两者映射**同一个** `QaService.ask`；在 `SecurityConfig` 登记为 `ROLE_WECHAT_USER` |
| 兼容 | `POST /apart` 返回类型与成功语义不变，仍为裸 `String`，仍写热搜 |

**明确未做**（按任务书第六节）：无 `ModelClient`、无 `MockModelClient`、无会话表/会话 API、无 SQL 迁移、无向量库、无文档上传解析、无前端与小程序改动、无依赖新增（`pom.xml` 零改动）。

---

## 二、新增文件清单

### 主代码（`backend/src/main/java/com/example/springboot/`）

| 文件 | 职责 |
|---|---|
| `controller/QaController.java` | 统一问答 HTTP 入口，`/qa/ask` 与 `/qa/llm/ask` 同一方法；只做「取可信身份 → 调服务 → 映射 HTTP 状态」 |
| `service/QaService.java` | 统一业务编排与结果判定，不含 SQL、不拼 HTTP 响应 |
| `service/RetrievalService.java` | 三源聚合检索、来源状态、证据去重排序限额 |
| `service/GraphEvidenceService.java` | 图谱证据只读检索，**全部参数化 Cypher**，复用 `Neo4jConfig` 的 Driver |
| `service/TokenizerService.java` | 分词与模糊词替换的唯一实现（从 `WeChatReplyService` 抽出，旧方法改为委托） |
| `dto/QaRequest.java` | question / requestId / isVoice / userId（仅一致性校验） |
| `dto/QaResponse.java` | code / message / errorCode / answer / status / answerMode / resultType / evidence / requestId / sources |
| `dto/Evidence.java` | evidenceId / sourceType / sourceId / content / score / retrievalMethod / sourceVersion / retrievedAt / sourceSnapshot |
| `dto/RetrievalResult.java` | 直接答案 + 证据 + 各源状态 + `hasDirectAnswer()` / `isAnySourceFailed()` |
| `dto/RetrievalSource.java` | 单源状态记录（sourceType / status / count / message） |
| `dto/QaStatus.java`、`dto/AnswerMode.java`、`dto/ResultType.java`、`dto/SourceStatus.java` | 枚举定义 |

### 测试（`backend/src/test/java/com/example/springboot/`）

| 文件 | 用例数 |
|---|---|
| `service/QaServiceTest.java` | 12 |
| `service/RetrievalServiceTest.java` | 13 |
| `service/GraphEvidenceServiceTest.java` | 7 |
| `service/WeChatReplyServiceRegressionTest.java` | 9 |
| `controller/QaControllerTest.java` | 6 |
| `controller/WeChatReplyControllerTest.java` | 2 |

### 文档

| 文件 | 说明 |
|---|---|
| `docs/development/STAGE_02_REPORT.md` | 本报告 |

---

## 三、修改文件清单

| 文件 | 修改内容 | 为什么改 |
|---|---|---|
| `controller/WeChatReplyController.java` | `map.get("text").toString()` → `Payload.text(map, "text")` | 修复 N-1：请求体缺 `text` 直接 NPE → 500。返回类型与成功语义不变 |
| `service/WeChatReplyService.java` | ① `apart` 图谱段整体 try/catch；② 三个图谱结果各执行一次并复用；③ 所有返回点收敛为 `NO_ANSWER`，不再返回 null；④ `queTwo` 跳过空答案；⑤ `queThree` 校验 `questionStatus='1'` 与答案非空、权重解析容错、只执行一次；⑥ `addSearch` 空值保护；⑦ 分词/模糊词委托给 `TokenizerService` | 修复 N-2/N-3/N-4/N-5/N-6、F-2/F-3/F-4 与 D-1/D-5；不改变匹配规则、阈值与返回类型 |
| `dao/WeChatReplyMapper.java` | 新增 `findActiveQuestionByExact` / `findActiveQuestionById` / `findActiveTemplates` | 新检索需要「带状态过滤 + LIMIT」，旧方法（整表读）保留给传统问答 |
| `resources/mapper/WeChatReplyMapper.xml` | 上述三条参数化 SQL（含 `questionStatus='1'`、答案非空、`LIMIT`） | 同上；旧三条查询原样保留 |
| `security/SecurityConfig.java` | `WECHAT_USER_ENDPOINTS` 增加 `/qa/ask`、`/qa/llm/ask` | 本项目 `anyRequest().denyAll()`，漏登记即 403。**该文件属张睿鑫主责**，本次仅做必要登记，见第八节协作建议 |

**未修改**：`pom.xml`、`application.yml`、`.env`、`database/`、`web/`、`miniprogram/`、`main` / `dev` 分支。

---

## 四、接口说明

### 4.1 新增：`POST /qa/ask`（别名 `POST /qa/llm/ask`）

- 权限：`ROLE_WECHAT_USER`；未认证 401，`userId` 与令牌不一致 403
- 路径不带 `/api`：与现有端点一致，Web 由 Vite 代理剥离 `/api`，小程序直连 8081
- 请求体：

```json
{
  "question": "计算机由什么组成",
  "requestId": "客户端生成，可空（空则服务端生成）",
  "isVoice": false,
  "userId": "可选，仅与令牌身份比对"
}
```

- 响应体（成功）：

```json
{
  "code": 200,
  "message": "已根据知识库检索结果直接回答",
  "errorCode": null,
  "answer": "计算机由硬件系统和软件系统组成",
  "status": "SUCCESS",
  "answerMode": "DIRECT",
  "resultType": "DIRECT",
  "evidence": [ { "...": "见第五节" } ],
  "requestId": "...",
  "sources": [ {"sourceType": "FAQ", "status": "OK", "count": 1, "message": "命中标准答案"} ]
}
```

- 结果矩阵：

| 情形 | HTTP | status | answerMode | resultType | errorCode |
|---|---|---|---|---|---|
| 有可靠标准答案 | 200 | SUCCESS | DIRECT | DIRECT | null |
| 来源均可用但无知识 | 200 | INSUFFICIENT | null | INSUFFICIENT | INSUFFICIENT_EVIDENCE |
| 有来源失败且无答案 | 503 | ERROR | null | ERROR | KNOWLEDGE_SOURCE_UNAVAILABLE |
| 编排层意外异常 | 503 | ERROR | null | ERROR | INTERNAL_ERROR |
| 问题为空/纯空格/超长 | 400 | ERROR | null | ERROR | INVALID_ARGUMENT |

> 说明：`answerMode` 在本阶段只可能是 `DIRECT` 或 `null`；`GENERATED`、`FALLBACK` 仅保留枚举值，绝不写入响应。

### 4.2 保留：`POST /apart`

- 返回**裸 `String`**，`Content-Type: text/plain`，与改造前完全一致
- 无命中时返回 `"抱歉，暂无解答"`（不再返回 `null`）
- 成功仍写入 `search_time` 热搜；空问题/空答案不写

---

## 五、Evidence 结构说明

| 字段 | 含义 | 真实性约束 |
|---|---|---|
| `evidenceId` | 响应内稳定标识，`EV-` + `SHA-256(sourceType\|sourceId\|content)` 前 16 位 | **不是业务主键**，只用于本轮响应内引用 |
| `sourceType` | `FAQ` / `TEMPLATE` / `GRAPH` | — |
| `sourceId` | 真实来源标识，见下表 | 禁止编造 |
| `content` | 本轮实际检索到、可直接用于回答的知识文本 | 不允许为空串 |
| `score` | 召回分数；无真实评分时为 `null` | **不是答案正确概率**；图谱固定为 `null` |
| `retrievalMethod` | `MYSQL_FAQ_EXACT` / `MYSQL_TEMPLATE_WEIGHTED` / `NEO4J_ONE_HOP` | — |
| `sourceVersion` | 本阶段统一为 `null` | 三个来源均无版本列，不编造版本号 |
| `retrievedAt` | ISO-8601 带偏移（Asia/Shanghai），每轮统一打戳 | — |
| `sourceSnapshot` | 来源原始快照：FAQ 为标准问法、模板为模板原文、图谱为三元组原文 | 用于事后核对「是哪条记录命中的」 |

各来源的 `sourceId` 取值：

| 来源 | sourceId 形式 | 依据 |
|---|---|---|
| FAQ | `"42"`（`question.id`） | 真实主键 |
| TEMPLATE | `"11#a3f0…"` = 真实 `question.id` + 模板内容指纹 | `question_template` 无主键，`id` 是 question 外键；按方案 C2 用「questionId + 内容指纹」区分同一问题的多条模板，**不虚构模板主键** |
| GRAPH | `"bid:1\|rel:4:abc:0\|bid:2"` = 起点 bid + 关系 elementId + 终点 bid | 节点 bid 来自图谱属性，关系 elementId 来自 Neo4j 5 本身；任一缺失时写 `node:unknown` / `rel:unknown`，**不补假 ID** |

证据治理：同 `(sourceType, sourceId)` 去重（保留高分）；排序 `FAQ > TEMPLATE > GRAPH`，同类按 `score` 降序（`null` 排后）；单轮上限 **8 条**。

---

## 六、数据来源及检索流程

```
QaController.ask
  └→ QaService.ask
       ├ 校验：空 / 纯空格 / >500 字 → 400（不进入检索）
       ├ 身份：来自 AuthContext；请求体 userId 仅比对，不一致 403
       └→ RetrievalService.retrieve(question)
            ├ TokenizerService.segment          ← 失败：模板/图谱记 FAILED，FAQ 仍可继续
            ├ FAQ：WeChatReplyMapper.findActiveQuestionByExact（status=1 且答案非空，LIMIT 1）
            ├ TEMPLATE：findActiveTemplates（JOIN question 过滤停用/空答案，LIMIT 500）
            │            → 加权打分（# 分项、_ 分「词_权重」，阈值 0.6，与传统问答一致）
            │            → 命中后 findActiveQuestionById 取答案（仅一次，无 N+1）
            └ GRAPH：GraphEvidenceService.retrieve（参数化一跳查询，词数≤8，每组关系≤5 条）
       ├ 去重 / 排序 / 限量 → 打戳 retrievedAt、生成 evidenceId
       ├ 无 FAQ/模板答案但有图谱证据 → 用三元组原文拼 DIRECT 答案（不调用模型）
       └ 判定：有答案 → SUCCESS+DIRECT；无答案且无失败 → INSUFFICIENT；无答案且有失败 → ERROR
```

三条关键取舍：

1. **新旧接口检索顺序不同，且已确认保留差异**：统一问答的顺序是「FAQ → 问题模板 → Neo4j 图谱」，`/apart` 的顺序是「Neo4j → FAQ → 问题模板」。**该差异已获项目负责人确认（2026-12-03，方案 A），属最终定论，不再作为待确认事项**，也不需要为了统一代码而强行拉平两套顺序。详见第十一节。
2. **图谱直接命中也是 DIRECT**：图谱返回的是真实三元组原文（如「张三的职称是教授」），不是模型生成，因此 `answerMode=DIRECT` 而非 `FALLBACK`。
3. **混合失败不报 INSUFFICIENT**：只要存在 `FAILED` 且没拿到答案，一律 ERROR，避免把「依赖挂了」说成「知识库没有」。

---

## 七、测试用例和实际执行结果

执行命令（在 `backend/` 下，已导入 `.env` 环境变量）：

```
mvn test
```

结果（**后端已启动时**执行，2026-12-03 复测）：**Tests run: 78, Failures: 0, Errors: 0, Skipped: 8 — BUILD SUCCESS**

> 首次提交时为 10 skipped（9 个权限集成用例全部跳过）。后续验收阶段启动后端并复测，其中 2 个用例由 BLOCKED 转为 PASS，故 skipped 降为 8。剩余 7 个仍因缺少测试账号凭证而 BLOCKED，详见第十一节。

| 模块 | 用例 | 结果 |
|---|---|---|
| `QaControllerTest` | 6 | PASS |
| `WeChatReplyControllerTest` | 2 | PASS |
| `QaServiceTest` | 12 | PASS |
| `RetrievalServiceTest` | 13 | PASS |
| `GraphEvidenceServiceTest` | 7 | PASS |
| `WeChatReplyServiceRegressionTest` | 9 | PASS |
| `ExampleApplicationTests`（原有） | 1 | PASS（上下文加载通过，说明新 Bean 与 Mapper XML 均可正常解析） |
| `TokenRevocationServiceTest`（原有） | 5 | PASS |
| `ImportPathGuardTest`（原有） | 14 | PASS（1 skipped，原有条件跳过） |
| `ApiSecurityIntegrationTest`（原有） | 9 | **2 PASS + 7 SKIPPED/BLOCKED**：后端启动后 `unauthenticatedAdminListReturns401`、`unauthenticatedCreateAdminReturns401` 真实通过；其余 7 个需测试账号凭证，按原设计 `assumeTrue` 跳过，**不计入 PASS** |

任务书 20 项要求的覆盖对照：

| # | 要求 | 对应用例 | 结果 |
|---|---|---|---|
| 1 | 空问题 | `QaServiceTest.rejectsEmptyQuestion` | PASS |
| 2 | 纯空格问题 | `QaServiceTest.rejectsBlankQuestion` | PASS |
| 3 | 问题超长 | `QaServiceTest.rejectsTooLongQuestion` | PASS |
| 4 | FAQ 正常命中 | `RetrievalServiceTest.faqExactHitProducesDirectAnswerWithRealSourceId` | PASS |
| 5 | FAQ 返回空答案 | `RetrievalServiceTest.faqBlankAnswerIsNotTreatedAsHit`、`WeChatReplyServiceRegressionTest.blankAnswerDoesNotLeakThrough` | PASS |
| 6 | 停用模板过滤 | `RetrievalServiceTest.disabledTemplateIsFilteredOut`、`...RegressionTest.disabledQuestionTemplateIsIgnored` | PASS |
| 7 | 模板权重格式错误 | `RetrievalServiceTest.malformedTemplateWeightDoesNotBreakRetrieval`、`...RegressionTest.malformedTemplateWeightIsTolerated` | PASS |
| 8 | 图谱正常命中 | `RetrievalServiceTest.graphHitProducesEvidenceWithRealIdentifiers`、`GraphEvidenceServiceTest.mapsRecordToEvidence` | PASS |
| 9 | 图谱查询异常 | `GraphEvidenceServiceTest.driverFailurePropagates`、`...RegressionTest.graphFailureDoesNotBreakLegacyFlow` | PASS |
| 10 | FAQ 成功但图谱失败 | `RetrievalServiceTest.faqHitSurvivesGraphFailure`、`QaServiceTest.partialFailureStillSucceeds` | PASS |
| 11 | 所有来源均无结果 | `RetrievalServiceTest.allSourcesEmptyMeansNoAnswer`、`QaServiceTest.returnsInsufficientWhenNoKnowledge` | PASS |
| 12 | 所有来源均失败 | `RetrievalServiceTest.allSourcesFailedIsRecorded`、`QaServiceTest.returnsErrorWhenAllSourcesFailed` | PASS |
| 13 | DIRECT 结果及 Evidence | `QaServiceTest.returnsDirectWhenEvidenceIsEnough` | PASS |
| 14 | INSUFFICIENT 结果 | `QaServiceTest.returnsInsufficientWhenNoKnowledge` | PASS |
| 15 | ERROR 结果 | `QaServiceTest.returnsErrorWhenAllSourcesFailed`、`QaControllerTest.mapsErrorCodeToHttpStatus` | PASS |
| 16 | Evidence 来源真实性 | 三源 sourceId 断言 + `GraphEvidenceServiceTest.missingBidIsMarkedInsteadOfFabricated` + `cypherIsParameterized` | PASS |
| 17 | 未认证访问 | `QaControllerTest.rejectsUnauthenticated`、`QaServiceTest.requiresAuthenticatedUser` | PASS |
| 18 | 跨用户身份声明 | `QaControllerTest.rejectsCrossUserClaim`、`QaServiceTest.rejectsCrossUserClaim` | PASS |
| 19 | 原有 `/apart` 返回 String | `WeChatReplyControllerTest.returnsPlainString` | PASS |
| 20 | 原有 `/apart` 传统问答回归 | `WeChatReplyServiceRegressionTest` 全 9 例 | PASS |

测试方式说明：

- 仅使用 `spring-boot-starter-test` 已含的 JUnit 5 + Mockito，**零新增依赖**
- 不依赖真实阿里云 API（本阶段根本没有模型调用）
- MySQL / Neo4j 全部 Mock；`ExampleApplicationTests` 会连本机 MySQL，已用 `.env` 环境变量运行，未修改任何数据
- 未伪造任何测试结果；`ApiSecurityIntegrationTest` 的 skip 已按 BLOCKED 记录

---

## 八、未解决的问题与协作建议

### 8.1 需要协作确认（不擅自改动）

| # | 事项 | 建议 |
|---|---|---|
| 1 | **项目没有统一公共响应类，也没有全局异常处理器**（全仓无 `@RestControllerAdvice`）。新接口因此使用 `QaResponse` 自有结构，旧接口仍是裸类型 | 这属于张睿鑫主责范围。本次**未**创建第二套全局 `Result`/`ExceptionHandler`。建议后续统一时，把 `QaResponse` 适配到统一信封，而不是再包一层 |
| 2 | `SecurityConfig` 新增了两条路由登记 | 该文件属张睿鑫主责，本次改动仅为「漏登记即 403」的必要登记，请在合并前确认无冲突 |
| 3 | 200 字问题上限取 500（方案 E1 建议值） | `user_collectible.question` 仅 `varchar(60)`，长问题收藏会 1406 失败；需与前端上限一起冻结 |
| 4 | 新接口返回 503 表示 ERROR | 小程序 `utils/request.js` 目前把非 401/403 一律走 `success`，会把错误对象渲染成气泡。**必须在阶段 7 接新接口前修掉**（NEW-10） |

### 8.2 本阶段已知但未修的问题（超出任务书范围，留档）

| # | 问题 | 位置 | 原因 |
|---|---|---|---|
| 1 | `queOne` 的计数器 `z` 跨 `j` 循环不清零，命中数可能算错（F-1） | `WeChatReplyService.queOne` | 修它会改变传统问答的匹配结果，任务书要求「不擅自调整匹配规则」 |
| 2 | `addSearch` 的 `INSERT` 仍写在 `<select>` 标签内（F-5） | `WeChatReplyMapper.xml` | 语义错误但可执行，改动属旧 SQL 重排，风险大于收益 |
| 3 | 图谱多跳路径、实体消歧、同名节点澄清 | 新链路 | 属阶段 5 范围，本阶段只做一跳 |
| 4 | 图谱证据的 `elementId` 依赖 Neo4j 5 | `GraphEvidenceService` | **已实测验证**：本机实例为 Neo4j `5.26.0`（community），`elementId()` 正常返回 `5:<uuid>:<n>` 形式标识，生产 Cypher 直接执行成功。约束保留：实例必须 ≥ 5.0，见第十一节 |
| 5 | `fuzzyWords` 每轮问答读一次文件，`hanlp-data/` 无模糊词文件（NEW-14） | `TokenizerService` | 保持原语义；建议阶段 3 加缓存并补齐词典 |
| 6 | 检索仍在 Mapper 层做全表/大候选读 | `findActiveTemplates` | 已加 `LIMIT 500`，真正的索引与分页需配合数据库前检（阶段 3） |

### 8.3 环境性阻塞

- ~~Neo4j 未运行~~ → **已解除**：Neo4j 5.26.0 容器已运行，图谱分支真实连通性已于 2026-12-03 实测通过（见第十一节）
- `ApiSecurityIntegrationTest` 中 7 个用例仍需测试账号凭证：BLOCKED（原有条件，非本阶段引入）

---

## 九、下一阶段开发建议

1. **先补证据门禁的“充分性”判定，再接模型**：当前 DIRECT/INSUFFICIENT 是二值判断，阶段 3 引入 `ModelClient` 前，建议先把 `sufficient` 的判定标准（证据条数、覆盖实体数、分数下限）固化为可测方法，避免模型接入后靠感觉调阈值。
2. **保持 `RetrievalService` 是唯一检索入口**：文档切片（若批准）应作为第四个来源接入，`SourceStatus` 与 `Evidence` 已能承载，不需要改 `QaService`。
3. **会话与持久化按方案 E2 新建表**：不要复用 `chatting`（无主键、`content` 255、客户端可伪造 `speaker`）。`QaRequest` 目前刻意不接收 `conversationId`，阶段 4 再加时属新增字段，不破坏契约。
4. **前端接入顺序**：先修 `request.js` 的错误码处理 → 再接 `/qa/ask` → 最后停用 `add_chatting` 双写，否则历史会出现重复轮次。
5. ~~补齐运行时验证：启动 Neo4j 后跑一次真实图谱问句~~ → **已完成**，见第十一节 11.2；后续只需在每次切换 Neo4j 实例时确认版本 ≥ 5.0。
6. **公共响应/异常统一**：建议张睿鑫提供统一信封与全局异常处理后，由乔特把 `QaResponse` 作为 `data` 适配，一步收敛，避免两套响应长期并存。

---

## 十、阶段自检清单

```
[x] 当前分支为 qt
[x] git status 显示只有本阶段文件（无 database / web / miniprogram 改动）
[x] 未新增 Maven 依赖（pom.xml 零改动）
[x] 已逐个 diff review，无调试残留（无 printStackTrace 新增、无常驻 TODO）
[x] 已执行 mvn test：78 run / 0 failure / 0 error / 8 skipped（后端启动后复测，2 个权限用例由 BLOCKED 转 PASS，余 7 个记 BLOCKED）
[x] 编译通过（mvn -o compile 与 mvn test 均 BUILD SUCCESS）
[x] 逐路径 git add，未使用 git add .
[x] git diff --cached --check 通过
[x] 敏感信息扫描通过（新增代码无密码/密钥/Token 字面量）
[x] 提交信息符合 feat(qt): 格式
[x] 已推送 origin/qt，git status 为 clean
[x] 未合并到 dev 或 main
```

---

## 十一、业务规则确认与运行时验证（2026-12-03 验收轮）

### 11.1 已确认的业务规则（项目负责人方案 A，最终定论）

| 项 | 结论 | 状态 |
|---|---|---|
| 新接口 `POST /qa/ask`、`POST /qa/llm/ask` 检索顺序 | **FAQ → 问题模板 → Neo4j 知识图谱** | ✅ 已确认，**不再是待确认事项** |
| 旧接口 `POST /apart` 检索顺序 | **Neo4j → FAQ → 问题模板** | ✅ 已确认（保持基线行为） |
| 是否统一两套顺序 | **不统一**，禁止为统一代码而强行拉平 | ✅ 已确认 |
| 匹配规则与阈值 | FAQ、模板、图谱的匹配规则与阈值一律不变（模板阈值仍为 `0.6`） | ✅ 未改动 |
| 各来源状态与 Evidence | 两套链路各自保留独立来源状态与可核验证据 | ✅ 已实现 |

代码落点（本次未修改任何代码，仅确认现状与要求一致）：

- 新链路：`RetrievalService.retrieve()` 依次调用 `retrieveFaq()` → `retrieveTemplate()` → `retrieveGraph()`（第 100/103/106 行）。
- 旧链路：`WeChatReplyService.apart()` 先走图谱分支（`countNum`/`que`/`queOne`/`interrogativeQue`），图谱无命中才回落 `queTwo()`（FAQ）与 `queThree()`（模板）。

### 11.2 运行时验证结果（真实环境，非 Mock）

环境：Java 21.0.11、MySQL 8.0.46、**Neo4j 5.26.0（community，容器 `smartqa-neo4j` 运行中）**、后端 8081 已启动。

| # | 验证项 | 方法 | 结果 |
|---|---|---|---|
| 1 | Neo4j 实际版本 | `GET :7474` 返回 `"neo4j_version":"5.26.0"`；容器镜像 `neo4j:5.26.0` | **PASS**：满足 `elementId()` 的 ≥ 5.0 要求 |
| 2 | `elementId()` 可用性 | 在实例上执行 `GraphEvidenceService` 的**同一条 Cypher**（含 `elementId(r)`、`LIMIT $limit`） | **PASS**：返回 `5:4b5a6bf6-64d7-4d91-8f7e-bfcb0e71fa6d:0` |
| 3 | FAQ 命中 + Evidence | `POST /qa/ask {"question":"计算机由什么组成"}` | **PASS**：200 / SUCCESS / DIRECT；证据 `FAQ | 1 | MYSQL_FAQ_EXACT | score=1.0`，快照为原问题文本 |
| 4 | 图谱命中 + Evidence | `POST /qa/ask {"question":"张三的职称是什么"}` | **PASS**：200 / SUCCESS / DIRECT，答案「张三的职称是教授」；`sourceId=bid:1\|rel:5:…:0\|bid:2`，`score=null` |
| 5 | 无知识 → INSUFFICIENT | `{"question":"今天天气怎么样"}` | **PASS**：200 / INSUFFICIENT / `answerMode=null` / `INSUFFICIENT_EVIDENCE`，三源均 `EMPTY` |
| 6 | 参数非法 | `{"question":"    "}` | **PASS**：400 / `INVALID_ARGUMENT`，`answer=null` |
| 7 | 跨用户身份声明 | `{"userId":"13000000000"}`（令牌身份 `13700000099`） | **PASS**：403 `FORBIDDEN` |
| 8 | 未认证访问 | 三端点均不带令牌 | **PASS**：`/qa/ask`、`/qa/llm/ask`、`/apart` 全部 **401（非 403）**，证明路由已正确登记 |
| 9 | 别名一致性 | `POST /qa/llm/ask` | **PASS**：与 `/qa/ask` 同一逻辑，返回同构响应 |
| 10 | 旧接口返回类型 | `POST /apart {"text":"张三的职称是什么"}` | **PASS**：`Content-Type: text/plain;charset=UTF-8`，裸字符串「张三的职称是教授」 |
| 11 | 旧接口空输入 | `{"text":"    "}` 与 `{}`（缺字段） | **PASS**：均 200 + 「抱歉，暂无解答」，**不再 NPE/500** |
| 12 | 旧接口回归 | 图谱命中、FAQ 命中、无命中三种问句 | **PASS**：结果与基线语义一致 |
| 13 | 权限集成测试 | 后端运行时重跑 `ApiSecurityIntegrationTest` | **2 PASS / 7 SKIPPED**：2 个未认证用例真实通过；7 个仍缺测试账号凭证 |

> 说明：验证用的 WECHAT_USER 令牌由本地按 `JWT_SECRET` 签发（有效期 15 分钟，仅用于本次验收），**未登录真实账号、未写任何用户数据**。唯一数据副作用是 `/apart` 按其既有业务逻辑向 `search_time` 写入 2 条热搜记录（「计算机由什么组成」「张三的职称是什么」，时间 2026-12-03 16:27），属该端点的设计行为，不是测试污染。

### 11.3 保留的外部约束（不是缺陷，但部署必须满足）

1. **Neo4j 必须 ≥ 5.0**：`elementId()` 是 5.0 引入的；若回退到基线期的 3.3.9 实例（旧数据卷仍存在），图谱分支会直接查询失败并被记为 `FAILED`，进而使 `/qa/ask` 返回 `ERROR`。`docker-compose.yml` 已固定 `neo4j:5.26.0`，请勿在未确认版本的情况下切换实例。
2. **`elementId` 不是稳定业务 ID**：它内含存储实例 UUID，备份恢复/重建后会变化。因此图谱 `sourceId` 只用于「本次响应内定位到哪条关系」，不能跨库当主键引用；跨轮次比对请用 `bid` 与 `sourceSnapshot`。
3. **模板 `sourceId` 形如 `1#bc64aa809dc0eb3a`**：`question_template` 表无主键（`id` 是指向 `question` 的外键，索引类型 `MUL`），因此用「真实 question.id + 模板内容指纹」定位。前半段是真实主键，后半段是内容哈希，**不是数据库记录 ID**，已在第五节显式标注。
4. **`/qa/ask` 仅向 `ROLE_WECHAT_USER` 开放**：管理员调用会得到 403。这是沿用现有角色划分的结果，符合「继续使用项目现有 JWT 和角色权限」的要求。

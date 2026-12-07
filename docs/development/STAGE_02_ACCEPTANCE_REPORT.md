# SmartQA 第二阶段最终验收报告

- 项目：SmartQA（智慧问答系统）
- 分支：`qt`
- 阶段提交：`1063e9f feat(qt): implement unified QA flow and evidence framework`
- 验收日期：2026-12-03（Asia/Shanghai）
- 验收依据：`docs/GIT_WORKFLOW.md`、`docs/QIAOTE_MODULE_IMPLEMENTATION_PLAN.md`、`docs/BASELINE_AUDIT.md`、第二阶段任务书、项目负责人业务规则确认（方案 A）
- 配套文档：`docs/development/STAGE_02_REPORT.md`（开发报告，已同步本次确认与复测结果）

---

## 一、验收结论

**第二阶段功能验收：通过（PASS）。**

| 维度 | 结论 |
|---|---|
| 功能完整性（8 项开发任务） | **PASS**：统一入口、业务编排、DTO、Evidence、检索适配、来源状态、异常与校验、`/apart` 兼容均已落地 |
| 业务规则一致性 | **PASS**：新接口 FAQ → 模板 → 图谱，旧接口 Neo4j → FAQ → 模板，两套顺序均符合已确认方案 A |
| 测试执行 | **PASS**：`mvn test` 78 run / 0 failure / 0 error / 8 skipped |
| 运行时连通性 | **PASS**：MySQL、Neo4j 5.26.0、后端 8081 全部真实连通，新老接口真实 HTTP 调用通过 |
| 数据安全性 | **PASS**：未改数据库结构、未改知识数据、未新增依赖、未触碰 `main` / `dev` |
| 残余风险 | 3 项，均为「部署约束」或「后续阶段事项」，**不阻塞验收**（见第六节） |

**本轮代码改动：0 行。** 本轮仅执行验证与文档记录，未修改任何 Java / XML / SQL 文件。

---

## 二、验收范围与环境

### 2.1 验收范围

严格限定为第二阶段：统一问答流程与证据框架。**不含**大模型接入、会话持久化、文档解析、前端与小程序改造。

### 2.2 实测环境

| 组件 | 版本 / 状态 |
|---|---|
| JDK | 21.0.11 |
| Spring Boot | 3.5.16（Tomcat 10.1.55，端口 8081） |
| MySQL | 8.0.46（库 `smartques`，127.0.0.1:3306） |
| Neo4j | **5.26.0 community**（容器 `smartqa-neo4j`，127.0.0.1:7687 / 7474，运行中） |
| Neo4j 驱动 | `org.neo4j.driver:neo4j-java-driver` 5.28.15 |
| 图谱数据 | 5 个节点 / 2 条关系（`张三-[职称]->教授`、`张三-[所属]->计算机学院`） |

---

## 三、业务规则确认记录（方案 A，已定稿）

项目负责人已于 2026-12-03 正式确认采用方案 A，**该优先级不再是待确认事项**。

| 接口 | 检索顺序 | 是否允许统一 |
|---|---|---|
| 新接口 `POST /qa/ask`（别名 `/qa/llm/ask`） | **FAQ → 问题模板 → Neo4j 知识图谱** | 否 |
| 旧接口 `POST /apart` | **Neo4j → FAQ → 问题模板** | 否 |

配套约束（均已遵守）：

1. 新接口继续使用现有 `QaService` 与 `RetrievalService`，未新建第二套编排。
2. 旧接口 `/apart` 保持原有检索优先级，**代码未改动顺序**。
3. 不为「统一代码」强行拉平两套顺序。
4. FAQ 精确匹配、模板加权（阈值 `0.6`）、图谱 `name` + `type(r)` 精确匹配等规则与阈值一律未改。
5. 两套链路各自保留独立来源状态与 Evidence。

代码落点核对：

- 新链路：`RetrievalService.retrieve()` → `retrieveFaq()` → `retrieveTemplate()` → `retrieveGraph()`（第 100 / 103 / 106 行），顺序与新方案一致。
- 旧链路：`WeChatReplyService.apart()` 先执行图谱分支（`countNum` / `que` / `queOne` / `interrogativeQue`），全部无命中才回落 `queTwo()`（FAQ）→ `queThree()`（模板），顺序与基线一致。

---

## 四、五项剩余问题逐项结论

### 4.1 Neo4j 实际版本与 `elementId()` 兼容性 —— **PASS（已实测）**

| 项 | 结果 |
|---|---|
| 实例版本 | `5.26.0` community（HTTP 端点返回 `"neo4j_version":"5.26.0"`，容器镜像 `neo4j:5.26.0`） |
| `elementId()` 是否可用 | **可用**，返回 `5:4b5a6bf6-64d7-4d91-8f7e-bfcb0e71fa6d:0` |
| 生产 Cypher 是否真跑通 | **跑通**：在实例上原样执行 `GraphEvidenceService.ONE_HOP_CYPHER`（含 `$subject`、`$relation`、`LIMIT $limit` 与 `elementId(r)`），返回完整 7 列 |

结论：原报告中的 `NOT_VERIFIED` 已消除，改为 **VERIFIED**。约束是实例必须 ≥ 5.0，`docker-compose.yml` 已固定 `neo4j:5.26.0`。

### 4.2 Evidence 来源标识真实性 —— **PASS（已对真实数据核对）**

| 来源 | 实测 `sourceId` | 真实性判定 |
|---|---|---|
| FAQ | `1` | 对应 `question.id=1`（问题「计算机由什么组成」，答案「计算机由硬件系统和软件系统组成」），**真实主键** |
| TEMPLATE | `1#bc64aa809dc0eb3a` | 前半段为真实 `question.id=1`；后半段为模板内容 SHA-256 指纹。`question_template` 表经核对**无主键**（`id` 为指向 question 的外键，索引类型 `MUL`），故不能也不应编造主键 |
| GRAPH | `bid:1\|rel:5:4b5a6bf6-…:0\|bid:2` | 节点 `bid` 来自图属性（实测 `张三.bid=1`、`教授.bid=2`、`计算机学院.bid=3`），关系标识来自 Neo4j 的 `elementId`，**无一项为生成值** |

补充核对：

- `score`：FAQ 为 `1.0`（精确相等，确定值）、模板为加权和（实测 `0.7999999999999999`）、图谱为 `null`（无召回分数概念）。三类均未把召回分解释为正确概率。
- `sourceSnapshot`：FAQ 存原问题文本，模板存模板原文（实测 `计算机_0.4#组成_0.3#什么_0.1`），图谱存三元组原文。均可回溯到具体记录。
- 缺失标识时写 `node:unknown` / `rel:unknown`，**不补假 ID**（已有单测 `missingBidIsMarkedInsteadOfFabricated` 覆盖）。

### 4.3 `/apart` 旧接口兼容性 —— **PASS（真实调用验证）**

| 用例 | 请求 | 实测结果 |
|---|---|---|
| 图谱命中 | `{"text":"张三的职称是什么"}` | 200，`Content-Type: text/plain;charset=UTF-8`，正文「张三的职称是教授」 |
| FAQ 命中 | `{"text":"计算机由什么组成"}` | 200，正文「计算机由硬件系统和软件系统组成」 |
| 纯空格 | `{"text":"    "}` | 200，正文「抱歉，暂无解答」（**不再 NPE/500**） |
| 缺 `text` 字段 | `{}` | 200，正文「抱歉，暂无解答」（`Payload` 空值保护生效） |
| 未认证 | 无令牌 | 401（与基线一致，`/apart` 本就属小程序用户专属） |
| 热搜写入 | 命中问句 | 生效（`search_time` 新增 2 行，时间 16:27:42 / 16:27:43） |

结论：返回类型仍是裸 `String`、`text/plain`，匹配规则与阈值未变，成功语义未变；空答案、缺字段、图谱异常三类原缺陷均已消除。

### 4.4 SecurityConfig 权限配置 —— **PASS（真实 401 验证）**

| 路径 | 未认证实测 | 说明 |
|---|---|---|
| `POST /qa/ask` | **401** | 已登记 `ROLE_WECHAT_USER`，未落入 `denyAll()` |
| `POST /qa/llm/ask` | **401** | 同上，别名独立登记 |
| `POST /apart` | **401** | 基线已有登记，未改动 |

关键点：本项目 `anyRequest().denyAll()`，漏登记会返回 **403** 而非 401。三个端点均返回 401，证明路由登记正确。

身份来源验证：

- 请求体声明 `userId=13000000000`（令牌身份 `13700000099`）→ **403 `FORBIDDEN`**，证明客户端无法通过自声明身份越权。
- 身份只取 `AuthContext`（来自签名令牌），请求体同名字段仅做一致性校验。

### 4.5 9 个 BLOCKED 权限集成测试 —— **部分解除：2 PASS / 7 仍 BLOCKED**

| # | 用例 | 状态 | 阻塞原因 |
|---|---|---|---|
| 1 | `unauthenticatedAdminListReturns401` | **PASS** | — |
| 2 | `unauthenticatedCreateAdminReturns401` | **PASS** | — |
| 3 | `wrongPasswordReturns401` | BLOCKED | 缺 `SMARTQA_TEST_SUPER_ACCOUNT` |
| 4 | `bcryptLoginIssuesRealToken` | BLOCKED | 缺超级管理员账号/密码 |
| 5 | `superAdminCanListAdmins` | BLOCKED | 依赖用例 4 的令牌 |
| 6 | `normalAdminCannotUseSuperAdminApi` | BLOCKED | 缺普通管理员账号/密码 |
| 7 | `wechatUserCannotUseAdminApi` | BLOCKED | 缺小程序用户手机号/密码 |
| 8 | `wechatUserCannotReadOtherUserData` | BLOCKED | 缺小程序用户手机号/密码 |
| 9 | `tamperedTokenReturns401` | BLOCKED | 首个断言可跑，第二个断言依赖用例 4 的令牌 |

**结论：测试机制本身健全，可以执行，只缺凭证。** 恢复方式（无需改代码）：

```bash
# 后端已启动（127.0.0.1:8081）后
export SMARTQA_TEST_SUPER_ACCOUNT=...   SMARTQA_TEST_SUPER_PASSWORD=...
export SMARTQA_TEST_ADMIN_ACCOUNT=...   SMARTQA_TEST_ADMIN_PASSWORD=...
export SMARTQA_TEST_WECHAT_PHONE=...    SMARTQA_TEST_WECHAT_PASSWORD=...
cd backend && mvn -o test -Dtest=ApiSecurityIntegrationTest
```

数据库现有 2 个管理员账号，但其口令为 BCrypt 哈希，无法反推，因此这 7 个用例仍记 **BLOCKED，不计 PASS**。**是否需要我创建一对临时测试账号（会写 `web_user` / `wechat_users`，验收后可删除）以把这 7 个用例补跑完整，等你确认。**

---

## 五、测试执行汇总

命令（`backend/` 下，已加载 `.env`，后端运行中）：

```
mvn test
```

结果：

```
Tests run: 78, Failures: 0, Errors: 0, Skipped: 8 — BUILD SUCCESS
```

| 测试类 | 用例数 | 结果 |
|---|---|---|
| `QaServiceTest` | 12 | PASS |
| `RetrievalServiceTest` | 13 | PASS |
| `GraphEvidenceServiceTest` | 7 | PASS |
| `WeChatReplyServiceRegressionTest` | 9 | PASS |
| `QaControllerTest` | 6 | PASS |
| `WeChatReplyControllerTest` | 2 | PASS |
| `ExampleApplicationTests`（原有） | 1 | PASS |
| `TokenRevocationServiceTest`（原有） | 5 | PASS |
| `ImportPathGuardTest`（原有） | 14 | PASS（1 条件跳过） |
| `ApiSecurityIntegrationTest`（原有） | 9 | **2 PASS + 7 BLOCKED** |

较首次提交的变化：`Skipped` 由 10 降为 8（2 个权限用例由 BLOCKED 转 PASS）。**无任何用例被伪造为通过**，跳过项均按 BLOCKED 记录。

---

## 六、残余风险与未解决问题

| # | 事项 | 等级 | 处置建议 |
|---|---|---|---|
| 1 | Neo4j 必须 ≥ 5.0，`elementId()` 在 4.x/3.x 不可用；若误用旧实例，图谱分支记 `FAILED`，`/qa/ask` 会整体返回 ERROR | 中 | 保持 `docker-compose.yml` 固定 `neo4j:5.26.0`；换实例前先确认版本。是否加「启动时版本探测快速失败」建议在阶段 3 决策 |
| 2 | `elementId` 内含存储实例 UUID，备份恢复后会变化，不能当稳定业务 ID 跨库引用 | 低 | 已在 `Evidence` 文档中标注；跨轮次比对请用 `bid` + `sourceSnapshot` |
| 3 | 模板 `sourceId` 后半段是内容指纹，不是数据库记录 ID | 低 | 已显式标注；表本身无主键，此为该表结构下的最优方案 |
| 4 | `/qa/ask` 仅 `ROLE_WECHAT_USER` 可访问，管理员调用 403 | 低 | 符合「沿用现有角色权限」；若管理端后续要试用，需在 `SecurityConfig` 追加角色（属阶段 7 前端接入时一并决策） |
| 5 | 问题上限 500 字，但 `question` / `user_collectible.question` 为 `varchar(60)`，长问题收藏会 1406 | 中 | 需与前端上限一起冻结（阶段 7 前置条件），本阶段不改 |
| 6 | 小程序 `utils/request.js` 把非 401/403 一律走 `success`，会误渲染 503 ERROR 体 | 中 | 阶段 7 接新接口前必修（NEW-10），本阶段按要求不改前端 |
| 7 | 无统一公共响应类与全局异常处理器，新接口用自有 `QaResponse` | 低 | 属张睿鑫主责；建议其统一信封后，把 `QaResponse` 作为 `data` 适配，一步收敛 |
| 8 | `queOne` 计数器跨循环不清零（F-1）、`addSearch` 的 INSERT 写在 `<select>` 内（F-5） | 低 | 均为基线遗留，修复会改变传统问答结果或重排旧 SQL，超出本阶段范围，已留档 |

> 说明：第 8 项虽为真实缺陷，但均**不影响本阶段验收结论**——F-1 只影响多关系场景的命中计数（当前图谱仅 2 条关系，未触发），F-5 实测可正常写入（本次 2 条热搜即由该语句写入）。

---

## 七、阶段边界声明

- **未进入第三阶段**：无 `ModelClient`、无 `MockModelClient`、无模型调用、无会话表与会话 API、无向量库、无文档上传解析。
- **未合并** `dev` 或 `main`：两分支仍停留在 `a64d1d4`，本次验收未产生任何向它们的提交。
- **未改依赖**：`pom.xml` 零改动，测试全部基于已存在的 JUnit 5 + Mockito。
- **未改数据**：无 SQL 迁移、无表结构变更、无知识数据修改。唯一写入是 `/apart` 按设计产生的 2 条 `search_time` 热搜记录。

---

## 八、复现命令（附录）

```bash
# 1) 环境（Neo4j 容器 + MySQL 需已运行）
cd "D:/School/3/up/软工/SmartQA"

# 2) 启动后端
set -a && . ./.env && set +a && cd backend && mvn -o spring-boot:run

# 3) 未认证探测（应全部 401）
curl -s -o /dev/null -w "%{http_code}\n" -X POST http://127.0.0.1:8081/qa/ask -H "Content-Type: application/json" -d '{"question":"x"}'
curl -s -o /dev/null -w "%{http_code}\n" -X POST http://127.0.0.1:8081/qa/llm/ask -H "Content-Type: application/json" -d '{"question":"x"}'
curl -s -o /dev/null -w "%{http_code}\n" -X POST http://127.0.0.1:8081/apart -H "Content-Type: application/json" -d '{"text":"x"}'

# 4) 全量测试
cd .. && cd backend && mvn -o test

# 5) 图谱 elementId 实测
docker exec smartqa-neo4j cypher-shell -u neo4j -p "<password>" \
  "MATCH (a)-[r]->(b) RETURN a.bid, type(r), b.bid, elementId(r) LIMIT 5;"
```

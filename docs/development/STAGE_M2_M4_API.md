# SmartQA 问答接口文档（M1–M4）

- 服务地址（本地）：`http://127.0.0.1:8081`
- 认证方式：`Authorization: Bearer <JWT>`
- 内容类型：`application/json; charset=utf-8`
- 路径不带 `/api` 前缀（Web 端由 Vite 代理剥离 `/api`，小程序直连 8081）
- 身份只取自令牌；请求体中的 `userId` / `phone` **仅用于一致性校验**，
  与令牌不一致直接 `403`，未认证由安全过滤链返回 `401`

## 一、接口总览

| 方法 | 路径 | 作用 | 角色 | 阶段 |
|---|---|---|---|---|
| POST | `/qa/ask` | 统一问答（单轮 / 多轮） | WECHAT_USER | M2 扩展 |
| POST | `/qa/llm/ask` | 同上，完全等价的别名 | WECHAT_USER | M2 扩展 |
| POST | `/qa/session` | 创建会话 | WECHAT_USER | M2 新增 |
| GET | `/qa/session/current` | 当前用户最近活跃会话 | WECHAT_USER | M2 新增 |
| GET | `/qa/session` | 当前用户会话列表 | WECHAT_USER | M2 新增 |
| GET | `/qa/session/{sessionId}` | 会话详情 | WECHAT_USER | M2 新增 |
| GET | `/qa/session/{sessionId}/messages` | 历史消息（含证据） | WECHAT_USER | M2 新增 |
| POST | `/qa/session/{sessionId}/reset` | 重置上下文（保留历史） | WECHAT_USER | M2 新增 |
| POST | `/qa/session/{sessionId}/close` | 关闭会话（保留历史） | WECHAT_USER | M2 新增 |
| POST | `/apart` | 传统问答（旧接口） | WECHAT_USER | 未改动 |

> 没有「删除会话」接口：会话、消息、证据是审计数据，不提供物理删除入口。

---

## 二、POST /qa/ask

### 2.1 请求体

```json
{
  "question": "张三的职称是什么",
  "requestId": "c0a80101-0000-0000-0000-000000000001",
  "isVoice": false,
  "userId": "13700000099",
  "sessionId": "b3f1c2d4-5e6f-4a7b-8c9d-0e1f2a3b4c5d"
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `question` | string | 是 | 问题正文，去空格后长度 `1..500`，否则 `400` |
| `requestId` | string | 否 | 幂等键，最长 64 字符；为空时服务端生成 UUID 并回写响应 |
| `isVoice` | boolean | 否 | 语音输入标记，透传，不参与检索 |
| `userId` | string | 否 | 仅用于校验，必须与令牌身份一致，否则 `403` |
| `sessionId` | string | 否 | 传则走多轮会话；不传则保持第二阶段单轮行为，**不写任何会话数据** |

### 2.2 响应体

```json
{
  "code": 200,
  "message": "",
  "errorCode": null,
  "answer": "张三的职称是教授",
  "status": "SUCCESS",
  "answerMode": "DIRECT",
  "resultType": "DIRECT",
  "evidence": [
    {
      "evidenceId": "EV-GRAPH-0001",
      "sourceType": "GRAPH",
      "sourceId": "bid:1|rel:职称|bid:2",
      "content": "张三 -[职称]-> 教授",
      "score": 1.0,
      "retrievalMethod": "NEO4J_ENTITY_RELATION",
      "sourceVersion": null,
      "retrievedAt": "2026-12-03T19:40:12.345+08:00",
      "sourceSnapshot": "{\"direction\":\"OUTGOING\"}",
      "triple": {
        "subject": "张三",
        "subjectBid": 1,
        "relation": "职称",
        "relationId": "rel-1",
        "object": "教授",
        "objectBid": 2,
        "direction": "OUTGOING",
        "ambiguousCandidates": 1
      }
    }
  ],
  "requestId": "c0a80101-...",
  "modelMode": null,
  "sources": [
    { "sourceType": "FAQ", "status": "OK", "count": 0, "message": null },
    { "sourceType": "TEMPLATE", "status": "OK", "count": 0, "message": null },
    { "sourceType": "GRAPH", "status": "OK", "count": 1, "message": null }
  ],
  "sessionId": "b3f1c2d4-...",
  "messageId": 1024,
  "resolvedQuestion": "张三的职称是什么",
  "rewriteApplied": false,
  "degraded": false,
  "degradedSources": ""
}
```

### 2.3 字段语义

| 字段 | 取值 | 说明 |
|---|---|---|
| `code` | `200` / `400` / `401` / `403` / `409` / `503` | 与 HTTP 状态码一致 |
| `status` | `SUCCESS` / `INSUFFICIENT` / `ERROR` | 主状态 |
| `answerMode` | `DIRECT` / `GENERATED` / `FALLBACK` / `null` | 未产出答案时为 `null` |
| `resultType` | `DIRECT` / `NORMAL` / `FALLBACK` / `INSUFFICIENT` / `ERROR` | 业务结果五分类 |
| `modelMode` | `MOCK` / `REAL` / `DISABLED` / `null` | **只在真正调用模型时出现**，`DIRECT`/`INSUFFICIENT`/参数非法时为 `null` |
| `evidence[].sourceId` | string | 真实来源 ID：FAQ 主键、模板 ID、图谱 `bid:x\|rel:y\|bid:z`；**无证据时数组为空** |
| `sources[]` | 三个来源状态 | `OK` / `EMPTY` / `FAILED`，部分来源失败但整体成功时仍逐项如实返回 |
| `sessionId` | string / 缺失 | 无会话请求时该字段**不出现**（保持旧契约） |
| `resolvedQuestion` | string | 指代消解后实际检索用的问题 |
| `rewriteApplied` | boolean | 本轮是否发生上下文改写 |
| `degraded` | boolean | 是否发生降级回退 |
| `degradedSources` | string | 本轮不可用的**知识源类型**（`FAQ`/`TEMPLATE`/`GRAPH`，逗号分隔），无降级为空串 |

### 2.4 分支与响应示例

**① 标准答案直答（DIRECT，不调用模型）**

```json
{ "code": 200, "status": "SUCCESS", "answerMode": "DIRECT", "resultType": "DIRECT",
  "answer": "计算机由硬件系统和软件系统组成", "modelMode": null,
  "evidence": [{ "sourceType": "FAQ", "sourceId": "1" }] }
```

**② 证据不足（INSUFFICIENT，不调用模型）**

```json
{ "code": 200, "status": "INSUFFICIENT", "answerMode": null, "resultType": "INSUFFICIENT",
  "errorCode": "INSUFFICIENT_EVIDENCE",
  "answer": "抱歉，知识库中暂时没有可以支撑该回答的依据，请换一种问法或补充更多信息。",
  "evidence": [], "modelMode": null }
```

证据相互矛盾时同样是 `INSUFFICIENT`，`answer` 换成
「抱歉，检索到的证据之间存在相互矛盾，暂不给出确定结论，请核对知识库数据。」

**③ 模型生成成功（GENERATED，需 `LLM_ENABLED=true`）**

```json
{ "code": 200, "status": "SUCCESS", "answerMode": "GENERATED", "resultType": "NORMAL",
  "modelMode": "MOCK", "degraded": false,
  "message": "已基于检索证据由模拟模型生成（modelMode=MOCK，非真实大模型输出）" }
```

**④ 模型失败后降级（FALLBACK，M4）**

```json
{ "code": 200, "status": "SUCCESS", "answerMode": "FALLBACK", "resultType": "FALLBACK",
  "answer": "（模型生成暂不可用，以下为知识库原文，未做推断）计算机由硬件系统和软件系统组成。",
  "modelMode": null, "degraded": true, "degradedSources": "GRAPH",
  "message": "模型生成不可用（<失败原因摘要>），已回退为知识库原文，未做任何推断" }
```

`degradedSources` 记录的是**本轮不可用的知识源类型**（`FAQ` / `TEMPLATE` / `GRAPH`），
不是「模型」本身；模型失败的事实由 `answerMode=FALLBACK` + `degraded=true` 表达。

**⑤ 模型未启用（LLM_DISABLED）**

```json
{ "code": 200, "status": "ERROR", "answerMode": null, "resultType": "ERROR",
  "errorCode": "LLM_DISABLED", "modelMode": "DISABLED", "answer": null,
  "message": "<已检索到证据，但未启用模型生成的具体说明>" }
```

注意 `answer` 为 `null`：配置态不具备生成能力，不能把检索原文当答案返回。

**⑥ 知识源全部不可用（503）**

```json
{ "code": 503, "status": "ERROR", "answerMode": null, "resultType": "ERROR",
  "errorCode": "KNOWLEDGE_SOURCE_UNAVAILABLE",
  "answer": "抱歉，知识检索服务暂时不可用，请稍后再试。",
  "message": "<各来源失败原因摘要>" }
```

其他错误码：`LLM_CALL_FAILED`（生成失败且无可回退证据，503）、
`LLM_OUTPUT_REJECTED`（生成结果未通过真实性校验，200）、
`INVALID_ARGUMENT`（参数非法，400）、`INTERNAL_ERROR`（未预期异常，503）。

### 2.5 状态码

| HTTP | 触发条件 | 说明 |
|---|---|---|
| `200` | 正常回答、证据不足、降级回答 | 业务结果看 `status` / `resultType` |
| `400` | `question` 为空或超过 500 字 | 不写会话数据 |
| `401` | 缺少/无效令牌 | 不进入业务服务 |
| `403` | 请求体 `userId` 与令牌不一致；访问他人会话 | — |
| `409` | 会话已关闭；并发重置版本冲突 | 需新建会话或重试 |
| `503` | MySQL + Neo4j 等全部知识源不可用（`KNOWLEDGE_SOURCE_UNAVAILABLE`）或生成失败且无可回退证据（`LLM_CALL_FAILED`） | 明确服务异常，不伪装成正常答案 |

---

## 三、会话管理接口

### 3.1 POST /qa/session — 创建会话

请求（body 可省略）：

```json
{ "title": "数据结构复习" }
```

响应 `200`：

```json
{
  "sessionId": "b3f1c2d4-5e6f-4a7b-8c9d-0e1f2a3b4c5d",
  "status": "ACTIVE",
  "title": "数据结构复习",
  "turnCount": 0,
  "contextEpoch": 1,
  "createdAt": "2026-12-03T19:40:00.000",
  "lastActiveAt": "2026-12-03T19:40:00.000",
  "contextResetAt": null,
  "closedAt": null
}
```

- `sessionId` 由服务端生成 UUID，`CHAR(36)`，客户端不可指定。
- `title` 最长 60 字（超出截断）；不传时首轮问答后自动取问题摘要。

### 3.2 GET /qa/session/current — 当前会话

- `200` + 会话对象：当前用户最近活跃的 `ACTIVE` 会话
- `204 No Content`：没有会话，**不隐式创建**

### 3.3 GET /qa/session?limit=20 — 会话列表

响应 `200`：会话对象数组，按 `last_active_at` 倒序，`limit` 上限 20。

### 3.4 GET /qa/session/{sessionId} — 会话详情

- `200`：会话对象
- `403`：会话属于他人
- `404`：会话不存在

### 3.5 GET /qa/session/{sessionId}/messages?limit=50 — 历史消息

响应 `200`（`USER` 行带原问题与改写后问题，`ASSISTANT` 行带回答与绑定证据）：

```json
[
  { "messageId": 1023, "role": "USER", "turnIndex": 1,
    "originalQuestion": "张三的职称是什么", "resolvedQuestion": "张三的职称是什么",
    "rewriteApplied": false, "rewriteReason": null,
    "answer": null, "answerMode": null, "resultType": null,
    "status": null, "errorCode": null, "modelMode": null,
    "degraded": false, "createdAt": "2026-12-03T19:40:05.000", "evidence": [] },
  { "messageId": 1024, "role": "ASSISTANT", "turnIndex": 1,
    "originalQuestion": null, "resolvedQuestion": null,
    "rewriteApplied": false, "rewriteReason": null,
    "answer": "张三的职称是教授", "answerMode": "DIRECT", "resultType": "DIRECT",
    "status": "SUCCESS", "errorCode": null, "modelMode": null,
    "degraded": false, "createdAt": "2026-12-03T19:40:05.010",
    "evidence": [{ "sourceType": "GRAPH", "sourceId": "bid:1|rel:职称|bid:2" }] }
]
```

- 重置与关闭后**仍可查询**（重置不等于删除历史）。
- `limit` 默认 50，上限 200。

### 3.6 POST /qa/session/{sessionId}/reset — 重置上下文

响应 `200`：会话对象，`contextEpoch` +1，`contextResetAt` 更新。

- 历史消息**全部保留**，但后续轮次只读取当前代次之后的上下文。
- 重置后紧接的追问不会引用重置前的人名/主题（返回 `INSUFFICIENT` 而不是错误消解）。
- `409`：并发重置导致版本冲突（乐观锁 `version`）。

### 3.7 POST /qa/session/{sessionId}/close — 关闭会话

响应 `200`：会话对象，`status=CLOSED`，`closedAt` 更新。

- 关闭后继续用该 `sessionId` 提问 → `409 会话已关闭，请创建新会话`。
- 历史仍可查询。

---

## 四、POST /apart — 传统问答（未改动）

请求：

```json
{ "text": "张三的职称是什么" }
```

响应 `200`，`Content-Type: text/plain`，**裸字符串**：

```
张三的职称是教授
```

- 业务顺序保持 `Neo4j → FAQ → 模板`，与改造前一致。
- Neo4j 故障时自动降级到 FAQ/模板，不返回 5xx。
- 该接口不写会话表，不受 M2/M4 影响。

---

## 五、旧接口兼容性

| 接口 | 兼容性结论 | 验证 |
|---|---|---|
| `/qa/ask`（不带 `sessionId`） | 响应结构与第二阶段完全一致，无 `sessionId` 字段 | `QaHttpIntegrationTest.directAnswerKeepsLegacyContract` |
| `/qa/llm/ask` | 与 `/qa/ask` 同一实现，行为一致 | `aliasBehavesTheSame` |
| `/apart` | 仍为 `text/plain` 裸字符串 | `legacyApartContractUnchanged` |
| `/collectible`、`/add_collectible`、`/get_collectible`、`/remove_collectible` | 路径、请求体、响应字段不变，仍只能操作本人数据 | `LegacyFeatureCompatibilityTest`（6 项） |
| `/wechat_feedback`、`/wechat_feedbackView` | 同上；重复提交同一问题仍返回 `false` | `LegacyFeatureCompatibilityTest` |

---

## 六、调用示例

```bash
# 1) 创建会话
SESSION=$(curl -s -X POST http://127.0.0.1:8081/qa/session \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"title":"联调"}' | jq -r .sessionId)

# 2) 第一轮
curl -s -X POST http://127.0.0.1:8081/qa/ask \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d "{\"question\":\"张三的职称是什么\",\"requestId\":\"t-1\",\"sessionId\":\"$SESSION\"}"

# 3) 第二轮：代词追问（服务端自动消解为「张三所属什么学院」）
curl -s -X POST http://127.0.0.1:8081/qa/ask \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d "{\"question\":\"他所属什么学院\",\"requestId\":\"t-2\",\"sessionId\":\"$SESSION\"}"

# 4) 历史
curl -s "http://127.0.0.1:8081/qa/session/$SESSION/messages" \
  -H "Authorization: Bearer $TOKEN"

# 5) 重置后追问（不再引用「张三」）
curl -s -X POST "http://127.0.0.1:8081/qa/session/$SESSION/reset" \
  -H "Authorization: Bearer $TOKEN"
```

## 七、已知限制

- 指代消解是**规则式**的（代词表 + 主题补全），不做语义级共指分析；
  连续多跳指代（「它的作者的学生」）不在支持范围。
- `resolvedQuestion` 只在有 `sessionId` 时返回，单轮请求为 `null`。
- 会话上下文窗口固定为最近 6 条 / 1200 字符，超出部分不参与改写。
- 未提供会话分页游标，`limit` 之外的翻页不支持。

## 八、模型来源标记与阿里云适配器（M5 追加）

本节只补充**对外可见语义**，请求/响应结构未变（仍是第二至四节定义的那套）。

### 8.1 `modelMode` 的取值与含义

| 取值 | 产生者 | 含义 | 调用方可否当作「AI 生成」展示 |
|---|---|---|---|
| `null` | DIRECT / INSUFFICIENT / ERROR 分支 | 本轮没有调用模型 | 否 |
| `MOCK` | `MockModelClient` | 模拟生成，正文来自证据拼接 | 否（前端须标注「模拟」） |
| `REAL` | 阿里云适配器 | 真实模型返回 | 是，但仍以 `answerEvidence` 为准 |
| `DISABLED` | 模型未启用 / 未就绪 | 有证据但无生成能力，返回 `LLM_DISABLED` | 否 |

硬性规则（有测试固化）：

- Mock 结果**永不**标 `REAL`；
- 真实调用失败（超时/429/5xx/鉴权失败）也标 `REAL`，但 `success=false` 且无正文——
  表示「一次真实的失败尝试」，不会被降级成 `MOCK` 或 `DISABLED` 掩盖；
- 真实模式未配置凭据时**不会**装配适配器，因此不会出现「标了 REAL 但没发请求」。

### 8.2 新增错误码语义（沿用既有错误码，不新增）

| `errorCode` | HTTP | 触发 |
|---|---|---|
| `LLM_DISABLED` | 200 | 有证据但模型未启用/未就绪（配置态，不是故障） |
| `LLM_CALL_FAILED` | 503 | 真实调用失败且无本地证据可回退 |
| `LLM_OUTPUT_REJECTED` | 200 | 模型输出未通过真实性校验（伪造引用、引用未被使用、篇幅异常、空文本） |

有本地证据时，调用失败会走 `resultType=FALLBACK` + `degraded=true`，正文为知识库原文，
前缀固定为「（模型生成暂不可用，以下为知识库原文，未做推断）」。

### 8.3 对调用方的兼容性影响

- 请求体、响应字段、状态码**全部未变**；
- 新增的只有 `modelMode` 出现 `REAL` 这一种新取值（此前只有 `MOCK`/`DISABLED`）；
- 前端若用 `switch(modelMode)` 保守处理，建议把未知取值按「非真实生成」渲染，避免误标 AI 生成。

### 8.4 已知限制（本轮未解决）

- 模型调用是**单轮**的：`ModelRequest` 不含多轮历史，`sessionId` 只用于审计关联；
- 引用的合法性完全由服务端校验，客户端**不应**信任 `answerEvidence` 之外的来源名称。

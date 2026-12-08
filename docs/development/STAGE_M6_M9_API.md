# SmartQA 问答接口文档（M6 增量）

- 本文件只写 **M6 带来的行为变化**；接口清单、鉴权、单轮契约沿用
  [`STAGE_M2_M4_API.md`](./STAGE_M2_M4_API.md)，未改动。
- 服务地址：`http://127.0.0.1:8081`
- 认证：`Authorization: Bearer <JWT>`（`/qa/**` 仅 `ROLE_WECHAT_USER`）
- 本轮**没有新增或删除任何端点**，也没有修改任何请求字段。

## 一、行为变化摘要

| 项 | M5 及之前 | M6 |
|---|---|---|
| 模型请求 | 单轮（问题 + 本轮证据） | 多轮（问题 + 本轮证据 + **结构化的历史对话**） |
| 历史来源 | 仅用于改写检索问题 | 同时作为模型上下文，但**不是知识** |
| 影响范围 | — | 只影响「证据充分 → 生成」分支的提示词 |
| 判定逻辑 | 检索 + 证据门禁 | **完全不变**：检索与门禁仍只看本轮（改写后）问题 |
| 请求/响应字段 | — | 无新增；语义按下方说明 |

## 二、POST /qa/ask（带 `sessionId`）

### 2.1 历史如何被使用

```
system    : 系统指令（角色、只能依据证据、禁止编造来源）
            + 历史约束（历史只用于理解指代、不是知识来源、冲突以证据为准）
user      : （历史提问，非本轮问题）<第 N-2 轮问题>
assistant : （历史回答·仅用于理解指代，不是知识来源，不得作为事实依据）<第 N-2 轮回答>
user      : （历史提问，非本轮问题）<第 N-1 轮问题>
assistant : （历史回答·仅用于理解指代，不是知识来源，不得作为事实依据）<第 N-1 轮回答>
user      : 【问题】<本轮问题> 【证据】<本轮通过门禁的证据，带真实 EV-xxx ID>
```

三条硬约束（违反即为缺陷）：

1. 历史消息**永不**携带 `EV-` 证据编号——入库前已替换为 `[历史来源已移除]`；
   即使模型复述，也会被生成校验判为伪造引用。
2. 历史**不进** `allowedEvidenceIds`，因此历史中的任何来源都不构成合法引用。
3. 历史与证据冲突时以证据为准；证据不足时仍必须拒答。

### 2.2 历史窗口的边界

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `qa.context.max-turns` | 3 | 最多纳入的轮数（1 轮 = 1 问 + 1 答）；0 = 关闭历史 |
| `qa.context.max-chars` | 800 | 历史总字数上限；0 = 关闭历史 |
| `qa.context.max-message-chars` | 240 | 单条历史消息上限，超出附「…（已截断）」 |

另有硬上限（10 轮 / 4000 字 / 1200 字），配置写大也不会突破。
超预算时按「最近优先」保留；先截断回答，仍放不下则整轮丢弃。
**失败轮次（`ERROR` / `INSUFFICIENT`）不会进入历史**，其对应的提问也一并丢弃。

### 2.3 响应示例（多轮命中生成分支）

```json
{
  "code": 200,
  "message": "已基于检索证据由模拟模型生成（modelMode=MOCK，非真实大模型输出）",
  "errorCode": null,
  "answer": "根据知识库检索证据：张三所属的学院是计算机学院。",
  "status": "SUCCESS",
  "answerMode": "GENERATED",
  "resultType": "NORMAL",
  "evidence": [
    {
      "evidenceId": "EV-G1",
      "sourceType": "GRAPH",
      "sourceId": "bid:1|rel:5:x:0|bid:3",
      "content": "张三所属的学院是计算机学院",
      "score": null,
      "retrievalMethod": "GRAPH_RELATION",
      "sourceSnapshot": "(张三)-[所属]->(计算机学院)"
    }
  ],
  "requestId": "mp-1733300000000-123456",
  "modelMode": "MOCK",
  "sources": [
    { "sourceType": "FAQ", "status": "EMPTY", "count": 0, "message": "无精确匹配" },
    { "sourceType": "GRAPH", "status": "OK", "count": 2, "message": "命中图谱关系" }
  ],
  "sessionId": "b3f1c2d4-5e6f-4a7b-8c9d-0e1f2a3b4c5d",
  "messageId": 10231,
  "resolvedQuestion": "张三属于哪个学院",
  "rewriteApplied": true,
  "degraded": false,
  "degradedSources": ""
}
```

### 2.4 与历史相关的响应字段

| 字段 | 说明 |
|---|---|
| `resolvedQuestion` | 结合上下文改写后的检索问题；前端用它解释「为什么这样理解」 |
| `rewriteApplied` | 是否发生了改写（代词替换或省略补全） |
| `degraded` / `degradedSources` | 是否因模型不可用回退为知识库原文 |
| `message` | 人可读说明；并发重复提交被回放时会明确写「重复请求」 |

## 三、状态与错误码（与 M5 一致，仅补历史场景）

| `status` | `errorCode` | 触发条件 | 历史是否有影响 |
|---|---|---|---|
| `SUCCESS` + `DIRECT` | — | FAQ / 模板 / 图谱有完整答案 | 无（不调用模型） |
| `SUCCESS` + `GENERATED` | — | 证据充分且生成结果通过校验 | 历史参与提示词 |
| `SUCCESS` + `FALLBACK` | 见 `message` | 模型失败/输出被拒，回退证据原文 | 回退正文只来自本轮证据 |
| `INSUFFICIENT` | `INSUFFICIENT_EVIDENCE` | 无证据或证据矛盾 | **历史不能替代证据** |
| `INSUFFICIENT` | `IDENTITY_UNCONFIRMED` | 问题涉及具体个人，身份无法唯一确认（重名） | 无：不返回任何个人属性与证据 |
| `ERROR` | `KNOWLEDGE_SOURCE_UNAVAILABLE` | 来源失效且无可用证据 | 无 |
| `ERROR` | `LLM_DISABLED` | 证据充分但模型未启用（当前默认） | 无 |
| `ERROR` | `LLM_CALL_FAILED` | 模型调用失败且没有可回退证据 | 无 |
| `ERROR` | `LLM_OUTPUT_REJECTED` | 生成结果未通过真实性校验 | 历史编号被引用即属此类 |
| `ERROR` | `INVALID_ARGUMENT` | 空问题 / 超 500 字 | 不进入会话，不写库 |

## 四、会话接口（M2 提供，行为补充）

| 方法 | 路径 | M6 相关说明 |
|---|---|---|
| POST | `/qa/session` | 新建会话，`context_epoch=1` |
| GET | `/qa/session` | 列表，按最近活跃排序 |
| GET | `/qa/session/{id}/messages` | 历史含 `evidence`；**重置/关闭后仍可查** |
| POST | `/qa/session/{id}/reset` | `context_epoch+1`；**不删除**任何消息，后续轮次历史窗口为空 |
| POST | `/qa/session/{id}/close` | 之后提问返回 409；历史仍可查 |

## 五、并发语义

- 同一 `requestId` 重复提交：只处理一次，第二次返回首次结果（`message` 含「重复请求」）。
- **并发**同一 `requestId`：一个请求胜出并落库，另一个回放胜者结果；
  库中始终只有 1 条 USER + 1 条 ASSISTANT。
- 若极端情况下落库最终失败，`message` 会明确写「本轮回答未能写入会话历史」，
  不会伪造「已保存」。

## 六、明确不在本接口范围内的能力

- 不支持流式输出（`stream` 固定 `false`）。
- 不支持跨会话检索：任何一轮都只使用「本会话 + 当前代次」的历史。
- 不支持删除会话/消息：审计数据只增不删。
